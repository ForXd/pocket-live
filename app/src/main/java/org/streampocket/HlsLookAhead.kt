// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.core.net.toUri

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.*
import androidx.media3.exoplayer.hls.playlist.*
import androidx.media3.exoplayer.upstream.ParsingLoadable
import kotlinx.coroutines.*
import java.io.InputStream
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException

/** Session-local, one-segment look-ahead. No disk, additional player or independent executor.
 * Only immutable, unencrypted, whole-segment VOD is eligible. A requested speculative segment is promoted instead of fetched twice. */
@androidx.annotation.OptIn(markerClass=[androidx.media3.common.util.UnstableApi::class])
internal class HlsLookAhead(private val upstream:DataSource.Factory,private val client:okhttp3.OkHttpClient,private val segmentLimit:Int=MAX_SEGMENT_BYTES):AutoCloseable {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var next=emptyMap<String,String>()
    private var pending:Pending?=null
    private var promoted:Pending?=null
    private var closed=false
    private var active=true
    private var disabled=false
    private class Pending(val url: String, val owner: MediaCallOwner, limit: Int) {
        val buffer = SegmentBuffer(limit)
        var job: Job? = null
        var handedOff = false

        // Interrupt both a blocked socket read and a loader waiting for bytes.
        fun cancel() {
            job?.cancel()
            buffer.cancel()
            owner.close()
        }
    }
    companion object {
        const val MAX_SEGMENT_BYTES = 32 * 1024 * 1024
        const val MAX_SEGMENTS = 2000
        private const val SPECULATION_MS = 8_000L
        private const val FIRST_BYTE_WAIT_MS = 3_000L
    }
    @Synchronized internal fun completedPrefetch() = pending?.buffer?.completedBuffer()

    @Synchronized internal fun observe(playlist:HlsPlaylist) {
        if(closed || disabled || playlist !is HlsMediaPlaylist) return
        // Live, keys, byte ranges and initialization segments retain the original loader.
        if(!playlist.hasEndTag || playlist.segments.size>MAX_SEGMENTS) return disableLookAhead()
        val successors = HashMap<String, String>(playlist.segments.size)
        var previous: String? = null
        var characters=0L
        for(segment in playlist.segments) {
            if(segment.fullSegmentEncryptionKeyUri!=null || segment.drmInitData!=null ||
                segment.initializationSegment!=null || segment.byteRangeLength!=C.LENGTH_UNSET.toLong()) return disableLookAhead()
            val url=androidx.media3.common.util.UriUtil.resolve(playlist.baseUri,segment.url)
            characters+=url.length
            if(characters>262_144L) return disableLookAhead()
            if(previous!=null) successors[previous]=url
            previous=url
        }
        next=successors
    }
    fun parser(delegate:HlsPlaylistParserFactory):HlsPlaylistParserFactory = object:HlsPlaylistParserFactory {
        private fun wrap(parser:ParsingLoadable.Parser<HlsPlaylist>)=object:ParsingLoadable.Parser<HlsPlaylist> {
            override fun parse(uri:Uri,inputStream:InputStream)=parser.parse(uri,inputStream).also(::observe)
        }
        override fun createPlaylistParser()=wrap(delegate.createPlaylistParser())
        override fun createPlaylistParser(multivariantPlaylist:HlsMultivariantPlaylist,previousMediaPlaylist:HlsMediaPlaylist?):ParsingLoadable.Parser<HlsPlaylist> {
            // Let adaptive/separate-track loading retain its original bandwidth accounting.
            if(multivariantPlaylist.variants.size>1 || multivariantPlaylist.audios.isNotEmpty() || multivariantPlaylist.subtitles.isNotEmpty())
                disableLookAhead()
            return wrap(delegate.createPlaylistParser(multivariantPlaylist,previousMediaPlaylist))
        }
    }
    val factory=DataSource.Factory { object:DataSource {
        private val listeners=mutableListOf<TransferListener>()
        private var delegate:DataSource?=null
        override fun addTransferListener(listener:TransferListener) { listeners.add(listener);delegate?.addTransferListener(listener) }
        override fun open(spec:DataSpec):Long {
            val eligible=spec.httpMethod==DataSpec.HTTP_METHOD_GET && spec.position==0L && spec.length==C.LENGTH_UNSET.toLong() && spec.httpRequestHeaders.isEmpty()
            val hit = if (eligible) takeAndSchedule(spec.uri.toString()) else null
            val source = hit ?: upstream.createDataSource()
            delegate = source
            listeners.forEach(source::addTransferListener)
            return source.open(spec)
        }
        override fun read(buffer:ByteArray,offset:Int,length:Int)=checkNotNull(delegate).read(buffer,offset,length)
        override fun getUri()=delegate?.uri
        override fun getResponseHeaders()=delegate?.responseHeaders ?: emptyMap()
        override fun close() { val source=delegate;delegate=null;source?.close() }
    } }

    // Preserve Media3 transfer callbacks without reporting cached bytes as
    // network throughput. Adaptive playlists bypass this data source.
    private inner class Stream(private val item: Pending, private val length: Long) : BaseDataSource(false) {
        override fun open(dataSpec: DataSpec): Long {
            transferInitializing(dataSpec)
            transferStarted(dataSpec)
            return length
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            item.buffer.read(buffer, offset, length).also { if (it > 0) bytesTransferred(it) }
        override fun getUri() = item.url.toUri()
        override fun close() {
            release(item)
            transferEnded()
        }
    }

    private fun takeAndSchedule(url: String): DataSource? {
        val item = synchronized(this) {
            if (closed) throw InterruptedIOException("HLS session closed")
            if (promoted != null || disabled || !active) return null
            val match = pending?.takeIf { it.url == url }
            if (match != null) {
                pending = null
                promoted = match
            } else cancelPending()
            scheduleNext(url)
            match
        } ?: return null

        // Do not hold the session monitor during I/O. Close, pause and seek
        // must be able to interrupt a loader waiting for the first packet.
        try {
            val length = item.buffer.claim(FIRST_BYTE_WAIT_MS)
            synchronized(this) {
                if (closed) throw InterruptedIOException("HLS session closed")
                if (promoted !== item || length == null) return null
                item.handedOff = true
                return Stream(item, length)
            }
        } finally {
            synchronized(this) {
                if (promoted === item && !item.handedOff) release(item)
            }
        }
    }

    @Synchronized private fun release(item: Pending) {
        if (promoted === item) promoted = null
        item.cancel()
    }

    private fun scheduleNext(url: String) {
        val target = next[url] ?: return
        val item = Pending(target, MediaCallOwner(client), segmentLimit)
        pending = item
        item.job = scope.launch {
            // The speculative deadline stops applying once the loader takes
            // ownership. A long but flowing segment then has normal read timeouts.
            val deadline = launch(Dispatchers.Default) {
                delay(SPECULATION_MS)
                synchronized(this@HlsLookAhead) {
                    if (pending === item) cancelPending()
                }
            }
            val source = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(item.owner).createDataSource()
            try {
                val size = source.open(DataSpec(target.toUri()))
                if (size > segmentLimit) {
                    oversized(item)
                    return@launch
                }
                val chunk = ByteArray(minOf(8192, segmentLimit))
                var received = 0L
                while (isActive) {
                    val count = source.read(chunk, 0, chunk.size)
                    if (count == C.RESULT_END_OF_INPUT) {
                        if (size >= 0 && received != size) throw EOFException("Incomplete HLS segment")
                        item.buffer.finish()
                        return@launch
                    }
                    if (count > 0 && !item.buffer.append(chunk, count, size)) {
                        oversized(item)
                        return@launch
                    }
                    received += count
                }
            } catch (e: Exception) {
                // Before hand-off, the ordinary loader gets this segment. After
                // hand-off Media3 retries from its actual offset. A transient
                // failure on one URL must not disable the rest of the episode.
                item.buffer.finish(e as? IOException ?: IOException(e))
            } finally {
                deadline.cancel()
                try { source.close() } catch (_: IOException) { }
                item.owner.close()
            }
        }
    }

    @Synchronized private fun oversized(item: Pending) {
        if (pending === item || promoted === item) disableLookAhead()
        item.buffer.cancel()
    }

    private fun cancelPending() { pending?.cancel();pending=null }
    @Synchronized private fun disableLookAhead() {
        disabled=true
        cancelPending()
        next=emptyMap()
    }
    @Synchronized fun setActive(value:Boolean) {
        if(closed) return
        active=value
        if(!value) {
            cancelPending()
            // An already delivered stream belongs to the foreground loader.
            // Pausing should not turn a partial read into a playback failure.
            promoted?.takeUnless { it.handedOff }?.let(::release)
        }
    }
    @Synchronized override fun close() {
        setActive(false)
        promoted?.let(::release)
        closed=true
        next=emptyMap()
        scope.cancel()
    }
}

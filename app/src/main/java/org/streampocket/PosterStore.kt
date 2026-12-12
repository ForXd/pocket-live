// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object PosterLimits {
    const val DOWNLOAD=1_000_000
    const val SOURCE_PIXELS=16_000_000L
    const val DECODE_PIXELS=128_000L
    const val HERO_PIXELS=512_000L
    const val TTL=24*60*60*1000L
    fun sample(width: Int,height: Int,pixels:Long=DECODE_PIXELS): Int? {
        if(width<=0 || height<=0 || width.toLong()*height>SOURCE_PIXELS) return null
        var sample=1
        while(((width+sample-1)/sample).toLong()*((height+sample-1)/sample)>pixels) sample*=2
        return sample
    }
}
class PosterStore(private val directory: File) {
    private val imageName = Regex("[a-f0-9]{64}\\.img")
    private val slots=Semaphore(2)
    private val epoch=java.util.concurrent.atomic.AtomicLong()
    private data class PosterRequest(val key: String, val network: Network, val epoch: Long) {
        fun memoryKey(large: Boolean) = if (large) "$key:hero" else key
    }
    private inner class Loading(url: String, request: PosterRequest) {
        var readers = 0
        val sizes = mutableSetOf<Boolean>()
        val task = workers.async(start = CoroutineStart.LAZY) {
            slots.withPermit { loadBitmaps(url, request, this@Loading) }
        }
    }
    // Each task belongs to its readers collectively, not to the first card on screen.
    private val workers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loading = mutableMapOf<PosterRequest, Loading>()
    private val memory=object:LruCache<String,Bitmap>(StorageBudget.POSTER_MEMORY) {
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    fun invalidate() { epoch.incrementAndGet() }
    @Synchronized fun trimMemory() { memory.evictAll() }
    @Synchronized fun clear() { invalidate();memory.evictAll();directory.listFiles()?.forEach { if(!it.delete()) throw IOException("Cache cleanup failed") } }
    private fun validEntry(size: Long, modified: Long, now: Long) =
        size in 1..PosterLimits.DOWNLOAD.toLong() && now - modified in 0..PosterLimits.TTL

    private fun File.removeEntry() {
        if (!delete()) throw IOException("Cache cleanup failed")
    }

    private data class DiskEntry(val file: File, val size: Long, val modified: Long)

    private fun maintain(incoming: Long = 0): Long {
        directory.mkdirs()
        val now = System.currentTimeMillis()
        val entries = directory.listFiles().orEmpty().mapNotNull { file ->
            val size = file.length()
            val modified = file.lastModified()
            if (imageName.matches(file.name) && validEntry(size, modified, now)) {
                DiskEntry(file, size, modified)
            } else {
                file.removeEntry()
                null
            }
        }
        val limit = if (incoming > 0) 99 else 100
        var total = entries.sumOf { it.size }
        if (entries.size <= limit && total + incoming <= StorageBudget.POSTERS) return total
        for ((index, entry) in entries.sortedBy { it.modified }.withIndex()) {
            if (entries.size - index <= limit && total + incoming <= StorageBudget.POSTERS) break
            entry.file.removeEntry()
            total -= entry.size
        }
        return total
    }
    @Synchronized fun usage(): Long = maintain()

    @Synchronized private fun read(key: String): ByteArray? {
        val file = File(directory, "$key.img")
        if (!file.exists()) return null
        val now = System.currentTimeMillis()
        if (!validEntry(file.length(), file.lastModified(), now)) {
            file.removeEntry()
            return null
        }
        return file.readBytes().also { file.setLastModified(now) }
    }
    @Synchronized private fun save(key:String,bytes:ByteArray,owner:Long) {
        if(owner!=epoch.get()) return
        maintain(bytes.size.toLong())
        if(android.os.StatFs(directory.absolutePath).availableBytes<StorageBudget.FREE_RESERVE+bytes.size) return
        val target=File(directory,"$key.img");val temp=File(directory,"$key.tmp")
        // Reserve both the existing file and the in-progress file before the write.
        try { temp.writeBytes(bytes);if(!temp.renameTo(target)) throw IOException("Cache commit failed") }
        finally { temp.delete() }
    }
    internal fun cached(url:String?,large:Boolean=false):Bitmap? = validUrl(url)?.let {
        val key=hash(it)
        memory.get(if(large) "$key:hero" else key)
    }

    suspend fun load(url: String?, network: Network, large: Boolean = false): Bitmap? {
        currentCoroutineContext().ensureActive()
        val valid = validUrl(url) ?: return null
        val request = PosterRequest(hash(valid), network, epoch.get())
        val pending = synchronized(loading) {
            memory.get(request.memoryKey(large))?.let { return it }
            loading.getOrPut(request) { Loading(valid, request) }.also {
                it.sizes.add(large)
                it.readers++
            }
        }
        return try {
            pending.task.await()[large]
        } finally {
            val last = synchronized(loading) {
                val last = --pending.readers == 0
                if (last || pending.task.isCompleted) loading.remove(request, pending)
                last
            }
            if (last) pending.task.cancel()
        }
    }

    private fun decode(bytes: ByteArray, bounds: BitmapFactory.Options, large: Boolean): Bitmap? {
        val pixels = if (large) PosterLimits.HERO_PIXELS else PosterLimits.DECODE_PIXELS
        val sample = PosterLimits.sample(bounds.outWidth, bounds.outHeight, pixels) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?.takeIf { it.width.toLong() * it.height <= pixels }
    }

    private suspend fun loadBitmaps(url: String, request: PosterRequest, pending: Loading): Map<Boolean, Bitmap?> {
        val results = mutableMapOf<Boolean, Bitmap?>()
        try {
            val cached = read(request.key)
            val bytes = cached ?: download(url, request.network)
            currentCoroutineContext().ensureActive()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var saveNeeded = cached == null
            // Keep the bytes inside one permit. A second size can join even during decode
            // or a failed disk write. Close registration atomically with the final size check.
            while (true) {
                currentCoroutineContext().ensureActive()
                val large = synchronized(loading) {
                    val next = pending.sizes.firstOrNull { it !in results }
                    if (next == null) loading.remove(request, pending)
                    next
                } ?: break
                val bitmap = decode(bytes, bounds, large)
                results[large] = bitmap
                currentCoroutineContext().ensureActive()
                if (bitmap == null) continue
                synchronized(this) {
                    if (request.epoch == epoch.get()) memory.put(request.memoryKey(large), bitmap)
                }
                if (saveNeeded) {
                    saveNeeded = false
                    try {
                        save(request.key, bytes, request.epoch)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* A missing cache directory can also make StatFs fail. */ }
                }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return results }
        return results
    }
    private suspend fun download(url:String,network:Network):ByteArray=suspendCancellableCoroutine { continuation ->
        val call=network.client.newCall(Request.Builder().url(url).header("Accept","image/*").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object:Callback {
            override fun onFailure(call:Call,e:IOException) { if(continuation.isActive) continuation.resumeWithException(e) }
            override fun onResponse(call:Call,response:Response) {
                try {
                    val bytes=response.use { r ->
                        if(!r.isSuccessful) throw IOException("Image unavailable")
                        val body=r.body ?: throw IOException("Empty image")
                        if(body.contentLength()>PosterLimits.DOWNLOAD) throw IOException("Image too large")
                        // Check the decoded length even for chunked or gzipped responses. Keep
                        // the data in Okio's segments until we know the exact allocation size.
                        val source = body.source()
                        if (source.request(PosterLimits.DOWNLOAD + 1L)) throw IOException("Image too large")
                        source.buffer.readByteArray()
                    }
                    if(continuation.isActive) continuation.resume(bytes)
                } catch(e:Exception) { if(continuation.isActive) continuation.resumeWithException(e) }
            }
        })
    }
}
internal data class PosterArtwork(val bitmap: Bitmap?, val thumbnail: Bitmap?, val finished: Boolean)

@Composable internal fun rememberPosterArtwork(video: Video, model: AppModel, large: Boolean, frosted: Boolean = false): PosterArtwork {
    return key(video.poster, large, frosted, model) {
        var bitmap by remember { mutableStateOf(if (frosted) null else model.posters.cached(video.poster, large)) }
        val thumbnail = remember {
            if (large && !frosted && bitmap == null) model.posters.cached(video.poster) else null
        }
        var finished by remember { mutableStateOf(false) }
        // A loaded image is owned by the visible cell. Only missing posters need refresh and
        // lifecycle observers, and a tab switch with warm artwork starts no loading jobs.
        if (bitmap == null && !video.poster.isNullOrBlank()) {
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            val refresh by model.posterRefresh.collectAsStateWithLifecycle()
            LaunchedEffect(lifecycle, refresh) {
                lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                    finished = false
                    val loaded = model.posters.load(video.poster, model.network, large)
                    bitmap = if (frosted && loaded != null) withContext(Dispatchers.Default) { blurGlassBitmap(loaded) } else loaded
                    finished = true
                }
            }
        }
        PosterArtwork(bitmap, thumbnail, finished || bitmap != null || video.poster.isNullOrBlank())
    }
}

@Composable fun Poster(video:Video,model:AppModel,modifier:Modifier=Modifier,shape:androidx.compose.ui.graphics.Shape=MaterialTheme.shapes.small,containerColor:androidx.compose.ui.graphics.Color=MaterialTheme.colorScheme.surfaceContainerHighest,contentScale:ContentScale=ContentScale.Crop,large:Boolean=false,frosted:Boolean=false) {
    val artwork=rememberPosterArtwork(video, model, large, frosted)
    LoadedPoster(video, artwork, modifier, shape, containerColor, contentScale, frosted)
}

@Composable internal fun LoadedPoster(video: Video, artwork: PosterArtwork, modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape, containerColor: androidx.compose.ui.graphics.Color,
    contentScale: ContentScale, frosted: Boolean = false) {
    val launchPosters = LocalFirstViewportPosters.current
    if (launchPosters != null && video.source == Recommendations.source && (artwork.bitmap != null || artwork.finished || video.poster.isNullOrBlank())) {
        SideEffect { launchPosters.settled(video.id) }
    }
    key(video.poster, frosted) {
        PosterImage(video, artwork, modifier, shape, containerColor, contentScale, frosted)
    }
}

@Composable internal fun PosterImage(video: Video, artwork: PosterArtwork, modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape, containerColor: androidx.compose.ui.graphics.Color,
    contentScale: ContentScale, frosted: Boolean = false) {
    val (bitmap, thumbnail, finished)=artwork
    // Cached images render immediately. A single image can modulate alpha without a full-size
    // offscreen buffer. Keep the placeholder until the final frame without recomposing every tick.
    var revealed by remember { mutableStateOf(bitmap != null) }
    val opacity = if (!revealed && bitmap != null) remember { Animatable(0f) } else null
    if (opacity != null) LaunchedEffect(opacity) {
        opacity.animateTo(1f, tween(140))
        revealed = true
    }
    Surface(modifier,shape=shape,color=if(frosted) androidx.compose.ui.graphics.Color.Transparent else containerColor) {
        Box(Modifier.fillMaxSize(),contentAlignment=androidx.compose.ui.Alignment.Center) {
            if(!frosted && (bitmap == null || opacity != null)) {
                val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f)
                val glass = remember(highlight, containerColor) { Brush.linearGradient(listOf(highlight, containerColor)) }
                Box(Modifier.matchParentSize().background(glass))
                val loading = bitmap == null && !finished && !video.poster.isNullOrBlank()
                if (thumbnail != null) {
                    val thumbModifier = if (finished && bitmap==null) Modifier.matchParentSize() else Modifier.matchParentSize().blur(12.dp)
                    Image(thumbnail.asImageBitmap(), null, thumbModifier, contentScale = contentScale)
                } else if (loading || bitmap!=null) {
                    Image(painterResource(R.drawable.poster_mist), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = .52f)
                }
                if (loading) Spacer(Modifier.matchParentSize().lightSweep(rememberLightSweep()))
                if(finished && bitmap==null && thumbnail==null) Icon(painterResource(R.drawable.ic_poster),"暂无封面",Modifier.size(32.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (bitmap != null) {
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                val reveal = if (opacity == null) Modifier else Modifier.graphicsLayer {
                    alpha = opacity.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                Image(image, if (frosted) null else "${video.title} 封面", Modifier.fillMaxSize().then(reveal), contentScale = contentScale)
            }
        }
    }
}

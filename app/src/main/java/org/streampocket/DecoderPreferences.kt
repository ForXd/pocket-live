// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

/** Observed only after a real first frame following decoder recovery. */
data class RecoveredVideoDecoder(val name: String, val mime: String, val smoothMode: Boolean) {
    internal fun matches(type: String, secure: Boolean, tunnel: Boolean) =
        type == mime && type.startsWith("video/") && !secure && !tunnel
}

/**
 * Owned by one AppModel on the main thread. Keep decoder order separate from provider
 * readiness. Only the episode key (a digest) and the codec hint survive the trial.
 */
internal class DecoderPreferences(private val now: () -> Long = android.os.SystemClock::elapsedRealtime) {
    private val recent = linkedMapOf<String, Pair<Long, RecoveredVideoDecoder>>()

    fun record(key: String, decoder: RecoveredVideoDecoder?) {
        recent.remove(key)
        if (decoder == null) return
        recent[key] = now() to decoder
        if (recent.size > 16) recent.remove(recent.keys.first())
    }

    fun forPlayback(playback: Playback, smooth: Boolean): RecoveredVideoDecoder? {
        if (playback.video.source.kind != SourceKind.VOD) return null
        val (time, decoder) = recent[playback.key] ?: return null
        if (now() - time !in 0..ProbePolicy.CACHE_MS) {
            recent.remove(playback.key)
            return null
        }
        return decoder.takeIf { it.smoothMode == smooth }
    }

    fun clear() = recent.clear()
}

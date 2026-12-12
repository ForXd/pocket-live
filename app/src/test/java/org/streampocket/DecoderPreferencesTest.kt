// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import org.junit.Assert.*
import org.junit.Test

class DecoderPreferencesTest {
    private var now = 1234L
    private val prefs = DecoderPreferences { now }
    private val video = Video(Source("fixture", "https://example.org/api"), "1", "Film")
    private val episode = Episode("1", "https://example.org/file?token=one")
    private val current = Playback(video, episode)
    private val codec = RecoveredVideoDecoder("confirmed", "video/avc", false)

    @Test fun restrictToVerifiedProviderTitleUrlAndMode() {
        assertNull(prefs.forPlayback(current, false))
        prefs.record(video.playbackKey(episode), codec)
        assertEquals(codec, prefs.forPlayback(current.copy(position = 5_000), false))
        assertNull(prefs.forPlayback(current, true))
        assertNull(prefs.forPlayback(current.copy(video = video.copy(id = "2")), false))
        assertNull(prefs.forPlayback(current.copy(video = video.copy(source = video.source.copy(url = "https://example.org/other"))), false))
        assertNull(prefs.forPlayback(current.copy(episode = episode.copy(url = "https://example.org/file?token=two")), false))
        val live = current.copy(video = video.copy(source = video.source.copy(kind = SourceKind.LIVE)))
        prefs.record(live.key, codec)
        assertNull(prefs.forPlayback(live, false))
    }

    @Test fun hintsExpireAndDoNotSurviveFailuresOrMemoryTrim() {
        prefs.record(current.key, codec)
        now += ProbePolicy.CACHE_MS + 1L
        assertNull(prefs.forPlayback(current, false))
        prefs.record(current.key, codec)
        prefs.record(current.key, null)
        assertNull(prefs.forPlayback(current, false))
        prefs.record(current.key, codec)
        prefs.clear()
        assertNull(prefs.forPlayback(current, false))
        prefs.record(current.key, codec)
        repeat(16) { prefs.record("other-$it", codec) }
        assertNull(prefs.forPlayback(current, false))
    }

    @Test fun doNotChangeAudioSecureTunneledOrDifferentFormatOrder() {
        assertTrue(codec.matches("video/avc", false, false))
        assertFalse(codec.matches("video/hevc", false, false))
        assertFalse(codec.matches("video/avc", true, false))
        assertFalse(codec.matches("video/avc", false, true))
        assertFalse(codec.copy(mime = "audio/aac").matches("audio/aac", false, false))
    }
}

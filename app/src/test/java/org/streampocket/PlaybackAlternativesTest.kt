package org.streampocket
import org.junit.Assert.*
import org.junit.Test
class PlaybackAlternativesTest {
    private val source=Source("fixture","https://example.org/api")
    private val video=Video(source,"1","剧集 第二季")
    private val current=Playback(video,Episode("第02集","https://example.org/current.mp4"),position=40_000)
    @Test fun matchesEpisodeButNeverUsesListIndexOrWrongSeason() {
        val lines=listOf(Line("new",listOf(Episode("预告","https://example.org/trailer"),Episode("01","https://example.org/1"),Episode("02","https://example.org/2"))))
        assertEquals("02",PlaybackAlternatives.from(Detail(video,"",lines),current).single().episode.name)
        assertTrue(PlaybackAlternatives.from(Detail(video.copy(title="剧集 第一季"),"",lines),current).isEmpty())
    }
    @Test fun verifiesEveryDistinctLineForTheCurrentEpisode() {
        val expected=(1..100).map { "https://example.org/$it" }
        val alternatives=expected.mapIndexed { index,url -> Line("线路$index",listOf(Episode("第02集",url))) }
        val lines=listOf(Line("当前",listOf(current.episode)))+alternatives+alternatives.last().copy(name="同址别名")
        val options=PlaybackAlternatives.from(Detail(video,"",lines),current)
        assertEquals(expected,options.map { it.episode.url })
        assertEquals(options,PlaybackAlternatives.merge(options,options))
    }
    @Test fun labelsMustBeUnambiguous() {
        val candidates = listOf("第12集", "第2集预告", "第2集", "正片", "幕后 花絮", "第1集")
        val lines = candidates.mapIndexed { index, label ->
            Line("线路$index", listOf(Episode(label, "https://example.org/$index")))
        }
        val detail = Detail(video, "", lines)
        fun matches(label: String) = PlaybackAlternatives.from(detail, current.copy(episode=current.episode.copy(name=label)))
            .map { it.episode.name }
        assertEquals(listOf("第2集"), matches("EP 002"))
        assertEquals(listOf("第2集预告"), matches("第2集预告"))
        assertEquals(listOf("正片"), matches("正片"))
        assertEquals(listOf("幕后 花絮"), matches("幕后花絮"))
    }
    @Test fun retriesAreBoundedAndPermanentFailuresAreImmediate() {
        assertNull(PlaybackPolicy.retryDelay(404,1));assertNull(PlaybackPolicy.retryDelay(403,1))
        assertEquals(750L,PlaybackPolicy.retryDelay(503,1));assertEquals(1500L,PlaybackPolicy.retryDelay(null,2))
        assertNull(PlaybackPolicy.retryDelay(503,3));assertNull(PlaybackPolicy.retryDelay(429,3))
    }
}

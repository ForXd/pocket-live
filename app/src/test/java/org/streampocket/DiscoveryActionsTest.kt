// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import org.junit.Assert.*
import org.junit.Test

class DiscoveryActionsTest {
    private val source = Source("示例", "https://example.org/api")
    private val sub = Subscription("id", "示例", source.url, 1, listOf(source))
    private fun history(time: Long, title: String, position: Long, provider: Source = source): History {
        val video = Video(provider, title, title)
        return History(Playback(video, Episode("第${time}集", "https://example.org/$time"), position, duration = 50_000), time)
    }

    @Test fun latestEpisodeDecidesIfAWorkIsResumable() {
        val current = history(2, "海洋", 3_000)
        val saved = Saved(listOf(sub), history = listOf(history(1, "海洋", 5_000), history(3, "星河", 2_000),
            current, history(4, "星河", 50_000), history(5, "夜色", 0)))
        assertEquals(current, saved.resumableWorks().firstOrNull())
        assertNull(saved.copy(showContinueWatching = false).resumableWorks().firstOrNull())
        assertNull(saved.copy(disabled = setOf(source.key)).resumableWorks().firstOrNull())
        assertNull(saved.copy(subscriptions = emptyList()).resumableWorks().firstOrNull())
        assertNull(saved.copy(subscriptions = listOf(sub.copy(sources = listOf(source.copy(adult = true))))).resumableWorks().firstOrNull())
        val legacy = current.copy(playback = current.playback.copy(duration = 0))
        assertEquals(legacy, saved.copy(history = listOf(legacy)).resumableWorks().firstOrNull())
    }

    @Test fun continueFirstThenDistinctRecommendationsWithoutTransferringProgress() {
        val recent = history(6, "月光", 1000)
        val saved = Saved(listOf(sub), history=listOf(history(3,"雨",4000),recent,history(1,"月光",2000)))
        val feed = listOf("月光","夜航","朝阳","薄雾","星河").map { Video(Recommendations.source,it,it) }
        val items = spotlightItems(saved,feed)
        assertEquals(listOf("月光","雨","夜航","朝阳","薄雾"),items.map { it.video.title })
        assertEquals(recent,items.first().history)
        assertTrue(items.drop(2).all { it.history == null })
        val hidden = spotlightItems(saved.copy(showContinueWatching=false),feed)
        assertEquals(feed,hidden.map { it.video })
        assertTrue(hidden.all { it.history == null })
        assertEquals(2,spotlightItems(saved,emptyList()).size)
        assertTrue(spotlightItems(Saved(),emptyList()).isEmpty())
    }

    @Test fun wrapOnlyWhenOuterPosterCanDisappearAndSnapAfterThirtyPercent() {
        assertEquals(-1f,fanOffset(4,0f,5),.001f)
        assertEquals(1f,fanOffset(0,4f,5),.001f)
        assertEquals(0,fanTarget(.28f,0,5))
        assertEquals(-1,fanTarget(-.35f,0,5))
        assertEquals(5,fanTarget(4.35f,4,5))
        assertEquals(-1,fanTarget(-.5f,0,3))
        assertEquals(1,fanTarget(1.8f,1,2))
        assertEquals(0,fanTarget(1f,0,1))
        assertEquals("1:00:00", HistoryGroups.elapsed(3600000))
    }

    @Test fun recentLiveChannelsUseOnlyCurrentSourceAndPlaylistInWatchOrder() {
        val live = source.copy(kind = SourceKind.LIVE)
        val first = Video(live, "a", "新名称")
        val second = Video(live, "b", "频道")
        val history = listOf(history(1, "a", 0, live), history(5, "removed", 0, live),
            history(3, "b", 0, live), history(4, "a", 0, live), history(6, "b", 0, live.copy(url = "https://example.org/other")))
        assertEquals(listOf(first, second), recentLiveChannels(listOf(second, first), history))
        assertTrue(recentLiveChannels(emptyList(), history).isEmpty())
    }
}

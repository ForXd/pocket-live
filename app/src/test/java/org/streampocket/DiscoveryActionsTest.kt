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
        assertEquals(current, saved.homeResume())
        assertNull(saved.copy(showContinueWatching = false).homeResume())
        assertNull(saved.copy(disabled = setOf(source.key)).homeResume())
        assertNull(saved.copy(subscriptions = emptyList()).homeResume())
        assertNull(saved.copy(subscriptions = listOf(sub.copy(sources = listOf(source.copy(adult = true))))).homeResume())
        val legacy = current.copy(playback = current.playback.copy(duration = 0))
        assertEquals(legacy, saved.copy(history = listOf(legacy)).homeResume())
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

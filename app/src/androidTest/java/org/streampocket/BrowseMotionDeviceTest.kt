// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BrowseMotionDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun tabsStayInPlaceAndLiveCanReturnToTop() {
        val source = Source("频道列表", "https://fixture.test/live", SourceKind.LIVE)
        val saved = Saved(subscriptions=listOf(Subscription("live", "直播源", source.url, 1, listOf(source))))
        val state = UiState(loading=false, saved=saved, liveSourceKey=source.key,
            liveChannels=List(50) { Video(source, it.toString(), "频道$it") })
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.activity.setContent {
                PocketTheme {
                    Box(Modifier.safeDrawingPadding().width(360.dp)) {
                        DiscoverScreen(state, model, {}, {})
                    }
                }
            }
        }
        val live = ui.onNodeWithTag("liveTab")
        val indicator = ui.onNodeWithTag("discoveryTabIndicator", useUnmergedTree=true)
        val initial = live.getUnclippedBoundsInRoot()
        val line = indicator.getUnclippedBoundsInRoot()
        ui.onNodeWithText("分类").performClick()
        assertEquals(initial, live.getUnclippedBoundsInRoot())
        live.performClick()
        assertEquals(initial, live.getUnclippedBoundsInRoot())
        val finalLine = indicator.getUnclippedBoundsInRoot()
        assertEquals((line.right-line.left).value, (finalLine.right-finalLine.left).value, 1f)
        assertEquals((initial.left+initial.right).value/2, (finalLine.left+finalLine.right).value/2, 1f)
        ui.onNodeWithTag("liveChannels").performScrollToIndex(24)
        ui.onNodeWithTag("backToTop").assertHeightIsAtLeast(48.dp).performClick()
        ui.onNodeWithTag("liveChannel:频道0").assertIsDisplayed()
        ui.onNodeWithTag("backToTop").assertDoesNotExist()
    }

    @Test fun sourceRowsReverseWithoutMovingTheCoverOrAcceptingClicksOnExit() {
        val video = Video(Source("示例来源", "https://fixture.test/api"), "1", "星河")
        val state = UiState(loading=false, results=listOf(video), total=1, completed=1,
            probes=mapOf(video.probeKey() to ProbeStatus.READY))
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.activity.setContent {
                PocketTheme {
                    val work = model.state.collectAsState().value.probeWork
                    Box(Modifier.safeDrawingPadding()) {
                        SearchResultsScreen(state.copy(probeWork=work), model, video.title, false, {}, {}, trialVisible=false)
                    }
                }
            }
        }
        ui.waitUntil(5000) { ui.onAllNodesWithTag("searchVideo:1").fetchSemanticsNodes().isNotEmpty() }
        val header = ui.onNodeWithTag("searchVideo:1")
        val card = ui.onNodeWithTag("searchGroup:${VideoGroups.familyKey(video)}")
        val row = ui.onNodeWithTag("sourceChoice:${video.source.key}:1")
        val poster = ui.onNodeWithTag("searchPoster:1")
        val initial = poster.getUnclippedBoundsInRoot()
        fun bottom() = card.getUnclippedBoundsInRoot().bottom
        fun toggle() {
            header.performSemanticsAction(SemanticsActions.OnClick)
            ui.mainClock.advanceTimeBy(80)
            assertEquals(initial, poster.getUnclippedBoundsInRoot())
        }
        val closed = bottom()
        ui.mainClock.autoAdvance=false
        try {
            toggle()
            val opening = bottom()
            ui.mainClock.advanceTimeBy(400)
            val open = bottom()
            assertTrue(open > closed)
            row.assertIsEnabled()
            toggle()
            if (ValueAnimator.areAnimatorsEnabled()) {
                assertTrue(opening > closed && opening < open)
                assertTrue(bottom() > closed && bottom() < open)
                row.assertIsNotEnabled()
                toggle()
                ui.mainClock.advanceTimeBy(800)
                assertEquals(open, bottom())
                row.assertIsEnabled()
                toggle()
            } else {
                assertEquals(open, opening)
                assertEquals(closed, bottom())
            }
            ui.mainClock.advanceTimeBy(800)
            assertEquals(closed, bottom())
            row.assertDoesNotExist()
        } finally {
            ui.mainClock.autoAdvance=true
        }
    }
}

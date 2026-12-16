// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SwipeListDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private val theme = if (InstrumentationRegistry.getArguments().getString("appearance") == "light")
        ThemeMode.LIGHT else ThemeMode.DARK

    @Test fun historyLeavesArtworkAndTitleInPlaceAndBackOnlyHidesActions() {
        val source = Source("山海片库", "https://fixture.test/library")
        val video = Video(source, "1", "星河漫游")
        val record = History(Playback(video, Episode("第3集", "https://fixture.test/3"), 72000, duration=180000), 100)
        val id = HistoryGroups.key(video).stableKey
        var plays = 0
        ui.runOnUiThread {
            val model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.activity.setContent {
                PocketTheme(theme) {
                    Surface(Modifier.safeDrawingPadding(), color=MaterialTheme.colorScheme.background) {
                        HistoryScreen(listOf(record), { plays++ }, { fail() }, { fail() }, model)
                    }
                }
            }
        }
        val row = ui.onNodeWithTag("swipeHistory:$id")
        val body = ui.onNodeWithTag("historyGroup:$id")
        val title = ui.onNodeWithText(video.title, useUnmergedTree=true)
        val cover = ui.onNodeWithContentDescription("暂无封面", useUnmergedTree=true)
        val action = ui.onNodeWithTag("deleteHistory:$id")
        val closed = body.getUnclippedBoundsInRoot()
        assertTrue(closed.right - closed.left <= 681.dp)
        val text = title.getUnclippedBoundsInRoot()
        val image = cover.getUnclippedBoundsInRoot()
        row.performTouchInput {
            down(center)
            moveBy(Offset(-42.dp.toPx(), 0f), 100)
        }
        assertEquals(image, cover.getUnclippedBoundsInRoot())
        assertEquals(text, title.getUnclippedBoundsInRoot())
        val partial = body.getUnclippedBoundsInRoot()
        assertTrue(partial.right < closed.right && partial.right > closed.right - 64.dp)
        row.performTouchInput { moveBy(Offset(30.dp.toPx(), 0f), 120); advanceEventTime(150); up() }
        action.assertDoesNotExist()
        assertEquals(closed, body.getUnclippedBoundsInRoot())
        row.performTouchInput { swipeLeft() }
        val open = body.getUnclippedBoundsInRoot()
        assertEquals(closed.left, open.left)
        assertEquals(text, title.getUnclippedBoundsInRoot())
        assertEquals(image, cover.getUnclippedBoundsInRoot())
        assertEquals(8f, (action.getUnclippedBoundsInRoot().left - open.right).value, .7f)
        captureUi(ui, "history-anchored")
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        action.assertDoesNotExist()
        row.performTouchInput { swipeLeft() }
        body.performTouchInput { click() }
        action.assertDoesNotExist()
        assertEquals(0, plays)
        row.performTouchInput { swipeLeft() }
        ui.onNodeWithTag("historyGroups").performTouchInput { click(percentOffset(.5f, .95f)) }
        action.assertDoesNotExist()
        // The title opens details. Only the dedicated resume action starts playback.
        ui.onNodeWithTag("continue:$id").assertIsDisplayed().performTouchInput { click() }
        assertEquals(1, plays)
    }

    @Test fun subscriptionsKeepTheirHeightAndHideActionsWhenChangingRowsOrScrolling() {
        val subscriptions = List(16) { i ->
            Subscription("group$i", if (i == 0) "山海电影与电视精选合集" else "电影频道 $i",
                "https://fixture.test/$i", 1, listOf(Source("片库", "https://fixture.test/api/$i")))
        }
        val state = UiState(loading=false, saved=Saved(subscriptions=subscriptions))
        var opens = 0
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme(theme) {
                    Surface(Modifier.safeDrawingPadding(), color=MaterialTheme.colorScheme.background) {
                        SubscriptionList(state, rememberLazyListState(), { opens++ }, {}, {}, false,
                            null, { fail() }, { fail() }, { fail() }, onLive = { fail() })
                    }
                }
            }
        }
        ui.onNodeWithTag("openLive").assertDoesNotExist()
        val first = ui.onNodeWithTag("swipeSubscription:group0")
        val second = ui.onNodeWithTag("swipeSubscription:group1")
        val firstBody = ui.onNodeWithTag("subscription:group0")
        val title = ui.onNodeWithText(subscriptions.first().name, useUnmergedTree=true)
        val text = title.getUnclippedBoundsInRoot()
        val before = first.getUnclippedBoundsInRoot()
        val next = second.getUnclippedBoundsInRoot()
        assertTrue(before.right - before.left <= 681.dp)
        val update = ui.onNodeWithContentDescription("更新订阅")
        val delete = ui.onNodeWithContentDescription("删除订阅")
        first.performTouchInput { swipeLeft() }
        assertEquals(before, first.getUnclippedBoundsInRoot())
        assertEquals(next, second.getUnclippedBoundsInRoot())
        assertEquals(text.left, title.getUnclippedBoundsInRoot().left)
        val left = update.assertWidthIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        val right = delete.assertWidthIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        assertEquals(8f, (left.left - firstBody.getUnclippedBoundsInRoot().right).value, .7f)
        assertEquals(8f, (right.left - left.right).value, .7f)
        assertEquals(before.bottom, right.bottom)
        captureUi(ui, "subscription-anchored")
        firstBody.performTouchInput { click() }
        update.assertDoesNotExist()
        assertEquals(0, opens)
        first.performTouchInput { swipeLeft() }
        second.performTouchInput { swipeLeft() }
        assertEquals(next.top, update.getUnclippedBoundsInRoot().top)
        ui.onNodeWithTag("subscriptionsList").performTouchInput { swipeUp() }
        ui.onNodeWithTag("subscriptionsList").performScrollToIndex(0)
        update.assertDoesNotExist()
        delete.assertDoesNotExist()
        assertEquals(0, opens)
    }

    @Test fun reversingTheToolbarTakesOverFromItsFling() {
        val bar = HomeSearchScroll()
        lateinit var scope: CoroutineScope
        ui.runOnUiThread { ui.activity.setContent { scope = rememberCoroutineScope() } }
        ui.waitForIdle()
        ui.mainClock.autoAdvance = false
        try {
            ui.runOnIdle {
                bar.height = 200f
                bar.scroll(-90f)
                bar.settle(scope, -700f, 300f)
            }
            ui.mainClock.advanceTimeBy(64)
            val moved = bar.hidden
            assertTrue(moved > 90f)
            ui.runOnIdle { bar.scroll(40f) }
            ui.mainClock.advanceTimeBy(600)
            assertEquals(moved - 40f, bar.hidden, .1f)
            ui.runOnIdle { bar.settle(scope, -500f, 300f); bar.reveal() }
            ui.mainClock.advanceTimeBy(600)
            assertEquals(0f, bar.hidden, .1f)
        } finally { ui.mainClock.autoAdvance = true }
    }
}

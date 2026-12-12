// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryActionsDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun historyViewsCountLatestEpisodesOnlyAndResumeTheSelectedWork() {
        val source = Source("山海片库", "https://fixture.test/api")
        fun entry(title: String, time: Long, position: Long, kind: SourceKind = SourceKind.VOD) =
            History(Playback(Video(source.copy(kind = kind), title, title),
                Episode("第${time}集", "https://fixture.test/$time"), position, duration = 60000), time)
        val current = entry("群山", 5, 18000)
        val records = listOf(current, entry("长夜", 4, 60000), entry("长夜", 3, 9000),
            entry("新闻", 2, 3000, SourceKind.LIVE), entry("远方", 1, 0))
        var opened: History? = null
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme {
                    Surface(Modifier.safeDrawingPadding()) { HistoryScreen(records, { opened = it }, {}, {}) }
                }
            }
        }
        ui.onNodeWithTag("historyView:ALL").assertIsSelected().assert(hasText("全部  4"))
        ui.onNodeWithTag("historyView:RESUME").assertHeightIsAtLeast(48.dp)
            .assert(hasText("可续播  1")).performClick()
        ui.onNodeWithText("长夜").assertDoesNotExist()
        ui.onNodeWithText("新闻").assertDoesNotExist()
        ui.onNodeWithText("远方").assertDoesNotExist()
        ui.onNodeWithText("群山").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(current, opened) }
        ui.onNodeWithTag("historyView:FINISHED").performScrollTo().performClick()
        ui.onNodeWithText("长夜").assertIsDisplayed()
        ui.onNodeWithTag("historyView:LIVE").performScrollTo().performClick()
        ui.onNodeWithText("新闻").assertIsDisplayed()
    }

    @Test fun findAndEnableADisabledSourceAndRecoverFromAnEmptyFilter() {
        val sources = (1..30).map { Source("片库 $it", "https://fixture.test/$it") }
        val sub = Subscription("fixture", "影视订阅", "https://fixture.test/sub", 0, sources)
        val disabled = mutableStateOf(setOf(sources.last().key))
        ui.runOnUiThread {
            ui.activity.setContent {
                val state = UiState(loading = false, saved = Saved(subscriptions = listOf(sub), disabled = disabled.value),
                    sourceAvailability = mapOf(sources.first().key to false))
                PocketTheme {
                    Surface(Modifier.safeDrawingPadding()) {
                        SubscriptionDetail(sub, state, rememberLazyListState(), {}, {}, {}, {}) {
                            disabled.value = StateRules.toggle(state.saved, it).disabled
                        }
                    }
                }
            }
        }
        val search = ui.onNodeWithTag("subscriptionSearch")
        search.performTextInput("30")
        search.performImeAction()
        ui.onNodeWithTag("sourceView:DISABLED").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        ui.onNodeWithContentDescription("启用或停用 片库 30").assertIsOff().performClick()
        ui.runOnIdle { assertEquals(emptySet<String>(), disabled.value) }
        ui.onNodeWithText("显示全部来源").performScrollTo().performClick()
        ui.onNodeWithTag("sourceView:ALL").assertIsSelected().assert(hasText("全部  30"))
        ui.onNodeWithTag("sourceView:FAILED").performScrollTo().performClick()
        ui.onNodeWithContentDescription("启用或停用 片库 1").assertIsOn()
        ui.onNodeWithContentDescription("启用或停用 片库 30").assertDoesNotExist()
    }

    @Test fun appearanceAndHomeResumeShortcutsPersistWithoutLeavingSettings() {
        val context = ui.activity.application
        val initialTheme = ThemePreference.read(context)
        val model = ui.runOnUiThread { ViewModelProvider(ui.activity)[AppModel::class.java] }
        ui.waitUntil(10000) { !model.state.value.loading }
        val original = model.state.value.saved.showContinueWatching
        try {
            ui.runOnUiThread {
                ui.activity.setContent {
                    PocketTheme {
                        Surface(Modifier.safeDrawingPadding()) {
                            SettingsScreen(model.state.collectAsState().value, model, null, {}, {}, {}, {})
                        }
                    }
                }
            }
            val theme = if (initialTheme == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
            val shortcut = ui.onNodeWithTag("themeChoice:$theme")
            shortcut.assertHeightIsAtLeast(48.dp).performTouchInput { click() }
            shortcut.assertIsSelected()
            assertEquals(theme, ThemePreference.read(context))
            ui.onNodeWithTag("settingsList").performScrollToNode(hasText("首页续播"))
            ui.onNodeWithText("首页续播").performClick()
            ui.waitUntil(5000) { model.state.value.saved.showContinueWatching != original }
            assertEquals(!original, runBlocking { Storage(context).read().showContinueWatching })
        } finally {
            ui.runOnUiThread {
                ThemePreference.write(context, initialTheme)
                model.setContinueWatching(original)
            }
            ui.waitUntil(5000) { model.state.value.saved.showContinueWatching == original }
        }
    }
}

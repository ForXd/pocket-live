// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

class AppearanceDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    @Test fun switchesImmediatelyAndPersistsThemeChoice() {
        lateinit var model: AppModel
        var observedDark = false
        val original = ThemePreference.read(ui.activity)
        ui.runOnUiThread {
            model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.activity.setContent { PocketTheme {
                val dark = LocalPocketDark.current
                SideEffect { observedDark = dark }
                Pocket(model)
            } }
        }
        try {
            ui.waitUntil(10000) { !model.state.value.loading }
            ui.onNodeWithTag("nav:3").performClick()
            ui.onNodeWithText("偏好与数据").assertDoesNotExist()
            ui.onNodeWithContentDescription("外观设置").assertDoesNotExist()
            ui.onNodeWithContentDescription("夜间模式").performClick().assertIsSelected()
            ui.waitUntil(5000) { observedDark }
            assertEquals(ThemeMode.DARK, ThemePreference.read(ui.activity))
            ui.onNodeWithContentDescription("日间模式").performClick().assertIsSelected()
            ui.waitUntil(5000) { !observedDark }
            assertEquals(ThemeMode.LIGHT, ThemePreference.read(ui.activity))
            ui.onNodeWithTag("glassDialog").assertDoesNotExist()
            captureUi(ui, "appearance-light")
            ui.onNodeWithTag("nav:2").performClick()
            ui.onNodeWithTag("nav:3").performClick()
            ui.onNodeWithContentDescription("日间模式").assertIsSelected()
            ui.onNodeWithContentDescription("跟随系统").performClick().assertIsSelected()
            ui.waitForIdle()
            assertEquals(ui.activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES, observedDark)
        } finally {
            ui.runOnUiThread {
                ThemePreference.write(ui.activity, original)
                ui.activity.viewModelStore.clear()
            }
        }
    }
}

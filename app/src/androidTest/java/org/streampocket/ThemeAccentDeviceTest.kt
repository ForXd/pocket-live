// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ThemeAccentDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private lateinit var original: AccentChoice
    private lateinit var mode: ThemeMode
    private var icon = Color.Unspecified
    private var action = Color.Unspecified
    private val args = InstrumentationRegistry.getArguments()
    private val dark get() = args.getString("appearance") == "dark"

    @Before fun setUp() {
        ui.runOnUiThread {
            original = ThemePreference.readAccent(ui.activity)
            mode = ThemePreference.read(ui.activity)
            ThemePreference.writeAccent(ui.activity, AccentChoice())
            ThemePreference.write(ui.activity, if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
        }
    }

    private fun openSettings(observe: Boolean = true) {
        lateinit var model: AppModel
        ui.runOnUiThread {
            model = ViewModelProvider(ui.activity)[AppModel::class.java]
            // A recreation must use the activity's own composition both before and after restore.
            if (observe) ui.activity.setContent { PocketTheme {
                val foreground = accentIcon
                val button = MaterialTheme.colorScheme.tertiary
                SideEffect { icon = foreground; action = button }
                Pocket(model)
            } }
        }
        ui.waitUntil(10000) { !model.state.value.loading }
        awaitTag("nav:3").performClick()
        ui.onNodeWithTag("customAccent").assertIsDisplayed()
    }

    @After fun restore() {
        ui.runOnUiThread {
            ThemePreference.writeAccent(ui.activity, original)
            ThemePreference.write(ui.activity, mode)
            ui.activity.viewModelStore.clear()
        }
    }

    private fun tag(name: String) = ui.onNodeWithTag(name)
    private fun awaitTag(name: String): SemanticsNodeInteraction {
        ui.waitUntil(10000) { ui.onAllNodesWithTag(name).fetchSemanticsNodes().isNotEmpty() }
        return tag(name)
    }

    private fun capture(name: String) {
        if (args.getString("captureTheme") == "true") captureUi(ui, name)
    }

    // Semantics can change even if a clipped graphics layer still displays the previous page.
    private fun checkPaintedPreview(name: String, expected: Color) {
        val pixels = tag(name).assertIsDisplayed().captureToImage().toPixelMap()
        var hits = 0
        for (y in 0 until pixels.height step 2) for (x in 0 until pixels.width step 2) {
            val c = pixels[x, y]
            if (kotlin.math.abs(c.red - expected.red) < .02f &&
                kotlin.math.abs(c.green - expected.green) < .02f &&
                kotlin.math.abs(c.blue - expected.blue) < .02f) hits++
        }
        assertTrue("Expected $name to paint #${expected.hex()}, found $hits samples", hits > 40)
    }

    @Test fun fivePresetsImmediatelyTintIconsAndActionsInBothModes() {
        openSettings()
        for (preset in AccentPreset.entries) {
            val choice = tag("accent:$preset").performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            choice.performTouchInput { click() }.assertIsSelected()
            assertEquals(preset, ThemePreference.readAccent(ui.activity).preset)
            for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                tag("themeChoice:$theme").performScrollTo().performClick()
                val pair = AccentChoice(preset).pair
                ui.runOnIdle {
                    assertEquals(if (theme == ThemeMode.DARK) pair.night else pair.day, icon)
                    assertEquals(if (theme == ThemeMode.DARK) pair.night else pair.dayAction, action)
                }
                if (dark == (theme == ThemeMode.DARK)) capture("preset-$preset")
            }
        }
        tag("glassDialog").assertDoesNotExist()
        tag("nav:2").performClick()
        tag("nav:3").performClick()
        tag("accent:MONO").assertIsSelected()
    }

    @Test fun pickerTracksGesturesRejectsInvalidHexAndRetainsTheLastCustomColor() {
        openSettings()
        tag("customAccent").performScrollTo().performClick()
        tag("colorPlane").performScrollTo().performTouchInput {
            swipe(Offset(width * .35f, height * .15f), Offset(width * .74f, height * .30f))
        }
        tag("hueStrip").performScrollTo().assertHeightIsAtLeast(48.dp).performTouchInput {
            click(Offset(width * .78f, height / 2f))
        }
        // HSV drag and hue strip must update the preview before any write.
        val field = tag("accentHex")
        val picked = field.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        val expected = Color.hsv(.78f * 360f, .74f, .70f)
        val actual = Color(picked.toInt(16) or 0xff000000.toInt())
        assertEquals(expected.red, actual.red, .015f)
        assertEquals(expected.green, actual.green, .015f)
        assertEquals(expected.blue, actual.blue, .015f)
        assertEquals(AccentChoice(), ThemePreference.readAccent(ui.activity))
        fun enter(text: String) {
            field.performScrollTo().performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }
        }
        enter("AB12")
        tag("saveAccent").assertIsNotEnabled()
        enter("11223344")
        tag("saveAccent").assertIsNotEnabled()
        enter("888ZZZ")
        tag("saveAccent").assertIsNotEnabled()
        enter("#fffbeF")
        tag("saveAccent").assertIsEnabled()
        val light = AccentPair.fromSeed(Color(0xfffffbef))
        tag("dayPreview").assert(hasAnyDescendant(hasText("#${light.day.hex()}")))
        tag("nightPreview").assert(hasAnyDescendant(hasText("#${light.night.hex()}")))
        enter("#a12bc3")
        val custom = AccentChoice(null, Color(0xffa12bc3).toArgb())
        tag("dayPreview").performScrollTo()
        checkPaintedPreview("dayPreview", custom.pair.day)
        checkPaintedPreview("nightPreview", custom.pair.night)
        capture("custom-preview")
        tag("saveAccent").performScrollTo().assertHeightIsAtLeast(48.dp)
        capture("custom-actions")
        tag("saveAccent").performTouchInput { click() }
        tag("customAccent").assert(hasStateDescription("已选，自定义 #A12BC3"))
        assertEquals(custom, ThemePreference.readAccent(ui.activity))
        assertEquals(if (dark) custom.pair.night else custom.pair.day, icon)
        capture("custom-applied")

        tag("accent:AMBER").performScrollTo().performClick()
        tag("customAccent").performScrollTo().performClick()
        field.assertTextContains("A12BC3")
        enter("363647")
        tag("cancelAccent").performScrollTo().performTouchInput { click() }
        tag("accent:AMBER").assertIsSelected()
        tag("customAccent").performScrollTo().performClick()
        field.assertTextContains("A12BC3")
        tag("resetAccent").performScrollTo().performClick()
        tag("accent:BLUE").assertIsSelected()
        assertEquals(custom.custom, ThemePreference.readAccent(ui.activity).custom)
    }

    @Test fun unsavedDraftSurvivesRecreationAndBackOnlyDiscardsTheDraft() {
        openSettings(observe = false)
        tag("accent:ROSE").performScrollTo().performClick()
        tag("customAccent").performScrollTo().performClick()
        tag("accentHex").performScrollTo().performTextReplacement("7125BC")
        tag("accentHex").performImeAction()
        tag("accentHex").assertIsNotFocused().assertTextContains("7125BC")
        awaitTag("nav:2").performClick()
        tag("nav:3").performClick()
        tag("accentHex").assertTextContains("7125BC")
        ui.activityRule.scenario.recreate()
        awaitTag("accentHex").assertTextContains("7125BC")
        // The composition can be ready before the new window accepts system key events.
        ui.waitUntil(10000) { ui.runOnUiThread { ui.activity.hasWindowFocus() } }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        awaitTag("accent:ROSE").assertIsSelected()
        tag("customAccent").performScrollTo().performClick()
        tag("accentHex").assertTextContains(AccentPreset.ROSE.day.hex())
        tag("saveAccent").performScrollTo().performClick()
        ui.activityRule.scenario.recreate()
        awaitTag("customAccent").assert(hasStateDescription("已选，自定义 #${AccentPreset.ROSE.day.hex()}"))
    }
}

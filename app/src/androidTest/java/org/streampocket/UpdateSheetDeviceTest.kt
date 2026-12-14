// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UpdateSheetDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val notes = """
        - 下载时查看进度、文件大小和速度，收起后可以在设置中继续查看。
        - 冷启动时，口袋标志和蓝杏色波纹一起过渡到首页。
        - 订阅、历史与设置图标适配日夜主题。
    """.trimIndent()
    private val release = AppRelease("0.81.0", "", "", notes, 3_200_000, "a".repeat(64))
    private val args = InstrumentationRegistry.getArguments()

    @Test fun progressPaintEasesToEachSampleAndResetsWithoutOvershooting() {
        val sample = mutableStateOf(.20f)
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme(ThemeMode.DARK) {
                    Surface(Modifier.systemBarsPadding()) {
                        TransferProgress(Modifier.height(6.dp).testTag("meter"), sample.value)
                    }
                }
            }
        }
        val meter = ui.onNodeWithTag("meter")
        fun painted(): Float {
            val pixels = meter.captureToImage().toPixelMap()
            return (0 until pixels.width).count { pixels[it, pixels.height / 2].luminance() > .3f } /
                pixels.width.toFloat()
        }
        assertEquals(.20f, painted(), .01f)
        ui.mainClock.autoAdvance = false
        try {
            ui.runOnUiThread { sample.value = .82f }
            ui.mainClock.advanceTimeBy(64)
            meter.assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(.82f, 0f..1f)))
            val middle = painted()
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                assertTrue("Expected an intermediate frame, measured $middle", middle in 0.21f..0.81f)
            } else assertEquals(.82f, middle, .01f)
            ui.mainClock.advanceTimeBy(240)
            assertEquals(.82f, painted(), .01f)
            ui.runOnUiThread { sample.value = .04f }
            ui.mainClock.advanceTimeByFrame()
            assertEquals(.04f, painted(), .01f)
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test fun downloadStatusFollowsRealSamplesAndKeepsActionsReachable() {
        val state = mutableStateOf(UiState(updateChecking = true))
        val transfer = mutableStateOf(UpdateTransfer())
        var downloads = 0
        var cancels = 0
        var checks = 0
        var hides = 0
        var installs = 0
        ui.runOnUiThread {
            ui.activity.viewModelStore.clear()
            val model = ViewModelProvider(ui.activity)[AppModel::class.java]
            ui.activity.setContent {
                PocketTheme(if (args.getString("appearance") == "light") ThemeMode.LIGHT else ThemeMode.DARK) {
                    Surface(Modifier.fillMaxSize().systemBarsPadding()) {
                        SettingsScreen(state.value, model, null, {}, {}, {}, {})
                    }
                    UpdateSheet(UpdateStatus(state.value, transfer.value), false, { checks++ },
                        { downloads++ }, { cancels++ }, { installs++ }, { hides++ })
                }
            }
        }
        fun capture(name: String) {
            if (args.getString("captureUpdate") == "true") captureUi(ui, "update-$name")
        }
        fun button(label: String) = ui.onNodeWithText(label).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        fun change(phase: UpdatePhase, bytes: Long, error: String? = null) {
            ui.runOnIdle { transfer.value = UpdateTransfer(phase, release, bytes, error, 567_000) }
        }
        ui.onNodeWithText("正在检查新版…").assertIsDisplayed()
        capture("checking")
        ui.runOnIdle { state.value = UiState(updateChecked = true) }
        ui.onNodeWithText("已是最新正式版").assertIsDisplayed()
        capture("latest")
        button("重新检查").performClick()
        ui.runOnIdle { state.value = UiState(appRelease = release, updateChecked = true) }
        button("下载并安装").performClick()
        ui.onNodeWithText("已是最新正式版").assertDoesNotExist()
        capture("available")
        change(UpdatePhase.DOWNLOADING, 0)
        capture("connecting")
        ui.onNodeWithText("正在连接…").assertIsDisplayed()
        ui.onNode(hasTestTag("updateProgress") and hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
        change(UpdatePhase.DOWNLOADING, 2_048_000)
        ui.onNodeWithText("64%", useUnmergedTree = true).assertExists()
        ui.onNodeWithText("2.04 MB / 3.20 MB").assertIsDisplayed()
        ui.onNodeWithText("567 KB/s").assertIsDisplayed()
        val progress = ui.onNode(hasTestTag("updateProgress") and hasProgressBarRangeInfo(ProgressBarRangeInfo(.64f, 0f..1f)))
        progress.assertIsDisplayed().assert(hasStateDescription("64%"))
        capture("download")
        ui.mainClock.advanceTimeBy(4_100)
        ui.onNodeWithText("等待网络…").assertIsDisplayed()
        ui.onNodeWithText("567 KB/s").assertDoesNotExist()
        progress.assertIsDisplayed()
        capture("waiting")
        change(UpdatePhase.DOWNLOADING, 2_049_000)
        ui.onNodeWithText("正在下载").assertIsDisplayed()
        ui.onNodeWithText("567 KB/s").assertIsDisplayed()
        ui.runOnIdle { state.value = state.value.copy(appRelease = release.copy(notes = notes.repeat(10))) }
        ui.onNodeWithTag("updateProgress").assertIsDisplayed()
        button("收起").performClick()
        button("取消下载").performClick()
        ui.onNodeWithText("下载并安装").assertDoesNotExist()
        change(UpdatePhase.VERIFYING, release.bytes)
        ui.onNodeWithText("正在校验安装包和签名…").assertIsDisplayed()
        ui.onNodeWithText("取消下载").assertDoesNotExist()
        button("收起")
        ui.runOnIdle { state.value = state.value.copy(appRelease = release) }
        capture("verifying")
        change(UpdatePhase.READY, release.bytes)
        ui.onNodeWithText("安装包已就绪").assertIsDisplayed()
        capture("ready")
        button("重新检查").performClick()
        ui.runOnIdle { state.value = state.value.copy(updateChecking = true) }
        ui.onNodeWithText("正在检查新版…").assertIsDisplayed()
        button("重新检查").assertIsNotEnabled()
        ui.runOnIdle { state.value = state.value.copy(updateChecking = false) }
        button("安装更新").performClick()
        change(UpdatePhase.ERROR, 0, "安装包校验失败，请重新下载")
        ui.onNodeWithText("安装包校验失败，请重新下载").assertIsDisplayed()
        button("重新下载").performClick()
        capture("failed")
        ui.runOnIdle {
            assertEquals(2, checks)
            assertEquals(1, hides)
            assertEquals(1, cancels)
            assertEquals(2, downloads)
            assertEquals(1, installs)
        }
    }
}

package org.streampocket

import androidx.activity.compose.setContent
import androidx.activity.BackEventCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import org.junit.Assert.assertTrue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/** Interrupt expansion before it finishes: the latest tap must win without ghost content. */
class MotionDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    @Test fun keyboardAppearingMidTapDoesNotCancelTheSearchButton() {
        var keyboardVisible by mutableStateOf(false)
        var submitted = false
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme {
                    CardRouteHost(listOf("home", "search"), touchEnabled = !keyboardVisible) {
                        CardBackHandler { }
                        Column(Modifier.safeDrawingPadding()) {
                            HomeSearchBar("演示", {}, true, { submitted = true }, {})
                        }
                    }
                }
            }
        }
        val submit = ui.onNodeWithContentDescription("开始搜索").assertIsEnabled()
        submit.performTouchInput { down(center) }
        ui.runOnIdle { keyboardVisible = true }
        ui.waitForIdle()
        submit.performTouchInput { up() }
        ui.runOnIdle { assertTrue("The keyboard transition dropped the search tap", submitted) }
    }

    @Test fun forwardIsImmediateAndBackRevealsTheParentFromEitherEdge() {
        var detail by mutableStateOf(false)
        var backRequested = false
        ui.runOnUiThread {
            ui.activity.setContent {
                CardRouteHost(if(detail) listOf("home","detail") else listOf("home")) {
                    CardBackHandler(enabled=detail) { backRequested=true }
                    Box(Modifier.fillMaxSize().testTag("route").background(if(detail) Color.Blue else Color.Red)
                        .clickable { detail=true })
                }
            }
        }
        fun colorAt(fraction: Float): Color {
            val pixels=ui.onRoot().captureToImage().toPixelMap()
            return pixels[(pixels.width*fraction).toInt(),pixels.height/2]
        }
        assertTrue(colorAt(.1f).red>.8f)
        ui.onNodeWithTag("route").performClick()
        assertTrue("Forward route fills both edges",colorAt(.05f).blue>.8f && colorAt(.95f).blue>.8f)
        val dispatcher=ui.activity.onBackPressedDispatcher
        fun drag(edge:Int) {
            ui.runOnIdle {
                val width=ui.activity.window.decorView.width.toFloat()
                dispatcher.dispatchOnBackStarted(BackEventCompat(if(edge==BackEventCompat.EDGE_LEFT) 0f else width,0f,0f,edge))
                dispatcher.dispatchOnBackProgressed(BackEventCompat(width*.5f,0f,.5f,edge))
            }
        }
        drag(BackEventCompat.EDGE_LEFT)
        assertTrue("Parent visible behind left swipe",colorAt(.2f).red>.7f && colorAt(.8f).blue>.8f)
        ui.runOnIdle { dispatcher.dispatchOnBackCancelled() }
        assertTrue("Cancel restores detail",colorAt(.05f).blue>.8f && detail)
        drag(BackEventCompat.EDGE_LEFT)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        assertTrue("Resuming an interrupted gesture restores the entire detail screen",colorAt(.05f).blue>.8f)
        drag(BackEventCompat.EDGE_RIGHT)
        assertTrue("Right swipe reveals opposite edge",colorAt(.8f).red>.7f && colorAt(.2f).blue>.8f)
        ui.runOnIdle { dispatcher.onBackPressed() }
        ui.waitForIdle()
        ui.runOnIdle { assertTrue(backRequested) }
        ui.mainClock.advanceTimeBy(120)
        assertTrue("The outgoing screen must stay offscreen while the route change is pending", colorAt(.5f).red>.8f)
        ui.runOnIdle { detail=false }
        ui.waitForIdle()
        assertTrue(colorAt(.5f).red>.8f)
    }

    @Test fun grabbingOpeningPosterFreezesItsArtworkUntilBackIsCancelled() {
        var opened by mutableStateOf(false)
        val selection = PosterSelection("poster","detail")
        ui.runOnUiThread {
            ui.activity.setContent {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    if (opened) ExpandedPosterCard(selection,{opened=false}) { Text("作品详情") }
                }
            }
        }
        fun backdrop():Float {
            val pixels = ui.onRoot().captureToImage().toPixelMap()
            return pixels[2,pixels.height/2].red
        }
        val dispatcher = ui.activity.onBackPressedDispatcher
        ui.waitForIdle()
        ui.mainClock.autoAdvance=false
        try {
            ui.runOnIdle { opened=true }
            ui.mainClock.advanceTimeBy(112)
            val before=backdrop()
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                org.junit.Assert.assertEquals("Reduced motion opens directly",.55f,before,.025f)
                return
            }
            assertTrue("Backdrop is partway open: $before",before in .59f.. .99f)
            ui.runOnIdle { dispatcher.dispatchOnBackStarted(BackEventCompat(1f,100f,0f,BackEventCompat.EDGE_LEFT)) }
            ui.mainClock.advanceTimeBy(320)
            org.junit.Assert.assertEquals("Grab holds the current frame",before,backdrop(),.035f)
            ui.runOnIdle {
                val x=ui.activity.window.decorView.width*.5f
                dispatcher.dispatchOnBackProgressed(BackEventCompat(x,100f,.5f,BackEventCompat.EDGE_LEFT))
            }
            ui.mainClock.advanceTimeByFrame()
            assertTrue("Pulling back returns toward the original artwork",backdrop()>before+.02f)
            ui.runOnIdle { dispatcher.dispatchOnBackCancelled() }
            ui.mainClock.advanceTimeBy(640)
            org.junit.Assert.assertEquals(.55f,backdrop(),.035f)
        } finally { ui.mainClock.autoAdvance=true }
    }

    @Test fun swipeRowCanBeGrabbedDuringSettling() {
        var revealed by mutableStateOf(false)
        ui.runOnUiThread {
            ui.activity.setContent {
                Box(Modifier.safeDrawingPadding()) {
                    SwipeActionCard("row",revealed,{revealed=it},128.dp,"显示操作",actions={}) {
                        Box(Modifier.fillMaxWidth().height(80.dp).testTag("movingRow"))
                    }
                }
            }
        }
        val row=ui.onNodeWithTag("row")
        fun position()=ui.onNodeWithTag("movingRow").getUnclippedBoundsInRoot().right.value
        val start=position()
        ui.mainClock.autoAdvance=false
        try {
            ui.runOnIdle { revealed=true }
            ui.mainClock.advanceTimeBy(64)
            val moving=position()
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                org.junit.Assert.assertEquals("Reduced motion places the row directly",start-128,moving,1f)
                return
            }
            assertTrue("Row is still travelling",moving<start-1 && moving>start-125)
            row.performTouchInput { down(center) }
            ui.mainClock.advanceTimeBy(320)
            val held=position()
            org.junit.Assert.assertEquals("Press stops the settling row",moving,held,1.5f)
            row.performTouchInput { moveBy(Offset(20.dp.toPx(),0f)) }
            ui.mainClock.advanceTimeByFrame()
            org.junit.Assert.assertEquals("Drag resumes from held position",minOf(start,held+20),position(),1.5f)
            row.performTouchInput { up() }
        } finally { ui.mainClock.autoAdvance=true }
    }

    @Test fun interruptedSettingsExpansionSettlesAndRemainsInteractive() {
        ui.runOnUiThread {
            ui.activity.viewModelStore.clear()
            ui.activity.setContent {
                PocketTheme {
                    var enabled by remember { mutableStateOf(false) }
                    Column(Modifier.safeDrawingPadding()) {
                        SettingsGroup("动效测试","快速展开与收起") {
                            SettingSwitch("测试选项","可在展开后正常操作",enabled) {enabled=it}
                        }
                        Text(if(enabled) "已开启" else "已关闭")
                    }
                }
            }
        }
        ui.waitForIdle()
        ui.mainClock.autoAdvance=false
        try {
            ui.onNodeWithText("动效测试").performClick()
            ui.mainClock.advanceTimeBy(64)
            ui.onNodeWithText("动效测试").performClick()
            ui.mainClock.advanceTimeBy(400)
            ui.onNodeWithText("测试选项").assertDoesNotExist()
            ui.onNodeWithText("动效测试").performClick()
            ui.mainClock.advanceTimeBy(400)
            ui.onNodeWithText("测试选项").assertIsDisplayed().performClick()
            ui.mainClock.advanceTimeBy(400)
            ui.onNodeWithText("已开启").assertExists()
        } finally { ui.mainClock.autoAdvance=true }
    }
}

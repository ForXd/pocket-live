package org.streampocket

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Rule
import org.junit.Assert.*

class HistoryGroupsUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun appliedFiltersSurviveClosingInlineSearch() {
        val source = Source("精选片库","https://history.example/api")
        val records = listOf("候鸟","星海").map { title ->
            History(Playback(Video(source,title,title),Episode("正片","https://history.example/video")),System.currentTimeMillis())
        }
        val mode = if (InstrumentationRegistry.getArguments().getString("appearance") == "dark") ThemeMode.DARK else ThemeMode.LIGHT
        ui.runOnUiThread { ui.activity.setContent {
            PocketTheme(mode) { androidx.compose.material3.Surface(Modifier.safeDrawingPadding()) {
                HistoryScreen(records,{},{},{})
            } }
        } }
        val filter = ui.onNodeWithContentDescription("筛选历史")
        val applied = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"近 7 天、精选片库")
        filter.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        ui.onNodeWithTag("historyPeriod:WEEK").performClick()
        ui.onNodeWithTag("historySource:${source.key}").performClick()
        ui.onNodeWithText("应用").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        filter.assert(applied)

        ui.onNodeWithContentDescription("搜索历史").performClick()
        val input = ui.onNodeWithTag("historySearch")
        input.performTextInput("候鸟")
        filter.assert(applied)
        ui.onNodeWithText("星海").assertDoesNotExist()
        ui.onNodeWithContentDescription("清空历史关键词").performClick()
        input.assertIsDisplayed()
        ui.onNodeWithText("星海").assertExists()
        input.performTextInput("未知片名")
        ui.onNodeWithText("没有匹配记录").assertExists()
        captureUi(ui,"history-search-filtered")
        ui.onNodeWithContentDescription("返回观看历史").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            .performTouchInput { click() }
        input.assertDoesNotExist()
        ui.onNodeWithText("星海").assertExists()
        filter.assert(applied)
        ui.onNodeWithContentDescription("搜索历史").performClick()
        input.performTextInput("未知片名")
        val reset = ui.onNodeWithText("清除搜索与筛选")
        reset.performScrollTo().assertIsDisplayed()
        captureUi(ui,"history-search-recovery")
        reset.performTouchInput { click() }
        filter.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"未筛选"))
        ui.onNodeWithText("星海").assertExists()
    }

    @Test fun longSourceListScrollsBetweenFixedHeadingAndActions() {
        val records = List(25) { i ->
            val source = Source("影片与剧集高清片库 $i", "https://history.example/api/$i")
            History(Playback(Video(source, "$i", "候鸟$i"), Episode("正片", "https://history.example/$i")), i.toLong())
        }
        ui.runOnUiThread {
            ui.activity.setContent {
                PocketTheme {
                    androidx.compose.material3.Surface(Modifier.safeDrawingPadding()) {
                        HistoryScreen(records, {}, {}, {})
                    }
                }
            }
        }
        val filter = ui.onNodeWithContentDescription("筛选历史")
        filter.performClick()
        val close = ui.onNodeWithContentDescription("关闭")
        val apply = ui.onNodeWithText("应用")
        val reset = ui.onNodeWithText("重置")
        val top = close.assertIsDisplayed().assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        val bottom = apply.assertIsDisplayed().assertHeightIsAtLeast(48.dp).getUnclippedBoundsInRoot()
        val secondary = reset.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(bottom.top, secondary.top)
        assertEquals(bottom.bottom, secondary.bottom)
        assertEquals(8f, (bottom.left - secondary.right).value, .6f)
        val selected = records[12].playback.video.source
        val tag = "historySource:${selected.key}"
        val list = ui.onNodeWithTag("historyFilterOptions")
        list.performScrollToNode(hasTestTag(tag))
        val row = ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        row.performTouchInput { click() }
        row.assertIsSelected()
        assertEquals(top, close.getUnclippedBoundsInRoot())
        assertEquals(bottom, apply.getUnclippedBoundsInRoot())
        captureUi(ui, "history-filter-scrolled")
        close.performClick()
        filter.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "未筛选"))
        filter.performClick()
        list.performScrollToNode(hasTestTag(tag))
        row.assertIsNotSelected().performScrollTo().performClick()
        apply.performTouchInput { click() }
        filter.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, selected.name))
    }

    @Test fun remainingHistoryMovesIntoTheRemovedRowsPlace() {
        val source=Source("收藏","https://history.example/api")
        val entries=listOf("山河","候鸟","星海").mapIndexed { index,title ->
            History(Playback(Video(source,title,title),Episode("正片","https://history.example/$index.mp4")),100L-index)
        }
        val records=mutableStateOf(entries)
        ui.runOnUiThread { ui.activity.setContent {
            PocketTheme { HistoryScreen(records.value,{},{},{}) }
        } }
        fun top(entry:History)=ui.onNodeWithTag("historyGroup:"+HistoryGroups.key(entry.playback.video).stableKey)
            .getUnclippedBoundsInRoot().top.value
        val destination=top(entries.first())
        val original=top(entries[1])
        ui.mainClock.autoAdvance=false
        try {
            ui.runOnIdle { records.value=entries.drop(1) }
            ui.mainClock.advanceTimeBy(64)
            val middle=top(entries[1])
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                assertEquals(destination,middle,1f)
                return
            }
            assertTrue("Surviving row moves through the gap: $original, $middle, $destination",middle>destination && middle<original)
            ui.mainClock.advanceTimeBy(600)
            assertEquals(destination,top(entries[1]),1f)
        } finally { ui.mainClock.autoAdvance=true }
    }

    @Test fun groupedCardsExpandContinueAndDelete() {
        val source=Source("源一","https://one.example/api")
        fun history(id:String,ep:Int,src:Source=source)=History(Playback(Video(src,id,"剧目$id"),Episode("第${ep}集","https://media.example/$id/$ep.mp4"),ep*1000L,duration=100_000),ep.toLong())
        val a=history("a",1);val a2=history("a",2);val b=history("b",3);val other=history("a",4,source.copy(name="源二",url="https://two.example/api"))
        val sameEpisode=a.copy(playback=a.playback.copy(video=a.playback.video.copy(source=source.copy(name="源三",url="https://three.example/api")),episode=a.playback.episode.copy(name="EP01"),position=81000),updated=5)
        val records=mutableStateOf(listOf(a2,a,b,other,sameEpisode));var selected:History?=null
        ui.runOnUiThread { ui.activity.setContent { PocketTheme { androidx.compose.material3.Surface(Modifier.safeDrawingPadding()) { HistoryScreen(records.value,{selected=it},{key -> records.value=HistoryGroups.remove(Saved(history=records.value),key).history},{records.value=emptyList()}) } } } }
        val id=HistoryGroups.key(a.playback.video).stableKey
        ui.onNodeWithContentDescription("搜索历史").performClick()
        ui.onNodeWithTag("historySearch").performTextInput("剧目b")
        ui.onNodeWithTag("historySearch").performImeAction()
        ui.onNodeWithTag("historyGroup:"+HistoryGroups.key(b.playback.video).stableKey).assertIsDisplayed()
        ui.onNodeWithText("剧目a").assertDoesNotExist()
        captureUi(ui,"history-inline-search")
        ui.onNodeWithTag("historySearch").performTextClearance()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("historyGroups").performScrollToNode(hasTestTag("historyGroup:$id"))
        ui.onNodeWithTag("continue:$id").performClick();ui.runOnIdle { assertEquals(sameEpisode,selected) }
        ui.onNodeWithText("分集进度",substring=true).assertDoesNotExist()
        val instrument=InstrumentationRegistry.getInstrumentation()
        ui.onNodeWithTag("swipeHistory:$id").performTouchInput { swipeLeft() }
        ui.runOnIdle { assertEquals(5,records.value.size) }
        ui.onNodeWithTag("deleteHistory:$id").assertIsDisplayed()
        val card=ui.onNodeWithTag("historyGroup:$id").getUnclippedBoundsInRoot()
        val action=ui.onNodeWithTag("deleteHistory:$id").getUnclippedBoundsInRoot()
        assertEquals(card.top.value,action.top.value,1f)
        assertEquals(card.bottom.value,action.bottom.value,1f)
        assertTrue(card.right < action.left)
        captureUi(ui,"history-swipe-delete")
        ui.onNodeWithContentDescription("删除").performClick()
        ui.runOnIdle { assertEquals(5,records.value.size) }
        ui.onNodeWithText("删除").performClick();ui.runOnIdle { assertEquals(listOf(b),records.value) }
        ui.onNodeWithTag("historyGroups").performScrollToIndex(0)
        ui.onNodeWithContentDescription("筛选历史").performClick()
        ui.onNodeWithTag("historyPeriod:"+HistoryPeriod.entries.last().name).performClick()
        ui.onNodeWithContentDescription("关闭").performClick()
        ui.onNodeWithText("剧目b").assertIsDisplayed()
        ui.onNodeWithContentDescription("管理观看历史").performClick()
        ui.onNodeWithText("清空全部观看历史").performClick();ui.onNodeWithText("清空").performClick()
        ui.onNodeWithText("还没有观看记录").assertExists()
        instrument.sendStatus(0,android.os.Bundle().apply { putString("history_ui_result","grouped latest continue;delete one group;clear passed;Compose swipe gesture and explicit delete tap") })
    }
}

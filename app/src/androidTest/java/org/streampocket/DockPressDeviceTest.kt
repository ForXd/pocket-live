package org.streampocket

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DockPressDeviceTest {
    @get:Rule val ui = createComposeRule()
    private val labels = listOf("首页", "历史", "订阅", "设置")
    private val icons = listOf(R.drawable.ic_home_solid, R.drawable.ic_history, R.drawable.ic_library, R.drawable.ic_settings)

    @Test fun pressingDockDestinationChangesOnlyItsContent() {
        ui.setContent {
            MaterialTheme(colorScheme=darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(Color.DarkGray),contentAlignment=Alignment.Center) {
                    var selected by remember { mutableIntStateOf(0) }
                    DockDestinations(selected, labels.size, Modifier.width(272.dp).background(Color.Black)) {
                        labels.forEachIndexed { index, label ->
                            DockDestination(selected==index, label, { selected=index }, Modifier.weight(1f).testTag("nav:$index")) {
                                Icon(painterResource(icons[index]), contentDescription=null)
                            }
                        }
                    }
                }
            }
        }
        val home = ui.onNodeWithTag("nav:0")
        val settings = ui.onNodeWithTag("nav:3")
        ui.mainClock.autoAdvance = false
        try {
            for (item in listOf(home, settings)) {
                val idle = item.captureToImage().toPixelMap()
                item.performTouchInput { down(center) }
                ui.mainClock.advanceTimeBy(240)
                val held = item.captureToImage().toPixelMap()
                val y = idle.height / 2
                for (x in listOf(idle.width / 8, idle.width * 7 / 8)) {
                    assertEquals("Press must preserve the dock background", idle[x,y], held[x,y])
                }
                val contentChanged = (idle.height / 8 until idle.height * 7 / 8).any { row ->
                    (idle.width / 3 until idle.width * 2 / 3).any { col -> idle[col,row] != held[col,row] }
                }
                assertTrue("Press must give visible feedback on the icon or label", contentChanged)
                item.performTouchInput { cancel() }
                ui.mainClock.advanceTimeByFrame()
                home.assertIsSelected()
                settings.assertIsNotSelected()
            }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val isTelevision: Boolean
    @Composable get() {
        val context = LocalContext.current
        return LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
            remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
    }

// One ring per window, including the separate ComposeView used by player drawers.
// Draw inside the clipped bounds so the focused row stays visible at the viewport edge.
@Composable internal fun Modifier.tvFocusRing(): Modifier {
    if (!isTelevision) return this
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInRoot() }
        .onFocusedBoundsChanged { bounds = it?.takeIf { node -> node.isAttached }?.boundsInRoot() }
        .drawWithContent {
            drawContent()
            val rect = bounds?.translate(-origin)?.deflate(2.5.dp.toPx()) ?: return@drawWithContent
            if (rect.isEmpty) return@drawWithContent
            val radius = CornerRadius(11.dp.toPx())
            drawRoundRect(Color.Black.copy(alpha = .8f), rect.topLeft, rect.size, radius, Stroke(5.dp.toPx()))
            drawRoundRect(Color.White, rect.topLeft, rect.size, radius, Stroke(3.dp.toPx()))
        }
}

@Composable internal fun Modifier.tvEntryFocus(enabled: Boolean = true): Modifier {
    if (!enabled || !isTelevision) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { requester.requestFocus() }
    return focusRequester(requester)
}

// Keep a stable content identity, never a FocusRequester belonging to a disposed lazy item.
internal class TvSelection(var last: String? = null)
internal val LocalTvSelection = staticCompositionLocalOf<TvSelection?> { null }

@Composable internal fun Modifier.tvItem(id: String, initial: Boolean = false): Modifier {
    val selection = LocalTvSelection.current ?: return this
    val restore = remember(selection, id) { selection.last?.let { it == id } ?: initial }
    return tvEntryFocus(restore).onFocusChanged { if (it.isFocused) selection.last = id }
}

@Composable internal fun Modifier.tvSearchShortcut(open: () -> Unit): Modifier =
    if (!isTelevision) this else onPreviewKeyEvent {
        val event = it.nativeKeyEvent
        if (event.keyCode != android.view.KeyEvent.KEYCODE_SEARCH) false else {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) open()
            true
        }
    }

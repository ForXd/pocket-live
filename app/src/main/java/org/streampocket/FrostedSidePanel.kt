// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.activity.BackEventCompat
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class GlassPlacement { SIDE, BOTTOM }

/** A handle drag and a system back gesture share one displacement, including while settling. */
private class PanelMotion(
    private val window: Window,
    private val side: Boolean,
    private val dim: Float,
    private val scope: CoroutineScope,
    density: Density,
    private val dismiss: () -> Unit
) : OnBackPressedCallback(true) {
    private val layer = window.decorView
    private val travel get() = (if (side) layer.width else layer.height).coerceAtLeast(1).toFloat()
    private val velocity = VelocityTracker()
    private val flingSpeed = with(density) { 900.dp.toPx() }
    private val threshold = with(density) { 48.dp.toPx() }
    private val touchSlop = ViewConfiguration.get(window.context).scaledTouchSlop
    private var settle: Job? = null
    private var progress = 0f
    private var backStart: Float? = null
    private var dragOrigin: Float? = null
    private var lastMoveTime = 0L

    private fun moveTo(fraction: Float) {
        progress = fraction.coerceIn(0f, 1f)
        val offset = progress * travel
        if (side) {
            layer.translationX = if (layer.layoutDirection == View.LAYOUT_DIRECTION_RTL) -offset else offset
        } else layer.translationY = offset
        val amount = dim * (1f - progress)
        // Skip relayouts for changes below one alpha step, but always land on the exact endpoint.
        val change = abs(amount - window.attributes.dimAmount)
        if (change >= 1f / 255 || (change > 0f && (progress == 0f || progress == 1f))) {
            window.setDimAmount(amount)
        }
    }

    private fun finish(close: Boolean, speed: Float = 0f) {
        settle?.cancel()
        val target = if (close) 1f else 0f
        settle = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (progress != target && ValueAnimator.areAnimatorsEnabled()) {
                animate(progress, target, initialVelocity = speed / travel,
                    animationSpec = spring(stiffness = 1600f, visibilityThreshold = 1f / travel)) { value, _ ->
                    moveTo(value)
                }
            } else moveTo(target)
            if (close) {
                // The panel has already left the window. Do not play the native exit again.
                window.setWindowAnimations(0)
                dismiss()
            }
        }
    }

    fun handleTouch(event: MotionEvent): Boolean {
        if (backStart != null) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                settle?.cancel()
                dragOrigin = event.rawY - layer.translationY
                velocity.resetTracking()
                velocity.addPosition(event.eventTime, Offset(0f, event.rawY))
                lastMoveTime = event.eventTime
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val origin = dragOrigin ?: return true
                moveTo((event.rawY - origin) / travel)
                if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                    velocity.addPosition(event.eventTime, Offset(0f, event.rawY))
                    lastMoveTime = event.eventTime
                } else {
                    dragOrigin = null
                    val speed = if (event.eventTime - lastMoveTime >= 80L) 0f else velocity.calculateVelocity().y
                    val distance = layer.translationY
                    finish(speed > -flingSpeed && (distance >= threshold ||
                        (distance > touchSlop && speed >= flingSpeed)), speed)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                // rawY belongs to pointer zero, which can change identity if a second finger joins.
                if (dragOrigin != null) finish(false)
                dragOrigin = null
            }
        }
        return true
    }

    override fun handleOnBackStarted(backEvent: BackEventCompat) {
        settle?.cancel()
        dragOrigin = null
        backStart = progress
    }

    override fun handleOnBackProgressed(backEvent: BackEventCompat) {
        val start = backStart ?: return
        if (ValueAnimator.areAnimatorsEnabled()) moveTo(start + (1f - start) * backEvent.progress)
    }

    override fun handleOnBackCancelled() {
        backStart = null
        finish(false)
    }

    override fun handleOnBackPressed() {
        backStart = null
        if (progress > 0f) finish(true) else dismiss()
    }

    fun dispose() {
        settle?.cancel()
        remove()
    }
}

/** The compositor moves the blur region and the tinted panel as one native window. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable internal fun FrostedDialog(onDismissRequest:()->Unit,placement:GlassPlacement=GlassPlacement.BOTTOM,
    immersive:Boolean=false,tag:String="glassDialog",dismissOnOutside:Boolean=true,sideFraction:Float=.5f,content:@Composable ()->Unit) {
    val context=LocalContext.current
    val composition=rememberCompositionContext()
    val windowSize = windowSizeDp()
    val width=when(placement) { GlassPlacement.SIDE->(windowSize.width.value*sideFraction).dp;GlassPlacement.BOTTOM->minOf(windowSize.width,640.dp) }
    val density=LocalDensity.current
    val widthPx=with(density) { width.roundToPx() }
    val maxHeight by rememberUpdatedState(windowSize.height * .88f)
    val side = placement == GlassPlacement.SIDE
    val scope = rememberCoroutineScope()
    val radius=with(density) { 20.dp.toPx() }
    val tint=MaterialTheme.colorScheme.surface
    val dark=tint.luminance()<.5f
    val stroke=MaterialTheme.colorScheme.onSurface.copy(alpha=if(dark) .26f else .16f).toArgb()
    val dismiss by rememberUpdatedState(onDismissRequest)
    val body by rememberUpdatedState(content)
    val dialog=remember(context,composition,radius,tint,stroke,placement,immersive) { ComponentDialog(context,R.style.PocketFrostedDialogTheme) }
    DisposableEffect(dialog) {
        val window=checkNotNull(dialog.window)
        // DecorView owns the window background, including Android's background blur drawable.
        val glassLayer = window.decorView
        val dim = if (immersive) .40f else .32f
        val motion = PanelMotion(window, side, dim, scope, density) { dismiss() }
        val view=ComposeView(dialog.context).apply {
            setParentCompositionContext(composition)
            setContent {
                val size = if (side) Modifier.fillMaxSize() else Modifier.fillMaxWidth().heightIn(max = maxHeight)
                Surface(size.testTag(tag), color=Color.Transparent, contentColor=MaterialTheme.colorScheme.onSurface) {
                    Column {
                        if (!side) {
                            Box(Modifier.fillMaxWidth().height(48.dp).testTag("pickerDragHandle")
                                .semantics { contentDescription="向下拖动关闭面板";customActions=listOf(CustomAccessibilityAction("关闭") { dismiss();true }) }
                                .pointerInteropFilter(onTouchEvent = motion::handleTouch), contentAlignment=androidx.compose.ui.Alignment.Center) {
                                Spacer(Modifier.size(36.dp,4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.4f),androidx.compose.foundation.shape.CircleShape))
                            }
                        }
                        Box(Modifier.windowInsetsPadding(if(immersive) WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal) else WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) { body() }
                    }
                }
            }
        }
        val host=android.widget.FrameLayout(dialog.context)
        host.addView(view,android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,if(placement==GlassPlacement.SIDE) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT))
        // The dialog has its own window and platform back dispatcher. A committed
        // back closes this layer before the Activity can start a route transition.
        dialog.onBackPressedDispatcher.addCallback(dialog, motion)
        dialog.setContentView(host)
        dialog.setOnCancelListener { dismiss() }
        val colors = if(dark) intArrayOf(0xf534424a.toInt(), 0xf7192329.toInt())
            else intArrayOf(0xf7f8fafb.toInt(), 0xf3e1e8eb.toInt())
        val background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            // Android reads a uniform round-rect outline for the compositor's blur radius.
            cornerRadius=radius
            setStroke(with(density) { 1.dp.roundToPx() }, stroke)
        }
        window.setBackgroundDrawable(background)
        glassLayer.outlineProvider=android.view.ViewOutlineProvider.BACKGROUND
        glassLayer.clipToOutline=true
        val windowManager = context.getSystemService(WindowManager::class.java)
        val blurListener = if(Build.VERSION.SDK_INT >= 31) {
            window.setBackgroundBlurRadius(with(density) { 18.dp.roundToPx() })
            java.util.function.Consumer<Boolean> { enabled ->
                background.colors = when {
                    !enabled -> colors
                    dark -> intArrayOf(0xd134424a.toInt(),0xd9192329.toInt())
                    else -> intArrayOf(0xd9f8fafb.toInt(),0xd9e1e8eb.toInt())
                }
            }.also { windowManager.addCrossWindowBlurEnabledListener(it) }
        } else null
        window.setGravity(when(placement) { GlassPlacement.SIDE->Gravity.END or Gravity.CENTER_VERTICAL;GlassPlacement.BOTTOM->Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL })
        window.setWindowAnimations(when {
            !ValueAnimator.areAnimatorsEnabled() -> 0
            side -> R.style.PocketSidePanelAnimation
            else -> R.style.PocketDrawerAnimation
        })
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.setDecorFitsSystemWindows(window,!immersive)
        window.setDimAmount(dim)
        dialog.show()
        WindowCompat.getInsetsController(window,view).apply {
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
        if(immersive) WindowCompat.getInsetsController(window,view).apply {
            systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            motion.dispose()
            if(Build.VERSION.SDK_INT >= 31 && blurListener!=null) windowManager.removeCrossWindowBlurEnabledListener(blurListener)
            dialog.setOnCancelListener(null)
            dialog.dismiss()
            view.disposeComposition()
        }
    }
    // Keep the same window, focus and content when a split-screen divider moves.
    SideEffect {
        dialog.setCanceledOnTouchOutside(dismissOnOutside)
        val window = checkNotNull(dialog.window)
        val height = if (side) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        if (window.attributes.width != widthPx || window.attributes.height != height) window.setLayout(widthPx, height)
    }
}

@Composable internal fun FrostedSidePanel(onDismiss:()->Unit,content:@Composable ColumnScope.()->Unit) {
    FrostedDialog(onDismiss,GlassPlacement.SIDE,immersive=true,tag="fullscreenEpisodePanel") {
        Column(Modifier.fillMaxSize().padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
    }
}

@Composable internal fun GlassAlertDialog(onDismissRequest:()->Unit,title:@Composable ()->Unit,text:@Composable ()->Unit,
    confirmButton:@Composable ()->Unit,dismissButton:(@Composable ()->Unit)?=null,dismissOnOutside:Boolean=true) {
    FrostedDialog(onDismissRequest,dismissOnOutside=dismissOnOutside) {
        Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { ProvideTextStyle(MaterialTheme.typography.titleLarge,content=title) }
                PocketClose(onDismissRequest)
            }
            Box(Modifier.weight(1f,false)) { ProvideTextStyle(MaterialTheme.typography.bodyMedium,content=text) }
            FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp,androidx.compose.ui.Alignment.End)) { dismissButton?.invoke();confirmButton() }
        }
    }
}

@Composable internal fun GlassMenu(expanded:Boolean,onDismissRequest:()->Unit,title:String="选项",content:@Composable ColumnScope.()->Unit) {
    if(expanded) FrostedDialog(onDismissRequest) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
            SheetHeading(title, onDismissRequest)
            content()
        }
    }
}

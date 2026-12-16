// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clipToBounds
import androidx.core.graphics.createBitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val BackReleaseIdleMillis = 80L

internal class CardReturn(private val scope: CoroutineScope, private val onReturnStart: () -> Unit = {},
    private val canPreview: () -> Boolean) {
    var progress by mutableFloatStateOf(0f)
        private set
    var direction = 1f
        private set
    var width = 0
    var returning by mutableStateOf(false)
        private set
    var touchHandlers by mutableIntStateOf(0)
    fun canDrag() = !committed && width > 0
    private var finishingFling = false
    private var startX = 0f
    private var settling: Job? = null
    private var pendingNavigation: (() -> Unit)? = null
    var committed = false
        private set

    // Android can take an edge stream after Compose has already seen its first moves.
    // A subsequent pointer cancellation must not rewind the system-owned animation.
    var systemTracking = false
        private set

    private fun beginReturn() {
        if (!returning) onReturnStart()
        returning = true
    }

    fun start(event: BackEventCompat) {
        systemTracking = true
        startAt(event.touchX, event.swipeEdge == BackEventCompat.EDGE_RIGHT)
    }

    fun startAt(x:Float, right:Boolean) {
        if (committed) return
        settling?.cancel()
        beginReturn()
        startX = x
        direction = if (right) -1f else 1f
        progress = 0f
    }

    fun drag(event: BackEventCompat) {
        if (committed || !canPreview()) return
        progress = if (width > 0 && event.touchX.isFinite() && (event.touchX != 0f || startX != 0f))
            ((event.touchX-startX)*direction/width).coerceIn(0f,1f) else event.progress.coerceIn(0f,1f)
    }

    fun updateTouch(distance:Float) {
        if (!committed && width>0 && canPreview()) progress=(distance/width).coerceIn(0f,1f)
    }

    fun releaseTouch(distance: Float, inwardVelocity: Float, flingThreshold: Float, dispatchBack: () -> Unit) {
        val fling = inwardVelocity >= flingThreshold && distance > 0f
        if (!fling && (inwardVelocity <= -flingThreshold || distance < width * .33f)) {
            cancel()
            return
        }
        finishingFling = fling
        try {
            dispatchBack()
        } finally {
            finishingFling = false
        }
    }

    fun cancel() {
        systemTracking = false
        if (committed) return
        settling?.cancel()
        settling = scope.launch {
            animate(progress,0f,animationSpec=tween(130)) { value,_ -> progress=value }
            direction = 1f
            returning = false
        }
    }

    fun finish(action: () -> Unit) {
        systemTracking = false
        if (committed) return
        settling?.cancel()
        if (!canPreview()) {
            action()
            return
        }
        beginReturn()
        committed = true
        pendingNavigation = action
        if (finishingFling) {
            progress = 1f
            completeNavigation()
            return
        }
        settling = scope.launch {
            animate(progress,1f,animationSpec=tween((170*(1f-progress)).toInt(),easing=FastOutSlowInEasing)) { value,_ -> progress=value }
            completeNavigation()
        }
    }

    private fun completeNavigation() {
        val navigate = pendingNavigation
        pendingNavigation = null
        navigate?.invoke()
    }

    fun windowHidden() {
        systemTracking = false
        settling?.cancel()
        returning = committed
        progress = if (committed) 1f else 0f
        direction = 1f
        completeNavigation()
    }
}

// A new branch changes the Back owner. Do not invalidate unrelated controls, e.g. the persistent dock.
internal val LocalCardReturn = compositionLocalOf<CardReturn?> { null }
internal fun CardReturn?.commit(action: () -> Unit) {
    if (this == null) action() else finish(action)
}

@Composable internal fun CardBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val motion = LocalCardReturn.current
    val latest by rememberUpdatedState(onBack)
    val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
    val owner = LocalLifecycleOwner.current
    val callback = remember(motion) {
        object : OnBackPressedCallback(enabled) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) { motion?.start(backEvent) }
            override fun handleOnBackProgressed(backEvent: BackEventCompat) { motion?.drag(backEvent) }
            override fun handleOnBackCancelled() { motion?.cancel() }
            override fun handleOnBackPressed() { motion.commit(latest) }
        }
    }
    DisposableEffect(motion, enabled) {
        if (enabled && motion != null) motion.touchHandlers++
        onDispose { if (enabled && motion != null) motion.touchHandlers-- }
    }
    SideEffect { callback.isEnabled = enabled }
    DisposableEffect(owner, dispatcher, callback) {
        dispatcher.addCallback(owner, callback)
        onDispose { callback.remove() }
    }
}

/** Track edge touches delivered to the app, including devices with commit-only Back.
 * Outside the central exclusion region Android retains its own edge gesture.
 */
@Composable internal fun Modifier.routeEdgeDrag(motion: CardReturn, enabled: Boolean = true): Modifier {
    val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
    if (motion.touchHandlers == 0) return this
    // Detaching the parent pointer node as the IME opens also cancels the child's in-flight tap.
    val acceptEdges by rememberUpdatedState(enabled)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edge = with(density) { 32.dp.toPx() }
    val flingThreshold = with(density) { 600.dp.toPx() }
    val halfHeight = with(density) { 96.dp.toPx() }
    fun edgeRegion(width:Float,height:Float,right:Boolean):androidx.compose.ui.geometry.Rect {
        val mid=height/2
        return androidx.compose.ui.geometry.Rect(if(right) width-edge else 0f, (mid-halfHeight).coerceAtLeast(0f),
            if(right) width else edge, (mid+halfHeight).coerceAtMost(height))
    }
    val exclusions = if (enabled) {
        Modifier.systemGestureExclusion { edgeRegion(it.size.width.toFloat(),it.size.height.toFloat(),false) }
            .systemGestureExclusion { edgeRegion(it.size.width.toFloat(),it.size.height.toFloat(),true) }
    } else Modifier
    return this
        .pointerInput(motion,dispatcher,edge) {
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                if (!acceptEdges) return@awaitEachGesture
                val right=down.position.x>=size.width-edge
                if ((!right && down.position.x>edge) || !motion.canDrag()) return@awaitEachGesture
                val sign=if(right) -1f else 1f
                val velocity = VelocityTracker()
                velocity.addPointerInputChange(down)
                var lastMove = down.uptimeMillis
                var movingSamples = 0
                var tracking=false
                var finished=false
                try {
                    while(true) {
                        val event=awaitPointerEvent(PointerEventPass.Initial)
                        val change=event.changes.singleOrNull() ?: break
                        if (!acceptEdges || motion.systemTracking || change.id!=down.id || change.isConsumed) break
                        val delta=change.position-down.position
                        val travel=delta.x*sign
                        velocity.addPointerInputChange(change)
                        if (change.position != change.previousPosition) {
                            lastMove = change.uptimeMillis
                            if (change.pressed) movingSamples++
                        }
                        if (!tracking) {
                            if (abs(delta.y)>viewConfiguration.touchSlop && abs(delta.y)>=travel) break
                            if (travel<=viewConfiguration.touchSlop) {
                                if (!change.pressed) break
                                continue
                            }
                            motion.startAt(down.position.x,right)
                            tracking=true
                        }
                        motion.updateTouch(travel)
                        change.consume()
                        if (!change.pressed) {
                            finished=true
                            val duration = change.uptimeMillis - down.uptimeMillis
                            val speed = velocity.calculateVelocity()
                            val inward = when {
                                change.uptimeMillis - lastMove >= BackReleaseIdleMillis -> 0f
                                // A quick release can reach Compose with too few samples to fit a velocity.
                                movingSamples <= 1 && speed.x == 0f && speed.y == 0f &&
                                    duration in 1..BackReleaseIdleMillis && travel > abs(delta.y) ->
                                    travel * 1000f / duration
                                abs(speed.x) > abs(speed.y) -> speed.x * sign
                                else -> 0f
                            }
                            motion.releaseTouch(travel,inward,flingThreshold,dispatcher::onBackPressed)
                            break
                        }
                    }
                } finally {
                    if(tracking && !finished && !motion.systemTracking) motion.cancel()
                }
            }
        }
        .then(exclusions)
}

private class ReturnPreview(val bounds: Rect) {
    var image by mutableStateOf<ImageBitmap?>(null)
}

private class RoutePreviews {
    private val entries = mutableMapOf<String,ReturnPreview>()
    private val handler = Handler(Looper.getMainLooper())
    var parent: String? = null
    var motion: CardReturn? = null
    var current: String? = null
    var bounds = Rect()

    private var canCaptureCurrent = true

    fun enter(routes: List<String>, window: Window?, canCaptureParent: Boolean) {
        val capturePrevious=canCaptureCurrent
        canCaptureCurrent=canCaptureParent
        val previous=current
        current=routes.last()
        if (previous==current) {
            // A synopsis opens over the live home route. Save home before the first overlay frame.
            if (capturePrevious && !canCaptureParent) capture(routes.last(),window)
            if (!capturePrevious && canCaptureParent) entries.remove(previous)
            return
        }
        entries.keys.retainAll(routes.dropLast(1).toSet())
        if (previous!=null && previous in routes && capturePrevious) capture(previous,window)
    }

    private fun capture(route: String, window: Window?) {
        if (window==null || bounds.isEmpty) return
        // Copy the last presented buffer before Compose draws the destination. A display
        // list can still refer to live child layers, which change when those nodes are reused.
        val preview=ReturnPreview(Rect(bounds))
        entries[route]=preview
        val scale=minOf(1.0,1024.0/maxOf(bounds.width(),bounds.height()))
        val bitmap=createBitmap((bounds.width()*scale).roundToInt().coerceAtLeast(1),
            (bounds.height()*scale).roundToInt().coerceAtLeast(1))
        try {
            PixelCopy.request(window,preview.bounds,bitmap,{ result ->
                if(result==PixelCopy.SUCCESS && entries[route]===preview) preview.image=bitmap.asImageBitmap()
                else bitmap.recycle()
            },handler)
        } catch (_: IllegalArgumentException) {
            bitmap.recycle() // The window lost its surface during a configuration change.
        }
    }

    fun preview(route: String?): ReturnPreview? = entries[route]?.takeIf {
        it.image != null && it.bounds == bounds
    }
    fun clear()=entries.clear()
}

/** Keep only bounded, in-memory previews of ancestors. Forward navigation just draws the new screen. */
@Composable internal fun CardRouteHost(routes: List<String>, branch:Int = 0, touchEnabled:Boolean = true, canCaptureParent: Boolean = true, content: @Composable () -> Unit) {
    val window=LocalActivity.current?.window
    val branches=remember(window) { mutableMapOf<Int, RoutePreviews>() }
    DisposableEffect(branches) { onDispose { branches.values.forEach { it.clear() } } }
    val previews=branches.getOrPut(branch) { RoutePreviews() }
    var previousBranch by remember(window) { mutableIntStateOf(branch) }
    val route = routes.last()
    val parent = routes.getOrNull(routes.lastIndex - 1)
    val latestParent by rememberUpdatedState(parent)
    val scope = key(route) { rememberCoroutineScope() }
    val motion = remember(route, scope, previews) { CardReturn(scope) { previews.preview(latestParent) != null } }
    var handoff by remember(previews, route) {
        mutableStateOf(if (previousBranch == branch && previews.parent == route && previews.motion?.committed == true) previews.preview(route) else null)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, motion) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                handoff = null
                motion.windowHidden()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val opacity = remember(route) { Animatable(1f) }
    LaunchedEffect(route, handoff) {
        if (handoff != null) {
            withFrameNanos { }
            opacity.animateTo(0f, tween(90))
            handoff = null
        }
    }
    SideEffect {
        previews.enter(routes,window,canCaptureParent)
        previews.parent = parent
        previousBranch = branch
        previews.motion = motion
    }
    val surface=MaterialTheme.colorScheme.background
    CompositionLocalProvider(LocalCardReturn provides motion) {
        Box(Modifier.fillMaxSize().clipToBounds().routeEdgeDrag(motion,parent!=null && touchEnabled).onGloballyPositioned {
            val rect=it.boundsInWindow()
            previews.bounds=Rect(rect.left.roundToInt(),rect.top.roundToInt(),rect.right.roundToInt(),rect.bottom.roundToInt())
            motion.width=it.size.width
        }.drawBehind {
            drawRect(surface)
            val t=motion.progress
            if(t>0f) {
                val preview=previews.preview(parent)
                val image=preview?.image
                if(image!=null && preview.bounds.width()==size.width.roundToInt() && preview.bounds.height()==size.height.roundToInt()) {
                    withTransform({
                        translate(-motion.direction*size.width*.055f*(1f-t),0f)
                        scale(.975f+.025f*t,.975f+.025f*t,center)
                    }) {
                        drawImage(image,dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()))
                        drawRect(Color.Black.copy(alpha=.22f*(1f-t)))
                    }
                }
            }
        }) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX=motion.direction*size.width*motion.progress }
                .background(surface)) { content() }
            handoff?.let { frame ->
                Box(Modifier.matchParentSize().drawBehind {
                    val dimensions = IntSize(size.width.roundToInt(), size.height.roundToInt())
                    if (frame.bounds.width() == dimensions.width && frame.bounds.height() == dimensions.height && motion.progress == 0f) {
                        frame.image?.let { drawImage(it, dstSize = dimensions, alpha = opacity.value) }
                    }
                })
            }
        }
    }
}

/** Keep Material ripple and click semantics; transform only the rendered surface. */
@Composable fun Modifier.pressFeedback(interactions:MutableInteractionSource):Modifier {
    val pressed by interactions.collectIsPressedAsState()
    return pressScale(pressed)
}

@Composable internal fun Modifier.pressScale(pressed: Boolean): Modifier {
    val scale by animateFloatAsState(if(pressed) .98f else 1f,
        spring(dampingRatio=Spring.DampingRatioNoBouncy,stiffness=Spring.StiffnessMedium),label="cardPress")
    return graphicsLayer { scaleX=scale;scaleY=scale }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

/** A card can still be showing its bitmap long after the poster LRU has evicted it. */
internal class PosterSource(val url: String?, val large: Boolean, state: State<PosterArtwork>) {
    val artwork by state
    val bitmap get() = artwork.bitmap ?: artwork.thumbnail
}

/** Keep the selected artwork and its last measured bounds, never the card's layout node. */
internal class PosterSelection(val sourceKey: String, val destinationKey: String) {
    var origin by mutableStateOf(Rect.Zero)
    var visible by mutableStateOf(Rect.Zero)
    var source by mutableStateOf<PosterSource?>(null)
    var cover by mutableStateOf<Bitmap?>(null)
    var opened = false
}
internal class PosterExpansion {
    var selected by mutableStateOf<PosterSelection?>(null)
    companion object {
        val Saver = listSaver<PosterExpansion,String>(
            save = { it.selected?.let { s -> listOf(s.sourceKey,s.destinationKey) }.orEmpty() },
            restore = { keys -> PosterExpansion().apply {
                if (keys.size == 2) selected = PosterSelection(keys[0],keys[1]).also { it.opened=true }
            } })
    }
}
internal val LocalPosterExpansion = staticCompositionLocalOf<PosterExpansion?> { null }
internal val LocalPosterClose = staticCompositionLocalOf<(() -> Unit)?> { null }

internal class PosterAnchor(private val host: PosterExpansion?, video: Video, private val source: PosterSource) {
    private val key = hash(video.probeKey())
    val artwork get() = source.artwork
    private var coordinates: LayoutCoordinates? = null
    private fun measure(selection: PosterSelection, layout: LayoutCoordinates) {
        selection.origin = Rect(layout.localToRoot(Offset.Zero),
            layout.localToRoot(Offset(layout.size.width.toFloat(),layout.size.height.toFloat())))
        selection.visible = layout.boundsInRoot()
        selection.source = source
    }
    val modifier = Modifier.onGloballyPositioned { layout ->
        coordinates=layout
        host?.selected?.takeIf { it.sourceKey == key }?.let { measure(it,layout) }
    }

    fun open(destination: Video, load: () -> Unit) {
        host?.selected = PosterSelection(key,hash(destination.probeKey())).also { selection ->
            coordinates?.takeIf { it.isAttached }?.let { measure(selection,it) }
        }
        load()
    }
}

@Composable internal fun rememberPosterAnchor(video: Video, model: AppModel, large: Boolean = false): PosterAnchor {
    val host = LocalPosterExpansion.current
    // Keep the same anchor when the request finishes, but never let a recycled cell
    // overwrite an in-flight transition with the next film's artwork.
    return key(host, video.source.key, video.id, video.poster, model, large) {
        val artwork = rememberUpdatedState(rememberPosterArtwork(video, model, large))
        remember { PosterAnchor(host, video, PosterSource(video.poster, large, artwork)) }
    }
}

@Composable internal fun rememberCoverArtwork(video: Video, model: AppModel): PosterArtwork {
    val selection = if (LocalPosterClose.current != null) LocalPosterExpansion.current?.selected else null
    val source = selection?.source?.takeIf { it.url != null && it.url == video.poster }
    // The featured card already owns a full-size image, including after a cache trim.
    val cover = if (source != null && source.large && source.artwork.bitmap != null) source.artwork
        else rememberPosterArtwork(video, model, large = true)
    if (selection == null) return cover
    val bitmap = source?.bitmap
    // Use a newly decoded cover for the return trip, without swapping artwork
    // when a grouped search result opened a different provider's detail.
    SideEffect { selection.cover = if (source != null) cover.bitmap ?: cover.thumbnail else null }
    return if (cover.bitmap == null && bitmap != null) cover.copy(thumbnail = bitmap) else cover
}

// Portion of the journey used to blend the travelling artwork over the live thumbnail.
private const val OriginBlend = .08f
// Measure inside the moving surface. Screen coordinates include the transition's own scale.
private class CoverBounds {
    var panel: LayoutCoordinates? = null
    var cover: LayoutCoordinates? = null
    var target by mutableStateOf(Rect.Zero)
    fun update() {
        val root = panel?.takeIf { it.isAttached } ?: return
        val child = cover?.takeIf { it.isAttached } ?: return
        target = root.localBoundingBoxOf(child, clipBounds = false)
    }
}
private val LocalCoverBounds = staticCompositionLocalOf<CoverBounds?> { null }
@Composable internal fun Modifier.posterDestination(): Modifier {
    val bounds = LocalCoverBounds.current ?: return this
    return onGloballyPositioned { bounds.cover = it; bounds.update() }
}

/** A modal card in the existing composition. Only this card and its scrim respond to Back. */
@Composable internal fun ExpandedPosterCard(selection: PosterSelection, onClose: () -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val motionEnabled = android.animation.ValueAnimator.areAnimatorsEnabled()
    val enter = remember(selection) { Animatable(if(selection.opened || !motionEnabled) 1f else 0f) }
    var heldEntry by remember(selection) { mutableFloatStateOf(enter.value) }
    val back = remember(selection,scope) { CardReturn(scope, onReturnStart={ heldEntry=enter.value }) { true } }
    val close by rememberUpdatedState(onClose)
    var panel by remember { mutableStateOf(Rect.Zero) }
    val bounds = remember(selection) { CoverBounds() }
    val dismiss = remember(back) { { back.finish { close() } } }
    val t = remember(enter,back,motionEnabled) {
        {
            val expansion = if (back.returning) heldEntry else enter.value
            if (motionEnabled) expansion * (1f - back.progress) else 1f
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { back.windowHidden() }
    LaunchedEffect(selection, back.returning, motionEnabled) {
        if (back.returning) {
            enter.snapTo(heldEntry)
        } else {
            val remaining = (280 * (1f - enter.value)).roundToInt()
            if (motionEnabled) enter.animateTo(1f,tween(remaining)) else enter.snapTo(1f)
            selection.opened = true
        }
    }
    CompositionLocalProvider(LocalCardReturn provides back, LocalPosterClose provides dismiss, LocalCoverBounds provides bounds) {
        CardBackHandler(onBack={ close() })
        Box(Modifier.fillMaxSize().routeEdgeDrag(back).onSizeChanged { back.width=it.width }.testTag("expandedPoster"),contentAlignment=Alignment.Center) {
            Box(Modifier.matchParentSize().drawBehind { drawRect(Color.Black,alpha=.45f*t()) }
                .clickable(remember { MutableInteractionSource() },indication=null,onClick=dismiss).clearAndSetSemantics {})
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=12.dp,vertical=8.dp),
                contentAlignment=Alignment.Center) {
                // On short landscape windows keep the outer inset but give the synopsis room to scroll.
                val height = minOf(maxHeight, 816.dp)
                Box(Modifier.widthIn(max=520.dp).fillMaxWidth().height(height).onGloballyPositioned { panel=it.boundsInRoot() }) {
                    Surface(Modifier.fillMaxSize().graphicsLayer {
                        val progress=t()
                        val start=selection.origin
                        if (!panel.isEmpty && !start.isEmpty) {
                            val scale=start.width/panel.width
                            scaleX=scale+(1f-scale)*progress
                            scaleY=scaleX
                            transformOrigin=TransformOrigin(0f,0f)
                            translationX=(start.left-panel.left)*(1f-progress)
                            translationY=(start.top-panel.top)*(1f-progress)
                        }
                        alpha=((progress-.48f)/.52f).coerceIn(0f,1f)
                    }
                        .semantics { paneTitle="作品详情" },
                        shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface,
                        shadowElevation=8.dp) {
                        Box(Modifier.fillMaxSize().onGloballyPositioned { bounds.panel=it; bounds.update() }) { content() }
                    }
                }
            }
            // Keep the source visible behind the travelling cover. When a hand
            // reverses direction or pauses, exposed areas still show the real card.
            val bitmap = selection.cover ?: selection.source?.bitmap
            val image = remember(bitmap) { bitmap?.asImageBitmap() }
            val path=remember { Path() }
            Canvas(Modifier.matchParentSize()) {
                if (image == null) return@Canvas
                val p=t()
                val start=selection.origin
                if (p<=0f || p>=1f || start.isEmpty || panel.isEmpty || bounds.target.isEmpty) return@Canvas
                val end=bounds.target.translate(panel.topLeft)
                if (!panel.contains(end.center)) return@Canvas
                val frame=lerp(start,end,p)
                val clip=lerp(selection.visible,end,p)
                if(clip.isEmpty || frame.isEmpty) return@Canvas
                path.reset()
                path.addRoundRect(RoundRect(frame,CornerRadius(12.dp.toPx())))
                val alpha=minOf((p/OriginBlend).coerceIn(0f,1f),((1f-p)/.13f).coerceIn(0f,1f))
                clipRect(clip.left,clip.top,clip.right,clip.bottom) {
                    clipPath(path) {
                        val scale=maxOf(frame.width/image.width,frame.height/image.height)
                        val width=(image.width*scale).roundToInt().coerceAtLeast(1)
                        val height=(image.height*scale).roundToInt().coerceAtLeast(1)
                        drawImage(image,dstOffset=IntOffset((frame.center.x-width/2f).roundToInt(),
                            (frame.center.y-height/2f).roundToInt()),dstSize=IntSize(width,height),alpha=alpha)
                    }
                }
            }
        }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun sourceButtonColors() = ButtonDefaults.filledTonalButtonColors(
    containerColor=MaterialTheme.colorScheme.tertiaryContainer, contentColor=MaterialTheme.colorScheme.tertiary
)

@Composable internal fun SourceSearch(label: String, modifier: Modifier, onClick: () -> Unit) {
    GlassButton(onClick, modifier, colors=sourceButtonColors(), contentPadding=PaddingValues(horizontal=13.dp, vertical=8.dp)) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(17.dp))
        Spacer(Modifier.width(5.dp))
        Text(label)
    }
}

/** Recommendations and playable works share a portrait destination and scroll as a single page. */
@Composable internal fun WorkPage(
    video: Video, model: AppModel, back: () -> Unit, modifier: Modifier = Modifier,
    label: String = "返回", detail: String = video.subtitle,
    ratingSource: String = video.source.name, content: @Composable ColumnScope.() -> Unit
) {
    val close = LocalPosterClose.current
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val inset = if (close == null && video.source == Recommendations.source) Modifier.safeDrawingPadding() else Modifier
    Surface(modifier.fillMaxSize(), color=colors.background) {
        BoxWithConstraints(Modifier.fillMaxSize().then(inset), contentAlignment=Alignment.TopCenter) {
            val compact = maxHeight < 450.dp || LocalDensity.current.fontScale > 1.3f
            val height = minOf(maxWidth * .66f, maxHeight * if (compact) .32f else .38f, 300.dp)
            val art = rememberCoverArtwork(video,model)
            val tone = rememberArtworkTones(art.bitmap ?: art.thumbnail)?.caption
            val light = if (tone == null) {
                if (LocalPocketDark.current) Color(0xff254972) else Color(0xffb4d6fb)
            } else lerp(colors.background, Color(tone), .42f)
            val halo = animateColorAsState(light, tween(320), label = "workLight")
            Column(Modifier.widthIn(max=640.dp).fillMaxSize().verticalScroll(scroll).padding(bottom=24.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().drawWithCache {
                    val glow = Brush.radialGradient(listOf(halo.value, halo.value.copy(alpha=0f)), radius=size.height * .5f)
                    onDrawBehind { scale(1.6f, 1f) { drawRect(glow) } }
                }.padding(vertical=if (compact) 10.dp else 20.dp), contentAlignment=Alignment.Center) {
                    LoadedPoster(video, art,
                        Modifier.height(height).aspectRatio(2f/3f).posterDestination()
                            .shadow(14.dp, MaterialTheme.shapes.medium).testTag("workPoster"),
                        MaterialTheme.shapes.medium, colors.surfaceContainerHighest, ContentScale.Crop)
                }
                Column(Modifier.fillMaxWidth().padding(horizontal=PageGutter),
                    horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(video.title, style=if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                        textAlign=TextAlign.Center, maxLines=3, overflow=TextOverflow.Ellipsis)
                    if (detail.isNotBlank()) Text(detail.replace(",", "、"), style=MaterialTheme.typography.bodyMedium, textAlign=TextAlign.Center,
                        color=colors.onSurfaceVariant, maxLines=3, overflow=TextOverflow.Ellipsis)
                    val provider = video.source == Recommendations.source
                    if (provider || video.rating != null) Row(Modifier.testTag("recommendRating:${video.id}"),
                        horizontalArrangement=Arrangement.spacedBy(5.dp), verticalAlignment=Alignment.CenterVertically) {
                        video.rating?.let { rating ->
                            Icon(painterResource(R.drawable.ic_rating), null,
                                Modifier.size(16.dp).testTag("recommendStar:${video.id}"), tint=RatingGold)
                            Text(rating.toString(),style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"))
                        }
                        val source = listOfNotNull(ratingSource,
                            video.ratingCount?.let { "$it 人评分" }).joinToString("   ")
                        if (source.isNotBlank()) Text(source, style=MaterialTheme.typography.bodySmall,
                            color=colors.onSurfaceVariant, maxLines=2, overflow=TextOverflow.Ellipsis)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal=PageGutter,vertical=if (compact) 8.dp else 16.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(14.dp),content=content)
            }
            GlassIconButton(onClick=close ?: back, modifier=Modifier.align(Alignment.TopStart).padding(6.dp),
                shape = androidx.compose.foundation.shape.CircleShape,
                colors=IconButtonDefaults.iconButtonColors(contentColor=colors.primary,
                    containerColor=colors.surfaceContainerLow.copy(alpha = .94f))) {
                Icon(painterResource(R.drawable.ic_back),if (close != null) "关闭详情" else label)
            }
        }
    }
}

@Composable internal fun PendingDetail(video: Video, model: AppModel, back: () -> Unit) {
    WorkPage(video, model, back) {
        LoadingStatus("正在加载剧集…", Modifier.fillMaxWidth().testTag("detailLoading"))
        GlassTextButton(onClick=back) { Text("取消详情请求") }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Follow the measured caption instead of shading a fixed percentage of every cover.
// Short titles leave the artwork clear, including on tall detail covers.
private fun Modifier.captionShade() = drawWithCache {
    val fade = 64.dp.toPx()
    val shade = Brush.verticalGradient(
        0f to Color.Transparent, .55f to Color(0x52050505), 1f to Color(0xA3050505),
        startY = -fade, endY = 0f
    )
    val base = Brush.verticalGradient(listOf(Color(0xA3050505), Color(0xEE050505)))
    onDrawBehind {
        drawRect(shade, topLeft = Offset(0f, -fade), size = Size(size.width, fade))
        drawRect(base)
    }
}

@Composable
internal fun CoverCaption(video: Video, modifier: Modifier, featured: Boolean = false, hasControls: Boolean = false) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val styles = MaterialTheme.typography
        val compact = maxWidth < 320.dp || density.fontScale > 1.3f
        val titleStyle = if (compact) styles.headlineMedium else styles.headlineLarge
        val rowHeight = with(density) { styles.labelMedium.lineHeight.toDp() } + 8.dp
        val titleHeight = with(density) { titleStyle.lineHeight.toDp() }
        // In detail the top row belongs to Back or Close. Keep the title visible on short windows.
        val available = maxHeight - PageGutter * 2 - if (featured && !hasControls) 0.dp else IconTarget
        val showFacts = (video.rating != null || video.subtitle.isNotBlank()) &&
            available >= titleHeight + rowHeight + 4.dp
        val titleSpace = if (showFacts) available - rowHeight - 4.dp else available
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().captionShade()
            .padding(horizontal = PageGutter, vertical = PageGutter),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showFacts) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecommendationRating(video, prefix = if (video.source == Recommendations.source) "recommend" else "catalog")
                        if (video.subtitle.isNotBlank()) {
                            val caption = if (compact && video.rating != null && featured)
                                video.subtitle.substringBefore(" · ") else video.subtitle
                            Text(caption, Modifier.testTag("coverFacts"), style = styles.labelMedium, color = Color.White,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text(video.title, if (featured) Modifier.testTag("recommendTitle:${video.id}") else Modifier,
                    style = titleStyle, color = Color.White, maxLines = if (titleSpace >= titleHeight * 2) 2 else 1,
                    overflow = TextOverflow.Ellipsis)
            }
            if (featured) {
                Surface(shape = CircleShape, color = NightColors.primary, contentColor = NightColors.onPrimary) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "查看简介", Modifier.size(IconFace).padding(6.dp))
                }
            }
        }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

@Composable internal fun Modifier.libraryGlyphBackground(tint: Color): Modifier {
    val colors = MaterialTheme.colorScheme
    val base = lerp(colors.surfaceContainerLow, tint, .14f)
    return background(Brush.linearGradient(
        listOf(base, lerp(base, colors.surfaceContainerLow, .42f))), MaterialTheme.shapes.medium)
}

/** A decorative cue inside the row's existing tap target. */
@Composable internal fun LibraryGlyph(icon: Int, warm: Boolean = false) {
    val tint = if (warm) cinemaColors.apricot else cinemaColors.ice
    Box(Modifier.size(36.dp).libraryGlyphBackground(tint), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = tint)
    }
}

/** Small, mutually exclusive views of the current result set. Counts stay next to their labels. */
@Composable internal fun <T> LibraryFilters(
    counts: Map<T, Int>,
    selection: T,
    label: (T) -> String,
    tag: String,
    onSelect: (T) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val highlight = Brush.horizontalGradient(listOf(colors.primaryContainer,
        lerp(colors.primaryContainer, colors.secondaryContainer, .55f)))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ActionGap)
    ) {
        for ((item, count) in counts) {
            val active = selection == item
            val fill = animateFloatAsState(if (active) 1f else 0f, tween(170), label = "libraryFilter")
            Box(
                Modifier.testTag("$tag:$item").clip(CircleShape)
                    .selectable(active, role = Role.Tab, onClick = { onSelect(item) })
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.drawBehind {
                        val amount = fill.value
                        if (amount > 0f) scale(.92f + .08f * amount) {
                            drawRoundRect(highlight, cornerRadius = CornerRadius(size.height / 2), alpha = amount)
                        }
                    }.heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(buildAnnotatedString {
                        append(label(item))
                        append("  ")
                        withStyle(SpanStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold,
                            color = if (active) colors.primary else colors.onSurfaceVariant)) { append(count.toString()) }
                    }, style = MaterialTheme.typography.labelLarge,
                        color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
                }
            }
        }
    }
}

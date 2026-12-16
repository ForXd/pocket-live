// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** Small, mutually exclusive views of the current result set. Counts stay next to their labels. */
@Composable internal fun <T> LibraryFilters(
    counts: Map<T, Int>,
    selection: T,
    label: (T) -> String,
    tag: String,
    onSelect: (T) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ActionGap)
    ) {
        for ((item, count) in counts) {
            LibraryFilter(label(item), count, selection == item, Modifier.testTag("$tag:$item")) { onSelect(item) }
        }
    }
}

/** Keep the touch target larger than the visible filter, including its press feedback. */
@Composable internal fun LibraryFilter(
    label: String, count: Int?, active: Boolean, modifier: Modifier = Modifier, onSelect: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val fill = if (active) colors.tertiary else colors.surfaceContainerLow
    val ink = if (active) colors.onTertiary else colors.onSurfaceVariant
    Box(modifier.sizeIn(minWidth = IconTarget, minHeight = IconTarget)
        .selectable(active, interactionSource = interactions, indication = null, role = Role.Tab, onClick = onSelect),
        contentAlignment = Alignment.Center) {
        Box(Modifier.clip(MaterialTheme.shapes.medium)
            .background(fill)
            .compactFeedback(interactions, MaterialTheme.shapes.medium, ink = ink)
            .heightIn(min = 34.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center) {
            Text(buildAnnotatedString {
                append(label)
                if (count != null) withStyle(SpanStyle(fontFeatureSettings = "tnum",
                    color = ink.copy(alpha = if (active) .86f else 1f))) { append("  $count") }
            }, style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, color = ink)
        }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// The landscape keyboard can leave less than 96dp for the whole sheet.
internal val shortSheetInput: Boolean
    @OptIn(ExperimentalLayoutApi::class)
    @Composable get() = windowSizeDp().height < 480.dp && WindowInsets.isImeVisible

/** Only the middle pane scrolls. The window supplies the handle and navigation insets. */
@Composable
internal fun SheetFrame(
    title: String, close: (() -> Unit)?, modifier: Modifier = Modifier,
    subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit
) {
    val short = windowSizeDp().height < 480.dp
    Column(modifier.fillMaxWidth().padding(horizontal = PageGutter).padding(bottom = if (short) 8.dp else 16.dp)) {
        if (!shortSheetInput) Row(Modifier.fillMaxWidth().heightIn(min = IconTarget),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
            Column(Modifier.weight(1f)) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions()
            if (close != null) PocketClose(close)
        }
        if (!short) Spacer(Modifier.height(ActionGap))
        Column(Modifier.fillMaxWidth().weight(1f, fill = false), content = content)
        if (footer != null) {
            ContentDivider(Modifier.padding(vertical = if (short) 4.dp else 12.dp))
            footer()
        }
    }
}

@Composable
internal fun SheetActions(
    primary: String, onPrimary: () -> Unit, secondary: String, onSecondary: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, destructive: Boolean = false,
    primaryModifier: Modifier = Modifier, secondaryModifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
        GlassButton(onClick = onSecondary, modifier = secondaryModifier.weight(1f).fillMaxHeight(),
            contentPadding = PaddingValues(8.dp)) { Text(secondary) }
        GlassButton(onClick = onPrimary, modifier = primaryModifier.weight(1.5f).fillMaxHeight(), enabled = enabled,
            contentPadding = PaddingValues(8.dp), colors = if (destructive)
                ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
            else accentActionColors()) { Text(primary) }
    }
}

@Composable
internal fun SheetSection(title: String, hint: String? = null) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(ActionGap), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Compact faces, with a full touch target and no label shift when a choice changes. */
@Composable
internal fun ChoiceCell(
    label: String, selected: Boolean, modifier: Modifier = Modifier,
    quick: Boolean = false, multiple: Boolean = false, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val fill = when {
        selected -> colors.tertiary
        quick -> Color.Transparent
        else -> colors.surfaceContainerHigh
    }
    val ink = when {
        selected -> colors.onTertiary
        quick -> colors.onSurfaceVariant
        else -> colors.onSurface
    }
    val target = if (multiple) Modifier.toggleable(selected, interactions, indication = null,
        role = Role.Checkbox, onValueChange = { onClick() })
    else Modifier.selectable(selected, interactions, indication = null, role = Role.RadioButton, onClick = onClick)
    Box(modifier.heightIn(min = IconTarget).then(target), contentAlignment = Alignment.Center) {
        val face = if (quick) Modifier else Modifier.fillMaxWidth()
        Row(face.compactFeedback(interactions, MaterialTheme.shapes.medium, fill, ink)
            .sizeIn(minWidth = IconTarget, minHeight = if (quick) 32.dp else 40.dp)
            .padding(horizontal = if (quick) 10.dp else 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (multiple && selected) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = ink)
                Spacer(Modifier.width(4.dp))
            }
            Text(label, maxLines = if (quick) 1 else 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = ink)
        }
    }
}

/** Short labels in a group share column edges. Use a scrolling list for provider names. */
@Composable
internal fun <T> ChoiceGrid(
    options: List<T>, label: (T) -> String, selected: (T) -> Boolean,
    tag: (T) -> String, multiple: Boolean = false, choose: (T) -> Unit
) {
    if (options.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().then(if (multiple) Modifier else Modifier.selectableGroup())) {
        val chars = options.maxOf { label(it).length }
        val minimum = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() * chars } +
            if (multiple) 30.dp else 10.dp
        val capacity = ((maxWidth + ActionGap) / (maxOf(IconTarget, minimum) + ActionGap)).toInt().coerceIn(1, 5)
        val columns = if (capacity >= options.size) options.size else minOf(capacity, (options.size + 1) / 2)
        Column {
            for (row in options.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                    for (option in row) {
                        ChoiceCell(label(option), selected(option), Modifier.weight(1f).testTag(tag(option)),
                            multiple = multiple) { choose(option) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Immediate single selection or a checkbox draft. A long name has its own line, not a chip. */
@Composable
internal fun SheetChoiceRow(
    label: String, selected: Boolean, modifier: Modifier = Modifier, multiple: Boolean = false, onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val target = if (multiple) Modifier.toggleable(selected, interactions, indication = null, role = Role.Checkbox) { onClick() }
        else Modifier.selectable(selected, interactions, indication = null, role = Role.RadioButton, onClick = onClick)
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp).then(target)
        .compactFeedback(interactions, MaterialTheme.shapes.medium,
            if (selected) colors.tertiaryContainer else Color.Transparent)
        .heightIn(min = IconTarget).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        if (multiple) Checkbox(selected, onCheckedChange = null, colors = CheckboxDefaults.colors(
            checkedColor = colors.tertiary, checkmarkColor = colors.onTertiary, uncheckedColor = colors.outline))
        else if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = colors.tertiary)
    }
}

@Composable
internal fun SheetMenuAction(label: String, icon: Int, destructive: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().clickable(interactions, indication = null, role = Role.Button, onClick = onClick)
        .compactFeedback(interactions, MaterialTheme.shapes.medium)
        .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (destructive) colors.error else colors.tertiary)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (destructive) colors.error else colors.onSurface)
    }
}

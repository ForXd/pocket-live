// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The same source list adapts to the inline bottom sheet and the landscape side panel. */
@Composable internal fun PlaybackSourcesSheet(
    playback: Playback, alternatives: List<PlaybackAlternative>, loading: Boolean, error: String?,
    fullscreen: Boolean, keepPosition: Boolean, changeKeepPosition: (Boolean) -> Unit,
    select: (PlaybackAlternative) -> Unit, retry: () -> Unit, close: () -> Unit
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val ready = alternatives.count { it.probeStatus == ProbeStatus.READY }
    FrostedDialog(close, placement = if (fullscreen) GlassPlacement.SIDE else GlassPlacement.BOTTOM,
        immersive = fullscreen, tag = "alternativePanel", sideFraction = 305f / 720f) {
        Column(Modifier.fillMaxWidth().then(if (fullscreen) Modifier.fillMaxHeight() else Modifier)
            .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
            if (fullscreen) Spacer(Modifier.height(8.dp))
            SheetHeading("切换同集来源", close)
            Text("${playback.video.title} · ${playback.episode.name}", Modifier.padding(bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LazyColumn(Modifier.weight(1f, fill = fullscreen).testTag("playbackAlternatives")) {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = IconTarget).toggleable(value = keepPosition, role = Role.Switch, onValueChange = changeKeepPosition)
                        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("保留当前进度", style = MaterialTheme.typography.titleSmall)
                            Text(if (keepPosition) "${android.text.format.DateUtils.formatElapsedTime(playback.position.coerceAtLeast(0) / 1000)} · 不同来源可能有偏差"
                                else "切换后从头播放",
                                style = MaterialTheme.typography.bodySmall, color = secondary)
                        }
                        PocketSwitch(keepPosition)
                    }
                    SourceDivider()
                }
                item {
                    // Keep the first candidate still as the last trial finishes.
                    Row(Modifier.fillMaxWidth().heightIn(min = IconTarget), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                        if (loading) PocketLoading(compact = true, color = accent)
                        Text(when {
                            ready > 0 -> "已验证 $ready 个可用来源"
                            loading -> "正在试播同集来源…"
                            else -> "暂无可用来源"
                        }, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = if (ready > 0) accent else secondary)
                        if (!loading) GlassTextButton(onClick = retry) { Text("重新查找") }
                    }
                }
                items(alternatives, key = { it.episode.url }) { option ->
                    val sameSource = option.video.source.key == playback.video.source.key
                    val title = if (sameSource) option.line.ifBlank { option.video.source.name } else option.video.source.name
                    val detail = listOfNotNull(option.line.takeIf { !sameSource && it.isNotBlank() }, option.episode.name,
                        option.resolution ?: option.episode.quality.takeUnless { it.evidence == QualityEvidence.UNKNOWN }?.label).joinToString(" · ")
                    val selectable = option.probeStatus == ProbeStatus.READY
                    SourceRow(title, detail, Modifier.testTag("alternative:${option.episode.url}").clickable(enabled = selectable, role = Role.Button) { select(option) }) {
                        if (option.probeStatus == ProbeStatus.UNCHECKED) Text("排队中", style = MaterialTheme.typography.labelMedium, color = secondary)
                        else MediaProbeIndicator(option.probeStatus)
                        if(selectable) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = accent)
                    }
                }
                item {
                    SourceRow(playback.video.source.name, "当前来源", Modifier.testTag("playingSource")
                        .border(1.dp, accent, MaterialTheme.shapes.medium)
                        .padding(horizontal = 12.dp)) {
                        Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = accent)
                    }
                }
                if (error != null || (!loading && alternatives.isEmpty())) item {
                    Text(error ?: "未找到同名同集的备用地址。可添加其他订阅来源后再试。", Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = secondary)
                }
            }
        }
    }
}

@Composable private fun SourceRow(title: String, detail: String, modifier: Modifier, trailing: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
    SourceDivider()
}

@Composable private fun SourceDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .075f))
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable internal fun AccentChoices(edit: () -> Unit) {
    val context = LocalContext.current
    val current = LocalAccent.current
    val colors = MaterialTheme.colorScheme
    val dark = LocalPocketDark.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("主题色", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        GlassTextButton(onClick = edit, modifier = Modifier.testTag("customAccent").semantics {
            stateDescription = if (current.preset == null) "已选，自定义 #${current.seed.hex()}" else "未选"
        }, colors = ButtonDefaults.textButtonColors(contentColor = colors.tertiary)) {
            Icon(painterResource(if (current.preset == null) R.drawable.ic_check else R.drawable.ic_palette), null, Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text("自定义")
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(16.dp))
        }
    }
    // Keep adjacent names distinct when two scaled characters nearly fill each cell.
    val cell = maxOf(48.dp, 24.dp * LocalDensity.current.fontScale + 12.dp)
    val columns = if (windowSizeDp().width - PageGutter * 2 - 24.dp < cell * 5) 3 else 5
    Column(Modifier.selectableGroup().fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        for (row in AccentPreset.entries.chunked(columns)) {
            Row(Modifier.fillMaxWidth(row.size.toFloat() / columns)) {
                for (preset in row) {
                    val selected = current.preset == preset
                    val tint = if (dark) preset.night else preset.day
                    Column(Modifier.weight(1f).testTag("accent:$preset").clip(MaterialTheme.shapes.medium)
                        .selectable(selected, role = Role.RadioButton) {
                            ThemePreference.writeAccent(context, current.copy(preset = preset))
                        }.heightIn(min = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(34.dp).then(if (selected) Modifier.border(2.dp, tint, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center) {
                            Box(Modifier.size(24.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                                if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp),
                                    tint = if (dark) NightColors.onPrimary else Color.White)
                            }
                        }
                        Text(preset.title, style = MaterialTheme.typography.labelMedium,
                            color = if (selected) colors.tertiary else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun String.isColorHex() = length == 6 && all { it in '0'..'9' || it in 'A'..'F' }

// Keep HSV independently of the text. A black or grey pick must not lose its hue,
// and incomplete hex input must survive recreation without changing the saved theme.
@Stable
internal class AccentDraft private constructor(initial: Hsv, text: String) {
    constructor(seed: Color) : this(seed.toHsv(), seed.hex())

    var hsv by mutableStateOf(initial)
        private set
    var hex by mutableStateOf(text)
        private set

    fun pick(hue: Float, saturation: Float, value: Float) {
        hsv = Hsv(hue, saturation, value)
        hex = Color.hsv(hue, saturation, value).hex()
    }

    fun enter(input: String) {
        // Leave one extra character visible for validation, even after a very large paste.
        hex = input.trim().removePrefix("#").take(7).uppercase()
        if (hex.isColorHex()) {
            val next = Color(hex.toInt(16) or 0xff000000.toInt()).toHsv()
            hsv = if (next.saturation == 0f) next.copy(hue = hsv.hue) else next
        }
    }

    companion object {
        val Saver = listSaver<AccentDraft, Any>(
            save = { listOf(it.hsv.hue, it.hsv.saturation, it.hsv.value, it.hex) },
            restore = { AccentDraft(Hsv(it[0] as Float, it[1] as Float, it[2] as Float), it[3] as String) }
        )
    }
}

@Composable internal fun rememberAccentDraft(): AccentDraft {
    val seed = LocalAccent.current.seed
    return rememberSaveable(saver = AccentDraft.Saver) { AccentDraft(seed) }
}

@Composable internal fun AccentEditor(draft: AccentDraft, close: () -> Unit) {
    val context = LocalContext.current
    val current = LocalAccent.current
    val (hue, saturation, value) = draft.hsv
    val valid = draft.hex.isColorHex()
    val stackSave = windowSizeDp().width < 148.dp + 110.dp * LocalDensity.current.fontScale
    val seed = Color.hsv(hue, saturation, value)
    val pair = remember(seed) { AccentPair.fromSeed(seed) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ColorPreview(pair, false, Modifier.weight(1f))
            ColorPreview(pair, true, Modifier.weight(1f))
        }
        ContentCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("日间颜色", style = MaterialTheme.typography.titleMedium)
                ColorPlane(hue, saturation, value) { s, v -> draft.pick(hue, s, v) }
                HueStrip(hue) { draft.pick(it, saturation, value) }
                OutlinedTextField(
                    value = draft.hex, onValueChange = draft::enter,
                    modifier = Modifier.fillMaxWidth().testTag("accentHex"), singleLine = true,
                    prefix = { Text("#") }, label = { Text("十六进制色值") },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    isError = !valid,
                    supportingText = if (valid) null else { { Text("请输入 6 位色值，例如 3864E9") } },
                    trailingIcon = {
                        Spacer(Modifier.size(24.dp).background(seed, CircleShape)
                            .border(1.dp, colors.outlineVariant.copy(alpha = .5f), CircleShape))
                    },
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        focus.clearFocus()
                        keyboard?.hide()
                    })
                )
                Text(if (pair.day == seed) "夜间颜色会根据日间颜色自动生成。"
                    else "所选颜色较浅，日间图标已自动加深。夜间颜色自动生成。",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassTextButton(onClick = {
                ThemePreference.writeAccent(context, current.copy(preset = AccentPreset.BLUE))
                close()
            }, modifier = Modifier.testTag("resetAccent")) { Text("恢复默认") }
            GlassTextButton(onClick = close, modifier = Modifier.testTag("cancelAccent")) { Text("取消") }
            GlassButton(onClick = {
                ThemePreference.writeAccent(context, AccentChoice(null, seed.toArgb()))
                close()
            }, enabled = valid, modifier = Modifier.testTag("saveAccent")
                .then(if (stackSave) Modifier.fillMaxWidth() else Modifier.widthIn(min = 104.dp)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (LocalPocketDark.current) pair.night else pair.dayAction,
                    contentColor = colors.onTertiary
                )) { Text("保存") }
        }
    }
}

@Composable private fun ColorPreview(pair: AccentPair, dark: Boolean, modifier: Modifier) {
    val colors = if (dark) NightColors else DayColors
    val ink = if (dark) pair.night else pair.day
    val label = if (dark) "夜间" else "日间"
    Surface(modifier.testTag(if (dark) "nightPreview" else "dayPreview"),
        shape = ContentCardShape, color = colors.surfaceContainerLow, contentColor = colors.onSurface) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(if (dark) R.drawable.ic_moon else R.drawable.ic_brightness), null,
                    Modifier.size(22.dp), tint = ink)
                Text(label, style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.ic_play), null, Modifier.size(22.dp), tint = ink)
                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(colors.surfaceContainerHighest)) {
                    Spacer(Modifier.fillMaxWidth(.62f).fillMaxHeight().background(ink, CircleShape))
                }
            }
            Text("#${ink.hex()}", style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = colors.onSurfaceVariant)
        }
    }
}

/** The drag is local to the palette. The page remains scrollable from either margin. */
private fun Modifier.pickColor(onPick: (Float, Float) -> Unit) = composed {
    val latest by rememberUpdatedState(onPick)
    val focus = LocalFocusManager.current
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            focus.clearFocus()
            fun pick(at: Offset) = latest((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f))
            pick(down.position)
            drag(down.id) { change ->
                change.consume()
                pick(change.position)
            }
        }
    }
}

private fun DrawScope.handle(position: Offset, fill: Color) {
    val r = 10.dp.toPx()
    drawCircle(Color.Black.copy(alpha = .42f), r, position, style = Stroke(4.dp.toPx()))
    drawCircle(fill, r, position)
    drawCircle(Color.White, r, position, style = Stroke(2.dp.toPx()))
}

@Composable private fun ColorPlane(hue: Float, saturation: Float, value: Float, onPick: (Float, Float) -> Unit) {
    val actions = listOf(
        CustomAccessibilityAction("增加饱和度") { onPick((saturation + .05f).coerceAtMost(1f), value); true },
        CustomAccessibilityAction("降低饱和度") { onPick((saturation - .05f).coerceAtLeast(0f), value); true },
        CustomAccessibilityAction("提高明度") { onPick(saturation, (value + .05f).coerceAtMost(1f)); true },
        CustomAccessibilityAction("降低明度") { onPick(saturation, (value - .05f).coerceAtLeast(0f)); true }
    )
    Spacer(Modifier.padding(top = 8.dp).fillMaxWidth().height(156.dp).testTag("colorPlane")
        .semantics {
            contentDescription = "取色盘"
            stateDescription = "饱和度 ${(saturation * 100).roundToInt()}%，明度 ${(value * 100).roundToInt()}%"
            customActions = actions
        }.focusable().pickColor { x, y -> onPick(x, 1f - y) }.drawWithCache {
            val tint = Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f)))
            val shade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
            val radius = CornerRadius(12.dp.toPx())
            onDrawBehind {
                drawRoundRect(tint, cornerRadius = radius)
                drawRoundRect(shade, cornerRadius = radius)
                handle(Offset(size.width * saturation, size.height * (1f - value)), Color.hsv(hue, saturation, value))
            }
        })
}

private val spectrum = (0..6).map { Color.hsv(it * 60f, 1f, 1f) }

@Composable private fun HueStrip(hue: Float, onPick: (Float) -> Unit) {
    Spacer(Modifier.fillMaxWidth().height(48.dp).testTag("hueStrip").semantics {
        contentDescription = "色相"
        stateDescription = "${hue.roundToInt()} 度"
        progressBarRangeInfo = ProgressBarRangeInfo(hue, 0f..360f)
        setProgress { onPick(it.coerceIn(0f, 360f)); true }
    }.focusable().pickColor { x, _ -> onPick(x * 360f) }.drawWithCache {
        val gradient = Brush.horizontalGradient(spectrum)
        val half = 7.dp.toPx()
        onDrawBehind {
            drawRoundRect(gradient, Offset(0f, center.y - half), Size(size.width, 2f * half), CornerRadius(half))
            handle(Offset(size.width * hue / 360f, center.y), Color.hsv(hue, 1f, 1f))
        }
    })
}

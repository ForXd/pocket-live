// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import android.animation.ValueAnimator
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun UpdateDialog(state: UiState, model: AppModel, updater: ApkUpdater = model.updater, close: () -> Unit) {
    val context = LocalContext.current
    val transfer by updater.state.collectAsStateWithLifecycle()
    val status = UpdateStatus(state, transfer)
    val scope = rememberCoroutineScope()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    // Dismissing the sheet leaves the download running. Only the initiating, visible sheet
    // may open the installer automatically, and only for the file the user requested.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingPermission by rememberSaveable { mutableStateOf<String?>(null) }
    var launching by remember { mutableStateOf(false) }
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        launching = false
    }
    fun install() {
        launching = true
        scope.launch {
            try {
                val intent = updater.installIntent()
                if (lifecycle == Lifecycle.State.RESUMED) installer.launch(intent) else launching = false
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                launching = false
                updater.message(if (e is ActivityNotFoundException) "设备没有可用的 APK 安装程序" else safeError(e))
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        launching = false
        if (context.packageManager.canRequestPackageInstalls()) pending = awaitingPermission
        else {
            updater.message("尚未允许安装。可点击“安装更新”再次授权，已下载的文件会保留。")
        }
        awaitingPermission = null
    }
    fun requestInstall() {
        if (launching) return
        updater.message(null)
        launching = true
        if (context.packageManager.canRequestPackageInstalls()) install()
        else try {
            awaitingPermission = status.download.release?.sha256
            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
        } catch (_: ActivityNotFoundException) {
            awaitingPermission = null
            launching = false
            updater.message("请在系统设置中允许此应用安装未知应用，然后返回安装")
        }
    }
    LaunchedEffect(transfer.phase, status.download.phase, lifecycle, pending) {
        if (transfer.phase == UpdatePhase.ERROR || transfer != status.download) pending = null
        if (status.download.phase == UpdatePhase.READY && pending != null && lifecycle == Lifecycle.State.RESUMED) {
            val matches = status.download.release?.sha256 == pending
            pending = null
            if (matches) requestInstall()
        }
    }
    UpdateSheet(status, launching, onCheck = { model.checkUpdates(true) },
        onDownload = { pending = it.sha256; updater.download(it) },
        onCancel = { pending = null; updater.cancel() },
        onInstall = ::requestInstall, onClose = { pending = null; close() })
}

@Composable
internal fun UpdateSheet(
    status: UpdateStatus, launching: Boolean, onCheck: () -> Unit, onDownload: (AppRelease) -> Unit,
    onCancel: () -> Unit, onInstall: () -> Unit, onClose: () -> Unit
) {
    val transfer = status.download
    val release = status.release
    val window = windowSizeDp()
    val scale = LocalDensity.current.fontScale
    val width = minOf(window.width, 640.dp) - PageGutter * 2
    val large = width < 252.dp * scale
    val compact = window.height < 510.dp * scale
    val short = window.height < 405.dp * scale
    val sideBySide = short && width >= 460.dp * scale
    val scrollActions = large && window.height < 300.dp * scale
    val showStatus = release == null || transfer.phase != UpdatePhase.IDLE || status.error != null || status.checking
    FrostedDialog(onClose) {
        val scroll = rememberScrollState()
        LaunchedEffect(transfer.phase, status.error) { if (compact) scroll.scrollTo(0) }
        val gap = if (short) ActionGap else 16.dp
        val body = Modifier.fillMaxWidth().padding(start = PageGutter, end = PageGutter, bottom = gap)
        Column(if (scrollActions) body.verticalScroll(scroll) else body,
            verticalArrangement = Arrangement.spacedBy(gap)) {
            // On phones only the release notes scroll. Short windows share the header row
            // with the progress meter and allow the header to scroll out with the notes.
            val details = if (compact && !scrollActions) Modifier.weight(1f, fill = false).verticalScroll(scroll)
                else Modifier
            Column(details, verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!large) UpdateGlyph(status, 48)
                    Column(Modifier.weight(1f)) {
                        Text("应用更新", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        Text("Pocket Live · ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (sideBySide && showStatus) Box(Modifier.weight(1.6f)) { TransferStatus(status, launching) }
                    PocketClose(onClose)
                }
                if (showStatus && !sideBySide) TransferStatus(status, launching)
                if (compact && release != null) ReleaseNotes(release)
            }
            if (!compact && release != null) {
                Box(Modifier.weight(1f, fill = false).verticalScroll(scroll)) { ReleaseNotes(release) }
            }
            UpdateActions(status, launching, large, onCheck, onDownload, onCancel, onInstall, onClose)
        }
    }
}

@Composable private fun ReleaseNotes(release: AppRelease) {
    val lines = remember(release.notes) {
        release.notes.lineSequence().map { it.trim().removePrefix("- ").removePrefix("* ") }
            .filter { it.isNotBlank() }.toList()
    }
    val accent = cinemaColors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("新版 ${release.version} · ${transferSize(release.bytes)}", style = MaterialTheme.typography.titleMedium)
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (lines.size > 1) Spacer(Modifier.padding(top = 9.dp).size(4.dp).background(accent.ice, CircleShape))
                Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable private fun UpdateActions(
    status: UpdateStatus, launching: Boolean, large: Boolean, onCheck: () -> Unit,
    onDownload: (AppRelease) -> Unit, onCancel: () -> Unit, onInstall: () -> Unit, onClose: () -> Unit
) {
    val phase = status.download.phase
    val release = status.release
    val ready = phase == UpdatePhase.READY
    val checking = status.checking
    val busy = status.download.busy
    val secondary = release != null && phase != UpdatePhase.VERIFYING
    val primary = when {
        busy -> "收起"
        ready -> "安装更新"
        phase == UpdatePhase.ERROR -> "重新下载"
        release != null -> "下载并安装"
        checking -> "收起"
        status.checked || status.error != null -> "重新检查"
        else -> "检查更新"
    }
    @Composable fun Secondary(modifier: Modifier = Modifier) {
        if (secondary) GlassTextButton(
            onClick = if (busy) onCancel else onCheck, enabled = !checking && !launching, modifier = modifier
        ) { Text(if (busy) "取消下载" else "重新检查") }
    }
    @Composable fun Primary(modifier: Modifier) {
        GlassButton(
            onClick = {
                when {
                    busy || (checking && release == null) -> onClose()
                    ready -> onInstall()
                    release != null -> onDownload(release)
                    else -> onCheck()
                }
            },
            enabled = !launching && (!checking || ready || release == null),
            colors = if (busy || release == null) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(),
            modifier = modifier
        ) {
            if (launching) PocketLoading(compact = true, color = MaterialTheme.colorScheme.onSurface)
            else Text(primary)
        }
    }
    if (large) Column(verticalArrangement = Arrangement.spacedBy(ActionGap)) {
        Secondary(Modifier.fillMaxWidth())
        Primary(Modifier.fillMaxWidth())
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Secondary()
        Primary(Modifier.weight(1f))
    }
}

@Composable private fun TransferStatus(status: UpdateStatus, launching: Boolean) {
    val transfer = status.download
    val downloading = transfer.phase == UpdatePhase.DOWNLOADING
    val connected = transfer.received > 0
    val error = status.error
    var waiting by remember(transfer.received, transfer.phase) { mutableStateOf(false) }
    if (downloading) LaunchedEffect(transfer.received) {
        delay(4_000)
        waiting = true
    }
    val title = when {
        error != null -> error
        launching -> "正在打开安装程序…"
        waiting -> "等待网络…"
        downloading -> if (connected) "正在下载" else "正在连接…"
        transfer.phase == UpdatePhase.VERIFYING -> "正在校验安装包和签名…"
        status.checking -> "正在检查新版…"
        transfer.phase == UpdatePhase.READY -> "安装包已就绪"
        status.checked -> "已是最新正式版"
        else -> "检查是否有新版本"
    }
    val tones = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("updateStatus"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ActionGap),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleSmall,
                color = if (error != null) tones.error else tones.onSurface)
            if (downloading && connected) Text("${transfer.percent}%", Modifier.semantics { hideFromAccessibility() },
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), color = cinemaColors.ice)
        }
        if (transfer.busy || transfer.phase == UpdatePhase.READY && error == null) {
            TransferProgress(Modifier.height(6.dp).testTag("updateProgress").semantics {
                contentDescription = "安装包下载进度"
                if (connected) stateDescription = "${transfer.percent}%"
            },
                if (connected) transfer.fraction else null)
            if (downloading) {
                val style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${transferSize(transfer.received)} / ${transferSize(checkNotNull(transfer.release).bytes)}",
                        Modifier.padding(end = 8.dp), style = style, color = tones.onSurfaceVariant)
                    if (connected && !waiting && transfer.bytesPerSecond != null) {
                        Text("${transferSize(transfer.bytesPerSecond)}/s", style = style, color = tones.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** The Settings tile becomes a ring while a transfer is active. Only an unknown wait spins. */
@Composable internal fun UpdateGlyph(status: UpdateStatus, size: Int = 36) {
    val transfer = status.download
    val ready = transfer.phase == UpdatePhase.READY
    val pending = status.checking || transfer.phase == UpdatePhase.VERIFYING ||
        (transfer.phase == UpdatePhase.DOWNLOADING && transfer.received == 0L)
    val icon = when {
        status.error != null -> R.drawable.ic_alert
        status.checking -> R.drawable.ic_refresh
        ready -> R.drawable.ic_check
        transfer.phase == UpdatePhase.VERIFYING -> R.drawable.ic_rules
        status.release == null && status.checked -> R.drawable.ic_check
        else -> R.drawable.ic_download
    }
    val palette = cinemaColors
    val tint = when (icon) {
        R.drawable.ic_alert -> MaterialTheme.colorScheme.error
        R.drawable.ic_check, R.drawable.ic_rules -> palette.apricot
        else -> palette.ice
    }
    val motion = ValueAnimator.areAnimatorsEnabled()
    val progress = if (transfer.busy && !pending && motion)
        animateFloatAsState(transfer.fraction, tween(180, easing = LinearOutSlowInEasing), label = "downloadRing") else null
    val check = if (motion) animateFloatAsState(if (icon == R.drawable.ic_check) 1f else 0f,
        tween(230, delayMillis = 40, easing = LinearOutSlowInEasing), label = "updateCheck") else null
    val spin = if (pending && motion) rememberInfiniteTransition(label = "updateWait")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(1250, easing = LinearEasing)), label = "updateAngle") else null
    val tile = Modifier.size(size.dp)
    val face = if (size == 36 && !pending && !transfer.busy) tile.libraryGlyphBackground(tint)
        else tile.background(lerp(MaterialTheme.colorScheme.surfaceContainerLow, tint, .13f), CircleShape)
    Box(face.drawWithCache {
        val ring = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        val radius = this.size.minDimension / 2 - ring.width / 2
        val origin = Offset(ring.width / 2, ring.width / 2)
        val bounds = androidx.compose.ui.geometry.Size(radius * 2, radius * 2)
        val light = Brush.linearGradient(palette.tabIndicator)
        onDrawBehind {
            if (pending || transfer.busy) {
                drawCircle(tint.copy(alpha = .15f), radius, style = ring)
                drawArc(light, (spin?.value ?: 0f) - 90f,
                    if (pending) 100f else 360f * minOf(transfer.fraction, progress?.value ?: transfer.fraction),
                    false, origin, bounds, style = ring)
            }
        }
    }.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        @Composable fun Glyph(drawable: Int) {
            val mark = if (drawable == R.drawable.ic_check && drawable == icon && check != null)
                Modifier.drawWithContent {
                    clipRect(right = this.size.width * check.value) { this@drawWithContent.drawContent() }
                } else Modifier
            Icon(painterResource(drawable), null, Modifier.size(if (size > 36) 24.dp else 20.dp).then(mark), tint = tint)
        }
        if (motion) AnimatedContent(icon, transitionSpec = {
            (fadeIn(tween(160)) + scaleIn(tween(240), initialScale = .72f)) togetherWith
                (fadeOut(tween(100)) + scaleOut(tween(120), targetScale = .82f))
        }, label = "updateStep") { Glyph(it) }
        else Glyph(icon)
    }
}

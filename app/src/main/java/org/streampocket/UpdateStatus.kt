// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

/** Both the settings row and the sheet describe the same package, including after a restart. */
internal class UpdateStatus(state: UiState, transfer: UpdateTransfer) {
    private val latest = state.appRelease
    private val cached = transfer.release
    private val replaced = !transfer.busy && latest != null && cached != null &&
        (AppUpdates.newer(latest.version, cached.version) ||
            (latest.version == cached.version && latest.sha256 != null && latest.sha256 != cached.sha256))
    val download = if (replaced) UpdateTransfer() else transfer
    val verifiedDigest = if (download.phase == UpdatePhase.READY) download.release?.sha256 else null
    val release = when {
        download.busy -> cached
        download.phase == UpdatePhase.READY && latest?.version != cached?.version -> cached
        else -> latest ?: cached
    }
    val checking = state.updateChecking && !download.busy
    val checked = state.updateChecked
    val error = when {
        download.busy -> null
        checking -> null
        download.phase == UpdatePhase.READY -> download.error
        state.updateError != null -> "检查失败：${state.updateError}"
        else -> download.error
    }
    val summary: String get() = when {
        download.phase == UpdatePhase.DOWNLOADING -> if (download.received == 0L) "正在连接…" else "正在下载 · ${download.percent}%"
        download.phase == UpdatePhase.VERIFYING -> "正在校验安装包"
        checking -> "正在检查更新…"
        download.phase == UpdatePhase.READY -> "可安装更新"
        download.phase == UpdatePhase.ERROR -> "下载未完成"
        error != null -> "检查失败"
        release != null -> "新版 ${release.version}"
        else -> "当前版本 ${BuildConfig.VERSION_NAME}"
    }
}

// The release budget is decimal MB. Use integer arithmetic so rounding never promises a full file.
internal fun transferSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> "${bytes / 1_000_000}.${(bytes / 10_000 % 100).toString().padStart(2, '0')} MB"
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}

// SPDX-License-Identifier: AGPL-3.0-or-later
package org.streampocket

import org.junit.Assert.*
import org.junit.Test

class UpdateStatusTest {
    private val release = AppRelease("1.0.0", "", "", "修复播放问题", 3_100_000, "a".repeat(64))

    @Test fun reportsFirstAndFinalBytesAndLimitsIntermediateRecompositions() {
        val meter = DownloadMeter(release)
        val first = meter.record(128, 20)!!
        assertNull(first.bytesPerSecond)
        assertEquals(128L, first.received)
        assertNull(meter.record(256, 119))
        assertEquals(512L, meter.record(512, 120)!!.received)
        val slow = meter.record(928, 820)!!
        assertEquals(0, slow.percent)
        assertEquals(1_000L, slow.bytesPerSecond)
        assertEquals(100, meter.record(release.bytes, 821)!!.percent)
    }

    @Test fun percentNeverRoundsUpAndByteUnitsAreDecimal() {
        val transfer = UpdateTransfer(UpdatePhase.DOWNLOADING, release, release.bytes - 1)
        assertEquals(99, transfer.percent)
        assertTrue(transfer.fraction < 1f)
        assertEquals("3.09 MB", transferSize(transfer.received))
        assertEquals("3.10 MB", transferSize(release.bytes))
        assertEquals("123 KB", transferSize(123_456))
        assertEquals("0 B", transferSize(0))
        assertEquals(1f, transfer.copy(received = 3_500_000).fraction, 0f)
    }

    @Test fun activeTransferAlwaysDescribesTheFileActuallyDownloading() {
        val later = release.copy(version = "1.0.1")
        val state = UiState(appRelease = later, updateChecking = true, updateError = "连接失败")
        val download = UpdateTransfer(UpdatePhase.DOWNLOADING, release, 1_550_000)
        val status = UpdateStatus(state, download)
        assertEquals(release, status.release)
        assertEquals("正在下载 · 50%", status.summary)
        assertFalse(status.checking)
        assertNull(status.error)
        assertEquals("正在校验安装包", UpdateStatus(state, download.copy(phase = UpdatePhase.VERIFYING)).summary)
    }

    @Test fun newerReleaseCannotReuseTheInstallButtonOrAnOldError() {
        val ready = UpdateTransfer(UpdatePhase.READY, release, release.bytes)
        val failed = UpdateTransfer(UpdatePhase.ERROR, release, error = "签名不符")
        for (new in listOf(release.copy(version = "1.1.0"), release.copy(sha256 = "b".repeat(64)))) {
            val state = UiState(appRelease = new)
            assertEquals(UpdatePhase.IDLE, UpdateStatus(state, ready).download.phase)
            assertNull(UpdateStatus(state, ready).verifiedDigest)
            assertEquals(new, UpdateStatus(state, ready).release)
            assertNull(UpdateStatus(state, failed).error)
        }
    }

    @Test fun installerIdentityDependsOnVerificationAndNeverOnProgressSamples() {
        val state = UiState(appRelease = release)
        val meter = DownloadMeter(release)
        for (sample in listOf(UpdateTransfer(UpdatePhase.DOWNLOADING, release),
            meter.record(8_538, 10)!!, meter.record(release.bytes, 20)!!,
            UpdateTransfer(UpdatePhase.VERIFYING, release, release.bytes),
            UpdateTransfer(UpdatePhase.ERROR, release, error = "校验失败"))) {
            assertNull(UpdateStatus(state, sample).verifiedDigest)
        }
        val ready = UpdateTransfer(UpdatePhase.READY, release, release.bytes)
        assertEquals(release.sha256, UpdateStatus(state, ready).verifiedDigest)
    }

    @Test fun restorePreservesVerifiedPackageAndCanRecoverNotesFromTheSameRelease() {
        val ready = UpdateTransfer(UpdatePhase.READY, release.copy(notes = ""), release.bytes)
        val offline = UpdateStatus(UiState(updateError = "网络不可用"), ready)
        assertEquals("可安装更新", offline.summary)
        assertNull(offline.error)
        val status = UpdateStatus(UiState(appRelease = release), ready)
        assertEquals(release.notes, status.release?.notes)
        assertEquals(UpdatePhase.READY, status.download.phase)
    }
}

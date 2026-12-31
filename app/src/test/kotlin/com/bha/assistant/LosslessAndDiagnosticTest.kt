package com.bha.assistant

import com.bha.assistant.bluetooth.AuditItemStatus
import com.bha.assistant.bluetooth.LosslessAuditEngine
import com.bha.assistant.data.model.ActiveAudioTrack
import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.BluetoothDeviceSummary
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.SpatializerStatus
import com.bha.assistant.data.model.TriBatteryInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LosslessAndDiagnosticTest {

    @Test
    fun losslessAuditEngine_scoresBitPerfectHigherThanSrcMismatchWithSpatializer() {
        val device = BluetoothDeviceSummary(
            name = "Sony WH-1000XM5",
            address = "AA:BB:CC:DD:EE:FF",
            batteryLevel = 85,
            mediaVolumePercent = 96,
            isCdmAssociated = true,
            isBonded = true,
            triBattery = TriBatteryInfo(leftPercent = 90, rightPercent = 85, casePercent = 70)
        )
        assertTrue(device.triBattery.hasTriDetail)

        val idealSnap = BluetoothAudioSnapshot(
            connectionState = ConnectionState.CONNECTED,
            device = device,
            activeCodec = ActiveCodecInfo(
                codecType = 4,
                codecName = "LDAC",
                sampleRate = 0x08, // 96 kHz
                bitsPerSample = 0x04, // 32 bit
                channelMode = 0x02,
                codecSpecific1 = 1000L,
                qualityLabel = "音质优先 (990 kbps)",
                bitrateLabel = "990 kbps",
                isMeasuredBitrate = true
            ),
            sourceTracks = listOf(
                ActiveAudioTrack(
                    sampleRateHz = 96_000,
                    packageName = "com.tencent.qqmusic",
                    appName = "QQ音乐",
                    isPlaying = true,
                    isAudible = true
                )
            ),
            sourceSampleRateHz = 96_000,
            hasDumpPermission = true,
            spatializerStatus = SpatializerStatus(isSupported = true, isAvailable = true, isEnabled = false)
        )

        val idealReport = LosslessAuditEngine.audit(idealSnap, AudioFxSettings())
        assertTrue("理想直出链路得分应 >= 95: ${idealReport.scorePercent}", idealReport.scorePercent >= 95)
        assertTrue(idealReport.playerAdvice.contains("QQ音乐"))
        assertTrue(idealReport.checks.any { it.title.contains("SRC") && it.status == AuditItemStatus.PASS })

        val degradedSnap = idealSnap.copy(
            activeCodec = idealSnap.activeCodec?.copy(codecName = "AAC", sampleRate = 0x02, bitrateLabel = "256 kbps"),
            spatializerStatus = SpatializerStatus(isSupported = true, isAvailable = true, isEnabled = true)
        )
        val degradedReport = LosslessAuditEngine.audit(degradedSnap, AudioFxSettings(eqEnabled = true))
        assertTrue("有损 + SRC + 空间音频下分数应显著降低", degradedReport.scorePercent < idealReport.scorePercent - 30)
        assertFalse(degradedReport.checks.none { it.status == AuditItemStatus.WARN })
    }
}

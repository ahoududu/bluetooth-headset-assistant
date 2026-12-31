package com.bha.assistant

import com.bha.assistant.audio.AcousticLoopbackAnalyzer
import com.bha.assistant.audio.PeqEngine
import com.bha.assistant.bluetooth.BleAdvertisementBatteryParser
import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.PresetSharePayload
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.bluetooth.LosslessAuditEngine
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.service.HearingDoseAndProfileTracker
import com.bha.assistant.util.QrCodeGenerator
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class NewCapabilitiesUnitTest {

    @Test
    fun acousticLoopbackAnalyzer_detectsCleanThdDistortedThdAndCrosstalk() {
        val sr = 48_000
        val n = 4096
        val pure = FloatArray(n) { i ->
            (0.5 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat()
        }
        val pureRes = AcousticLoopbackAnalyzer.analyzeThdAndHarmonics(pure, sr, 1000.0)
        assertTrue("Clean sine THD should be <0.25%, got ${pureRes.thdPercent}", pureRes.thdPercent < 0.25f)
        assertTrue(pureRes.sinadDb > 30f)

        // 加入 -20dB 的二次谐波 (2kHz) 与三次谐波 (3kHz)
        val distorted = FloatArray(n) { i ->
            (0.5 * sin(2.0 * PI * 1000.0 * i / sr) +
                0.05 * sin(2.0 * PI * 2000.0 * i / sr) +
                0.03 * sin(2.0 * PI * 3000.0 * i / sr)).toFloat()
        }
        val distRes = AcousticLoopbackAnalyzer.analyzeThdAndHarmonics(distorted, sr, 1000.0)
        assertTrue("Distorted THD expected ~11.6%, got ${distRes.thdPercent}", distRes.thdPercent in 8f..16f)

        val target = FloatArray(2048) { i -> (0.6 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat() }
        val leak = FloatArray(2048) { i -> (0.006 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat() }
        val xtalk = AcousticLoopbackAnalyzer.analyzeCrosstalkDb(target, leak, sr, 1000.0)
        assertTrue("Separation expected ~40dB, got ${xtalk.separationDb}", xtalk.separationDb in 37f..43f)
    }

    @Test
    fun bleAdvertisementBatteryParser_parsesAppleAndFastPairFrames() {
        // Apple Proximity Pairing (0x07, len 0x19, byte5=0x20 flipped=false, byte6=0x87 -> L=70% R=80%, byte7=0x09 -> Case=90%)
        val appleBytes = byteArrayOf(
            0x07, 0x19, 0x01, 0x02, 0x03, 0x20, 0x87.toByte(), 0x09, 0x00
        )
        val appleTri = BleAdvertisementBatteryParser.parseAppleContinuityBattery(appleBytes)
        assertNotNull(appleTri)
        assertEquals(70, appleTri!!.leftPercent)
        assertEquals(80, appleTri.rightPercent)
        assertEquals(90, appleTri.casePercent)

        // Google Fast Pair battery block (type=0x3, length=3 -> header=0x33, values: 85, 92, 60)
        val fpBytes = byteArrayOf(0x33, 85, 92, 60)
        val fpTri = BleAdvertisementBatteryParser.parseFastPairBattery(fpBytes)
        assertNotNull(fpTri)
        assertEquals(85, fpTri!!.leftPercent)
        assertEquals(92, fpTri.rightPercent)
        assertEquals(60, fpTri.casePercent)

        assertNull(BleAdvertisementBatteryParser.parseAppleContinuityBattery(byteArrayOf(0x01, 0x02)))
        assertEquals(33, WidgetVisualizerStyle.entries.size)
        assertEquals(33, VisualizerWidgetType.entries.size)
    }

    @Test
    fun hearingDoseAndDeviceHistory_accumulateAccuratelyAcrossDaysAndSamples() {
        val t1 = 1_700_000_000_000L
        val dose1 = HearingDoseAndProfileTracker.accumulateHearingDose(
            existing = null,
            volumePercent = 85, // ~94.5 dB SPL
            elapsedSeconds = 60f,
            nowMs = t1
        )
        assertTrue(dose1.cumulativeDosePercent > 1f)
        assertTrue(dose1.highMinutes >= 0.99f)

        val nextDayMs = t1 + 36L * 3600L * 1000L
        val doseReset = HearingDoseAndProfileTracker.accumulateHearingDose(
            existing = dose1,
            volumePercent = 40, // safe
            elapsedSeconds = 60f,
            nowMs = nextDayMs
        )
        assertEquals(0f, doseReset.cumulativeDosePercent, 0.01f)
        assertTrue(doseReset.safeMinutes >= 0.99f)

        val codec = ActiveCodecInfo(
            codecType = 4,
            codecName = "LDAC",
            sampleRate = 96_000,
            bitsPerSample = 32,
            channelMode = 1,
            codecSpecific1 = 1000L,
            qualityLabel = "990kbps",
            bitrateLabel = "990 kbps",
            isMeasuredBitrate = false
        )
        val h1 = HearingDoseAndProfileTracker.recordDeviceQualitySample(
            existingList = emptyList(),
            mac = "AA:BB:CC:DD:EE:FF",
            deviceName = "WH-1000XM5",
            activeCodec = codec,
            rssiDbm = -58,
            downgradeCountDelta = 1,
            addConnectedMinutes = 10,
            nowMs = t1
        )
        val h2 = HearingDoseAndProfileTracker.recordDeviceQualitySample(
            existingList = h1,
            mac = "AA:BB:CC:DD:EE:FF",
            deviceName = "WH-1000XM5",
            activeCodec = codec,
            rssiDbm = -72,
            downgradeCountDelta = 0,
            addConnectedMinutes = 5,
            nowMs = t1 + 60_000L
        )
        assertEquals(1, h2.size)
        assertEquals(15, h2[0].totalConnectedMinutes)
        assertEquals(-72, h2[0].minRssiDbm)
        assertEquals(-65.0f, h2[0].avgRssiDbm!!, 0.1f)
        assertEquals(1, h2[0].downgradeCount)
    }

    @Test
    fun crossfeedContourAndPresetShareJson_roundTripCleanly() {
        val fx = AudioFxSettings(crossfeedEnabled = true, crossfeedLevel = 0.6f, crossfeedCutoffHz = 700)
        val (left, right) = PeqEngine.evaluateCompositeBodeCurve(fx, listOf(50.0, 700.0, 3200.0, 14000.0))
        assertTrue(left[0] > 0.5f)
        assertTrue(left[2] < 0f)
        assertEquals(left, right)

        val share = PresetSharePayload(
            name = "书房大屏专案",
            description = "含克拉尼驻波",
            modules = listOf(
                VisualizerModuleConfig(
                    id = "s1",
                    type = VisualizerWidgetType.CHLADNI_RESONANCE,
                    title = "克拉尼驻波"
                )
            ),
            crossfeedEnabled = true
        )
        val json = Json { encodeDefaults = false }
        val encoded = json.encodeToString(PresetSharePayload.serializer(), share)
        val decoded = json.decodeFromString(PresetSharePayload.serializer(), encoded)
        assertEquals("书房大屏专案", decoded.name)
        assertEquals(VisualizerWidgetType.CHLADNI_RESONANCE, decoded.modules.first().type)
        assertEquals(true, decoded.crossfeedEnabled)

        // 验证 LosslessAuditEngine 正确识别 Crossfeed 介入，以及 QR 容量校验不再静默截断超长载荷
        val report = LosslessAuditEngine.audit(
            snapshot = BluetoothAudioSnapshot(audioFxEngineName = "DynamicsProcessing (Crossfeed)"),
            audioFx = fx
        )
        assertTrue(report.checks.any { it.title.contains("AudioFX") && it.summary.contains("Crossfeed") })

        val shortUrl = "http://192.168.1.25:49188/api/preset/share/latest"
        assertTrue(QrCodeGenerator.canEncode(shortUrl))
        val qr = QrCodeGenerator.encodeMatrix(shortUrl)
        assertTrue(qr.size >= 25)
        // 验证第 2 份格式信息暗块 (n - 8, 8) 永远为 true，未被 bits[7] 误写损坏
        assertTrue(qr[qr.size - 8][8])

        assertFalse(QrCodeGenerator.canEncode(encoded))
        val failedOverLimit = runCatching { QrCodeGenerator.encodeMatrix(encoded) }
        assertTrue(failedOverLimit.isFailure)

        // 验证 FramePad 同款 uiScale 全局缩放边界收敛与 NaN/Infinite 安全回退
        assertEquals(1.0f, com.bha.assistant.data.model.GlobalSettings().uiScale, 0.001f)
        assertEquals(
            com.bha.assistant.data.model.GlobalSettings.MIN_UI_SCALE,
            com.bha.assistant.data.model.GlobalSettings(uiScale = 0.1f).sanitized().uiScale,
            0.001f
        )
        assertEquals(
            com.bha.assistant.data.model.GlobalSettings.MAX_UI_SCALE,
            com.bha.assistant.data.model.GlobalSettings(uiScale = 3.0f).sanitized().uiScale,
            0.001f
        )
        assertEquals(
            1.0f,
            com.bha.assistant.data.model.GlobalSettings(uiScale = Float.NaN).sanitized().uiScale,
            0.001f
        )
    }
}

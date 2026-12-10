package com.bha.assistant

import android.media.AudioFormat
import com.bha.assistant.audio.AudioFxManager
import com.bha.assistant.audio.TestSignalType
import com.bha.assistant.audio.TestToneGenerator
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.CodecCapability
import com.bha.assistant.data.model.CodecPresetRequest
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.receiver.ExternalCommandReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioLabAndDiagnosticsTest {

    @Test
    fun audioFxManager_resolvesPresetsAndEarProtectionSteps() {
        val harman = AudioFxManager.resolveBandsForPreset(EqPreset.HARMAN, listOf(0f))
        assertEquals(listOf(3.5f, 1.5f, -0.5f, 2.0f, 3.0f), harman)

        val customClamped = AudioFxManager.resolveBandsForPreset(
            EqPreset.CUSTOM,
            listOf(18f, -20f, 2.5f)
        )
        assertEquals(listOf(12f, -12f, 2.5f, 0f, 0f), customClamped)

        assertNull(
            AudioFxManager.resolveSafeConnectionVolume(
                currentVolumePercent = 85,
                earProtectionEnabled = false,
                maxSafeVolumePercent = 55,
                ruleTargetVolumePercent = null
            )
        )
        assertEquals(
            55,
            AudioFxManager.resolveSafeConnectionVolume(
                currentVolumePercent = 85,
                earProtectionEnabled = true,
                maxSafeVolumePercent = 55,
                ruleTargetVolumePercent = null
            )
        )
        assertEquals(
            50,
            AudioFxManager.resolveSafeConnectionVolume(
                currentVolumePercent = 30,
                earProtectionEnabled = true,
                maxSafeVolumePercent = 50,
                ruleTargetVolumePercent = 80
            )
        )

        val ramp = AudioFxManager.computeSmoothVolumeSteps(fromPercent = 85, toPercent = 45, stepCount = 4)
        assertEquals(listOf(75, 65, 55, 45), ramp)
    }

    @Test
    fun negotiationAudit_detectsExactMatchAndFirmwareDowngrade() {
        val caps = listOf(
            CodecCapability(
                codecType = 15,
                codecName = "LHDC V5",
                sampleRates = listOf(CodecConstants.SAMPLE_RATE_96000, CodecConstants.SAMPLE_RATE_192000),
                bitsPerSample = listOf(CodecConstants.BITS_PER_SAMPLE_24),
                channelModes = listOf(CodecConstants.CHANNEL_MODE_STEREO),
                rawSampleRateMask = 0x28,
                rawBitsPerSampleMask = 0x2,
                rawChannelModeMask = 0x2
            )
        )
        val req = CodecPresetRequest(
            codecType = 15,
            sampleRate = CodecConstants.SAMPLE_RATE_192000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = 3L or CodecConstants.LHDC_QUALITY_FLAG
        )
        val exactActual = ActiveCodecInfo(
            codecType = 15,
            codecName = "LHDC V5",
            sampleRate = CodecConstants.SAMPLE_RATE_192000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = 0x3088003L,
            qualityLabel = null,
            bitrateLabel = null,
            isMeasuredBitrate = true
        )
        val okRecord = CodecTranslator.evaluateNegotiationOutcome(
            requested = req,
            actual = exactActual,
            deviceCodecs = caps,
            triggerSource = "手动切换",
            timestampMs = 1000L
        )
        assertFalse(okRecord.isDowngradedOrFallback)
        assertEquals("完全生效", okRecord.note)

        val downgradedActual = exactActual.copy(
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            codecSpecific1 = 0x3088004L
        )
        val downgradedRecord = CodecTranslator.evaluateNegotiationOutcome(
            requested = req,
            actual = downgradedActual,
            deviceCodecs = caps,
            triggerSource = "自动规则",
            timestampMs = 2000L
        )
        assertTrue(downgradedRecord.isDowngradedOrFallback)
        assertTrue(downgradedRecord.note.contains("采样率变更"))
        assertTrue(downgradedRecord.note.contains("质量档位"))
    }

    @Test
    fun testToneGenerator_producesIsolatedChannelsOutOfPhaseAndHighResSignals() {
        val leftOnly = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.CHANNEL_LEFT,
            sampleRateHz = 192_000,
            frameCount = 512,
            gain = 0.4f
        )
        assertEquals(1024, leftOnly.size)
        var maxLeft = 0f
        for (i in 0 until 512) {
            maxLeft = maxOf(maxLeft, abs(leftOnly[i * 2]))
            assertEquals(0f, leftOnly[i * 2 + 1], 0.0001f)
        }
        assertTrue(maxLeft > 0.3f)

        val rightOnly = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.CHANNEL_RIGHT,
            sampleRateHz = 96_000,
            frameCount = 512,
            gain = 0.4f
        )
        var maxRight = 0f
        for (i in 0 until 512) {
            assertEquals(0f, rightOnly[i * 2], 0.0001f)
            maxRight = maxOf(maxRight, abs(rightOnly[i * 2 + 1]))
        }
        assertTrue(maxRight > 0.3f)

        val antiPhase = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.OUT_OF_PHASE,
            sampleRateHz = 48_000,
            frameCount = 256,
            gain = 0.3f
        )
        for (i in 0 until 256) {
            assertEquals(-antiPhase[i * 2], antiPhase[i * 2 + 1], 0.0001f)
        }

        val pink = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.PINK_NOISE,
            sampleRateHz = 48_000,
            frameCount = 512,
            gain = 0.35f
        )
        assertTrue(pink.all { it in -1f..1f })
        assertTrue(pink.any { abs(it) > 0.02f })
    }

    @Test
    fun externalCommandReceiver_parsesPresetsAndEqCaseInsensitively() {
        assertEquals(CodecQuickPreset.HI_RES, ExternalCommandReceiver.parsePreset("hi_res"))
        assertEquals(CodecQuickPreset.LOW_LATENCY, ExternalCommandReceiver.parsePreset(" LOW_LATENCY "))
        assertNull(ExternalCommandReceiver.parsePreset("UNKNOWN"))

        assertEquals(EqPreset.HARMAN, ExternalCommandReceiver.parseEqPreset("harman"))
        assertEquals(EqPreset.BASS_BOOST, ExternalCommandReceiver.parseEqPreset("BASS_BOOST"))
        assertNull(ExternalCommandReceiver.parseEqPreset(null))
    }

    @Test
    fun audioFxBandInterpolation_interpolatesMultiBandCentersCleanly() {
        val bassCurve = listOf(6.0f, 3.0f, 0.0f, -2.0f, 2.0f)
        assertEquals(6.0f, AudioFxManager.interpolateBandGainDb(31f, bassCurve), 0.001f)
        assertEquals(6.0f, AudioFxManager.interpolateBandGainDb(60f, bassCurve), 0.001f)
        assertEquals(3.0f, AudioFxManager.interpolateBandGainDb(230f, bassCurve), 0.001f)
        val mid60to230 = AudioFxManager.interpolateBandGainDb(117.47f, bassCurve)
        assertTrue(mid60to230 in 4.0f..5.0f)
        assertEquals(2.0f, AudioFxManager.interpolateBandGainDb(18000f, bassCurve), 0.001f)
    }

    @Test
    fun testToneGenerator_alignsBuffersFor24BitFloat16BitAndMaintainsSweepPhaseContinuity() {
        val b16 = TestToneGenerator.alignStereoBufferBytes(AudioFormat.ENCODING_PCM_16BIT, 1234)
        assertEquals(0, b16 % 4)
        assertTrue(b16 >= 4096 * 2)

        val b24 = TestToneGenerator.alignStereoBufferBytes(AudioFormat.ENCODING_PCM_24BIT_PACKED, 4096)
        assertEquals(0, b24 % 6)
        assertTrue(b24 >= 6 * 1024 * 2)

        val bFloat = TestToneGenerator.alignStereoBufferBytes(AudioFormat.ENCODING_PCM_FLOAT, -2)
        assertEquals(0, bFloat % 8)
        assertTrue(bFloat >= 8 * 1024 * 2)

        val sineState = TestToneGenerator.SynthesisState()
        val chunk1 = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.SINE_1KHZ,
            sampleRateHz = 48_000,
            frameCount = 240,
            gain = 0.5f,
            state = sineState
        )
        val chunk2 = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.SINE_1KHZ,
            sampleRateHz = 48_000,
            frameCount = 240,
            gain = 0.5f,
            state = sineState
        )
        // 48kHz / 1kHz = 48 采样每周期，连续分块边界不应出现跃变尖刺
        val boundaryDiff = abs(chunk2[0] - chunk1[chunk1.size - 2])
        assertTrue(boundaryDiff < 0.08f)

        val s440 = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.SINE_440HZ,
            sampleRateHz = 44_100,
            frameCount = 512,
            gain = 0.4f
        )
        assertEquals(1024, s440.size)
        assertEquals(s440[10], s440[11], 0.0001f)

        val sweep = TestToneGenerator.generateStereoSamples(
            type = TestSignalType.LOG_SWEEP,
            sampleRateHz = 96_000,
            frameCount = 1024,
            gain = 0.35f
        )
        assertEquals(2048, sweep.size)
        assertTrue(sweep.all { it in -1f..1f })
        assertTrue(sweep.any { abs(it) > 0.25f })
    }

    @Test
    fun proAudioTuningAndSpatial51Generator_workAccurately() {
        // 12 套预设均具备完整的 5 段与 10 段曲线
        assertEquals(12, EqPreset.entries.size)
        assertTrue(EqPreset.entries.all { it.bandsDb.size == 5 && it.bands10Db.size == 10 })

        // 旧版 5 段自定义配置自动插值升维至 10 段
        val legacyCustom = AudioFxSettings(
            eqEnabled = true,
            eqPreset = EqPreset.CUSTOM,
            customBandsDb = listOf(6f, 2f, 0f, -2f, 4f),
            customBands10Db = emptyList()
        )
        val resolved10 = AudioFxManager.resolveBands10ForSettings(legacyCustom)
        assertEquals(10, resolved10.size)
        assertEquals(6f, resolved10[0], 0.001f) // 31Hz <= 60Hz -> 6dB
        assertTrue(resolved10[1] in 5.8f..6.0f) // 62Hz 接近 60Hz 锚点

        // 10 段对数频率插值
        val curve10 = EqPreset.ACG_ENERGETIC.bands10Db
        assertEquals(curve10[5], AudioFxManager.interpolateBandGain10Db(1000f, curve10), 0.001f)
        assertEquals(curve10[9], AudioFxManager.interpolateBandGain10Db(18000f, curve10), 0.001f)

        // 前级与声道平衡衰减策略：不超前级上限，偏右时压低左声道
        val (lRight, rRight) = AudioFxManager.computeChannelInputGainsDb(preAmpDb = -2f, channelBalanceDb = 3f)
        assertEquals(-5f, lRight, 0.001f)
        assertEquals(-2f, rRight, 0.001f)

        val (lLeft, rLeft) = AudioFxManager.computeChannelInputGainsDb(preAmpDb = 0f, channelBalanceDb = -4f)
        assertEquals(0f, lLeft, 0.001f)
        assertEquals(-4f, rLeft, 0.001f)

        // 验证 5.1 头部追踪锚点测试音仅激励前中置 FC 声道（索引 2），其余 FL/FR/LFE/BL/BR 保持静音
        val anchor51 = TestToneGenerator.generate51SpatialSamples(
            type = TestSignalType.HEAD_TRACKING_ANCHOR,
            sampleRateHz = 48_000,
            frameCount = 512,
            gain = 0.5f
        )
        assertEquals(512 * 6, anchor51.size)
        var fcPeak = 0f
        for (i in 0 until 512) {
            val base = i * 6
            assertEquals(0f, anchor51[base], 0.0001f)
            assertEquals(0f, anchor51[base + 1], 0.0001f)
            fcPeak = maxOf(fcPeak, abs(anchor51[base + 2]))
            assertEquals(0f, anchor51[base + 3], 0.0001f)
            assertEquals(0f, anchor51[base + 4], 0.0001f)
            assertEquals(0f, anchor51[base + 5], 0.0001f)
        }
        assertTrue(fcPeak > 0.25f)

        // 验证 360° 空间旋转与 5.1 逐点位样本与方位角状态标签
        val orbit51 = TestToneGenerator.generate51SpatialSamples(
            type = TestSignalType.SPATIAL_360_ORBIT,
            sampleRateHz = 48_000,
            frameCount = 1024,
            gain = 0.45f
        )
        assertTrue(orbit51.all { it in -1f..1f })
        assertTrue(orbit51.any { abs(it) > 0.05f })
        val (deg0, label0) = TestToneGenerator.resolveSpatialStatusLabel(TestSignalType.SPATIAL_51_CHANNELS, 0.2)
        val (deg1, label1) = TestToneGenerator.resolveSpatialStatusLabel(TestSignalType.SPATIAL_51_CHANNELS, 1.5)
        assertEquals(330f, deg0, 0.01f)
        assertTrue(label0.contains("左前"))
        assertEquals(0f, deg1, 0.01f)
        assertTrue(label1.contains("中置"))
    }
}

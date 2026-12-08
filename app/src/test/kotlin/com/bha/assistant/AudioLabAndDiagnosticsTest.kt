package com.bha.assistant

import com.bha.assistant.audio.AudioFxManager
import com.bha.assistant.audio.TestSignalType
import com.bha.assistant.audio.TestToneGenerator
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.ActiveCodecInfo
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
}

package com.bha.assistant

import com.bha.assistant.audio.LatencyProbeEngine
import com.bha.assistant.audio.PeqBand
import com.bha.assistant.audio.PeqEngine
import com.bha.assistant.audio.PeqFilterType
import com.bha.assistant.audio.PeqProfile
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.EarCalibrationConfig
import com.bha.assistant.data.model.EqPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PeqAndLatencyTest {

    @Test
    fun parseAutoEqText_supportsParametricAndWaveletFormats() {
        val rawAutoEq = """
            Preamp: -6.2 dB
            Filter 1: ON LSC Fc 105 Hz Gain 5.4 dB Q 0.70
            Filter 2: ON PK Fc 240 Hz Gain -3.2 dB Q 1.40
            Filter 3: OFF PK Fc 500 Hz Gain 9.0 dB Q 1.00
            Filter 4: ON HSC Fc 9500 Hz Gain -2.5 dB Q 0.85
        """.trimIndent()

        val peq = PeqEngine.parseAutoEqText(rawAutoEq, "Test Headset").getOrThrow()
        assertEquals("Test Headset", peq.name)
        assertEquals(-6.2f, peq.preampDb, 0.01f)
        assertEquals(4, peq.bands.size)
        assertEquals(PeqFilterType.LSQ, peq.bands[0].type)
        assertEquals(105f, peq.bands[0].freqHz, 0.1f)
        assertTrue(!peq.bands[2].enabled)
        assertEquals(PeqFilterType.HSQ, peq.bands[3].type)

        val waveletRaw = "GraphicEQ: 25 -2.0; 100 1.5; 500 0.0; 2000 3.0; 8000 -1.5; 16000 2.0"
        val waveletPeq = PeqEngine.parseAutoEqText(waveletRaw, "Wavelet Curve").getOrThrow()
        assertEquals(11, waveletPeq.bands.size)
        assertTrue(waveletPeq.preampDb <= 0f)
    }

    @Test
    fun evalBiquadAndPostEqGains_combinesPeqAndEarCompensationIndependently() {
        val bands = listOf(PeqBand(freqHz = 1000f, q = 1.41f, gainDb = 6.0f, type = PeqFilterType.PK))
        val gainAt1k = PeqEngine.evalBiquadMagnitudeDb(bands.first(), 1000.0, 48_000.0)
        val gainAt100 = PeqEngine.evalBiquadMagnitudeDb(bands.first(), 100.0, 48_000.0)
        assertTrue("中心频点 1kHz 增益应接近 +6dB: $gainAt1k", abs(gainAt1k - 6.0) < 0.35)
        assertTrue("远离中心频点 100Hz 增益应接近 0dB: $gainAt100", abs(gainAt100) < 0.35)

        val leftEar = listOf(0f, 0f, 0f, 3.0f, 0f, 0f, 0f, 0f) // +3dB @ 1kHz 左耳补偿
        val rightEar = listOf(0f, 0f, 0f, -2.0f, 0f, 0f, 0f, 0f) // -2dB @ 1kHz 右耳补偿
        val leftPost = PeqEngine.evaluateChannelPostEqGains(bands, leftEar)
        val rightPost = PeqEngine.evaluateChannelPostEqGains(bands, rightEar)
        assertEquals(PeqEngine.POST_EQ_24_CUTOFFS_HZ.size, leftPost.size)
        val idx1k = PeqEngine.POST_EQ_24_CUTOFFS_HZ.indexOfFirst { it >= 1000f }
        assertTrue("左耳总补偿应高于右耳: ${leftPost[idx1k]} vs ${rightPost[idx1k]}", leftPost[idx1k] > rightPost[idx1k] + 3.5f)
        assertNotNull(PeqEngine.findRecommendedPresetForDevice("Sony WH-1000XM5"))
    }

    @Test
    fun latencyProbeEngine_detectsInjectedAcousticChirpsAccurately() {
        val sr = 48_000
        val totalSamples = sr * 3 // 3 秒缓冲
        val pcm = ShortArray(totalSamples)
        val emitTimesMs = longArrayOf(400L, 1100L, 1800L, 2400L)
        val trueDelayMs = 145
        val chirp = LatencyProbeEngine.buildChirpBurst(sr, durationMs = 16)

        for (emitMs in emitTimesMs) {
            val arrivalIdx = (((emitMs + trueDelayMs) * sr) / 1000L).toInt()
            for (k in chirp.indices) {
                if (arrivalIdx + k < pcm.size) {
                    pcm[arrivalIdx + k] = chirp[k]
                }
            }
        }

        val result = LatencyProbeEngine.analyzeRecordedPulses(
            monoSamples = pcm,
            sampleRateHz = sr,
            emitTimesMs = emitTimesMs,
            baselineOffsetMs = 25
        )
        assertEquals(4, result.validHits)
        assertTrue("测算往返延迟应接近 145ms: ${result.rawRoundTripMs}", abs(result.rawRoundTripMs - trueDelayMs) <= 8)
        assertEquals(result.rawRoundTripMs - 25, result.effectiveLatencyMs)
        assertTrue(result.jitterMs <= 6)
    }

    @Test
    fun compositeBodeCurve_combinesGeqPeqAndIndependentLeftRightOffsets() {
        val customPeq = PeqProfile(
            id = "test_bode_peq",
            name = "Test Bode PEQ",
            preampDb = -2.0f,
            bands = listOf(PeqBand(freqHz = 1000f, q = 1.41f, gainDb = 4.0f, type = PeqFilterType.PK))
        )
        val settings = AudioFxSettings(
            eqEnabled = true,
            eqPreset = EqPreset.HARMAN,
            peqEnabled = true,
            activePeqProfileId = "test_bode_peq",
            savedPeqProfiles = listOf(customPeq),
            earCalibration = EarCalibrationConfig(
                enabled = true,
                leftOffsetsDb = listOf(0f, 0f, 0f, 4.0f, 0f, 0f, 0f, 0f), // +4dB @ 1kHz
                rightOffsetsDb = listOf(0f, 0f, 0f, -3.0f, 0f, 0f, 0f, 0f) // -3dB @ 1kHz
            )
        )
        val freqs = listOf(60.0, 250.0, 1000.0, 4000.0, 12000.0)
        val (leftCurve, rightCurve) = PeqEngine.evaluateCompositeBodeCurve(settings, freqs)
        assertEquals(5, leftCurve.size)
        assertEquals(5, rightCurve.size)
        // @ 1000 Hz (index 2), 左耳应显著高于右耳约 7 dB
        assertTrue(
            "1kHz 处左耳综合曲线应高于右耳: L=${leftCurve[2]} vs R=${rightCurve[2]}",
            leftCurve[2] > rightCurve[2] + 5.5f
        )

        val bypassed = settings.copy(abBypassPreview = true)
        val (byL, byR) = PeqEngine.evaluateCompositeBodeCurve(bypassed, freqs)
        assertTrue(byL.all { abs(it) < 1e-4f } && byR.all { abs(it) < 1e-4f })
    }
}

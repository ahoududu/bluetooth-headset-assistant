package com.bha.assistant

import com.bha.assistant.audio.AudioCaptureSource
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.CaptureDiagnosticEvaluator
import com.bha.assistant.audio.CaptureDiagnosticKind
import com.bha.assistant.bluetooth.AudioFlingerProbe
import com.bha.assistant.bluetooth.OutputPathDiagnostic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PlaybackCaptureAndDiagnosticsTest {

    @Test
    fun computeSpectrumFromPcm_detectsLowVsHighFrequencyPeak() {
        val sr = 48_000
        val n = 2048

        val silence = FloatArray(n)
        val silenceBars = AudioSpectrumMonitor.computeSpectrumFromPcm(silence, 64, sr)
        assertEquals(64, silenceBars.size)
        assertTrue(silenceBars.all { it == 0f })

        val lowTone = FloatArray(n) { i -> (0.7f * sin(2.0 * PI * 120.0 * i / sr)).toFloat() }
        val highTone = FloatArray(n) { i -> (0.7f * sin(2.0 * PI * 6000.0 * i / sr)).toFloat() }

        val lowBars = AudioSpectrumMonitor.computeSpectrumFromPcm(lowTone, 64, sr)
        val highBars = AudioSpectrumMonitor.computeSpectrumFromPcm(highTone, 64, sr)

        val lowPeakIdx = lowBars.indices.maxByOrNull { lowBars[it] } ?: -1
        val highPeakIdx = highBars.indices.maxByOrNull { highBars[it] } ?: -1

        assertTrue("120Hz peak should sit in low band, got $lowPeakIdx", lowPeakIdx in 0..24)
        assertTrue("6kHz peak should sit in upper-mid/high band, got $highPeakIdx", highPeakIdx in 36..63)
        assertTrue("120Hz peak=${lowBars[lowPeakIdx]}", lowBars[lowPeakIdx] > 0.5f)
        // 6kHz 对数频段覆盖多个 FFT bin 且经过 3 点空间滤波，纯单音 RMS 峰值低于低频单 bin 插值，但仍显著高于噪底与低频对照
        assertTrue("6kHz peak=${highBars[highPeakIdx]}", highBars[highPeakIdx] > 0.30f)
        assertTrue("6kHz tone should be quiet at 120Hz bin", highBars[lowPeakIdx] < 0.05f)
        assertTrue("120Hz tone should be quiet at 6kHz bin", lowBars[highPeakIdx] < 0.05f)
    }

    @Test
    fun buildFrameFromStereoPcm_preservesDistinctStereoChannelsAndSilenceFlag() {
        val frames = 2048
        val sr = 48_000
        val silentBuf = ShortArray(frames * 2)
        val silentFrame = AudioSpectrumMonitor.buildFrameFromStereoPcm(silentBuf, frames, frames, sr)
        assertTrue(silentFrame.isSilent)
        assertEquals(AudioCaptureSource.PLAYBACK_CAPTURE, silentFrame.captureSource)
        assertNotNull(silentFrame.waveformRight)

        // L = 440Hz, R = 880Hz (distinct stereo signal)
        val stereoBuf = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val l = (0.6 * sin(2.0 * PI * 440.0 * i / sr) * 32767.0).toInt().toShort()
            val r = (0.6 * sin(2.0 * PI * 880.0 * i / sr) * 32767.0).toInt().toShort()
            stereoBuf[i * 2] = l
            stereoBuf[i * 2 + 1] = r
        }
        val frame = AudioSpectrumMonitor.buildFrameFromStereoPcm(stereoBuf, frames, frames, sr)
        assertFalse(frame.isSilent)
        assertEquals(AudioCaptureSource.PLAYBACK_CAPTURE, frame.captureSource)
        assertEquals(192, frame.waveform.size)
        val waveR = frame.waveformRight
        assertNotNull(waveR)
        assertEquals(192, waveR!!.size)
        val maxDiff = frame.waveform.indices.maxOf { abs(frame.waveform[it] - waveR[it]) }
        assertTrue("Left and right stereo waveforms must differ, maxDiff=$maxDiff", maxDiff > 0.2f)
        assertTrue(frame.peakLevel in 0.55f..0.65f)
    }

    @Test
    fun captureDiagnosticEvaluator_identifiesSpatialAudioAndOffloadAndPlaybackSilence() {
        // Normal playback / short silence -> null
        assertNull(
            CaptureDiagnosticEvaluator.evaluate(
                captureSource = AudioCaptureSource.VISUALIZER_MIX,
                hasRecordPermission = true,
                demoPreview = false,
                isMusicActive = true,
                isVisualizerInitFailed = false,
                consecutiveSilentMs = 800L,
                isSpatializerEnabled = true,
                isHeadsetConnected = false
            )
        )

        // Demo mode suppresses banner
        assertNull(
            CaptureDiagnosticEvaluator.evaluate(
                captureSource = AudioCaptureSource.VISUALIZER_MIX,
                hasRecordPermission = true,
                demoPreview = true,
                isMusicActive = true,
                isVisualizerInitFailed = true,
                consecutiveSilentMs = 5000L,
                isSpatializerEnabled = true,
                isHeadsetConnected = false
            )
        )

        // Xiaomi tablet speaker + Spatializer enabled + persistent silence
        val spBanner = CaptureDiagnosticEvaluator.evaluate(
            captureSource = AudioCaptureSource.VISUALIZER_MIX,
            hasRecordPermission = true,
            demoPreview = false,
            isMusicActive = true,
            isVisualizerInitFailed = false,
            consecutiveSilentMs = 2200L,
            isSpatializerEnabled = true,
            isHeadsetConnected = false,
            outputPathDiagnostic = OutputPathDiagnostic(
                activeDevices = listOf("扬声器"),
                threadFlags = listOf("SPATIALIZER"),
                hasSpatializerThread = true,
                activeTrackCount = 1
            )
        )
        assertNotNull(spBanner)
        assertEquals(CaptureDiagnosticKind.SPATIAL_AUDIO_SPEAKER, spBanner!!.kind)
        assertTrue(spBanner.showSwitchToPlaybackCapture)
        assertTrue(spBanner.showOpenSoundSettings)
        assertTrue(spBanner.detail.contains("SPATIALIZER"))

        // Offload / Direct without Spatializer flag
        val offloadBanner = CaptureDiagnosticEvaluator.evaluate(
            captureSource = AudioCaptureSource.VISUALIZER_MIX,
            hasRecordPermission = true,
            demoPreview = false,
            isMusicActive = true,
            isVisualizerInitFailed = false,
            consecutiveSilentMs = 2200L,
            isSpatializerEnabled = false,
            isHeadsetConnected = false,
            outputPathDiagnostic = OutputPathDiagnostic(
                activeDevices = listOf("扬声器"),
                threadFlags = listOf("OFFLOAD"),
                hasOffloadOrDirectThread = true,
                activeTrackCount = 1
            )
        )
        assertEquals(CaptureDiagnosticKind.OFFLOAD_OR_DIRECT_THREAD, offloadBanner?.kind)

        // Visualizer init failed
        val initBanner = CaptureDiagnosticEvaluator.evaluate(
            captureSource = AudioCaptureSource.VISUALIZER_MIX,
            hasRecordPermission = true,
            demoPreview = false,
            isMusicActive = false,
            isVisualizerInitFailed = true,
            consecutiveSilentMs = 0L,
            isSpatializerEnabled = false,
            isHeadsetConnected = false
        )
        assertEquals(CaptureDiagnosticKind.VISUALIZER_INIT_FAILED, initBanner?.kind)

        // Playback capture blocked by DRM / opt-out app
        val pbBanner = CaptureDiagnosticEvaluator.evaluate(
            captureSource = AudioCaptureSource.PLAYBACK_CAPTURE,
            hasRecordPermission = true,
            demoPreview = false,
            isMusicActive = true,
            isVisualizerInitFailed = false,
            consecutiveSilentMs = 3000L,
            isSpatializerEnabled = true,
            isHeadsetConnected = false
        )
        assertEquals(CaptureDiagnosticKind.PLAYBACK_CAPTURE_SILENT, pbBanner?.kind)
        assertTrue(pbBanner!!.showStopPlaybackCapture)
    }

    @Test
    fun parseOutputPathDiagnostic_detectsActiveSpeakerSpatializerAndIgnoresHistory() {
        val sampleDump = """
            Output thread 0xb400007a, name AudioOut_D, tid 1234, type 5 (SPATIALIZER):
              Output devices: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
              AUDIO_OUTPUT_FLAG_SPATIALIZER
              Tracks of which 1 are active
            Output thread 0xb400008b, name AudioOut_15, tid 1235, type 0 (MIXER):
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              Tracks of which 0 are active
            - Output thread 0xb400009c, name AudioOut_99, tid 9999, type 3 (OFFLOAD):
              Output devices: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
              AUDIO_OUTPUT_FLAG_COMPRESS_OFFLOAD
              Tracks of which 2 are active
        """.trimIndent()

        val diag = AudioFlingerProbe.parseOutputPathDiagnostic(sampleDump)
        assertTrue(diag.hasSpatializerThread)
        assertFalse(diag.hasOffloadOrDirectThread)
        assertEquals(1, diag.activeTrackCount)
        assertTrue(diag.activeDevices.contains("扬声器"))
        assertFalse(diag.activeDevices.contains("蓝牙A2DP"))
        assertTrue(diag.threadFlags.contains("SPATIALIZER"))
    }

    @Test
    fun parseActiveAudibleSessions_extractsRealXiaomi15SpatializerSession() {
        val realDump = """
            Output thread 0xb40000747635e590, name AudioOut_D, tid 3693, type 0 (MIXER):
              Output devices: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
              AudioStreamOut: 0xb400007248037c10 flags 0x6 (AUDIO_OUTPUT_FLAG_PRIMARY|AUDIO_OUTPUT_FLAG_FAST)
              1 Tracks of which 0 are active
            Output thread 0xb40000746b620580, name AudioOut_28D, tid 31739, type 7 (SPATIALIZER):
              Output devices: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
              AudioStreamOut: 0xb40000724802b910 flags 0x40000 (AUDIO_OUTPUT_FLAG_SPATIALIZER)
              3 Tracks of which 1 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db  L dB  R dB  VS dB  PortVol dB  PortMuted   Server FrmCnt  FrmRdy F Underruns  Flushed BitPerfect InternalMute   Latency
                        619     no   31985/  10414    4049    1181 P  0x400 00000001 00000003  44100  3   1  2  -inf   -60   -60     0          -54      false 0000E6D6   3536    1772 A         0        0      false        false   82.90 k
                        620     no   31985/  10414    4057    1182 p  0x209 00000001 00000003  44100  3   1  0   -94   -40   -40     0          -54      false 00464765  14144       0 A     14247        0      false        false   35.77 k
                        623    yes   31985/  10414    4073    1187 A  0x000 00000001 00000003  44100  3   1  0   -54     0     0     0          -54      false 01164112  14144   11939 A     14750        0      false        false  313.09 t
              WakeLock debug:
                tag=AudioSpatial held=true
              2 Effect Chains
            - Output thread 0xb400007400000000, name AudioOut_OLD, tid 1, type 7 (SPATIALIZER):
              1 Tracks of which 1 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db
                        999    yes   12345/  10500    9999    1199 A  0x000 00000001 00000003  48000  3   1  0     0
        """.trimIndent()

        val sessions = AudioFlingerProbe.parseActiveAudibleSessions(realDump)
        assertEquals(1, sessions.size)
        val top = sessions.first()
        assertEquals(4073, top.sessionId)
        assertEquals(44100, top.sampleRateHz)
        assertEquals(10414, top.uid)
        assertEquals("SPATIALIZER", top.threadKind)
    }
}

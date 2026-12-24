package com.bha.assistant

import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.bluetooth.AudioFlingerProbe
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.bluetooth.SrcMatchStatus
import com.bha.assistant.data.model.ActiveAudioTrack
import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.CodecCapability
import com.bha.assistant.data.model.CodecPresetRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecTranslatorTest {

    @Test
    fun parseCodecNameAndType_extractsStandardAndVendorFormats() {
        val rawLdac = "{codecName:LDAC,mCodecType:4,mCodecPriority:1000000,mSampleRate:0x8(96000)}"
        assertEquals(4 to "LDAC", CodecTranslator.parseCodecNameAndType(rawLdac, 4))

        val rawLhdc = "{codecName:LHDC V5,mCodecType:9,mCodecPriority:0}"
        assertEquals(9 to "LHDC V5", CodecTranslator.parseCodecNameAndType(rawLhdc, 9))

        val missing = "unknown format"
        assertEquals(1 to "AAC", CodecTranslator.parseCodecNameAndType(missing, 1))
    }

    @Test
    fun splitBitmasks_decodesCombinedCapabilityFlags() {
        val srMask = CodecConstants.SAMPLE_RATE_44100 or
            CodecConstants.SAMPLE_RATE_48000 or
            CodecConstants.SAMPLE_RATE_96000
        assertEquals(
            listOf(
                CodecConstants.SAMPLE_RATE_44100,
                CodecConstants.SAMPLE_RATE_48000,
                CodecConstants.SAMPLE_RATE_96000
            ),
            CodecTranslator.splitSampleRates(srMask)
        )

        val bitsMask = CodecConstants.BITS_PER_SAMPLE_16 or CodecConstants.BITS_PER_SAMPLE_24
        assertEquals(
            listOf(CodecConstants.BITS_PER_SAMPLE_16, CodecConstants.BITS_PER_SAMPLE_24),
            CodecTranslator.splitBitsPerSample(bitsMask)
        )

        val chMask = CodecConstants.CHANNEL_MODE_STEREO or CodecConstants.CHANNEL_MODE_DUAL_CHANNEL
        assertEquals(
            listOf(CodecConstants.CHANNEL_MODE_STEREO, CodecConstants.CHANNEL_MODE_DUAL_CHANNEL),
            CodecTranslator.splitChannelModes(chMask)
        )
    }

    @Test
    fun resolveBitrateDisplay_mapsLdacAndLhdcCorrectly() {
        val (ldac990, measured1) = CodecTranslator.resolveBitrateDisplay(
            codecName = "LDAC",
            codecSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
            sampleRateMask = CodecConstants.SAMPLE_RATE_96000,
            channelModeMask = CodecConstants.CHANNEL_MODE_STEREO
        )
        assertTrue(measured1)
        assertTrue(ldac990.contains("990 kbps"))

        val (ldac909, measured2) = CodecTranslator.resolveBitrateDisplay(
            codecName = "LDAC",
            codecSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
            sampleRateMask = CodecConstants.SAMPLE_RATE_44100,
            channelModeMask = CodecConstants.CHANNEL_MODE_STEREO
        )
        assertTrue(measured2)
        assertTrue(ldac909.contains("909 kbps"))

        val (lhdcOpt5, measured3) = CodecTranslator.resolveBitrateDisplay(
            codecName = "LHDC V3",
            codecSpecific1 = 4L or CodecConstants.LHDC_QUALITY_FLAG,
            sampleRateMask = CodecConstants.SAMPLE_RATE_96000,
            channelModeMask = CodecConstants.CHANNEL_MODE_STEREO
        )
        assertTrue(measured3)
        assertTrue(lhdcOpt5.contains("Option 5"))

        val (aacRef, measuredAac) = CodecTranslator.resolveBitrateDisplay(
            codecName = "AAC",
            codecSpecific1 = 0L,
            sampleRateMask = CodecConstants.SAMPLE_RATE_44100,
            channelModeMask = CodecConstants.CHANNEL_MODE_STEREO
        )
        assertFalse(measuredAac)
        assertTrue(aacRef.contains("参考"))
    }

    @Test
    fun resolveEffectiveRequest_fillsCurrentNonZeroFieldsOnlyWhenAlternativeEnabled() {
        val req = CodecPresetRequest(
            codecType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            bitsPerSample = 0,
            channelMode = 0,
            codecSpecific1 = 0L
        )

        val standard = CodecTranslator.resolveEffectiveRequest(
            request = req,
            currentSampleRate = CodecConstants.SAMPLE_RATE_48000,
            currentBitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            currentChannelMode = CodecConstants.CHANNEL_MODE_STEREO,
            currentCodecSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
            useAlternativeMethod = false,
            hasCurrentSameCodec = true
        )
        assertEquals(0, standard.bitsPerSample)
        assertEquals(0L, standard.codecSpecific1)

        val alt = CodecTranslator.resolveEffectiveRequest(
            request = req,
            currentSampleRate = CodecConstants.SAMPLE_RATE_48000,
            currentBitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            currentChannelMode = CodecConstants.CHANNEL_MODE_STEREO,
            currentCodecSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
            useAlternativeMethod = true,
            hasCurrentSameCodec = true
        )
        assertEquals(CodecConstants.SAMPLE_RATE_96000, alt.sampleRate)
        assertEquals(CodecConstants.BITS_PER_SAMPLE_24, alt.bitsPerSample)
        assertEquals(CodecConstants.CHANNEL_MODE_STEREO, alt.channelMode)
        assertEquals(CodecConstants.LDAC_QUALITY_HIGH, alt.codecSpecific1)
    }

    @Test
    fun parseAudioFlingerSampleRate_extractsActiveA2dpTrackRate() {
        val sampleDump = """
            Output thread 0xb400007a, name AudioOut_2D, tid 1234, type 0 (MIXER):
              Output devices: AUDIO_DEVICE_OUT_BLUETOOTH_A2DP
              Sample rate: 96000 Hz
              Tracks of which 1 are active
              Name Active Client Fmt Chn mask Session SRate
              0x1  yes    12345  001 00000003   45    88200
              Effect Chains:
        """.trimIndent()

        assertEquals(88200, AudioFlingerProbe.parseAudioFlingerSampleRate(sampleDump))

        val inactiveDump = """
            Output devices: AUDIO_DEVICE_OUT_SPEAKER
            Tracks of which 0 are active
            SRate
        """.trimIndent()
        assertNull(AudioFlingerProbe.parseAudioFlingerSampleRate(inactiveDump))

        // 验证名称或格式带 0x 前缀且状态为 P(暂停)/S(停止) 时不会错位误判为播放中，且支持 BLE_HEADSET
        val bleAndPausedDump = """
            Output thread 0xb400008b, name AudioOut_LE, tid 2345, type 0 (MIXER):
              Output devices: AUDIO_DEVICE_OUT_BLE_HEADSET
              Sample rate: 96000 Hz
              Tracks of which 2 are active
              Name Active Client Fmt Chn mask   S Flags    Session SRate  G db
              0xdead yes   10001  001 0x00000003 P 0x00000101 12    96000  -6.0
              0xbeef yes   10002  001 0x00000003 A 0x00000101 13    48000  -3.0
              Effect Chains:
        """.trimIndent()
        val tracks = AudioFlingerProbe.parseAudioFlingerTracks(bleAndPausedDump)
        assertEquals(2, tracks.size)
        assertEquals(48000, AudioFlingerProbe.selectPrimarySourceSampleRate(tracks))
    }

    @Test
    fun resolveBitrateDisplay_coversOtherCodecsAndQualityMappings() {
        val (sbcMono, measuredMono) = CodecTranslator.resolveBitrateDisplay(
            codecName = "SBC",
            codecSpecific1 = 0L,
            sampleRateMask = CodecConstants.SAMPLE_RATE_44100,
            channelModeMask = CodecConstants.CHANNEL_MODE_MONO
        )
        assertFalse(measuredMono)
        assertTrue(sbcMono.contains("192 kbps"))

        val (sbcStereo, _) = CodecTranslator.resolveBitrateDisplay(
            codecName = "SBC",
            codecSpecific1 = 0L,
            sampleRateMask = CodecConstants.SAMPLE_RATE_44100,
            channelModeMask = CodecConstants.CHANNEL_MODE_STEREO
        )
        assertTrue(sbcStereo.contains("328 kbps"))

        val (aptxHd, measuredAptxHd) = CodecTranslator.resolveBitrateDisplay(
            codecName = "aptX HD",
            codecSpecific1 = 0L,
            sampleRateMask = CodecConstants.SAMPLE_RATE_48000,
            channelModeMask = CodecConstants.CHANNEL_MODE_STEREO
        )
        assertFalse(measuredAptxHd)
        assertTrue(aptxHd.contains("576 kbps"))

        assertEquals("Option 1 (低延迟优先 · 256 kbps)", CodecTranslator.lhdcQualityName(CodecConstants.LHDC_QUALITY_FLAG))
        assertEquals("Option 5 (自适应码率 · Best effort)", CodecTranslator.lhdcQualityName(4L or CodecConstants.LHDC_QUALITY_FLAG))
        assertEquals("Option 6 (扩展兼容档位)", CodecTranslator.lhdcQualityName(5L or CodecConstants.LHDC_QUALITY_FLAG))
        assertEquals("自定义 (999)", CodecTranslator.lhdcQualityName(999L))
        assertEquals(CodecConstants.SAMPLE_RATE_96000, CodecTranslator.sampleRateHzToMask(96000))
        assertNull(CodecTranslator.sampleRateHzToMask(12345))
    }

    @Test
    fun isSameConfig_comparesAllFiveCodecFields() {
        val target = CodecPresetRequest(
            codecType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = CodecConstants.LDAC_QUALITY_HIGH
        )
        assertTrue(
            CodecTranslator.isSameConfig(
                currentType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
                currentSampleRate = CodecConstants.SAMPLE_RATE_96000,
                currentBitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
                currentChannelMode = CodecConstants.CHANNEL_MODE_STEREO,
                currentSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
                target = target
            )
        )
        assertFalse(
            CodecTranslator.isSameConfig(
                currentType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
                currentSampleRate = CodecConstants.SAMPLE_RATE_48000,
                currentBitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
                currentChannelMode = CodecConstants.CHANNEL_MODE_STEREO,
                currentSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
                target = target
            )
        )
    }

    @Test
    fun lhdcExtendedSpecific1_matchesAndNormalizesHyperOsValues() {
        val hyperOsOpt5 = 0x3088004L
        val standardOpt5 = 4L or CodecConstants.LHDC_QUALITY_FLAG
        val standardOpt3 = 2L or CodecConstants.LHDC_QUALITY_FLAG

        assertEquals(standardOpt5, CodecTranslator.normalizeCodecSpecific1("LHDC V5", hyperOsOpt5))
        assertEquals(hyperOsOpt5, CodecTranslator.normalizeCodecSpecific1("LDAC", hyperOsOpt5))
        assertTrue(CodecTranslator.matchesLhdcOption(hyperOsOpt5, standardOpt5))
        assertFalse(CodecTranslator.matchesLhdcOption(hyperOsOpt5, standardOpt3))
        assertFalse(CodecTranslator.matchesLhdcOption(hyperOsOpt5, 0L))

        val lhdcTargetSame = CodecPresetRequest(
            codecType = 15,
            sampleRate = CodecConstants.SAMPLE_RATE_192000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = standardOpt5
        )
        assertTrue(
            CodecTranslator.isSameConfig(
                currentType = 15,
                currentSampleRate = CodecConstants.SAMPLE_RATE_192000,
                currentBitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
                currentChannelMode = CodecConstants.CHANNEL_MODE_STEREO,
                currentSpecific1 = hyperOsOpt5,
                target = lhdcTargetSame
            )
        )
        assertFalse(
            CodecTranslator.isSameConfig(
                currentType = 15,
                currentSampleRate = CodecConstants.SAMPLE_RATE_192000,
                currentBitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
                currentChannelMode = CodecConstants.CHANNEL_MODE_STEREO,
                currentSpecific1 = hyperOsOpt5,
                target = lhdcTargetSame.copy(codecSpecific1 = standardOpt3)
            )
        )
    }

    @Test
    fun parseAudioFlingerSampleRate_targetsActiveA2dpThreadAndIgnoresSpeakerAndHistory() {
        val multiThreadDump = """
            Output thread 0xb400007247691590, name AudioOut_D, tid 3202, type 0 (MIXER):
              Output devices: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
              1 Tracks of which 1 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT
                   S   1901    yes    44100/  1000    1489    2316 S  0x604 00000001 00000003  48000  1   d  4
              0 Effect Chains

            Output thread 0xb400007240505590, name AudioOut_705, tid 14790, type 0 (MIXER):
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              1 Tracks of which 1 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT
                       1932    yes    44100/  1041       0       0 A  0x000 00000005 00000003 192000 13   f  0
              1 Effect Chains

            - Output thread 0xb400007240505590, name AudioOut_6A5, tid 5237, type 0 (MIXER):
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              1 Tracks of which 1 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT
                       1800    yes     1200/  1041       0       0 I  0x000 00000001 00000003  96000 13   f  0
              0 Effect Chains
        """.trimIndent()

        assertEquals(192000, AudioFlingerProbe.parseAudioFlingerSampleRate(multiThreadDump))
    }

    @Test
    fun parseAudioFlingerSampleRate_prefersAudibleActiveTrackOverPausedOrMuted44100Track() {
        val realDeviceMultiTrackDump = """
            Output thread 0xb400007240505590, name AudioOut_705, tid 14790, type 0 (MIXER):
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              5 Tracks of which 4 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db  L dB  R dB  VS dB  PortVol dB  PortMuted   Server FrmCnt  FrmRdy F Underruns  Flushed BitPerfect InternalMute   Latency
                       1937    yes   18358/  10317   17265    2391 P  0x800 00000001 00000003  44100  3   1  2  -inf   -60   -60     0         -9.9      false 00000000   3544    3544 A         0        0      false        false 672414.77 k
                       1939    yes   18358/  10317   17273    2393 A  0x000 00000005 00000003  96000  3   1  0  -9.9     0     0     0         -9.9      false 00000000  24000   24000 A      1924        0      false        false 672584.41 k
                       1940    yes    4853/   1000   17289    2394 T  0x200 00000001 00000003  44100  5   5  4  -inf     0     0     0         -9.9      false 00000000  22050       0 f         0    22050      false        false 672334.41 k
                       1938    yes   18358/  10317   17273    2392 T  0xA00 00000005 00000003  96000  3   1  0  -inf     0     0     0         -9.9      false 00000000  24000   24000 A         0        0      false        false 672584.41 k
              WakeLock debug:
        """.trimIndent()

        assertEquals(96000, AudioFlingerProbe.parseAudioFlingerSampleRate(realDeviceMultiTrackDump))

        val tracks = AudioFlingerProbe.parseAudioFlingerTracks(realDeviceMultiTrackDump) { uid ->
            when (uid) {
                10317 -> "com.netease.cloudmusic" to "网易云音乐"
                1000 -> "android" to "系统音频"
                else -> null to null
            }
        }
        // 1940 与 1938 均为暂停/终止且静音（!isPlaying && !isAudible），96000/44100/系统各有保留并去重
        assertEquals(4, tracks.size)
        assertTrue(tracks[0].isPlaying && tracks[0].isAudible)
        assertEquals(96000, tracks[0].sampleRateHz)
        assertEquals("网易云音乐", tracks[0].appName)
        assertEquals(96000, AudioFlingerProbe.selectPrimarySourceSampleRate(tracks))
    }

    @Test
    fun parseAudioFlingerTracks_deduplicatesSameAppRateAndStateAndIgnoresSilentForAdaptation() {
        val pausedOnlyDump = """
            Output thread 0xb400007240505590, name AudioOut_705, tid 14790, type 0 (MIXER):
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              2 Tracks of which 2 are active
                Type     Id Active Client(pid/uid) Session Port Id S  Flags   Format Chn mask  SRate ST Usg CT  G db  L dB  R dB
                       1937    yes   18358/  10317   17265    2391 P  0x800 00000001 00000003  44100  3   1  2  -inf   -60   -60
                       1938    yes   18358/  10317   17266    2392 P  0x800 00000001 00000003  44100  3   1  2  -inf   -60   -60
              WakeLock debug:
        """.trimIndent()

        val pausedTracks = AudioFlingerProbe.parseAudioFlingerTracks(pausedOnlyDump) {
            "com.netease.cloudmusic" to "网易云音乐"
        }
        assertEquals(1, pausedTracks.size)
        assertFalse(pausedTracks[0].isPlaying)
        assertFalse(pausedTracks[0].isAudible)
        assertNull(AudioFlingerProbe.selectPrimarySourceSampleRate(pausedTracks))

        val mixedAudibleTracks = listOf(
            ActiveAudioTrack(sampleRateHz = 44100, appName = "A", isPlaying = true, isAudible = true),
            ActiveAudioTrack(sampleRateHz = 192000, appName = "B", isPlaying = false, isAudible = false),
            ActiveAudioTrack(sampleRateHz = 96000, appName = "C", isPlaying = true, isAudible = true)
        )
        assertEquals(96000, AudioFlingerProbe.selectPrimarySourceSampleRate(mixedAudibleTracks))
    }

    @Test
    fun lhdcLatencyAndSrcAndPresets_behaveAsExpected() {
        assertEquals("低延迟 (50~100ms)", CodecTranslator.lhdcLatencyName(CodecConstants.LHDC_LATENCY_LOW))
        assertEquals("中延迟 (150~200ms)", CodecTranslator.lhdcLatencyName(CodecConstants.LHDC_LATENCY_MEDIUM))
        assertEquals("高延迟 (300~500ms)", CodecTranslator.lhdcLatencyName(CodecConstants.LHDC_LATENCY_HIGH))
        assertTrue(CodecTranslator.matchesLhdcLatencyOption(0x100C000L, CodecConstants.LHDC_LATENCY_LOW))
        assertEquals(CodecConstants.LHDC_LATENCY_LOW, CodecTranslator.normalizeCodecSpecific2("LHDC V5", 0x100C000L))

        val matched = CodecTranslator.analyzeSrcMatch(96000, CodecConstants.SAMPLE_RATE_96000)
        assertEquals(SrcMatchStatus.MATCHED, matched.status)
        val upsampled = CodecTranslator.analyzeSrcMatch(44100, CodecConstants.SAMPLE_RATE_192000)
        assertEquals(SrcMatchStatus.RESAMPLED_UP, upsampled.status)
        val downsampled = CodecTranslator.analyzeSrcMatch(96000, CodecConstants.SAMPLE_RATE_48000)
        assertEquals(SrcMatchStatus.RESAMPLED_DOWN, downsampled.status)

        val caps = listOf(
            CodecCapability(
                codecType = 15,
                codecName = "LHDC V5",
                sampleRates = listOf(
                    CodecConstants.SAMPLE_RATE_48000,
                    CodecConstants.SAMPLE_RATE_96000,
                    CodecConstants.SAMPLE_RATE_192000
                ),
                bitsPerSample = listOf(CodecConstants.BITS_PER_SAMPLE_16, CodecConstants.BITS_PER_SAMPLE_24),
                channelModes = listOf(CodecConstants.CHANNEL_MODE_STEREO),
                rawSampleRateMask = 0x2A,
                rawBitsPerSampleMask = 0x3,
                rawChannelModeMask = 0x2
            ),
            CodecCapability(
                codecType = 0,
                codecName = "SBC",
                sampleRates = listOf(CodecConstants.SAMPLE_RATE_44100),
                bitsPerSample = listOf(CodecConstants.BITS_PER_SAMPLE_16),
                channelModes = listOf(CodecConstants.CHANNEL_MODE_STEREO),
                rawSampleRateMask = 0x1,
                rawBitsPerSampleMask = 0x1,
                rawChannelModeMask = 0x2
            )
        )

        val hiRes = CodecTranslator.buildPresetRequest(CodecQuickPreset.HI_RES, caps, null)
        assertEquals(15, hiRes?.codecType)
        assertEquals(CodecConstants.SAMPLE_RATE_192000, hiRes?.sampleRate)
        assertEquals(3L or CodecConstants.LHDC_QUALITY_FLAG, hiRes?.codecSpecific1)

        val lowLat = CodecTranslator.buildPresetRequest(CodecQuickPreset.LOW_LATENCY, caps, null)
        assertEquals(15, lowLat?.codecType)
        assertEquals(CodecConstants.SAMPLE_RATE_48000, lowLat?.sampleRate)
        assertEquals(CodecConstants.LHDC_QUALITY_FLAG, lowLat?.codecSpecific1)
        assertEquals(CodecConstants.LHDC_LATENCY_LOW, lowLat?.codecSpecific2)

        val activeLhdc = ActiveCodecInfo(
            codecType = 15,
            codecName = "LHDC V5",
            sampleRate = CodecConstants.SAMPLE_RATE_192000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = 4L or CodecConstants.LHDC_QUALITY_FLAG,
            qualityLabel = null,
            bitrateLabel = null,
            isMeasuredBitrate = true
        )
        val safeOnLhdc = CodecTranslator.buildPresetRequest(CodecQuickPreset.SAFE_FALLBACK, caps, activeLhdc)
        assertEquals(15, safeOnLhdc?.codecType)
        assertEquals(CodecConstants.SAMPLE_RATE_48000, safeOnLhdc?.sampleRate)
        assertEquals(0L, safeOnLhdc?.codecSpecific1)
        assertEquals(0L, safeOnLhdc?.codecSpecific2)

        val safeToSbc = CodecTranslator.buildPresetRequest(CodecQuickPreset.SAFE_FALLBACK, caps, null)
        assertEquals(0, safeToSbc?.codecType)
        assertEquals(CodecConstants.SAMPLE_RATE_44100, safeToSbc?.sampleRate)
    }

    @Test
    fun audioSpectrumMonitor_computesNormalizedSpectrumBarsSafely() {
        val silent = ByteArray(128)
        val silentBars = AudioSpectrumMonitor.computeSpectrumBars(silent, 16)
        assertEquals(16, silentBars.size)
        assertTrue(silentBars.all { it == 0f })

        val active = ByteArray(128) { idx -> if (idx % 2 == 0) 40 else 30 }
        val activeBars = AudioSpectrumMonitor.computeSpectrumBars(active, 16)
        assertEquals(16, activeBars.size)
        assertTrue(activeBars.all { it in 0f..1f })
        assertTrue(activeBars.any { it > 0.3f })
    }

    @Test
    fun sampleRateLabelsAndHiResClassification_coverFractionalRatesCleanly() {
        assertEquals("44.1k", CodecTranslator.sampleRateShortNameFromHz(44100))
        assertEquals("48k", CodecTranslator.sampleRateShortNameFromHz(48000))
        assertEquals("88.2k", CodecTranslator.sampleRateShortNameFromHz(88200))
        assertEquals("96k", CodecTranslator.sampleRateShortNameFromHz(96000))
        assertEquals("176.4k", CodecTranslator.sampleRateShortNameFromHz(176400))
        assertEquals("192k", CodecTranslator.sampleRateShortNameFromHz(192000))

        assertFalse(CodecTranslator.isHiResSampleRate(CodecConstants.SAMPLE_RATE_44100))
        assertFalse(CodecTranslator.isHiResSampleRate(CodecConstants.SAMPLE_RATE_48000))
        assertTrue(CodecTranslator.isHiResSampleRate(CodecConstants.SAMPLE_RATE_88200))
        assertTrue(CodecTranslator.isHiResSampleRate(CodecConstants.SAMPLE_RATE_96000))
        assertTrue(CodecTranslator.isHiResSampleRate(CodecConstants.SAMPLE_RATE_176400))
        assertTrue(CodecTranslator.isHiResSampleRate(CodecConstants.SAMPLE_RATE_192000))
    }

    @Test
    fun resolveMatchedPreset_identifiesActiveScenarioAndRejectsCustomTuning() {
        val lhdcCap = CodecCapability(
            codecType = 15,
            codecName = "LHDC V5",
            sampleRates = listOf(
                CodecConstants.SAMPLE_RATE_48000,
                CodecConstants.SAMPLE_RATE_96000,
                CodecConstants.SAMPLE_RATE_192000
            ),
            bitsPerSample = listOf(CodecConstants.BITS_PER_SAMPLE_16, CodecConstants.BITS_PER_SAMPLE_24),
            channelModes = listOf(CodecConstants.CHANNEL_MODE_STEREO),
            rawSampleRateMask = 0x2A,
            rawBitsPerSampleMask = 0x3,
            rawChannelModeMask = 0x2
        )
        val caps = listOf(lhdcCap)

        val hiResActive = ActiveCodecInfo(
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
        assertEquals(CodecQuickPreset.HI_RES, CodecTranslator.resolveMatchedPreset(caps, hiResActive))

        val commuteActive = hiResActive.copy(
            sampleRate = CodecConstants.SAMPLE_RATE_48000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_16,
            codecSpecific1 = 1L or CodecConstants.LHDC_QUALITY_FLAG
        )
        assertEquals(CodecQuickPreset.STABLE_COMMUTE, CodecTranslator.resolveMatchedPreset(caps, commuteActive))

        val lowLatencyActive = hiResActive.copy(
            sampleRate = CodecConstants.SAMPLE_RATE_48000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_16,
            codecSpecific1 = 0L or CodecConstants.LHDC_QUALITY_FLAG,
            codecSpecific2 = 0x100C000L
        )
        assertEquals(CodecQuickPreset.LOW_LATENCY, CodecTranslator.resolveMatchedPreset(caps, lowLatencyActive))

        val lowLatencyMidDelay = lowLatencyActive.copy(codecSpecific2 = CodecConstants.LHDC_LATENCY_MEDIUM)
        assertNull(CodecTranslator.resolveMatchedPreset(caps, lowLatencyMidDelay))

        val safeDefaultOption5 = hiResActive.copy(
            sampleRate = CodecConstants.SAMPLE_RATE_48000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_16,
            codecSpecific1 = 4L or CodecConstants.LHDC_QUALITY_FLAG
        )
        assertEquals(CodecQuickPreset.SAFE_FALLBACK, CodecTranslator.resolveMatchedPreset(caps, safeDefaultOption5))

        val customActive = hiResActive.copy(
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            codecSpecific1 = 2L or CodecConstants.LHDC_QUALITY_FLAG
        )
        assertNull(CodecTranslator.resolveMatchedPreset(caps, customActive))
    }
}

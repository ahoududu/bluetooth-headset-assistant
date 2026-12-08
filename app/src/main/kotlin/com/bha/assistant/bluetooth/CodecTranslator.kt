package com.bha.assistant.bluetooth

import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.CodecAuditRecord
import com.bha.assistant.data.model.CodecCapability
import com.bha.assistant.data.model.CodecPresetRequest

/**
 * 音源采样率与蓝牙输出采样率对齐状态。
 */
enum class SrcMatchStatus {
    NO_ACTIVE_SOURCE,
    MATCHED,
    RESAMPLED_UP,
    RESAMPLED_DOWN
}

data class SrcAnalysis(
    val status: SrcMatchStatus,
    val sourceHz: Int?,
    val outputHz: Int?,
    val label: String
)

/**
 * 编解码器名称、位掩码、LDAC/LHDC 比特率与配置比对工具。
 */
object CodecTranslator {

    /**
     * 解析 BluetoothCodecConfig.toString() 输出中的 codecName 与 mCodecType。
     * 直接解析字符串可兼容各 OEM 厂商扩展编解码器（如 LHDC、SSC、aptX Adaptive）。
     */
    fun parseCodecNameAndType(toStringOutput: String, fallbackType: Int): Pair<Int, String> {
        val parsedName = toStringOutput
            .substringAfter("codecName:", "")
            .substringBefore(",")
            .trim()
            .takeIf { it.isNotEmpty() }
            ?: defaultCodecName(fallbackType)

        val parsedType = toStringOutput
            .substringAfter("mCodecType:", "")
            .substringBefore(",")
            .trim()
            .toIntOrNull()
            ?: fallbackType

        return parsedType to parsedName
    }

    fun defaultCodecName(codecType: Int): String = when (codecType) {
        CodecConstants.SOURCE_CODEC_TYPE_SBC -> "SBC"
        CodecConstants.SOURCE_CODEC_TYPE_AAC -> "AAC"
        CodecConstants.SOURCE_CODEC_TYPE_APTX -> "aptX"
        CodecConstants.SOURCE_CODEC_TYPE_APTX_HD -> "aptX HD"
        CodecConstants.SOURCE_CODEC_TYPE_LDAC -> "LDAC"
        CodecConstants.SOURCE_CODEC_TYPE_LC3 -> "LC3"
        CodecConstants.SOURCE_CODEC_TYPE_OPUS -> "Opus"
        else -> "Codec #$codecType"
    }

    fun splitSampleRates(bitmask: Int): List<Int> =
        CodecConstants.ALL_SAMPLE_RATES.filter { (bitmask and it) != 0 }

    fun splitBitsPerSample(bitmask: Int): List<Int> =
        CodecConstants.ALL_BITS_PER_SAMPLE.filter { (bitmask and it) != 0 }

    fun splitChannelModes(bitmask: Int): List<Int> =
        CodecConstants.ALL_CHANNEL_MODES.filter { (bitmask and it) != 0 }

    fun sampleRateName(sampleRateMask: Int): String = when (sampleRateMask) {
        CodecConstants.SAMPLE_RATE_NONE -> "默认 (Default)"
        CodecConstants.SAMPLE_RATE_44100 -> "44100 Hz"
        CodecConstants.SAMPLE_RATE_48000 -> "48000 Hz"
        CodecConstants.SAMPLE_RATE_88200 -> "88200 Hz"
        CodecConstants.SAMPLE_RATE_96000 -> "96000 Hz"
        CodecConstants.SAMPLE_RATE_176400 -> "176400 Hz"
        CodecConstants.SAMPLE_RATE_192000 -> "192000 Hz"
        else -> "未知 ($sampleRateMask)"
    }

    fun sampleRateShortName(sampleRateMask: Int): String = when (sampleRateMask) {
        CodecConstants.SAMPLE_RATE_NONE -> "Default"
        CodecConstants.SAMPLE_RATE_44100 -> "44.1 kHz"
        CodecConstants.SAMPLE_RATE_48000 -> "48 kHz"
        CodecConstants.SAMPLE_RATE_88200 -> "88.2 kHz"
        CodecConstants.SAMPLE_RATE_96000 -> "96 kHz"
        CodecConstants.SAMPLE_RATE_176400 -> "176.4 kHz"
        CodecConstants.SAMPLE_RATE_192000 -> "192 kHz"
        else -> "$sampleRateMask"
    }

    fun sampleRateHzToMask(hz: Int): Int? = when (hz) {
        44100 -> CodecConstants.SAMPLE_RATE_44100
        48000 -> CodecConstants.SAMPLE_RATE_48000
        88200 -> CodecConstants.SAMPLE_RATE_88200
        96000 -> CodecConstants.SAMPLE_RATE_96000
        176400 -> CodecConstants.SAMPLE_RATE_176400
        192000 -> CodecConstants.SAMPLE_RATE_192000
        else -> null
    }

    fun sampleRateMaskToHz(mask: Int): Int? = when (mask) {
        CodecConstants.SAMPLE_RATE_44100 -> 44100
        CodecConstants.SAMPLE_RATE_48000 -> 48000
        CodecConstants.SAMPLE_RATE_88200 -> 88200
        CodecConstants.SAMPLE_RATE_96000 -> 96000
        CodecConstants.SAMPLE_RATE_176400 -> 176400
        CodecConstants.SAMPLE_RATE_192000 -> 192000
        else -> null
    }

    fun analyzeSrcMatch(sourceSampleRateHz: Int?, outputSampleRateMask: Int): SrcAnalysis {
        val outputHz = sampleRateMaskToHz(outputSampleRateMask)
        if (sourceSampleRateHz == null) {
            return SrcAnalysis(
                status = SrcMatchStatus.NO_ACTIVE_SOURCE,
                sourceHz = null,
                outputHz = outputHz,
                label = "无有声活跃音频流"
            )
        }
        if (outputHz == null) {
            return SrcAnalysis(
                status = SrcMatchStatus.NO_ACTIVE_SOURCE,
                sourceHz = sourceSampleRateHz,
                outputHz = null,
                label = "蓝牙采样率由系统协商"
            )
        }
        return when {
            sourceSampleRateHz == outputHz -> SrcAnalysis(
                status = SrcMatchStatus.MATCHED,
                sourceHz = sourceSampleRateHz,
                outputHz = outputHz,
                label = "源码匹配 (${sourceSampleRateHz} Hz 无 SRC)"
            )
            outputHz > sourceSampleRateHz -> SrcAnalysis(
                status = SrcMatchStatus.RESAMPLED_UP,
                sourceHz = sourceSampleRateHz,
                outputHz = outputHz,
                label = "存在 SRC 升频 ($sourceSampleRateHz → $outputHz Hz)"
            )
            else -> SrcAnalysis(
                status = SrcMatchStatus.RESAMPLED_DOWN,
                sourceHz = sourceSampleRateHz,
                outputHz = outputHz,
                label = "存在 SRC 降频 ($sourceSampleRateHz → $outputHz Hz)"
            )
        }
    }

    fun bitsPerSampleName(bitsMask: Int): String = when (bitsMask) {
        CodecConstants.BITS_PER_SAMPLE_NONE -> "默认 (Default)"
        CodecConstants.BITS_PER_SAMPLE_16 -> "16 bit"
        CodecConstants.BITS_PER_SAMPLE_24 -> "24 bit"
        CodecConstants.BITS_PER_SAMPLE_32 -> "32 bit"
        else -> "未知 ($bitsMask)"
    }

    fun channelModeName(channelMask: Int): String = when (channelMask) {
        CodecConstants.CHANNEL_MODE_NONE -> "默认 (Default)"
        CodecConstants.CHANNEL_MODE_MONO -> "单声道 (Mono)"
        CodecConstants.CHANNEL_MODE_STEREO -> "立体声 (Stereo)"
        CodecConstants.CHANNEL_MODE_DUAL_CHANNEL -> "双声道 (Dual Channel)"
        else -> "未知 ($channelMask)"
    }

    fun isLdac(codecName: String): Boolean =
        codecName.contains("LDAC", ignoreCase = true)

    fun isLhdc(codecName: String): Boolean =
        codecName.contains("LHDC", ignoreCase = true)

    fun ldacQualityName(codecSpecific1: Long): String = when (codecSpecific1) {
        CodecConstants.LDAC_QUALITY_DEFAULT -> "默认"
        CodecConstants.LDAC_QUALITY_HIGH -> "音质优先 (990/909 kbps)"
        CodecConstants.LDAC_QUALITY_BALANCED -> "均衡质量 (660/606 kbps)"
        CodecConstants.LDAC_QUALITY_CONNECTION -> "连接优先 (330/303 kbps)"
        CodecConstants.LDAC_QUALITY_ADAPTIVE -> "自适应比特率 (Best Effort)"
        else -> "自定义 ($codecSpecific1)"
    }

    fun lhdcQualityName(codecSpecific1: Long): String {
        if (codecSpecific1 == 0L) return "默认"
        if ((codecSpecific1 and CodecConstants.LHDC_QUALITY_FLAG) != 0L) {
            val index = codecSpecific1 and 0x7FFFL
            return when (index) {
                0L -> "Option 1 (低延迟优先 · 256 kbps)"
                1L -> "Option 2 (连接优先 · 400 kbps)"
                2L -> "Option 3 (均衡模式 · 500/560 kbps)"
                3L -> "Option 4 (音质优先 · 900 kbps)"
                4L -> "Option 5 (自适应码率 · Best effort)"
                in 5L..CodecConstants.LHDC_MAX_OPTION_INDEX ->
                    "Option ${index + 1} (扩展兼容档位)"
                else -> "自定义 ($codecSpecific1)"
            }
        }
        return "自定义 ($codecSpecific1)"
    }

    fun lhdcQualityChipLabel(codecSpecific1: Long): String {
        if (codecSpecific1 == 0L) return "默认"
        if ((codecSpecific1 and CodecConstants.LHDC_QUALITY_FLAG) != 0L) {
            val index = codecSpecific1 and 0x7FFFL
            return when (index) {
                0L -> "Option 1 · 256k 低延迟"
                1L -> "Option 2 · 400k 稳连"
                2L -> "Option 3 · 500/560k 均衡"
                3L -> "Option 4 · 900k 音质"
                4L -> "Option 5 · 自适应"
                in 5L..CodecConstants.LHDC_MAX_OPTION_INDEX -> "Option ${index + 1} (扩展)"
                else -> "自定义 ($codecSpecific1)"
            }
        }
        return "自定义 ($codecSpecific1)"
    }

    fun lhdcLatencyName(codecSpecific2: Long): String {
        if (codecSpecific2 == 0L) return "默认"
        val low16 = codecSpecific2 and 0xFFFFL
        return when (low16) {
            CodecConstants.LHDC_LATENCY_LOW -> "低延迟 (50~100ms)"
            CodecConstants.LHDC_LATENCY_MEDIUM -> "中延迟 (150~200ms)"
            CodecConstants.LHDC_LATENCY_HIGH -> "高延迟 (300~500ms)"
            else -> "自定义 ($codecSpecific2)"
        }
    }

    fun normalizeCodecSpecific2(codecName: String, codecSpecific2: Long): Long {
        if (!isLhdc(codecName) || codecSpecific2 == 0L) return codecSpecific2
        val low16 = codecSpecific2 and 0xFFFFL
        return if (low16 in CodecConstants.LHDC_LATENCY_LOW..CodecConstants.LHDC_LATENCY_HIGH) {
            low16
        } else {
            codecSpecific2
        }
    }

    fun matchesLhdcLatencyOption(value: Long, option: Long): Boolean {
        if (option == 0L) return value == 0L
        return (value and 0xFFFFL) == (option and 0xFFFFL)
    }

    /**
     * 剥离部分 OEM ROM 在 LHDC codecSpecific1 高位附加的状态/采样率标志位，
     * 规范化为标准的 `0x8000 | index` 档位常量。
     */
    fun normalizeCodecSpecific1(codecName: String, codecSpecific1: Long): Long {
        if (isLhdc(codecName) && (codecSpecific1 and CodecConstants.LHDC_QUALITY_FLAG) != 0L) {
            val index = codecSpecific1 and 0x7FFFL
            if (index in 0L..CodecConstants.LHDC_MAX_OPTION_INDEX) {
                return index or CodecConstants.LHDC_QUALITY_FLAG
            }
        }
        return codecSpecific1
    }

    /**
     * 判断两个 LHDC codecSpecific1 值是否对应同一质量档位（兼容高位带 ROM 扩展标志的值）。
     */
    fun matchesLhdcOption(value: Long, option: Long): Boolean {
        if (option == 0L) return value == 0L
        if ((value and CodecConstants.LHDC_QUALITY_FLAG) == 0L ||
            (option and CodecConstants.LHDC_QUALITY_FLAG) == 0L
        ) {
            return value == option
        }
        val valIdx = value and 0x7FFFL
        val optIdx = option and 0x7FFFL
        return valIdx in 0L..CodecConstants.LHDC_MAX_OPTION_INDEX && valIdx == optIdx
    }

    /**
     * 计算用于 UI 展示的比特率信息：
     * - LDAC 可直接通过 codecSpecific1 读取准确档位；
     * - 其他编码在 Android A2DP API 未暴露实时 bitpool/动态码率时，明确标注参考范围。
     * 返回 Pair(文案, 是否为系统真实读出的档位)。
     */
    fun resolveBitrateDisplay(
        codecName: String,
        codecSpecific1: Long,
        sampleRateMask: Int,
        channelModeMask: Int
    ): Pair<String, Boolean> {
        if (isLdac(codecName)) {
            val measured = when (codecSpecific1) {
                CodecConstants.LDAC_QUALITY_HIGH ->
                    if (sampleRateMask == CodecConstants.SAMPLE_RATE_44100 ||
                        sampleRateMask == CodecConstants.SAMPLE_RATE_88200
                    ) "909 kbps (音质优先)" else "990 kbps (音质优先)"
                CodecConstants.LDAC_QUALITY_BALANCED ->
                    if (sampleRateMask == CodecConstants.SAMPLE_RATE_44100 ||
                        sampleRateMask == CodecConstants.SAMPLE_RATE_88200
                    ) "606 kbps (均衡模式)" else "660 kbps (均衡模式)"
                CodecConstants.LDAC_QUALITY_CONNECTION ->
                    if (sampleRateMask == CodecConstants.SAMPLE_RATE_44100 ||
                        sampleRateMask == CodecConstants.SAMPLE_RATE_88200
                    ) "303 kbps (连接优先)" else "330 kbps (连接优先)"
                CodecConstants.LDAC_QUALITY_ADAPTIVE -> "303–990 kbps (自适应)"
                else -> "默认 (自适应 303–990 kbps)"
            }
            return measured to true
        }

        if (isLhdc(codecName)) {
            return lhdcQualityName(codecSpecific1) to (codecSpecific1 != 0L)
        }

        val upper = codecName.uppercase()
        val ref = when {
            upper.contains("APTX ADAPTIVE") -> "279–420 kbps (协议参考，动态调整)"
            upper.contains("APTX HD") -> "576 kbps (协议参考固定码率)"
            upper.contains("APTX LL") || upper.contains("LOW LATENCY") -> "352 kbps (协议参考)"
            upper.contains("APTX") -> "352–384 kbps (协议参考)"
            upper.contains("AAC") -> "256–320 kbps (协议参考，典型范围)"
            upper.contains("SBC") -> {
                if (channelModeMask == CodecConstants.CHANNEL_MODE_MONO) "~192 kbps (协议参考)"
                else "~328 kbps (协议参考)"
            }
            upper.contains("LC3") -> "160–345 kbps (LE Audio 参考)"
            else -> "由系统动态协商"
        }
        return ref to false
    }

    fun sampleRateShortNameFromHz(sampleRateHz: Int): String = when (sampleRateHz) {
        44100 -> "44.1k"
        48000 -> "48k"
        88200 -> "88.2k"
        96000 -> "96k"
        176400 -> "176.4k"
        192000 -> "192k"
        else -> if (sampleRateHz > 0) "${sampleRateHz / 1000}k" else "-"
    }

    fun isHiResSampleRate(sampleRateMask: Int): Boolean =
        sampleRateMask == CodecConstants.SAMPLE_RATE_88200 ||
            sampleRateMask == CodecConstants.SAMPLE_RATE_96000 ||
            sampleRateMask == CodecConstants.SAMPLE_RATE_176400 ||
            sampleRateMask == CodecConstants.SAMPLE_RATE_192000

    /**
     * 合并 Alternative Method 回填逻辑后的实际待下发请求。
     */
    fun resolveEffectiveRequest(
        request: CodecPresetRequest,
        currentSampleRate: Int,
        currentBitsPerSample: Int,
        currentChannelMode: Int,
        currentCodecSpecific1: Long,
        currentCodecSpecific2: Long = 0L,
        useAlternativeMethod: Boolean,
        hasCurrentSameCodec: Boolean
    ): CodecPresetRequest {
        if (!useAlternativeMethod || !hasCurrentSameCodec) {
            return request
        }
        return CodecPresetRequest(
            codecType = request.codecType,
            sampleRate = if (request.sampleRate == 0) currentSampleRate else request.sampleRate,
            bitsPerSample = if (request.bitsPerSample == 0) currentBitsPerSample else request.bitsPerSample,
            channelMode = if (request.channelMode == 0) currentChannelMode else request.channelMode,
            codecSpecific1 = if (request.codecSpecific1 == 0L) currentCodecSpecific1 else request.codecSpecific1,
            codecSpecific2 = if (request.codecSpecific2 == 0L) currentCodecSpecific2 else request.codecSpecific2
        )
    }

    fun isSameConfig(
        currentType: Int,
        currentSampleRate: Int,
        currentBitsPerSample: Int,
        currentChannelMode: Int,
        currentSpecific1: Long,
        target: CodecPresetRequest,
        currentSpecific2: Long = 0L
    ): Boolean {
        val sameSpecific1 = currentSpecific1 == target.codecSpecific1 ||
            (target.codecSpecific1 != 0L &&
                (target.codecSpecific1 and CodecConstants.LHDC_QUALITY_FLAG) != 0L &&
                matchesLhdcOption(currentSpecific1, target.codecSpecific1))
        val sameSpecific2 = currentSpecific2 == target.codecSpecific2 ||
            (target.codecSpecific2 != 0L &&
                matchesLhdcLatencyOption(currentSpecific2, target.codecSpecific2))
        return currentType == target.codecType &&
            currentSampleRate == target.sampleRate &&
            currentBitsPerSample == target.bitsPerSample &&
            currentChannelMode == target.channelMode &&
            sameSpecific1 &&
            sameSpecific2
    }

    /**
     * 根据设备支持能力构造常用预设或安全回退请求。
     */
    fun buildPresetRequest(
        preset: CodecQuickPreset,
        deviceCodecs: List<CodecCapability>,
        activeCodec: ActiveCodecInfo?
    ): CodecPresetRequest? {
        if (deviceCodecs.isEmpty() && activeCodec == null) return null

        return when (preset) {
            CodecQuickPreset.SAFE_FALLBACK -> {
                val targetCap = deviceCodecs.firstOrNull { it.codecType == activeCodec?.codecType }
                    ?: deviceCodecs.firstOrNull { it.codecName.equals("SBC", ignoreCase = true) }
                    ?: deviceCodecs.firstOrNull()
                val type = targetCap?.codecType ?: activeCodec?.codecType ?: return null
                val safeRate = when {
                    targetCap?.sampleRates?.contains(CodecConstants.SAMPLE_RATE_48000) == true ->
                        CodecConstants.SAMPLE_RATE_48000
                    targetCap?.sampleRates?.contains(CodecConstants.SAMPLE_RATE_44100) == true ->
                        CodecConstants.SAMPLE_RATE_44100
                    else -> targetCap?.sampleRates?.firstOrNull() ?: 0
                }
                val safeBits = if (targetCap?.bitsPerSample?.contains(CodecConstants.BITS_PER_SAMPLE_16) == true) {
                    CodecConstants.BITS_PER_SAMPLE_16
                } else 0
                val stereo = if (targetCap?.channelModes?.contains(CodecConstants.CHANNEL_MODE_STEREO) == true) {
                    CodecConstants.CHANNEL_MODE_STEREO
                } else 0
                CodecPresetRequest(
                    codecType = type,
                    sampleRate = safeRate,
                    bitsPerSample = safeBits,
                    channelMode = stereo,
                    codecSpecific1 = 0L,
                    codecSpecific2 = 0L
                )
            }
            CodecQuickPreset.HI_RES -> {
                val cap = pickCodecByPriority(
                    deviceCodecs,
                    listOf("LDAC", "LHDC V5", "LHDC", "APTX HD", "APTX ADAPTIVE", "LC3", "AAC", "SBC")
                ) ?: return null
                val bestSr = cap.sampleRates.maxOrNull() ?: 0
                val bestBits = cap.bitsPerSample.maxOrNull() ?: 0
                val stereo = pickStereoOrDefault(cap)
                val specific1 = when {
                    isLdac(cap.codecName) -> CodecConstants.LDAC_QUALITY_HIGH
                    isLhdc(cap.codecName) -> 3L or CodecConstants.LHDC_QUALITY_FLAG // Option 4 (900kbps)
                    else -> 0L
                }
                CodecPresetRequest(
                    codecType = cap.codecType,
                    sampleRate = bestSr,
                    bitsPerSample = bestBits,
                    channelMode = stereo,
                    codecSpecific1 = specific1,
                    codecSpecific2 = 0L
                )
            }
            CodecQuickPreset.STABLE_COMMUTE -> {
                val cap = pickCodecByPriority(
                    deviceCodecs,
                    listOf("AAC", "LHDC", "LDAC", "APTX", "SBC")
                ) ?: return null
                val stableSr = when {
                    cap.sampleRates.contains(CodecConstants.SAMPLE_RATE_48000) -> CodecConstants.SAMPLE_RATE_48000
                    cap.sampleRates.contains(CodecConstants.SAMPLE_RATE_44100) -> CodecConstants.SAMPLE_RATE_44100
                    else -> cap.sampleRates.firstOrNull() ?: 0
                }
                val specific1 = when {
                    isLdac(cap.codecName) -> CodecConstants.LDAC_QUALITY_CONNECTION
                    isLhdc(cap.codecName) -> 1L or CodecConstants.LHDC_QUALITY_FLAG // Option 2 (400kbps)
                    else -> 0L
                }
                CodecPresetRequest(
                    codecType = cap.codecType,
                    sampleRate = stableSr,
                    bitsPerSample = 0,
                    channelMode = pickStereoOrDefault(cap),
                    codecSpecific1 = specific1,
                    codecSpecific2 = 0L
                )
            }
            CodecQuickPreset.LOW_LATENCY -> {
                val cap = pickCodecByPriority(
                    deviceCodecs,
                    listOf("APTX LL", "LOW LATENCY", "LC3", "LHDC", "APTX ADAPTIVE", "APTX", "SBC")
                ) ?: return null
                val sr = when {
                    cap.sampleRates.contains(CodecConstants.SAMPLE_RATE_48000) -> CodecConstants.SAMPLE_RATE_48000
                    else -> cap.sampleRates.firstOrNull() ?: 0
                }
                val specific1 = if (isLhdc(cap.codecName)) {
                    0L or CodecConstants.LHDC_QUALITY_FLAG // Option 1 (256kbps 低延迟优先)
                } else 0L
                val specific2 = if (isLhdc(cap.codecName)) {
                    CodecConstants.LHDC_LATENCY_LOW
                } else 0L
                CodecPresetRequest(
                    codecType = cap.codecType,
                    sampleRate = sr,
                    bitsPerSample = 0,
                    channelMode = pickStereoOrDefault(cap),
                    codecSpecific1 = specific1,
                    codecSpecific2 = specific2
                )
            }
        }
    }

    /**
     * 判定当前实际生效编码是否命中某个一键场景预设（同一时刻最多返回 1 个精确命中项）。
     */
    fun resolveMatchedPreset(
        deviceCodecs: List<CodecCapability>,
        activeCodec: ActiveCodecInfo?
    ): CodecQuickPreset? {
        if (activeCodec == null || deviceCodecs.isEmpty()) return null
        val checkOrder = listOf(
            CodecQuickPreset.HI_RES,
            CodecQuickPreset.LOW_LATENCY,
            CodecQuickPreset.STABLE_COMMUTE,
            CodecQuickPreset.SAFE_FALLBACK
        )
        return checkOrder.firstOrNull { preset ->
            val target = buildPresetRequest(preset, deviceCodecs, activeCodec) ?: return@firstOrNull false
            doesActiveMatchPreset(activeCodec, target, preset)
        }
    }

    private fun doesActiveMatchPreset(
        active: ActiveCodecInfo,
        target: CodecPresetRequest,
        preset: CodecQuickPreset
    ): Boolean {
        if (active.codecType != target.codecType) return false
        if (target.sampleRate != 0 && active.sampleRate != target.sampleRate) return false
        if (target.bitsPerSample != 0 && active.bitsPerSample != target.bitsPerSample) return false
        if (target.channelMode != 0 && active.channelMode != target.channelMode) return false

        if (isLdac(active.codecName)) {
            val specific1Match = when {
                preset == CodecQuickPreset.SAFE_FALLBACK && target.codecSpecific1 == 0L ->
                    active.codecSpecific1 == 0L || active.codecSpecific1 == CodecConstants.LDAC_QUALITY_ADAPTIVE
                else -> active.codecSpecific1 == target.codecSpecific1
            }
            if (!specific1Match) return false
        } else if (isLhdc(active.codecName)) {
            val specific1Match = when {
                target.codecSpecific1 != 0L -> matchesLhdcOption(active.codecSpecific1, target.codecSpecific1)
                preset == CodecQuickPreset.SAFE_FALLBACK -> {
                    val norm = normalizeCodecSpecific1(active.codecName, active.codecSpecific1)
                    norm == 0L || norm == (4L or CodecConstants.LHDC_QUALITY_FLAG)
                }
                else -> active.codecSpecific1 == 0L
            }
            if (!specific1Match) return false

            val specific2Match = when {
                target.codecSpecific2 != 0L -> {
                    active.codecSpecific2 == 0L ||
                        matchesLhdcLatencyOption(active.codecSpecific2, target.codecSpecific2)
                }
                preset == CodecQuickPreset.SAFE_FALLBACK -> active.codecSpecific2 == 0L
                else -> true
            }
            if (!specific2Match) return false
        }
        return true
    }

    private fun pickCodecByPriority(
        deviceCodecs: List<CodecCapability>,
        nameOrder: List<String>
    ): CodecCapability? {
        for (keyword in nameOrder) {
            val found = deviceCodecs.firstOrNull { it.codecName.contains(keyword, ignoreCase = true) }
            if (found != null) return found
        }
        return deviceCodecs.firstOrNull()
    }

    private fun pickStereoOrDefault(cap: CodecCapability): Int =
        if (cap.channelModes.contains(CodecConstants.CHANNEL_MODE_STEREO)) {
            CodecConstants.CHANNEL_MODE_STEREO
        } else {
            cap.channelModes.firstOrNull() ?: 0
        }

    fun formatPresetSummary(
        request: CodecPresetRequest,
        deviceCodecs: List<CodecCapability>
    ): String {
        val name = deviceCodecs.firstOrNull { it.codecType == request.codecType }?.codecName
            ?: defaultCodecName(request.codecType)
        val parts = mutableListOf(name)
        if (request.sampleRate != 0) parts.add(sampleRateShortName(request.sampleRate))
        if (request.bitsPerSample != 0) parts.add(bitsPerSampleName(request.bitsPerSample))
        if (isLdac(name) && request.codecSpecific1 != 0L) {
            parts.add(ldacQualityName(request.codecSpecific1))
        } else if (isLhdc(name) && request.codecSpecific1 != 0L) {
            parts.add(lhdcQualityChipLabel(request.codecSpecific1))
        }
        if (isLhdc(name) && request.codecSpecific2 != 0L) {
            parts.add(lhdcLatencyName(request.codecSpecific2))
        }
        return parts.joinToString(" • ")
    }

    fun formatActiveSummary(active: ActiveCodecInfo?): String {
        if (active == null) return "未读取到生效编码"
        val parts = mutableListOf(
            active.codecName,
            sampleRateShortName(active.sampleRate),
            bitsPerSampleName(active.bitsPerSample)
        )
        if (isLdac(active.codecName) && active.codecSpecific1 != 0L) {
            parts.add(ldacQualityName(active.codecSpecific1))
        } else if (isLhdc(active.codecName) && active.codecSpecific1 != 0L) {
            parts.add(lhdcQualityChipLabel(active.codecSpecific1))
        }
        if (isLhdc(active.codecName) && active.codecSpecific2 != 0L) {
            parts.add(lhdcLatencyName(active.codecSpecific2))
        }
        return parts.joinToString(" • ")
    }

    /**
     * 比对切换请求与 200ms 后实际回读的协议栈配置，判断固件是否进行了降级或回退。
     */
    fun evaluateNegotiationOutcome(
        requested: CodecPresetRequest,
        actual: ActiveCodecInfo?,
        deviceCodecs: List<CodecCapability>,
        triggerSource: String,
        timestampMs: Long
    ): CodecAuditRecord {
        val reqSummary = formatPresetSummary(requested, deviceCodecs)
        val actSummary = formatActiveSummary(actual)
        if (actual == null) {
            return CodecAuditRecord(
                timestampMs = timestampMs,
                triggerSource = triggerSource,
                requestedSummary = reqSummary,
                actualSummary = actSummary,
                isDowngradedOrFallback = true,
                note = "未读取到回读状态（可能设备已断开）"
            )
        }

        val issues = mutableListOf<String>()
        if (actual.codecType != requested.codecType) {
            val reqName = deviceCodecs.firstOrNull { it.codecType == requested.codecType }?.codecName
                ?: defaultCodecName(requested.codecType)
            issues.add("编码回退: $reqName → ${actual.codecName}")
        } else {
            if (requested.sampleRate != 0 && actual.sampleRate != requested.sampleRate) {
                issues.add("采样率变更: ${sampleRateShortName(requested.sampleRate)} → ${sampleRateShortName(actual.sampleRate)}")
            }
            if (requested.bitsPerSample != 0 && actual.bitsPerSample != requested.bitsPerSample) {
                issues.add("位深变更: ${bitsPerSampleName(requested.bitsPerSample)} → ${bitsPerSampleName(actual.bitsPerSample)}")
            }
            if (requested.channelMode != 0 && actual.channelMode != requested.channelMode) {
                issues.add("声道变更: ${channelModeName(requested.channelMode)} → ${channelModeName(actual.channelMode)}")
            }
            if (requested.codecSpecific1 != 0L) {
                val qMatch = if (isLhdc(actual.codecName)) {
                    matchesLhdcOption(actual.codecSpecific1, requested.codecSpecific1)
                } else {
                    actual.codecSpecific1 == requested.codecSpecific1
                }
                if (!qMatch) {
                    issues.add("质量档位被固件调整")
                }
            }
            if (requested.codecSpecific2 != 0L &&
                !matchesLhdcLatencyOption(actual.codecSpecific2, requested.codecSpecific2)
            ) {
                issues.add("延迟模式被固件忽略/调整")
            }
        }

        return CodecAuditRecord(
            timestampMs = timestampMs,
            triggerSource = triggerSource,
            requestedSummary = reqSummary,
            actualSummary = actSummary,
            isDowngradedOrFallback = issues.isNotEmpty(),
            note = if (issues.isEmpty()) "完全生效" else issues.joinToString("；")
        )
    }
}

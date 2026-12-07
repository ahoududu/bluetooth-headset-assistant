package com.bha.assistant.bluetooth

/**
 * Android A2DP 编解码器位掩码、优先级与 LDAC/LHDC 质量常量定义。
 */
object CodecConstants {
    const val CODEC_PRIORITY_HIGHEST = 1_000_000

    // 标准 A2DP codecType 默认兜底值（不同 OEM 可能新增私有编号）
    const val SOURCE_CODEC_TYPE_SBC = 0
    const val SOURCE_CODEC_TYPE_AAC = 1
    const val SOURCE_CODEC_TYPE_APTX = 2
    const val SOURCE_CODEC_TYPE_APTX_HD = 3
    const val SOURCE_CODEC_TYPE_LDAC = 4
    const val SOURCE_CODEC_TYPE_LC3 = 5
    const val SOURCE_CODEC_TYPE_OPUS = 6

    // 采样率位掩码
    const val SAMPLE_RATE_NONE = 0
    const val SAMPLE_RATE_44100 = 1
    const val SAMPLE_RATE_48000 = 2
    const val SAMPLE_RATE_88200 = 4
    const val SAMPLE_RATE_96000 = 8
    const val SAMPLE_RATE_176400 = 16
    const val SAMPLE_RATE_192000 = 32

    val ALL_SAMPLE_RATES = listOf(
        SAMPLE_RATE_44100,
        SAMPLE_RATE_48000,
        SAMPLE_RATE_88200,
        SAMPLE_RATE_96000,
        SAMPLE_RATE_176400,
        SAMPLE_RATE_192000
    )

    // 采样精度位掩码
    const val BITS_PER_SAMPLE_NONE = 0
    const val BITS_PER_SAMPLE_16 = 1
    const val BITS_PER_SAMPLE_24 = 2
    const val BITS_PER_SAMPLE_32 = 4

    val ALL_BITS_PER_SAMPLE = listOf(
        BITS_PER_SAMPLE_16,
        BITS_PER_SAMPLE_24,
        BITS_PER_SAMPLE_32
    )

    // 声道模式位掩码
    const val CHANNEL_MODE_NONE = 0
    const val CHANNEL_MODE_MONO = 1
    const val CHANNEL_MODE_STEREO = 2
    const val CHANNEL_MODE_DUAL_CHANNEL = 4

    val ALL_CHANNEL_MODES = listOf(
        CHANNEL_MODE_MONO,
        CHANNEL_MODE_STEREO,
        CHANNEL_MODE_DUAL_CHANNEL
    )

    // LDAC codecSpecific1 播放质量 / 比特率档位
    const val LDAC_QUALITY_DEFAULT = 0L
    const val LDAC_QUALITY_HIGH = 1000L       // 990/909 kbps
    const val LDAC_QUALITY_BALANCED = 1001L   // 660/606 kbps
    const val LDAC_QUALITY_CONNECTION = 1002L // 330/303 kbps
    const val LDAC_QUALITY_ADAPTIVE = 1003L   // Best effort

    val LDAC_QUALITY_OPTIONS = listOf(
        LDAC_QUALITY_ADAPTIVE,
        LDAC_QUALITY_HIGH,
        LDAC_QUALITY_BALANCED,
        LDAC_QUALITY_CONNECTION
    )

    // LHDC codecSpecific1：0x8000 | index (0..9)
    const val LHDC_QUALITY_FLAG = 0x8000L
    const val LHDC_MAX_OPTION_INDEX = 9L

    val LHDC_QUALITY_OPTIONS: List<Long> = (0L..LHDC_MAX_OPTION_INDEX).map { idx ->
        idx or LHDC_QUALITY_FLAG
    }

    // LHDC codecSpecific2：延迟模式（0xC000..0xC002 / 49152..49154）
    const val LHDC_LATENCY_FLAG = 0xC000L
    const val LHDC_LATENCY_LOW = 0xC000L    // 49152: 低延迟 (50~100ms)
    const val LHDC_LATENCY_MEDIUM = 0xC001L // 49153: 中延迟 (150~200ms)
    const val LHDC_LATENCY_HIGH = 0xC002L   // 49154: 高延迟 (300~500ms)
    const val LHDC_MAX_LATENCY_INDEX = 2L

    val LHDC_LATENCY_OPTIONS: List<Long> = listOf(
        LHDC_LATENCY_LOW,
        LHDC_LATENCY_MEDIUM,
        LHDC_LATENCY_HIGH
    )
}

/**
 * 常用一键编码预设场景。
 */
enum class CodecQuickPreset(val label: String, val subtitle: String) {
    HI_RES("Hi-Res 音质", "优先高规格采样率与高码率"),
    STABLE_COMMUTE("通勤稳连", "降低码率增强抗干扰与稳定性"),
    LOW_LATENCY("游戏低延迟", "优先低延迟编解码器与低延迟模式"),
    SAFE_FALLBACK("安全默认 48kHz", "遇到高规格无声时一键安全回退")
}

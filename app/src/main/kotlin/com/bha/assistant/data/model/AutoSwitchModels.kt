package com.bha.assistant.data.model

import kotlinx.serialization.Serializable

/**
 * 音频均衡器（EQ）内置预设与自定义曲线枚举：
 * - bandsDb 为兼容旧版 5 段曲线（60 / 230 / 910 / 3600 / 14000 Hz）；
 * - bands10Db 为专业 10 段图形均衡曲线（31 / 62 / 125 / 250 / 500 / 1k / 2k / 4k / 8k / 16k Hz）。
 */
@Serializable
enum class EqPreset(
    val label: String,
    val bandsDb: List<Float>,
    val bands10Db: List<Float>
) {
    FLAT(
        "原声 (Flat)",
        listOf(0f, 0f, 0f, 0f, 0f),
        listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    ),
    HARMAN(
        "Harman 风格",
        listOf(3.5f, 1.5f, -0.5f, 2.0f, 3.0f),
        listOf(4.0f, 3.5f, 2.0f, 0.5f, -0.5f, 0.5f, 2.0f, 3.0f, 3.0f, 2.0f)
    ),
    BASS_BOOST(
        "低频增强",
        listOf(5.0f, 3.5f, 0.5f, -0.5f, 1.0f),
        listOf(6.0f, 5.0f, 3.5f, 1.5f, 0.0f, 0.0f, 0.0f, -0.5f, 0.5f, 1.0f)
    ),
    DEEP_SUB(
        "深潜超低音",
        listOf(7.0f, 4.0f, -0.5f, 0.0f, 1.5f),
        listOf(8.0f, 6.5f, 4.0f, 1.0f, -0.5f, 0.0f, 0.5f, 1.0f, 1.5f, 1.5f)
    ),
    VOCAL_CLEAR(
        "人声清晰",
        listOf(-1.5f, 0.5f, 3.5f, 4.0f, 1.5f),
        listOf(-2.0f, -1.5f, 0.0f, 1.5f, 3.0f, 4.0f, 4.5f, 3.0f, 1.5f, 1.0f)
    ),
    ACG_ENERGETIC(
        "ACG / 燃曲",
        listOf(3.5f, 1.0f, 1.5f, 3.5f, 4.0f),
        listOf(4.0f, 3.0f, 1.0f, 0.0f, 1.0f, 2.0f, 3.5f, 4.0f, 4.5f, 3.5f)
    ),
    ROCK_LIVE(
        "摇滚现场",
        listOf(4.5f, 2.0f, -1.0f, 3.0f, 4.0f),
        listOf(5.0f, 4.0f, 2.0f, -0.5f, -1.5f, 0.5f, 2.5f, 3.5f, 4.0f, 3.5f)
    ),
    ELECTRONIC(
        "电音舞曲",
        listOf(5.5f, 2.5f, -1.5f, 2.5f, 4.5f),
        listOf(6.5f, 5.0f, 2.5f, -0.5f, -1.5f, -0.5f, 1.5f, 3.5f, 5.0f, 4.5f)
    ),
    CLASSICAL(
        "古典弦乐",
        listOf(2.0f, 1.0f, 0.0f, 1.5f, 3.0f),
        listOf(2.5f, 2.0f, 1.0f, 0.0f, -0.5f, 0.0f, 1.0f, 2.5f, 3.5f, 3.0f)
    ),
    BRIGHT_AIR(
        "清亮空气感",
        listOf(-1.0f, 0.0f, 1.0f, 3.5f, 5.0f),
        listOf(-1.5f, -1.0f, 0.0f, 0.5f, 1.0f, 1.5f, 2.5f, 4.0f, 5.0f, 5.5f)
    ),
    LATE_NIGHT(
        "深夜柔听",
        listOf(2.5f, 1.5f, 1.0f, 0.5f, -1.5f),
        listOf(3.0f, 2.5f, 1.5f, 1.0f, 1.0f, 1.0f, 0.5f, -0.5f, -1.5f, -2.5f)
    ),
    CUSTOM(
        "自定义曲线",
        listOf(0f, 0f, 0f, 0f, 0f),
        listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    )
}

/**
 * 3 段多段动态压缩（MBC）增强模式。
 */
@Serializable
enum class DynamicContourMode(val label: String, val subtitle: String) {
    OFF("关闭", "保持原始动态起伏"),
    PUNCHY("流行饱满", "适度托举中低频细节与紧凑动态"),
    NIGHT_LEVELING("夜间均衡压限", "自动压制突发响声并提亮轻声人声")
}

/**
 * 用户保存的独立调音方案（可一键切换不同耳机或曲风）。
 */
@Serializable
data class SavedEqProfile(
    val id: String,
    val name: String,
    val bands10Db: List<Float> = List(10) { 0f },
    val preAmpDb: Float = 0f,
    val channelBalanceDb: Float = 0f,
    val bassBoostEnabled: Boolean = false,
    val bassBoostStrength: Int = 350,
    val loudnessEnabled: Boolean = false,
    val loudnessGainMb: Int = 600,
    val dynamicMode: DynamicContourMode = DynamicContourMode.OFF,
    val limiterEnabled: Boolean = true
) {
    fun sanitized(): SavedEqProfile {
        val safeBands10 = List(10) { idx ->
            bands10Db.getOrElse(idx) { 0f }.coerceIn(-12f, 12f)
        }
        return copy(
            id = id.ifBlank { "profile_${name.hashCode()}" },
            name = name.ifBlank { "自定义调音" },
            bands10Db = safeBands10,
            preAmpDb = preAmpDb.coerceIn(-12f, 6f),
            channelBalanceDb = channelBalanceDb.coerceIn(-6f, 6f),
            bassBoostStrength = bassBoostStrength.coerceIn(0, 1000),
            loudnessGainMb = loudnessGainMb.coerceIn(0, 1500)
        )
    }
}

/**
 * 全局 AudioFX 音效配置。
 */
@Serializable
data class AudioFxSettings(
    val eqEnabled: Boolean = false,
    val eqPreset: EqPreset = EqPreset.FLAT,
    val customBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val customBands10Db: List<Float> = emptyList(),
    val loudnessEnabled: Boolean = false,
    val loudnessGainMb: Int = 600,
    val useDynamicsProcessing: Boolean = true,
    val preAmpDb: Float = 0f,
    val channelBalanceDb: Float = 0f,
    val limiterEnabled: Boolean = true,
    val dynamicMode: DynamicContourMode = DynamicContourMode.OFF,
    val bassBoostEnabled: Boolean = false,
    val bassBoostStrength: Int = 350,
    val abBypassPreview: Boolean = false,
    val savedProfiles: List<SavedEqProfile> = emptyList(),
    val activeSavedProfileId: String? = null
) {
    fun sanitized(): AudioFxSettings {
        val safeBands = List(5) { idx ->
            customBandsDb.getOrElse(idx) { 0f }.coerceIn(-12f, 12f)
        }
        val safeBands10 = if (customBands10Db.isEmpty()) {
            emptyList()
        } else {
            List(10) { idx ->
                customBands10Db.getOrElse(idx) { 0f }.coerceIn(-12f, 12f)
            }
        }
        val safeProfiles = savedProfiles.map { it.sanitized() }
        val safeActiveId = activeSavedProfileId?.takeIf { id -> safeProfiles.any { it.id == id } }
        return copy(
            customBandsDb = safeBands,
            customBands10Db = safeBands10,
            loudnessGainMb = loudnessGainMb.coerceIn(0, 1500),
            preAmpDb = preAmpDb.coerceIn(-12f, 6f),
            channelBalanceDb = channelBalanceDb.coerceIn(-6f, 6f),
            bassBoostStrength = bassBoostStrength.coerceIn(0, 1000),
            savedProfiles = safeProfiles,
            activeSavedProfileId = safeActiveId
        )
    }
}

/**
 * 针对单个蓝牙设备（按 MAC 地址区分）的自动切换规则。
 */
@Serializable
data class DeviceAutoRule(
    val mac: String,
    val deviceName: String,
    val enabled: Boolean = true,
    val codecType: Int,
    val codecName: String,
    val sampleRate: Int = 0,
    val bitsPerSample: Int = 0,
    val channelMode: Int = 0,
    val codecSpecific1: Long = 0L,
    val codecSpecific2: Long = 0L,
    val executionDelayMs: Long = 3000L,
    val targetVolumePercent: Int? = null,
    val twoStepSwitch: Boolean = false,
    val eqPreset: EqPreset? = null,
    val loudnessEnabled: Boolean? = null
) {
    fun sanitized(): DeviceAutoRule = copy(
        mac = mac.trim(),
        deviceName = deviceName.trim().ifBlank { mac.trim() },
        codecName = codecName.trim(),
        executionDelayMs = executionDelayMs.coerceIn(500L, 15_000L),
        targetVolumePercent = targetVolumePercent?.coerceIn(0, 100)
    )
}

/**
 * 按前台应用包名触发的编码切换规则（需 UsageStats 权限）。
 */
@Serializable
data class AppCodecProfile(
    val packageName: String,
    val appName: String,
    val enabled: Boolean = true,
    val codecType: Int,
    val codecName: String,
    val sampleRate: Int = 0,
    val bitsPerSample: Int = 0,
    val channelMode: Int = 0,
    val codecSpecific1: Long = 0L,
    val codecSpecific2: Long = 0L
) {
    fun sanitized(): AppCodecProfile = copy(
        packageName = packageName.trim(),
        appName = appName.trim().ifBlank { packageName.trim() },
        codecName = codecName.trim()
    )
}

/**
 * 规则备份导出与导入结构。
 */
@Serializable
data class RulesBackupPayload(
    val version: Int = 1,
    val deviceRules: List<DeviceAutoRule> = emptyList(),
    val appProfiles: List<AppCodecProfile> = emptyList()
)

/**
 * 应用全局行为与兼容策略设置。
 */
@Serializable
data class GlobalSettings(
    val backgroundServiceEnabled: Boolean = true,
    val autoSwitchEnabled: Boolean = true,
    val useAlternativeMethod: Boolean = false,
    val preventDuplicateApply: Boolean = true,
    val showSwitchNotification: Boolean = true,
    val adaptiveSamplingEnabled: Boolean = false,
    val appAutoSwitchEnabled: Boolean = false,
    val earProtectionEnabled: Boolean = false,
    val earProtectionMaxVolumePercent: Int = 55,
    val externalControlEnabled: Boolean = false,
    val autoCheckUpdates: Boolean = true
) {
    fun sanitized(): GlobalSettings = copy(
        earProtectionMaxVolumePercent = earProtectionMaxVolumePercent.coerceIn(15, 95)
    )
}

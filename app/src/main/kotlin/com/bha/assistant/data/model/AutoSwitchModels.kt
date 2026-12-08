package com.bha.assistant.data.model

import kotlinx.serialization.Serializable

/**
 * 音频均衡器（EQ）内置预设与自定义曲线枚举（5 段中心频率：60 / 230 / 910 / 3600 / 14000 Hz）。
 */
@Serializable
enum class EqPreset(val label: String, val bandsDb: List<Float>) {
    FLAT("原声 (Flat)", listOf(0f, 0f, 0f, 0f, 0f)),
    BASS_BOOST("低频增强", listOf(5.0f, 3.5f, 0.5f, -0.5f, 1.0f)),
    VOCAL_CLEAR("人声清晰", listOf(-1.5f, 0.5f, 3.5f, 4.0f, 1.5f)),
    HARMAN("Harman 风格", listOf(3.5f, 1.5f, -0.5f, 2.0f, 3.0f)),
    CUSTOM("自定义曲线", listOf(0f, 0f, 0f, 0f, 0f))
}

/**
 * 全局 AudioFX 音效配置。
 */
@Serializable
data class AudioFxSettings(
    val eqEnabled: Boolean = false,
    val eqPreset: EqPreset = EqPreset.FLAT,
    val customBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val loudnessEnabled: Boolean = false,
    val loudnessGainMb: Int = 600,
    val useDynamicsProcessing: Boolean = true
) {
    fun sanitized(): AudioFxSettings {
        val safeBands = List(5) { idx ->
            customBandsDb.getOrElse(idx) { 0f }.coerceIn(-12f, 12f)
        }
        return copy(
            customBandsDb = safeBands,
            loudnessGainMb = loudnessGainMb.coerceIn(0, 1500)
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
    val externalControlEnabled: Boolean = false
) {
    fun sanitized(): GlobalSettings = copy(
        earProtectionMaxVolumePercent = earProtectionMaxVolumePercent.coerceIn(15, 95)
    )
}

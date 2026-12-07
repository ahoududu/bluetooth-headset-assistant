package com.bha.assistant.data.model

import kotlinx.serialization.Serializable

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
    val twoStepSwitch: Boolean = false
)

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
)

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
    val appAutoSwitchEnabled: Boolean = false
)

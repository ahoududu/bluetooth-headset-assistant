package com.bha.assistant.data.model

/**
 * 蓝牙连接与权限整体状态枚举。
 */
enum class ConnectionState {
    PERMISSION_REQUIRED,
    BLUETOOTH_OFF,
    CONNECTING,
    NO_DEVICE_CONNECTED,
    CONNECTED,
    UNSUPPORTED
}

/**
 * 编解码器读写过程中可能遇到的错误类型。
 */
enum class CodecError {
    PROFILE_PROXY_UNAVAILABLE,
    NEED_BLUETOOTH_PRIVILEGED,
    DEVICE_NOT_ASSOCIATED,
    INVOCATION_FAILED,
    UNSUPPORTED
}

/**
 * USB Type-C 有线 DAC（小尾巴）硬件能力摘要。
 */
data class UsbDacInfo(
    val productName: String,
    val sampleRatesHz: List<Int> = emptyList(),
    val channelCounts: List<Int> = emptyList(),
    val encodingLabels: List<String> = emptyList()
)

/**
 * 最近一次蓝牙耳机断连记忆（时间 + 设备 + 网络线索，协助防丢回忆）。
 */
@kotlinx.serialization.Serializable
data class LastDisconnectRecord(
    val deviceName: String,
    val mac: String,
    val timestampMs: Long,
    val note: String = ""
)

/**
 * TWS 真无线耳机三电量摘要（左耳 / 右耳 / 充电仓 / 主设备百分比，-1 或 null 表示固件未上报）。
 */
data class TriBatteryInfo(
    val leftPercent: Int? = null,
    val rightPercent: Int? = null,
    val casePercent: Int? = null,
    val mainPercent: Int? = null
) {
    val hasTriDetail: Boolean
        get() = leftPercent != null || rightPercent != null || casePercent != null
}

/**
 * LE Audio / LC3 编解码与帧间隔细节。
 */
data class LeAudioDetailInfo(
    val codecName: String = "LC3",
    val sampleRateHz: Int = 0,
    val bitsPerSample: Int = 0,
    val frameDurationLabel: String = "",
    val octetsPerFrame: Int = 0,
    val bitrateKbps: Int = 0,
    val channelCount: Int = 0
)

/**
 * Android 14/15+ LE Audio Broadcast (Auracast) 广播音频探测状态。
 */
data class AuracastStatusInfo(
    val isHardwareSupported: Boolean = false,
    val activeBroadcastCount: Int = 0,
    val summary: String = "系统未开放或未检测到 Auracast 广播"
)

/**
 * LDAC / LHDC 信号稳定性与意外降档统计。
 */
data class CodecStabilityStats(
    val sessionStartMs: Long = 0L,
    val switchCount: Int = 0,
    val unexpectedDowngradeCount: Int = 0,
    val lastDowngradeNote: String? = null,
    val shouldSuggestStableFallback: Boolean = false
)

/**
 * 已连接蓝牙音频设备的基础摘要信息。
 */
data class BluetoothDeviceSummary(
    val name: String,
    val address: String,
    val batteryLevel: Int,
    val mediaVolumePercent: Int,
    val isCdmAssociated: Boolean,
    val isBonded: Boolean,
    val triBattery: TriBatteryInfo = TriBatteryInfo()
)

/**
 * 蓝牙耳机或手机支持的单种编解码器及其可用参数选项列表。
 */
data class CodecCapability(
    val codecType: Int,
    val codecName: String,
    val sampleRates: List<Int>,
    val bitsPerSample: List<Int>,
    val channelModes: List<Int>,
    val rawSampleRateMask: Int,
    val rawBitsPerSampleMask: Int,
    val rawChannelModeMask: Int
)

/**
 * 蓝牙 A2DP 输出线程中的单条活跃音轨信息。
 */
data class ActiveAudioTrack(
    val sampleRateHz: Int,
    val uid: Int? = null,
    val packageName: String? = null,
    val appName: String? = null,
    val isPlaying: Boolean = true,
    val isAudible: Boolean = true,
    val stateCode: String = ""
)

/**
 * 当前蓝牙音频链路实际生效的编解码器与参数。
 */
data class ActiveCodecInfo(
    val codecType: Int,
    val codecName: String,
    val sampleRate: Int,
    val bitsPerSample: Int,
    val channelMode: Int,
    val codecSpecific1: Long,
    val codecSpecific2: Long = 0L,
    val qualityLabel: String?,
    val latencyLabel: String? = null,
    val bitrateLabel: String?,
    val isMeasuredBitrate: Boolean
)

/**
 * HFP 通话/语音占线状态。
 */
enum class HfpCallState(val label: String) {
    IDLE("空闲"),
    AUDIO_ACTIVE("通话/语音占线")
}

/**
 * LE Audio / LC3 链路状态。
 */
enum class LeAudioState(val label: String) {
    UNSUPPORTED("系统不支持"),
    DISCONNECTED("未连接"),
    CONNECTED("LE Audio / LC3 已连接")
}

/**
 * Android 13+ 空间音频与头部追踪状态。
 */
data class SpatializerStatus(
    val isSupported: Boolean = false,
    val isAvailable: Boolean = false,
    val isEnabled: Boolean = false,
    val isHeadTrackerAvailable: Boolean = false,
    val immersiveLevelLabel: String = "系统未支持"
)

/**
 * 编解码器切换请求与 200ms 协议栈回读实际协商结果的审计条目。
 */
data class CodecAuditRecord(
    val timestampMs: Long,
    val triggerSource: String,
    val requestedSummary: String,
    val actualSummary: String,
    val isDowngradedOrFallback: Boolean,
    val note: String
)

/**
 * 向蓝牙协议栈下发的新编解码器配置请求。
 */
data class CodecPresetRequest(
    val codecType: Int,
    val sampleRate: Int = 0,
    val bitsPerSample: Int = 0,
    val channelMode: Int = 0,
    val codecSpecific1: Long = 0L,
    val codecSpecific2: Long = 0L
)

/**
 * UI 与前台服务共同订阅的蓝牙音频状态快照。
 */
data class BluetoothAudioSnapshot(
    val connectionState: ConnectionState = ConnectionState.CONNECTING,
    val device: BluetoothDeviceSummary? = null,
    val activeCodec: ActiveCodecInfo? = null,
    val deviceSupportedCodecs: List<CodecCapability> = emptyList(),
    val phoneSupportedCodecNames: List<String> = emptyList(),
    val sourceTracks: List<ActiveAudioTrack> = emptyList(),
    val sourceSampleRateHz: Int? = null,
    val hfpState: HfpCallState = HfpCallState.IDLE,
    val hfpDeviceName: String? = null,
    val isHighResSuspendedForCall: Boolean = false,
    val leAudioState: LeAudioState = LeAudioState.UNSUPPORTED,
    val leAudioDeviceName: String? = null,
    val leAudioDetail: LeAudioDetailInfo? = null,
    val auracastStatus: AuracastStatusInfo? = null,
    val usbDacInfo: UsbDacInfo? = null,
    val currentRssiDbm: Int? = null,
    val rssiHistoryDbm: List<Int> = emptyList(),
    val stabilityStats: CodecStabilityStats = CodecStabilityStats(),
    val avrcpAbsoluteVolumeHint: String = "未检测到",
    val spatializerStatus: SpatializerStatus = SpatializerStatus(),
    val audioFxEngineName: String = "未启用",
    val negotiationAuditLogs: List<CodecAuditRecord> = emptyList(),
    val connectionHistory: List<String> = emptyList(),
    val hasDumpPermission: Boolean = false,
    val hasRecordAudioPermission: Boolean = false,
    val hasUsageStatsPermission: Boolean = false,
    val activeForegroundApp: String? = null,
    val lastError: CodecError? = null,
    val lastUpdatedAtMs: Long = 0L
)

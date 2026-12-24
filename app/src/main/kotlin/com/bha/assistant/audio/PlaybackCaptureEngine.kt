package com.bha.assistant.audio

import android.os.SystemClock
import com.bha.assistant.bluetooth.OutputPathDiagnostic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 内录播放音频采集（AudioPlaybackCapture + MediaProjection）的运行状态。
 */
enum class PlaybackCaptureStatus(val label: String) {
    IDLE("未开启"),
    STARTING("启动中"),
    ACTIVE("内录中"),
    ERROR("启动失败")
}

data class PlaybackCaptureState(
    val status: PlaybackCaptureStatus = PlaybackCaptureStatus.IDLE,
    val sampleRateHz: Int = 48_000,
    val fftSize: Int = 2048,
    val isStereo: Boolean = true,
    val errorMessage: String? = null
) {
    val isActive: Boolean get() = status == PlaybackCaptureStatus.ACTIVE
    val isStarting: Boolean get() = status == PlaybackCaptureStatus.STARTING
}

/**
 * 全局线程安全的内录频谱帧枢纽（不持有 Context/Activity 引用）。
 */
object PlaybackCaptureEngine {
    private val lock = Any()
    private var latestFrame: AudioVisualFrame? = null
    private var latestFrameAtMs: Long = 0L

    private val _state = MutableStateFlow(PlaybackCaptureState())
    val state: StateFlow<PlaybackCaptureState> = _state.asStateFlow()

    fun isActive(): Boolean = _state.value.isActive

    fun markStarting(fftSize: Int) = synchronized(lock) {
        latestFrame = null
        latestFrameAtMs = 0L
        _state.value = PlaybackCaptureState(
            status = PlaybackCaptureStatus.STARTING,
            fftSize = fftSize
        )
    }

    fun markActive(sampleRateHz: Int, fftSize: Int, isStereo: Boolean = true) = synchronized(lock) {
        _state.value = PlaybackCaptureState(
            status = PlaybackCaptureStatus.ACTIVE,
            sampleRateHz = sampleRateHz,
            fftSize = fftSize,
            isStereo = isStereo,
            errorMessage = null
        )
    }

    fun markError(message: String) = synchronized(lock) {
        latestFrame = null
        latestFrameAtMs = 0L
        _state.value = PlaybackCaptureState(
            status = PlaybackCaptureStatus.ERROR,
            errorMessage = message
        )
    }

    fun markIdle() = synchronized(lock) {
        latestFrame = null
        latestFrameAtMs = 0L
        _state.value = PlaybackCaptureState(status = PlaybackCaptureStatus.IDLE)
    }

    fun publishFrame(frame: AudioVisualFrame) = synchronized(lock) {
        latestFrame = frame
        latestFrameAtMs = SystemClock.elapsedRealtime()
    }

    fun getLatestFrame(maxAgeMs: Long = 300L): AudioVisualFrame? = synchronized(lock) {
        val f = latestFrame ?: return null
        val age = SystemClock.elapsedRealtime() - latestFrameAtMs
        if (age <= maxAgeMs) f else null
    }
}

enum class CaptureDiagnosticKind {
    NONE,
    SPATIAL_AUDIO_SPEAKER,
    SPATIAL_AUDIO_HEADSET,
    VISUALIZER_INIT_FAILED,
    OFFLOAD_OR_DIRECT_THREAD,
    MIX_SILENT_UNKNOWN,
    PLAYBACK_CAPTURE_SILENT
}

data class CaptureDiagnosticBanner(
    val kind: CaptureDiagnosticKind,
    val title: String,
    val detail: String,
    val showSwitchToPlaybackCapture: Boolean = false,
    val showOpenSoundSettings: Boolean = false,
    val showStopPlaybackCapture: Boolean = false,
    val showEnableDemo: Boolean = false
)

/**
 * 纯逻辑频谱采集异常诊断器，便于结合单元测验证各分支提示。
 */
object CaptureDiagnosticEvaluator {
    const val VISUALIZER_SILENT_THRESHOLD_MS = 1800L
    const val PLAYBACK_CAPTURE_SILENT_THRESHOLD_MS = 2600L

    fun evaluate(
        captureSource: AudioCaptureSource,
        hasRecordPermission: Boolean,
        demoPreview: Boolean,
        isMusicActive: Boolean,
        isVisualizerInitFailed: Boolean,
        consecutiveSilentMs: Long,
        isSpatializerEnabled: Boolean,
        isHeadsetConnected: Boolean,
        outputPathDiagnostic: OutputPathDiagnostic? = null,
        sessionProbeError: String? = null
    ): CaptureDiagnosticBanner? {
        if (demoPreview || !hasRecordPermission) return null

        if (captureSource == AudioCaptureSource.PLAYBACK_CAPTURE) {
            if (isMusicActive && consecutiveSilentMs >= PLAYBACK_CAPTURE_SILENT_THRESHOLD_MS) {
                return CaptureDiagnosticBanner(
                    kind = CaptureDiagnosticKind.PLAYBACK_CAPTURE_SILENT,
                    title = "内录已开启，但当前应用可能禁止捕获音频",
                    detail = "部分受 DRM 保护或声明 disallowAudioPlaybackCapture 的应用会被系统静音；可确认播放器允许内录，或切回默认混音采集。",
                    showStopPlaybackCapture = true,
                    showEnableDemo = true
                )
            }
            return null
        }

        if (!isMusicActive && !isVisualizerInitFailed) return null

        val isPersistedSilent = consecutiveSilentMs >= VISUALIZER_SILENT_THRESHOLD_MS
        if (!isVisualizerInitFailed && !isPersistedSilent) return null

        val pathHint = buildPathHint(outputPathDiagnostic, sessionProbeError)

        return when {
            isSpatializerEnabled && !isHeadsetConnected -> CaptureDiagnosticBanner(
                kind = CaptureDiagnosticKind.SPATIAL_AUDIO_SPEAKER,
                title = "检测到外放空间音效已开启，全局混音采集受限",
                detail = "当前设备外放开启空间音效/杜比全景声时，音频可能绕过 Visualizer(0) 所在的标准混音链路。$pathHint 建议切换「内录采集」（支持真立体声）或前往声音设置关闭空间音效。",
                showSwitchToPlaybackCapture = true,
                showOpenSoundSettings = true
            )
            isSpatializerEnabled && isHeadsetConnected -> CaptureDiagnosticBanner(
                kind = CaptureDiagnosticKind.SPATIAL_AUDIO_HEADSET,
                title = "空间音效已开启，当前全局混音频谱无信号",
                detail = "系统空间化处理可能旁路了 Visualizer(0) 混音通道。$pathHint 可切换「内录采集」绕过限制，或检查空间音效设置。",
                showSwitchToPlaybackCapture = true,
                showOpenSoundSettings = true
            )
            outputPathDiagnostic?.hasSpatializerThread == true ||
                outputPathDiagnostic?.hasOffloadOrDirectThread == true -> CaptureDiagnosticBanner(
                kind = CaptureDiagnosticKind.OFFLOAD_OR_DIRECT_THREAD,
                title = "检测到空间化 / 直通 (Offload) 音频输出线程",
                detail = "AudioFlinger 显示当前活跃音频绕过了普通混音链。$pathHint 建议切换「内录采集」直接镜像播放混音。",
                showSwitchToPlaybackCapture = true,
                showOpenSoundSettings = true
            )
            isVisualizerInitFailed -> CaptureDiagnosticBanner(
                kind = CaptureDiagnosticKind.VISUALIZER_INIT_FAILED,
                title = "当前设备无法初始化全局混音 Visualizer(0)",
                detail = "系统拒绝或限制了当前输出路由下的全局混音挂载。$pathHint 建议切换「内录采集」或开启演示信号预览。",
                showSwitchToPlaybackCapture = true,
                showEnableDemo = true
            )
            else -> CaptureDiagnosticBanner(
                kind = CaptureDiagnosticKind.MIX_SILENT_UNKNOWN,
                title = "正在播放音频，但全局混音采集持续无信号",
                detail = "外放音效增强、杜比全景声或厂商音频引擎可能旁路了 mix 音轨。$pathHint 可一键切换「内录采集」（需授权屏幕捕获）获取真立体声频谱。",
                showSwitchToPlaybackCapture = true,
                showOpenSoundSettings = true,
                showEnableDemo = true
            )
        }
    }

    private fun buildPathHint(diag: OutputPathDiagnostic?, sessionProbeError: String?): String {
        val parts = buildList {
            if (diag != null) {
                if (diag.activeDevices.isNotEmpty()) {
                    add("输出：${diag.activeDevices.joinToString("/")}")
                }
                if (diag.threadFlags.isNotEmpty()) {
                    add("线程：${diag.threadFlags.joinToString("/")}")
                }
            }
            if (!sessionProbeError.isNullOrBlank()) {
                add("直连探测失败：$sessionProbeError")
            }
        }
        return if (parts.isEmpty()) "" else "（${parts.joinToString("，")}）"
    }
}

package com.bha.assistant.ui

import android.app.Activity
import android.media.AudioManager
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.bha.assistant.audio.AudioCaptureSource
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.audio.BeatOnsetDetector
import com.bha.assistant.audio.CaptureDiagnosticBanner
import com.bha.assistant.audio.CaptureDiagnosticEvaluator
import com.bha.assistant.audio.CaptureDiagnosticKind
import com.bha.assistant.audio.PlaybackCaptureEngine
import com.bha.assistant.audio.PlaybackCaptureState
import com.bha.assistant.audio.PlaybackCaptureStatus
import com.bha.assistant.audio.SharedVisualizerHub
import com.bha.assistant.audio.VisualizerHardwareInfo
import com.bha.assistant.bluetooth.AudioFlingerProbe
import com.bha.assistant.bluetooth.OutputPathDiagnostic
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.BuiltInVisualizerPresetSpec
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.CustomVisualizerPreset
import com.bha.assistant.data.model.FrequencyBandRange
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.VisualizerCardTheme
import com.bha.assistant.data.model.VisualizerLayoutOps
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerPresetCategory
import com.bha.assistant.data.model.VisualizerPresets
import com.bha.assistant.data.model.VisualizerRenderStyle
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.service.LrcLine
import com.bha.assistant.service.LyricsEngine
import com.bha.assistant.service.MediaSessionRepository
import com.bha.assistant.service.NowPlayingState
import com.bha.assistant.sync.LanAudioStreamEngine
import com.bha.assistant.sync.LanRemoteCommand
import com.bha.assistant.sync.LanSyncAndRemoteManager
import com.bha.assistant.ui.theme.MonoMetricStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun VisualizerStudioScreen(
    snapshot: BluetoothAudioSnapshot,
    workspaceConfig: VisualizerWorkspaceConfig,
    isFullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onStartPlaybackCapture: () -> Unit = {},
    onStopPlaybackCapture: () -> Unit = {},
    onOpenSoundSettings: () -> Unit = {},
    onSetGridColumns: (Int) -> Unit,
    onApplyPreset: (Int) -> Unit,
    onApplyCustomPreset: (String) -> Unit = {},
    onSaveCustomPreset: (String, String, String?) -> Unit = { _, _, _ -> },
    onDeleteCustomPreset: (String) -> Unit = {},
    onRestoreAutoSavedDraft: () -> Unit = {},
    onUndoPresetSwitch: () -> Unit = {},
    onDismissPresetUndoBanner: () -> Unit = {},
    onAddModule: (VisualizerWidgetType) -> Unit,
    onDuplicateModule: (String) -> Unit,
    onRemoveModule: (String) -> Unit,
    onMoveModule: (String, Int) -> Unit,
    onReorderModule: (String, String) -> Unit = { _, _ -> },
    onUpdateModule: (String, (VisualizerModuleConfig) -> VisualizerModuleConfig) -> Unit,
    onToggleStudioMinimalMode: () -> Unit = {},
    onToggleNowPlayingOverlay: () -> Unit = {},
    onToggleLyricsOverlay: () -> Unit = {},
    onToggleScreensaverClock: () -> Unit = {},
    onToggleFullscreenCarousel: () -> Unit = {},
    onCycleCarouselInterval: () -> Unit = {},
    onToggleTrackSwitchEffect: () -> Unit = {},
    discoveredLanPeers: List<com.bha.assistant.sync.LanPeerInfo> = emptyList(),
    lanLocalEndpoint: String? = null,
    onBuildPresetShareJson: suspend () -> String = { "" },
    onImportPresetShareJson: suspend (String) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    onPushPresetShareToPeer: suspend (String, Int) -> Result<String> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    onShowMessage: (String) -> Unit = {},
    lanStreamSenderEnabled: Boolean = false,
    lanStreamReceiverEnabled: Boolean = false,
    onToggleCompactMultiColumn: () -> Unit = {},
    onUpdateSamplingConfig: (Int?, Int?, Int?, Int?) -> Unit = { _, _, _, _ -> },
    onUpdateDesktopWidgetStyle: (WidgetVisualizerStyle, VisualizerPalette, WidgetRefreshMode, Boolean, Int) -> Unit,
    onCycleStudioFps: () -> Unit = {},
    remoteCommandEvent: Pair<Long, LanRemoteCommand>? = null,
    onStudioLiveStateChange: (Boolean, Boolean, String, Boolean) -> Unit = { _, _, _, _ -> }
) {
    val context = LocalContext.current
    val view = LocalView.current
    val audioManager = remember(context) { context.getSystemService(AudioManager::class.java) }
    val playbackCaptureState by PlaybackCaptureEngine.state.collectAsStateWithLifecycle()
    val localNowPlaying by MediaSessionRepository.state.collectAsStateWithLifecycle()
    val lanReceivedFrame by LanAudioStreamEngine.latestReceived.collectAsStateWithLifecycle()
    val latestPlaybackActive by rememberUpdatedState(playbackCaptureState.isActive)
    val latestSnapshot by rememberUpdatedState(snapshot)
    val latestSenderEnabled by rememberUpdatedState(lanStreamSenderEnabled)
    val latestReceiverEnabled by rememberUpdatedState(lanStreamReceiverEnabled)

    val effectiveNowPlaying = remember(localNowPlaying, lanReceivedFrame, lanStreamReceiverEnabled) {
        val rf = lanReceivedFrame
        if (lanStreamReceiverEnabled && rf != null && rf.title.isNotBlank()) {
            NowPlayingState(
                hasListenerPermission = true,
                isActive = true,
                title = rf.title,
                artist = rf.artist,
                isPlaying = true,
                positionMs = rf.positionMs,
                durationMs = rf.durationMs,
                positionUpdatedElapsedMs = rf.receivedElapsedMs,
                albumPalette = rf.albumPalette
            )
        } else {
            localNowPlaying
        }
    }

    var clockNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(
        workspaceConfig.screensaverClockEnabled,
        workspaceConfig.showNowPlayingOverlay,
        workspaceConfig.showLyricsOverlay,
        isFullscreen
    ) {
        if (isFullscreen && (workspaceConfig.screensaverClockEnabled || workspaceConfig.showNowPlayingOverlay || workspaceConfig.showLyricsOverlay)) {
            while (isActive) {
                clockNowMs = System.currentTimeMillis()
                delay(500L)
            }
        }
    }

    var lrcLines by remember { mutableStateOf<List<LrcLine>>(emptyList()) }
    LaunchedEffect(
        effectiveNowPlaying.title,
        effectiveNowPlaying.artist,
        workspaceConfig.showLyricsOverlay,
        isFullscreen
    ) {
        if (isFullscreen && workspaceConfig.showLyricsOverlay && effectiveNowPlaying.isActive && effectiveNowPlaying.title.isNotBlank()) {
            lrcLines = LyricsEngine.fetchSyncedLyrics(
                title = effectiveNowPlaying.title,
                artist = effectiveNowPlaying.artist,
                album = effectiveNowPlaying.album,
                durationMs = effectiveNowPlaying.durationMs
            )
        } else {
            lrcLines = emptyList()
        }
    }

    val stageFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isFullscreen) {
        if (isFullscreen) {
            runCatching { stageFocusRequester.requestFocus() }
        }
    }

    var editLayoutMode by remember { mutableStateOf(false) }
    var demoPreview by remember { mutableStateOf(false) }
    var showFullscreenHud by remember { mutableStateOf(true) }
    var showAddModuleSheet by remember { mutableStateOf(false) }
    var showPresetCenterSheet by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var showPresetShareQrDialog by remember { mutableStateOf(false) }
    var showVideoExportDialog by remember { mutableStateOf(false) }
    var showDesktopSyncDialog by remember { mutableStateOf(false) }
    var showSamplingDialog by remember { mutableStateOf(false) }
    var editingModuleId by remember { mutableStateOf<String?>(null) }
    var soloModuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var hardwareInfo by remember { mutableStateOf(SharedVisualizerHub.getHardwareInfo()) }
    var activeSessionId by remember { mutableIntStateOf(0) }
    var diagnosticBanner by remember { mutableStateOf<CaptureDiagnosticBanner?>(null) }
    var dismissedDiagnosticKind by remember { mutableStateOf<CaptureDiagnosticKind?>(null) }

    val soloModule = if (isFullscreen && soloModuleId != null) {
        workspaceConfig.modules.firstOrNull { it.id == soloModuleId }
    } else null

    // 全屏特效定时幻灯片轮播
    LaunchedEffect(
        isFullscreen,
        workspaceConfig.fullscreenCarouselEnabled,
        workspaceConfig.fullscreenCarouselIntervalSec,
        workspaceConfig.modules
    ) {
        if (isFullscreen && workspaceConfig.fullscreenCarouselEnabled && workspaceConfig.modules.size > 1) {
            if (soloModuleId == null) {
                soloModuleId = workspaceConfig.modules.first().id
            }
            val waitMs = (workspaceConfig.fullscreenCarouselIntervalSec.coerceIn(10, 300) * 1000L)
            while (isActive) {
                delay(waitMs)
                val mods = workspaceConfig.modules
                if (mods.size > 1) {
                    val curIdx = soloModuleId?.let { id -> mods.indexOfFirst { it.id == id } } ?: -1
                    soloModuleId = mods[(curIdx + 1).coerceAtLeast(0) % mods.size].id
                }
            }
        }
    }

    // 切歌自动换效：歌名切换且开启此项时自动跃迁至下一款特效
    var lastObservedTrackKey by remember { mutableStateOf("") }
    LaunchedEffect(isFullscreen, workspaceConfig.fullscreenChangeOnTrackSwitch, effectiveNowPlaying.title) {
        val curKey = "${effectiveNowPlaying.title}|${effectiveNowPlaying.artist}"
        if (isFullscreen && workspaceConfig.fullscreenChangeOnTrackSwitch && effectiveNowPlaying.title.isNotBlank()) {
            if (lastObservedTrackKey.isNotBlank() && lastObservedTrackKey != curKey) {
                val mods = workspaceConfig.modules
                if (mods.size > 1) {
                    val curIdx = soloModuleId?.let { id -> mods.indexOfFirst { it.id == id } } ?: -1
                    soloModuleId = mods[(curIdx + 1).coerceAtLeast(0) % mods.size].id
                }
            }
        }
        lastObservedTrackKey = curKey
    }

    LaunchedEffect(isFullscreen, soloModule?.id, soloModule?.title, demoPreview) {
        onStudioLiveStateChange(
            isFullscreen,
            soloModule != null,
            soloModule?.title ?: workspaceConfig.modules.firstOrNull()?.title.orEmpty(),
            demoPreview
        )
    }

    LaunchedEffect(remoteCommandEvent?.first) {
        val cmd = remoteCommandEvent?.second ?: return@LaunchedEffect
        val mods = workspaceConfig.modules
        when (cmd.action) {
            LanSyncAndRemoteManager.CMD_TOGGLE_DEMO -> demoPreview = !demoPreview
            LanSyncAndRemoteManager.CMD_TOGGLE_FULLSCREEN -> {
                if (isFullscreen) {
                    soloModuleId = null
                    onToggleFullscreen(false)
                } else {
                    showFullscreenHud = true
                    onToggleFullscreen(true)
                }
            }
            LanSyncAndRemoteManager.CMD_TOGGLE_SOLO -> {
                if (mods.isNotEmpty()) {
                    if (isFullscreen && soloModule != null) {
                        soloModuleId = null
                    } else {
                        soloModuleId = mods.first().id
                        showFullscreenHud = true
                        if (!isFullscreen) onToggleFullscreen(true)
                    }
                }
            }
            LanSyncAndRemoteManager.CMD_NEXT_EFFECT -> {
                if (mods.isNotEmpty()) {
                    val curIdx = soloModule?.let { s -> mods.indexOfFirst { it.id == s.id } } ?: -1
                    val nextMod = mods[(curIdx + 1).coerceAtLeast(0) % mods.size]
                    soloModuleId = nextMod.id
                    showFullscreenHud = true
                    if (!isFullscreen) onToggleFullscreen(true)
                }
            }
            LanSyncAndRemoteManager.CMD_PREV_EFFECT -> {
                if (mods.isNotEmpty()) {
                    val curIdx = soloModule?.let { s -> mods.indexOfFirst { it.id == s.id } } ?: 0
                    val prevMod = mods[(curIdx - 1 + mods.size) % mods.size]
                    soloModuleId = prevMod.id
                    showFullscreenHud = true
                    if (!isFullscreen) onToggleFullscreen(true)
                }
            }
            LanSyncAndRemoteManager.CMD_CYCLE_PALETTE -> {
                val target = soloModule ?: mods.firstOrNull()
                if (target != null) {
                    val palettes = VisualizerPalette.entries
                    val nextPal = palettes[(palettes.indexOf(target.palette) + 1) % palettes.size]
                    onUpdateModule(target.id) { it.copy(palette = nextPal) }
                }
            }
        }
    }

    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            soloModuleId = null
        }
    }

    BackHandler(enabled = isFullscreen) {
        soloModuleId = null
        onToggleFullscreen(false)
    }

    // 真沉浸式全屏控制：进入全屏隐藏系统栏并保持常亮，退出时恢复
    DisposableEffect(isFullscreen) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (isFullscreen) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller?.let {
                it.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (isFullscreen) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val runtime = remember { StudioVisualizerRuntime() }
    val beatDetector = remember { BeatOnsetDetector() }
    val latestModules by rememberUpdatedState(workspaceConfig.modules)
    val latestConfig by rememberUpdatedState(workspaceConfig)

    LaunchedEffect(effectiveNowPlaying.albumPalette) {
        runtime.albumPalette = effectiveNowPlaying.albumPalette
    }
    val silentBars128 = remember { List(AudioSpectrumMonitor.SPECTRUM_BINS) { 0.02f } }
    val silentWave192 = remember { List(192) { 0f } }

    DisposableEffect(context) {
        onDispose { SharedVisualizerHub.release("studio") }
    }

    LaunchedEffect(
        lifecycleOwner,
        snapshot.hasRecordAudioPermission,
        demoPreview,
        playbackCaptureState.isActive,
        workspaceConfig.visualizerCaptureSize,
        workspaceConfig.visualizerSampleRateOverrideHz
    ) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var t = 0f
            var frameCounter = 0
            var consecutiveSilentMs = 0L
            var lastDiagEvalMs = 0L
            var lastOutputDiag: OutputPathDiagnostic? = null
            var lastOutputDiagAtMs = 0L
            var lastSessionProbeAtMs = 0L
            val sessionCooldownUntilMs = HashMap<Int, Long>()
            SharedVisualizerHub.configure(
                captureSize = workspaceConfig.visualizerCaptureSize,
                sampleRateOverrideHz = workspaceConfig.visualizerSampleRateOverrideHz
            )
            var isLiveHardwareActive = if ((snapshot.hasRecordAudioPermission && !demoPreview) || latestPlaybackActive) {
                SharedVisualizerHub.acquire(context, "studio")
            } else {
                SharedVisualizerHub.release("studio")
                false
            }
            if (isLiveHardwareActive) {
                hardwareInfo = SharedVisualizerHub.getHardwareInfo()
            }
            val silentFrame = AudioVisualFrame(
                fftBars48 = List(48) { 0.02f },
                waveform = silentWave192,
                rmsLevel = 0f,
                peakLevel = 0f,
                peakDbfs = -60f,
                isSilent = true,
                fftBars128 = silentBars128,
                captureSource = AudioCaptureSource.NONE
            )

            try {
                while (isActive) {
                    val cfg = latestConfig
                    val frameIntervalMs = cfg.effectiveStudioIntervalMs()
                    val dtScale = (frameIntervalMs / 16f).coerceIn(0.25f, 2.5f)
                    val playbackNowActive = latestPlaybackActive
                    if (!demoPreview && (snapshot.hasRecordAudioPermission || playbackNowActive) &&
                        !isLiveHardwareActive && frameCounter % 30 == 0
                    ) {
                        isLiveHardwareActive = SharedVisualizerHub.acquire(context, "studio")
                        if (isLiveHardwareActive) {
                            hardwareInfo = SharedVisualizerHub.getHardwareInfo()
                        }
                    }
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val remoteStream = if (latestReceiverEnabled) LanAudioStreamEngine.latestReceived.value else null
                    val freshRemote = remoteStream?.takeIf { (nowMs - it.receivedElapsedMs) <= 1500L }
                    val lanFresh = freshRemote != null
                    val rawFrame = when {
                        demoPreview -> AudioSpectrumMonitor.generateDemoFrame(t, waveformCount = 192)
                        freshRemote != null -> freshRemote.frame
                        playbackNowActive -> SharedVisualizerHub.readFrame(
                            context = context,
                            owner = "studio",
                            maxAgeMs = (frameIntervalMs / 2L).coerceIn(2L, 12L)
                        ) ?: silentFrame
                        isLiveHardwareActive -> SharedVisualizerHub.readFrame(
                            context = context,
                            owner = "studio",
                            maxAgeMs = (frameIntervalMs / 2L).coerceIn(2L, 12L)
                        ) ?: silentFrame
                        else -> silentFrame
                    }
                    if ((isLiveHardwareActive || playbackNowActive) && frameCounter % 60 == 0) {
                        hardwareInfo = SharedVisualizerHub.getHardwareInfo()
                    }

                    // 实时无信号 / 空间音效诊断 + 自动尝试直连活跃音轨 sessionId（无弹窗、无屏幕共享胶囊）
                    val currentHubSid = SharedVisualizerHub.getActiveSessionId()
                    if (activeSessionId != currentHubSid) {
                        activeSessionId = currentHubSid
                    }
                    val activeSrc = if (demoPreview) {
                        AudioCaptureSource.DEMO
                    } else if (lanFresh) {
                        AudioCaptureSource.LAN_MIRROR
                    } else if (playbackNowActive) {
                        AudioCaptureSource.PLAYBACK_CAPTURE
                    } else if (currentHubSid > 0) {
                        AudioCaptureSource.VISUALIZER_SESSION
                    } else {
                        AudioCaptureSource.VISUALIZER_MIX
                    }
                    val isMusicActive = audioManager?.isMusicActive == true
                    val isInitFailed = !demoPreview && !lanFresh && snapshot.hasRecordAudioPermission &&
                        !playbackNowActive && !isLiveHardwareActive
                    if (!demoPreview && !lanFresh && snapshot.hasRecordAudioPermission && isMusicActive && rawFrame.isSilent) {
                        consecutiveSilentMs = (consecutiveSilentMs + frameIntervalMs).coerceAtMost(30_000L)
                    } else if (!rawFrame.isSilent || !isMusicActive || demoPreview || lanFresh) {
                        consecutiveSilentMs = 0L
                    }
                    if (!isMusicActive && currentHubSid > 0 && !playbackNowActive) {
                        SharedVisualizerHub.switchToGlobalMix(context, "studio")
                        activeSessionId = 0
                    }
                    if (!demoPreview && !playbackNowActive && snapshot.hasRecordAudioPermission &&
                        isMusicActive && latestSnapshot.hasDumpPermission &&
                        consecutiveSilentMs >= (if (currentHubSid > 0) 1400L else 700L) &&
                        nowMs - lastSessionProbeAtMs >= 2500L
                    ) {
                        lastSessionProbeAtMs = nowMs
                        if (currentHubSid > 0) {
                            sessionCooldownUntilMs[currentHubSid] = nowMs + 15_000L
                        }
                        val sessions = withContext(Dispatchers.IO) {
                            AudioFlingerProbe.queryActiveAudibleSessions(context)
                        }
                        val candidate = sessions.firstOrNull { s ->
                            val until = sessionCooldownUntilMs[s.sessionId] ?: 0L
                            nowMs >= until
                        }
                        if (candidate != null) {
                            val switched = SharedVisualizerHub.trySwitchToSession(context, "studio", candidate.sessionId)
                            if (switched) {
                                activeSessionId = candidate.sessionId
                                isLiveHardwareActive = true
                                hardwareInfo = SharedVisualizerHub.getHardwareInfo()
                                consecutiveSilentMs = 0L
                            } else {
                                sessionCooldownUntilMs[candidate.sessionId] = nowMs + 15_000L
                            }
                        } else if (currentHubSid > 0) {
                            SharedVisualizerHub.switchToGlobalMix(context, "studio")
                            activeSessionId = 0
                        }
                    }
                    if (nowMs - lastDiagEvalMs >= 450L) {
                        lastDiagEvalMs = nowMs
                        val snapNow = latestSnapshot
                        if (consecutiveSilentMs >= 1400L && snapNow.hasDumpPermission &&
                            nowMs - lastOutputDiagAtMs >= 5000L
                        ) {
                            lastOutputDiagAtMs = nowMs
                            lastOutputDiag = withContext(Dispatchers.IO) {
                                AudioFlingerProbe.queryOutputPathDiagnostic(context)
                            }
                        } else if (consecutiveSilentMs == 0L) {
                            lastOutputDiag = null
                        }
                        val nextBanner = CaptureDiagnosticEvaluator.evaluate(
                            captureSource = activeSrc,
                            hasRecordPermission = snapNow.hasRecordAudioPermission,
                            demoPreview = demoPreview,
                            isMusicActive = isMusicActive,
                            isVisualizerInitFailed = isInitFailed,
                            consecutiveSilentMs = consecutiveSilentMs,
                            isSpatializerEnabled = snapNow.spatializerStatus.isEnabled,
                            isHeadsetConnected = snapNow.connectionState == ConnectionState.CONNECTED,
                            outputPathDiagnostic = lastOutputDiag,
                            sessionProbeError = SharedVisualizerHub.getLastSessionProbeError()
                        )
                        if (nextBanner == null) {
                            dismissedDiagnosticKind = null
                        } else if (nextBanner.kind != diagnosticBanner?.kind) {
                            dismissedDiagnosticKind = null
                        }
                        diagnosticBanner = nextBanner
                    }

                    val targetBins = rawFrame.fftBars128
                    AudioSpectrumMonitor.smoothSpectrumBarsInPlace(
                        previous = runtime.baseSmoothBars,
                        target = targetBins,
                        attackAlpha = AudioSpectrumMonitor.scaleAlphaForFps(
                            if (demoPreview) 0.7f else 0.36f,
                            frameIntervalMs
                        ),
                        decayAlpha = AudioSpectrumMonitor.scaleAlphaForFps(
                            if (demoPreview) 0.4f else 0.14f,
                            frameIntervalMs
                        )
                    )

                    val modules = latestModules
                    val activeIds = modules.map { it.id }.toSet()
                    runtime.retainActiveModuleIds(activeIds)

                    for (mod in modules) {
                        val arr = runtime.barsArrayFor(mod.id)
                        val capArr = runtime.capsArrayFor(mod.id)
                        val velArr = runtime.velocityArrayFor(mod.id)

                        val s = mod.smoothingFactor.coerceIn(0.1f, 0.92f)
                        val baseAttack = if (demoPreview) 0.72f else (1.0f - s * 0.72f).coerceIn(0.18f, 0.75f)
                        val baseDecay = if (demoPreview) 0.45f else (0.36f - s * 0.30f).coerceIn(0.05f, 0.38f)

                        AudioSpectrumMonitor.smoothSpectrumBarsInPlace(
                            previous = arr,
                            target = targetBins,
                            attackAlpha = AudioSpectrumMonitor.scaleAlphaForFps(baseAttack, frameIntervalMs),
                            decayAlpha = AudioSpectrumMonitor.scaleAlphaForFps(baseDecay, frameIntervalMs)
                        )

                        val decayAccel = 0.0010f * mod.peakDecaySpeed.coerceIn(0.3f, 2.5f) * dtScale
                        val maxVel = 0.022f * mod.peakDecaySpeed.coerceIn(0.3f, 2.5f) * dtScale
                        for (i in 0 until AudioSpectrumMonitor.SPECTRUM_BINS) {
                            val v = arr[i]
                            if (v >= capArr[i]) {
                                capArr[i] = v
                                velArr[i] = 0f
                            } else {
                                velArr[i] = (velArr[i] + decayAccel).coerceAtMost(maxVel)
                                capArr[i] = (capArr[i] - velArr[i]).coerceAtLeast(v)
                            }
                        }
                    }

                    val waveAlpha = AudioSpectrumMonitor.scaleAlphaForFps(0.55f, frameIntervalMs)
                    val wLen = rawFrame.waveform.size.coerceAtMost(runtime.smoothedWave.size)
                    runtime.waveformLen = wLen
                    for (i in 0 until wLen) {
                        val w = rawFrame.waveform[i]
                        runtime.smoothedWave[i] = runtime.smoothedWave[i] * (1f - waveAlpha) + w * waveAlpha
                    }
                    val waveRight = rawFrame.waveformRight
                    if (waveRight != null && waveRight.size >= wLen) {
                        for (i in 0 until wLen) {
                            val wr = waveRight[i]
                            runtime.smoothedWaveRight[i] = runtime.smoothedWaveRight[i] * (1f - waveAlpha) + wr * waveAlpha
                        }
                        runtime.hasStereoWaveform = true
                    } else {
                        runtime.hasStereoWaveform = false
                    }

                    val rmsAlpha = AudioSpectrumMonitor.scaleAlphaForFps(
                        if (rawFrame.rmsLevel > runtime.smoothedRms) 0.22f else 0.09f,
                        frameIntervalMs
                    )
                    runtime.smoothedRms = runtime.smoothedRms * (1f - rmsAlpha) + rawFrame.rmsLevel * rmsAlpha
                    runtime.peakLevel = rawFrame.peakLevel
                    runtime.peakDbfs = rawFrame.peakDbfs
                    runtime.actualMinFreqHz = rawFrame.actualMinFreqHz
                    runtime.actualMaxFreqHz = rawFrame.actualMaxFreqHz
                    val beatOut = if (freshRemote != null) {
                        com.bha.assistant.audio.BeatOnsetOutput(
                            beatPulse = freshRemote.beatPulse,
                            bassPunch = freshRemote.bassPunch,
                            beatCount = freshRemote.beatCount
                        )
                    } else {
                        beatDetector.step(
                            bars = rawFrame.fftBars128,
                            nowMs = nowMs,
                            frameIntervalMs = frameIntervalMs,
                            isSilent = rawFrame.isSilent
                        )
                    }
                    runtime.beatPulse = beatOut.beatPulse
                    runtime.bassPunch = beatOut.bassPunch
                    runtime.beatCount = beatOut.beatCount

                    if (latestSenderEnabled && !lanFresh && !rawFrame.isSilent) {
                        LanAudioStreamEngine.publishFrame(
                            senderName = android.os.Build.MODEL,
                            frame = rawFrame,
                            beat = beatOut,
                            nowPlaying = localNowPlaying
                        )
                    }

                    // 约 55 列/秒写入 240 帧瀑布历史（高帧率下依然保持顺滑密集且跨度充足）
                    val historyStride = ((1000f / 55f) / frameIntervalMs).roundToInt().coerceAtLeast(1)
                    if (frameCounter % historyStride == 0) {
                        runtime.pushHistoryFrame(runtime.baseSmoothBars, rawFrame.peakLevel)
                    }
                    val telemetryStride = (150L / frameIntervalMs).toInt().coerceAtLeast(1)
                    if (frameCounter % telemetryStride == 0) {
                        runtime.telemetryTick++
                    }

                    runtime.drawTick++
                    frameCounter++
                    t += frameIntervalMs / 1000f
                    delay(frameIntervalMs)
                }
            } finally {
                SharedVisualizerHub.release("studio")
            }
        }
    }

    val editingModule = editingModuleId?.let { targetId ->
        workspaceConfig.modules.firstOrNull { it.id == targetId }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactScreen = maxWidth < 720.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. 固定悬浮工具栏：不随页面滚动消失，确保添加/编辑/简洁/采样率/全屏随时触手可及
            if (!isFullscreen) {
                PinnedStudioControlBar(
                    isCompactScreen = isCompactScreen,
                    hasRecordPerm = snapshot.hasRecordAudioPermission,
                    demoPreview = demoPreview,
                    playbackCaptureState = playbackCaptureState,
                    activeSessionId = activeSessionId,
                    editLayoutMode = editLayoutMode,
                    studioMinimalMode = workspaceConfig.studioMinimalMode,
                    compactMultiColumnEnabled = workspaceConfig.compactMultiColumnEnabled,
                    desktopStyle = workspaceConfig.desktopWidgetStyle,
                    desktopRefreshHz = workspaceConfig.widgetCustomRefreshHz,
                    studioCustomFps = workspaceConfig.studioCustomFps,
                    captureSize = hardwareInfo.captureSize,
                    activePresetKey = workspaceConfig.activePresetKey,
                    activePresetLabel = VisualizerPresets.resolveActiveLabel(workspaceConfig),
                    hasCustomEditsSincePreset = workspaceConfig.hasCustomEditsSincePreset,
                    hasAutoSavedDraft = !workspaceConfig.autoSavedCustomModules.isNullOrEmpty(),
                    userPresets = workspaceConfig.userCustomPresets,
                    onToggleDemo = { demoPreview = it },
                    onTogglePlaybackCapture = {
                        if (playbackCaptureState.isActive || playbackCaptureState.isStarting) {
                            onStopPlaybackCapture()
                        } else {
                            onStartPlaybackCapture()
                        }
                    },
                    onToggleEditMode = { editLayoutMode = !editLayoutMode },
                    onToggleMinimalMode = onToggleStudioMinimalMode,
                    onToggleCompactMultiColumn = onToggleCompactMultiColumn,
                    onEnterFullscreen = {
                        soloModuleId = null
                        showFullscreenHud = true
                        onToggleFullscreen(true)
                    },
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onApplyPreset = onApplyPreset,
                    onApplyCustomPreset = onApplyCustomPreset,
                    onOpenPresetCenter = { showPresetCenterSheet = true },
                    onOpenSavePreset = { showSavePresetDialog = true },
                    onRestoreAutoSavedDraft = onRestoreAutoSavedDraft,
                    onOpenAddModule = { showAddModuleSheet = true },
                    onOpenDesktopSync = { showDesktopSyncDialog = true },
                    onOpenSamplingSettings = { showSamplingDialog = true },
                    onCycleStudioFps = onCycleStudioFps
                )

                val previousSnapshot = workspaceConfig.previousModulesSnapshot
                AnimatedVisibility(visible = previousSnapshot != null) {
                    previousSnapshot?.let { prevMods ->
                        PresetUndoProtectionBanner(
                            previousLabel = workspaceConfig.previousSnapshotLabel ?: "原自定义组合",
                            previousModuleCount = prevMods.size,
                            currentLabel = VisualizerPresets.resolveActiveLabel(workspaceConfig),
                            hasAutoSavedDraft = !workspaceConfig.autoSavedCustomModules.isNullOrEmpty(),
                            onUndoSwitch = onUndoPresetSwitch,
                            onSaveCurrentAsPreset = { showSavePresetDialog = true },
                            onDismiss = onDismissPresetUndoBanner
                        )
                    }
                }

                val visibleBanner = diagnosticBanner?.takeIf { it.kind != dismissedDiagnosticKind }
                AnimatedVisibility(visible = visibleBanner != null) {
                    visibleBanner?.let { banner ->
                        CaptureDiagnosticBannerCard(
                            banner = banner,
                            onSwitchToPlaybackCapture = onStartPlaybackCapture,
                            onStopPlaybackCapture = onStopPlaybackCapture,
                            onOpenSoundSettings = onOpenSoundSettings,
                            onEnableDemo = { demoPreview = true },
                            onDismiss = { dismissedDiagnosticKind = banner.kind }
                        )
                    }
                }
            }

            // 2. 可滚动 12 列 2D Bento 网格区 / 单效直接全屏独奏舞台（含 TV 遥控器 D-Pad 快捷键适配）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .let { base ->
                        if (isFullscreen) {
                            base
                                .focusRequester(stageFocusRequester)
                                .focusable()
                                .onPreviewKeyEvent { keyEv ->
                                    if (keyEv.type == KeyEventType.KeyDown) {
                                        val mods = workspaceConfig.modules
                                        when (keyEv.nativeKeyEvent.keyCode) {
                                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                                if (mods.isNotEmpty()) {
                                                    val idx = soloModule?.let { s -> mods.indexOfFirst { it.id == s.id } } ?: 0
                                                    soloModuleId = mods[(idx - 1 + mods.size) % mods.size].id
                                                }
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                                if (mods.isNotEmpty()) {
                                                    val idx = soloModule?.let { s -> mods.indexOfFirst { it.id == s.id } } ?: -1
                                                    soloModuleId = mods[(idx + 1).coerceAtLeast(0) % mods.size].id
                                                }
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_UP -> {
                                                val target = soloModule ?: mods.firstOrNull()
                                                if (target != null) {
                                                    val pals = VisualizerPalette.entries
                                                    val nextPal = pals[(pals.indexOf(target.palette) + 1) % pals.size]
                                                    onUpdateModule(target.id) { it.copy(palette = nextPal) }
                                                }
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                                onToggleScreensaverClock()
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                                                showFullscreenHud = !showFullscreenHud
                                                true
                                            }
                                            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                                                demoPreview = !demoPreview
                                                true
                                            }
                                            else -> false
                                        }
                                    } else {
                                        false
                                    }
                                }
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showFullscreenHud = !showFullscreenHud }
                        } else base
                    }
            ) {
                if (isFullscreen && soloModule != null) {
                    key(soloModule.id) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(if (workspaceConfig.studioMinimalMode) 0.dp else 8.dp)
                        ) {
                            VisualizerModuleContent(
                                modifier = Modifier.fillMaxSize(),
                                config = soloModule,
                                runtime = runtime,
                                snapshot = snapshot
                            )
                        }
                    }
                } else {
                    val minimalPadding = workspaceConfig.studioMinimalMode && !editLayoutMode
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                horizontal = when {
                                    minimalPadding -> 8.dp
                                    isFullscreen -> 12.dp
                                    else -> 16.dp
                                },
                                vertical = if (minimalPadding) 8.dp else 10.dp
                            ),
                        verticalArrangement = Arrangement.spacedBy(if (minimalPadding) 8.dp else 12.dp)
                    ) {
                        if (isFullscreen) {
                            val hudPadDp = when {
                                !showFullscreenHud -> 4.dp
                                isCompactScreen -> 96.dp
                                else -> 58.dp
                            }
                            Spacer(modifier = Modifier.height(hudPadDp))
                        }

                        if (workspaceConfig.modules.isEmpty()) {
                            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(40.dp))
                                    Text("当前画布暂无可视化组件", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "可从 ${VisualizerWidgetType.entries.size} 款 Foobar 风格音频可视化模块中自由添加与组合",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Button(onClick = { showAddModuleSheet = true }) {
                                            Text("添加可视化组件")
                                        }
                                        FilledTonalButton(onClick = { showPresetCenterSheet = true }) {
                                            Text("从 ${VisualizerPresets.ALL_PRESETS.size} 套预置选择")
                                        }
                                        if (!workspaceConfig.autoSavedCustomModules.isNullOrEmpty()) {
                                            OutlinedButton(onClick = onRestoreAutoSavedDraft) {
                                                Text("恢复最近手调")
                                            }
                                        } else {
                                            OutlinedButton(onClick = { onApplyPreset(0) }) {
                                                Text("恢复默认四联")
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            BentoVisualizerGrid(
                                modules = workspaceConfig.modules,
                                legacyGridColumns = workspaceConfig.gridColumns,
                                allowMultiColumn = !isCompactScreen || workspaceConfig.compactMultiColumnEnabled,
                                isCompactScreen = isCompactScreen,
                                gapDp = if (minimalPadding) 8 else 12,
                                runtime = runtime,
                                snapshot = snapshot,
                                editMode = editLayoutMode && !isFullscreen,
                                minimalMode = workspaceConfig.studioMinimalMode && !editLayoutMode,
                                onMoveModule = onMoveModule,
                                onReorderModule = onReorderModule,
                                onUpdateModule = onUpdateModule,
                                onEditModule = { editingModuleId = it },
                                onSoloModule = { targetId ->
                                    soloModuleId = targetId
                                    showFullscreenHud = true
                                    onToggleFullscreen(true)
                                },
                                onDuplicateModule = onDuplicateModule,
                                onRemoveModule = onRemoveModule
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                // 全屏沉浸悬浮控制条（点击屏幕任意处可显隐；支持单独特效直接全屏与切换）
                if (isFullscreen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showFullscreenHud,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                                shape = RoundedCornerShape(if (isCompactScreen) 20.dp else 999.dp),
                                shadowElevation = 6.dp
                            ) {
                                FlowRow(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.GraphicEq,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (soloModule != null) {
                                            val codecTag = snapshot.activeCodec?.let {
                                                " • ${it.codecName} ${com.bha.assistant.bluetooth.CodecTranslator.sampleRateShortName(it.sampleRate)}"
                                            }.orEmpty()
                                            "${soloModule.title}$codecTag"
                                        } else {
                                            snapshot.activeCodec?.let {
                                                "${it.codecName} • ${com.bha.assistant.bluetooth.CodecTranslator.sampleRateShortName(it.sampleRate)}"
                                            } ?: if (demoPreview) "演示信号全屏模式" else "全屏频谱欣赏"
                                        },
                                        style = MonoMetricStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    if (soloModule != null) {
                                        val mods = workspaceConfig.modules
                                        val curIdx = mods.indexOfFirst { it.id == soloModule.id }.coerceAtLeast(0)
                                        if (mods.size > 1) {
                                            IconButton(
                                                onClick = {
                                                    val prevIdx = (curIdx - 1 + mods.size) % mods.size
                                                    soloModuleId = mods[prevIdx].id
                                                },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                                    contentDescription = "上一个特效",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    val nextIdx = (curIdx + 1) % mods.size
                                                    soloModuleId = mods[nextIdx].id
                                                },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    Icons.AutoMirrored.Rounded.ArrowForward,
                                                    contentDescription = "下一个特效",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        FilterChip(
                                            selected = false,
                                            onClick = {
                                                val palettes = VisualizerPalette.entries
                                                val nextPal = palettes[(palettes.indexOf(soloModule.palette) + 1) % palettes.size]
                                                onUpdateModule(soloModule.id) { it.copy(palette = nextPal) }
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Palette, contentDescription = null, modifier = Modifier.size(15.dp))
                                            },
                                            label = { Text("配色", softWrap = false) }
                                        )
                                        FilterChip(
                                            selected = false,
                                            onClick = { editingModuleId = soloModule.id },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                            },
                                            label = { Text("调校", softWrap = false) }
                                        )
                                        FilterChip(
                                            selected = false,
                                            onClick = { soloModuleId = null },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.GridView, contentDescription = null, modifier = Modifier.size(15.dp))
                                            },
                                            label = { Text("网格", softWrap = false) }
                                        )
                                    } else {
                                        FilterChip(
                                            selected = false,
                                            onClick = { showPresetCenterSheet = true },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.DashboardCustomize, contentDescription = null, modifier = Modifier.size(15.dp))
                                            },
                                            label = { Text("预置(${VisualizerPresets.ALL_PRESETS.size})", softWrap = false) }
                                        )
                                        if (workspaceConfig.previousModulesSnapshot != null) {
                                            FilterChip(
                                                selected = false,
                                                onClick = onUndoPresetSwitch,
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(15.dp))
                                                },
                                                label = { Text("撤回切换", softWrap = false) }
                                            )
                                        }
                                        if (workspaceConfig.modules.isNotEmpty()) {
                                            FilterChip(
                                                selected = false,
                                                onClick = { soloModuleId = workspaceConfig.modules.first().id },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.OpenInFull, contentDescription = null, modifier = Modifier.size(15.dp))
                                                },
                                                label = { Text("单效全屏", softWrap = false) }
                                            )
                                        }
                                        FilterChip(
                                            selected = workspaceConfig.studioMinimalMode,
                                            onClick = onToggleStudioMinimalMode,
                                            label = {
                                                Text(
                                                    if (workspaceConfig.studioMinimalMode) "简洁中" else "简洁",
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        )
                                    }
                                    FilterChip(
                                        selected = playbackCaptureState.isActive,
                                        onClick = {
                                            if (playbackCaptureState.isActive || playbackCaptureState.isStarting) {
                                                onStopPlaybackCapture()
                                            } else {
                                                onStartPlaybackCapture()
                                            }
                                        },
                                        label = {
                                            Text(
                                                if (playbackCaptureState.isActive) "内录中" else "内录",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    FilterChip(
                                        selected = demoPreview,
                                        onClick = { demoPreview = !demoPreview },
                                        label = {
                                            Text(
                                                if (demoPreview) "演示中" else "演示",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    FilterChip(
                                        selected = workspaceConfig.screensaverClockEnabled,
                                        onClick = onToggleScreensaverClock,
                                        leadingIcon = {
                                            Icon(Icons.Rounded.AccessTime, contentDescription = null, modifier = Modifier.size(15.dp))
                                        },
                                        label = {
                                            Text(
                                                if (workspaceConfig.screensaverClockEnabled) "时钟开" else "时钟",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    FilterChip(
                                        selected = workspaceConfig.showNowPlayingOverlay,
                                        onClick = {
                                            if (!localNowPlaying.hasListenerPermission && !lanStreamReceiverEnabled) {
                                                MediaSessionRepository.openListenerSettings(context)
                                            } else {
                                                onToggleNowPlayingOverlay()
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Rounded.MusicNote, contentDescription = null, modifier = Modifier.size(15.dp))
                                        },
                                        label = {
                                            Text(
                                                when {
                                                    !localNowPlaying.hasListenerPermission && !lanStreamReceiverEnabled -> "授权歌名"
                                                    workspaceConfig.showNowPlayingOverlay -> "歌名开"
                                                    else -> "歌名"
                                                },
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    FilterChip(
                                        selected = workspaceConfig.showLyricsOverlay,
                                        onClick = onToggleLyricsOverlay,
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(15.dp))
                                        },
                                        label = {
                                            Text(
                                                if (workspaceConfig.showLyricsOverlay) "歌词开" else "歌词",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    FilterChip(
                                        selected = workspaceConfig.fullscreenCarouselEnabled,
                                        onClick = onToggleFullscreenCarousel,
                                        label = {
                                            Text(
                                                if (workspaceConfig.fullscreenCarouselEnabled) {
                                                    "轮播 ${workspaceConfig.fullscreenCarouselIntervalSec}s"
                                                } else "轮播",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    if (workspaceConfig.fullscreenCarouselEnabled) {
                                        FilterChip(
                                            selected = false,
                                            onClick = onCycleCarouselInterval,
                                            label = { Text("切间隔", maxLines = 1, softWrap = false) }
                                        )
                                    }
                                    FilterChip(
                                        selected = workspaceConfig.fullscreenChangeOnTrackSwitch,
                                        onClick = onToggleTrackSwitchEffect,
                                        label = {
                                            Text(
                                                if (workspaceConfig.fullscreenChangeOnTrackSwitch) "切歌换效开" else "切歌换效",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    if (workspaceConfig.modules.isNotEmpty()) {
                                        FilterChip(
                                            selected = false,
                                            onClick = { showVideoExportDialog = true },
                                            label = { Text("录MP4", maxLines = 1, softWrap = false) }
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            soloModuleId = null
                                            onToggleFullscreen(false)
                                        }
                                    ) {
                                        Icon(
                                            Icons.Rounded.FullscreenExit,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("退出全屏", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }

                // OLED 桌面时钟屏保角标（含每 24 秒防烧屏像素微移）+ MediaSession 极简歌名与 LRC 动态歌词浮层
                if (isFullscreen && (workspaceConfig.screensaverClockEnabled ||
                        ((workspaceConfig.showNowPlayingOverlay || workspaceConfig.showLyricsOverlay) && effectiveNowPlaying.isActive))
                ) {
                    FullscreenAmbientOverlay(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        nowMs = clockNowMs,
                        showClock = workspaceConfig.screensaverClockEnabled,
                        showNowPlaying = workspaceConfig.showNowPlayingOverlay,
                        showLyrics = workspaceConfig.showLyricsOverlay,
                        lrcLines = lrcLines,
                        nowPlaying = effectiveNowPlaying,
                        snapshot = snapshot
                    )
                }
            }
        }
    }

    if (showAddModuleSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddModuleSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            AddVisualizerModuleSheetContent(
                onAdd = { type ->
                    onAddModule(type)
                    showAddModuleSheet = false
                }
            )
        }
    }

    if (showDesktopSyncDialog) {
        DesktopWidgetStyleDialog(
            currentStyle = workspaceConfig.desktopWidgetStyle,
            currentPalette = workspaceConfig.desktopWidgetPalette,
            currentRefreshMode = workspaceConfig.desktopRefreshMode,
            currentMinimalMode = workspaceConfig.desktopWidgetMinimalMode,
            currentOpacityPercent = workspaceConfig.desktopWidgetOpacityPercent,
            onDismiss = { showDesktopSyncDialog = false },
            onApply = { style, palette, refreshMode, minimalMode, opacityPercent ->
                onUpdateDesktopWidgetStyle(style, palette, refreshMode, minimalMode, opacityPercent)
                showDesktopSyncDialog = false
            }
        )
    }

    if (showSamplingDialog) {
        SamplingAndFpsSettingsDialog(
            currentStudioFps = workspaceConfig.studioCustomFps,
            currentWidgetHz = workspaceConfig.widgetCustomRefreshHz,
            currentCaptureSize = workspaceConfig.visualizerCaptureSize,
            currentSampleRateOverrideHz = workspaceConfig.visualizerSampleRateOverrideHz,
            hardwareInfo = hardwareInfo,
            playbackCaptureState = playbackCaptureState,
            onTogglePlaybackCapture = {
                if (playbackCaptureState.isActive || playbackCaptureState.isStarting) {
                    onStopPlaybackCapture()
                } else {
                    onStartPlaybackCapture()
                }
            },
            onDismiss = { showSamplingDialog = false },
            onApply = { fps, widgetHz, capSize, srOverride ->
                onUpdateSamplingConfig(fps, widgetHz, capSize, srOverride)
                showSamplingDialog = false
            }
        )
    }

    if (showPresetCenterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPresetCenterSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            PresetCenterSheetContent(
                workspaceConfig = workspaceConfig,
                onApplyBuiltIn = { id ->
                    onApplyPreset(id)
                    showPresetCenterSheet = false
                },
                onApplyCustom = { id ->
                    onApplyCustomPreset(id)
                    showPresetCenterSheet = false
                },
                onRestoreDraft = {
                    onRestoreAutoSavedDraft()
                    showPresetCenterSheet = false
                },
                onOpenSaveCurrent = {
                    showPresetCenterSheet = false
                    showSavePresetDialog = true
                },
                onOpenShareQr = {
                    showPresetCenterSheet = false
                    showPresetShareQrDialog = true
                },
                onOpenExportVideo = {
                    showPresetCenterSheet = false
                    showVideoExportDialog = true
                },
                onOverwriteCustom = { custom ->
                    onSaveCustomPreset(custom.name, custom.description, custom.id)
                },
                onDeleteCustom = onDeleteCustomPreset,
                onClose = { showPresetCenterSheet = false }
            )
        }
    }

    if (showPresetShareQrDialog) {
        PresetShareAndImportDialog(
            discoveredPeers = discoveredLanPeers,
            lanLocalEndpoint = lanLocalEndpoint,
            onBuildShareJson = onBuildPresetShareJson,
            onImportShareJson = onImportPresetShareJson,
            onPushToPeer = onPushPresetShareToPeer,
            onShowMessage = onShowMessage,
            onDismiss = { showPresetShareQrDialog = false }
        )
    }

    if (showVideoExportDialog) {
        val targetMod = soloModule ?: workspaceConfig.modules.firstOrNull()
        if (targetMod != null) {
            VisualizerVideoExportDialog(
                module = targetMod,
                snapshot = snapshot,
                nowPlaying = effectiveNowPlaying,
                lrcLines = lrcLines,
                useDemoSignal = demoPreview,
                onShowMessage = onShowMessage,
                onDismiss = { showVideoExportDialog = false }
            )
        } else {
            showVideoExportDialog = false
        }
    }

    if (showSavePresetDialog) {
        SaveCustomPresetDialog(
            currentModules = workspaceConfig.modules,
            existingCustomPresets = workspaceConfig.userCustomPresets,
            onDismiss = { showSavePresetDialog = false },
            onSave = { name, desc, overwriteId ->
                onSaveCustomPreset(name, desc, overwriteId)
                showSavePresetDialog = false
            }
        )
    }

    editingModule?.let { mod ->
        ModalBottomSheet(
            onDismissRequest = { editingModuleId = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            EditVisualizerModuleSheetContent(
                config = mod,
                legacyGridColumns = workspaceConfig.gridColumns,
                onLiveChange = { updated ->
                    onUpdateModule(mod.id) { updated }
                },
                onSoloFullscreen = {
                    editingModuleId = null
                    soloModuleId = mod.id
                    showFullscreenHud = true
                    onToggleFullscreen(true)
                },
                onDuplicate = {
                    onDuplicateModule(mod.id)
                    editingModuleId = null
                },
                onDelete = {
                    onRemoveModule(mod.id)
                    if (soloModuleId == mod.id) soloModuleId = null
                    editingModuleId = null
                },
                onClose = { editingModuleId = null }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureDiagnosticBannerCard(
    banner: CaptureDiagnosticBanner,
    onSwitchToPlaybackCapture: () -> Unit,
    onStopPlaybackCapture: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onEnableDemo: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f),
        tonalElevation = 1.dp,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = banner.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭提示",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = banner.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (banner.showSwitchToPlaybackCapture) {
                    FilledTonalButton(
                        onClick = onSwitchToPlaybackCapture,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("切换内录采集", maxLines = 1, softWrap = false)
                    }
                }
                if (banner.showStopPlaybackCapture) {
                    FilledTonalButton(
                        onClick = onStopPlaybackCapture,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("切回默认采集", maxLines = 1, softWrap = false)
                    }
                }
                if (banner.showOpenSoundSettings) {
                    OutlinedButton(
                        onClick = onOpenSoundSettings,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("声音设置", maxLines = 1, softWrap = false)
                    }
                }
                if (banner.showEnableDemo) {
                    TextButton(
                        onClick = onEnableDemo,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("演示信号", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PinnedStudioControlBar(
    isCompactScreen: Boolean,
    hasRecordPerm: Boolean,
    demoPreview: Boolean,
    playbackCaptureState: PlaybackCaptureState,
    activeSessionId: Int,
    editLayoutMode: Boolean,
    studioMinimalMode: Boolean,
    compactMultiColumnEnabled: Boolean,
    desktopStyle: WidgetVisualizerStyle,
    desktopRefreshHz: Int,
    studioCustomFps: Int,
    captureSize: Int,
    activePresetKey: String?,
    activePresetLabel: String,
    hasCustomEditsSincePreset: Boolean,
    hasAutoSavedDraft: Boolean,
    userPresets: List<CustomVisualizerPreset>,
    onToggleDemo: (Boolean) -> Unit,
    onTogglePlaybackCapture: () -> Unit,
    onToggleEditMode: () -> Unit,
    onToggleMinimalMode: () -> Unit,
    onToggleCompactMultiColumn: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onApplyPreset: (Int) -> Unit,
    onApplyCustomPreset: (String) -> Unit,
    onOpenPresetCenter: () -> Unit,
    onOpenSavePreset: () -> Unit,
    onRestoreAutoSavedDraft: () -> Unit,
    onOpenAddModule: () -> Unit,
    onOpenDesktopSync: () -> Unit,
    onOpenSamplingSettings: () -> Unit,
    onCycleStudioFps: () -> Unit
) {
    var compactToolsExpanded by rememberSaveable { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isCompactScreen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp)
                            .clickable(onClick = onOpenSamplingSettings),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = when {
                                demoPreview -> "演示·$studioCustomFps"
                                playbackCaptureState.isActive -> "内录·$studioCustomFps"
                                activeSessionId > 0 -> "直连·$studioCustomFps"
                                hasRecordPerm -> "$studioCustomFps FPS"
                                else -> "未授录音"
                            },
                            style = MonoMetricStyle,
                            color = if (!hasRecordPerm && !demoPreview) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onOpenAddModule,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "添加组件",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        FilterChip(
                            selected = compactToolsExpanded,
                            onClick = { compactToolsExpanded = !compactToolsExpanded },
                            label = {
                                Text(
                                    if (hasCustomEditsSincePreset) "组合*" else "组合",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = if (compactToolsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                        FilterChip(
                            selected = editLayoutMode,
                            onClick = onToggleEditMode,
                            label = {
                                Text(
                                    if (editLayoutMode) "完成" else "布局",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                        FilledTonalButton(
                            onClick = onEnterFullscreen,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("全屏", maxLines = 1, softWrap = false)
                        }
                    }
                }

                // 手机端单行横向预置速切条（不换行挤占画布，右侧入口进预置中心）
                QuickPresetStrip(
                    activePresetKey = activePresetKey,
                    hasCustomEditsSincePreset = hasCustomEditsSincePreset,
                    hasAutoSavedDraft = hasAutoSavedDraft,
                    userPresets = userPresets,
                    onApplyPreset = onApplyPreset,
                    onApplyCustomPreset = onApplyCustomPreset,
                    onRestoreAutoSavedDraft = onRestoreAutoSavedDraft,
                    onOpenPresetCenter = onOpenPresetCenter,
                    onOpenSavePreset = onOpenSavePreset
                )

                AnimatedVisibility(visible = compactToolsExpanded) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!hasRecordPerm) {
                            OutlinedButton(
                                onClick = onRequestRecordAudioPermission,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("授予频谱权限", maxLines = 1, softWrap = false)
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                compactToolsExpanded = false
                                onOpenPresetCenter()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.DashboardCustomize, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("预置中心(${VisualizerPresets.ALL_PRESETS.size + userPresets.size})", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                compactToolsExpanded = false
                                onOpenSavePreset()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("存当前组合", maxLines = 1, softWrap = false)
                        }
                        FilterChip(
                            selected = playbackCaptureState.isActive,
                            onClick = onTogglePlaybackCapture,
                            label = {
                                Text(
                                    when (playbackCaptureState.status) {
                                        PlaybackCaptureStatus.ACTIVE -> "内录采集: 开"
                                        PlaybackCaptureStatus.STARTING -> "内录启动中"
                                        else -> "内录采集(兼容空间音效)"
                                    },
                                    softWrap = false
                                )
                            }
                        )
                        FilterChip(
                            selected = studioMinimalMode,
                            onClick = onToggleMinimalMode,
                            label = { Text(if (studioMinimalMode) "简洁模式: 开" else "简洁模式", softWrap = false) }
                        )
                        FilterChip(
                            selected = compactMultiColumnEnabled,
                            onClick = onToggleCompactMultiColumn,
                            label = { Text(if (compactMultiColumnEnabled) "多列布局: 开" else "多列布局", softWrap = false) }
                        )
                        OutlinedButton(
                            onClick = onOpenSamplingSettings,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("采样/帧率: ${studioCustomFps}Hz", maxLines = 1, softWrap = false)
                        }
                        FilledTonalButton(
                            onClick = {
                                compactToolsExpanded = false
                                onOpenAddModule()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("+ 添加组件(${VisualizerWidgetType.entries.size}款)", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onOpenDesktopSync,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("桌面 (${desktopRefreshHz}Hz)", maxLines = 1, softWrap = false)
                        }
                        FilterChip(
                            selected = demoPreview,
                            onClick = { onToggleDemo(!demoPreview) },
                            label = { Text(if (demoPreview) "演示信号: 开" else "演示信号", softWrap = false) }
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Foobar 可视化工作台 · $activePresetLabel",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    demoPreview -> "演示信号预览中 • 128 段频谱 • $studioCustomFps FPS"
                                    playbackCaptureState.isActive -> "内录真立体声 • ${playbackCaptureState.fftSize}pt FFT / ${playbackCaptureState.sampleRateHz}Hz • $studioCustomFps FPS"
                                    activeSessionId > 0 -> "音轨直连 (Session $activeSessionId) • $captureSize 点 FFT • $studioCustomFps FPS"
                                    hasRecordPerm -> "$captureSize 点 FFT / 128 段频谱 • $studioCustomFps FPS（长按卡片或拖动手柄可调序）"
                                    else -> "未授录音权限（点击右侧开启或开演示信号调试）"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!hasRecordPerm) {
                            OutlinedButton(onClick = onRequestRecordAudioPermission) {
                                Text("授权频谱")
                            }
                        }
                        FilterChip(
                            selected = studioMinimalMode,
                            onClick = onToggleMinimalMode,
                            label = { Text(if (studioMinimalMode) "简洁模式: 开" else "简洁模式") }
                        )
                        FilterChip(
                            selected = editLayoutMode,
                            onClick = onToggleEditMode,
                            label = { Text(if (editLayoutMode) "完成布局" else "编辑布局") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                        FilledTonalButton(onClick = onEnterFullscreen) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("全屏展示")
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalButton(onClick = onOpenAddModule) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("添加组件 (${VisualizerWidgetType.entries.size}款)")
                    }
                    FilledTonalButton(onClick = onOpenPresetCenter) {
                        Icon(Icons.Rounded.DashboardCustomize, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("预置中心 (${VisualizerPresets.ALL_PRESETS.size}+${userPresets.size})")
                    }
                    OutlinedButton(onClick = onOpenSavePreset) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("另存组合")
                    }
                    OutlinedButton(onClick = onOpenDesktopSync) {
                        Icon(Icons.Rounded.Widgets, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("桌面: ${desktopStyle.label} (${desktopRefreshHz}Hz)")
                    }
                    FilterChip(
                        selected = studioCustomFps >= 90,
                        onClick = onOpenSamplingSettings,
                        label = { Text("采样/帧率: ${studioCustomFps} FPS / ${captureSize}pt") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = onCycleStudioFps,
                        label = { Text("快切帧率") }
                    )
                    FilterChip(
                        selected = playbackCaptureState.isActive,
                        onClick = onTogglePlaybackCapture,
                        label = {
                            Text(
                                when (playbackCaptureState.status) {
                                    PlaybackCaptureStatus.ACTIVE -> "内录中(立体声)"
                                    PlaybackCaptureStatus.STARTING -> "内录启动中…"
                                    else -> "内录采集(空间音效)"
                                }
                            )
                        }
                    )
                    FilterChip(
                        selected = demoPreview,
                        onClick = { onToggleDemo(!demoPreview) },
                        label = { Text(if (demoPreview) "演示信号: 开" else "演示信号") }
                    )
                }

                // 单行横向精选与自定义快捷切换条，保证预置再多也整洁可控
                QuickPresetStrip(
                    activePresetKey = activePresetKey,
                    hasCustomEditsSincePreset = hasCustomEditsSincePreset,
                    hasAutoSavedDraft = hasAutoSavedDraft,
                    userPresets = userPresets,
                    onApplyPreset = onApplyPreset,
                    onApplyCustomPreset = onApplyCustomPreset,
                    onRestoreAutoSavedDraft = onRestoreAutoSavedDraft,
                    onOpenPresetCenter = onOpenPresetCenter,
                    onOpenSavePreset = onOpenSavePreset
                )
            }
        }
    }
}

@Composable
private fun QuickPresetStrip(
    activePresetKey: String?,
    hasCustomEditsSincePreset: Boolean,
    hasAutoSavedDraft: Boolean,
    userPresets: List<CustomVisualizerPreset>,
    onApplyPreset: (Int) -> Unit,
    onApplyCustomPreset: (String) -> Unit,
    onRestoreAutoSavedDraft: () -> Unit,
    onOpenPresetCenter: () -> Unit,
    onOpenSavePreset: () -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "preset_center_chip") {
            FilterChip(
                selected = false,
                onClick = onOpenPresetCenter,
                leadingIcon = {
                    Icon(Icons.Rounded.DashboardCustomize, contentDescription = null, modifier = Modifier.size(15.dp))
                },
                label = {
                    Text(
                        "全部 ${VisualizerPresets.ALL_PRESETS.size} 套预置",
                        maxLines = 1,
                        softWrap = false
                    )
                }
            )
        }
        if (hasAutoSavedDraft) {
            item(key = "auto_draft_chip") {
                FilterChip(
                    selected = activePresetKey == null && hasCustomEditsSincePreset,
                    onClick = onRestoreAutoSavedDraft,
                    leadingIcon = {
                        Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = { Text("恢复最近手调", maxLines = 1, softWrap = false) }
                )
            }
        }
        item(key = "save_cur_chip") {
            FilterChip(
                selected = false,
                onClick = onOpenSavePreset,
                leadingIcon = {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                },
                label = { Text("存为我的组合", maxLines = 1, softWrap = false) }
            )
        }
        items(userPresets, key = { "user_${it.id}" }) { custom ->
            val selected = activePresetKey == "user:${custom.id}"
            FilterChip(
                selected = selected,
                onClick = { onApplyCustomPreset(custom.id) },
                leadingIcon = {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                },
                label = {
                    Text(
                        if (selected && hasCustomEditsSincePreset) "${custom.name}*" else custom.name,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            )
        }
        items(VisualizerPresets.ALL_PRESETS, key = { "builtin_${it.id}" }) { spec ->
            val selected = activePresetKey == spec.key
            FilterChip(
                selected = selected,
                onClick = { onApplyPreset(spec.id) },
                label = {
                    Text(
                        if (selected && hasCustomEditsSincePreset) "${spec.name}*" else spec.name,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetUndoProtectionBanner(
    previousLabel: String,
    previousModuleCount: Int,
    currentLabel: String,
    hasAutoSavedDraft: Boolean,
    onUndoSwitch: () -> Unit,
    onSaveCurrentAsPreset: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.9f),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Restore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "已切换到「$currentLabel」",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append("切换前「$previousLabel」(${previousModuleCount}组件) 已自动暂存，点右侧可随时撤回")
                            if (hasAutoSavedDraft) append("；手调草稿也已保护")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = onUndoSwitch,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("撤回恢复", maxLines = 1, softWrap = false)
                }
                TextButton(
                    onClick = onSaveCurrentAsPreset,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("收藏", maxLines = 1, softWrap = false)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

/**
 * 基于 12 列天际线算法的 2D Bento 网格容器（支持类似 HTML rowspan 的跨多行紧凑排版与长按/手柄拖拽重排）。
 */
@Composable
private fun BentoVisualizerGrid(
    modules: List<VisualizerModuleConfig>,
    legacyGridColumns: Int,
    allowMultiColumn: Boolean,
    isCompactScreen: Boolean,
    gapDp: Int,
    runtime: StudioVisualizerRuntime,
    snapshot: BluetoothAudioSnapshot,
    editMode: Boolean,
    minimalMode: Boolean,
    onMoveModule: (String, Int) -> Unit,
    onReorderModule: (String, String) -> Unit,
    onUpdateModule: (String, (VisualizerModuleConfig) -> VisualizerModuleConfig) -> Unit,
    onEditModule: (String) -> Unit,
    onSoloModule: (String) -> Unit,
    onDuplicateModule: (String) -> Unit,
    onRemoveModule: (String) -> Unit
) {
    val density = LocalDensity.current
    val gapPx = with(density) { gapDp.dp.roundToPx() }
    val fallbackSnapPx = with(density) { 80.dp.toPx() }
    val cardBounds = remember { mutableMapOf<String, Rect>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var hoveredTargetId by remember { mutableStateOf<String?>(null) }

    fun updateHoveredTarget(sourceId: String, offset: Offset) {
        val origin = cardBounds[sourceId] ?: return
        val center = origin.center + offset
        val hit = cardBounds.entries.firstOrNull { (id, rect) ->
            id != sourceId && rect.contains(center)
        }?.key
        hoveredTargetId = hit ?: cardBounds.entries
            .filter { it.key != sourceId }
            .minByOrNull { (_, rect) ->
                val dx = rect.center.x - center.x
                val dy = rect.center.y - center.y
                dx * dx + dy * dy
            }?.takeIf { (_, rect) ->
                val dx = rect.center.x - center.x
                val dy = rect.center.y - center.y
                dx * dx + dy * dy < fallbackSnapPx * fallbackSnapPx
            }?.key
    }

    val colSpans = remember(modules, legacyGridColumns, allowMultiColumn) {
        modules.map { mod ->
            if (!allowMultiColumn) 12 else mod.effectiveCols12(legacyGridColumns)
        }
    }

    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            modules.forEachIndexed { modIndex, mod ->
                key(mod.id) {
                val cols12 = colSpans[modIndex]
                val isBeingDragged = draggingId == mod.id
                val isDropTarget = hoveredTargetId == mod.id

                VisualizerModuleCard(
                    config = mod,
                    effectiveCols12 = cols12,
                    isCompactScreen = isCompactScreen && !allowMultiColumn,
                    runtime = runtime,
                    snapshot = snapshot,
                    editMode = editMode,
                    minimalMode = minimalMode,
                    allowMultiColumn = allowMultiColumn,
                    isBeingDragged = isBeingDragged,
                    isDropTarget = isDropTarget,
                    canMoveUp = modIndex > 0,
                    canMoveDown = modIndex in 0 until modules.lastIndex,
                    onMoveUp = { onMoveModule(mod.id, -1) },
                    onMoveDown = { onMoveModule(mod.id, 1) },
                    onCycleWidthCols12 = {
                        val steps = VisualizerLayoutOps.WIDTH_PRESETS_12.map { it.first }
                        val curIdx = steps.indexOfFirst { it >= cols12 }.let { if (it < 0) 0 else it }
                        val nextCols = steps[(curIdx + 1) % steps.size]
                        onUpdateModule(mod.id) { it.copy(widthCols12 = nextCols) }
                    },
                    onDragResizeDeltaDp = { deltaDp ->
                        onUpdateModule(mod.id) { cur ->
                            cur.copy(heightDp = (cur.heightDp + deltaDp).roundToInt())
                        }
                    },
                    onDragReorderStart = {
                        draggingId = mod.id
                        dragOffset = Offset.Zero
                        hoveredTargetId = null
                    },
                    onDragReorderDelta = { delta ->
                        dragOffset += delta
                        updateHoveredTarget(mod.id, dragOffset)
                    },
                    onDragReorderEnd = {
                        val target = hoveredTargetId
                        if (target != null && target != mod.id) {
                            onReorderModule(mod.id, target)
                        }
                        draggingId = null
                        dragOffset = Offset.Zero
                        hoveredTargetId = null
                    },
                    onEditConfig = { onEditModule(mod.id) },
                    onSoloFullscreen = { onSoloModule(mod.id) },
                    onDuplicate = { onDuplicateModule(mod.id) },
                    onDelete = { onRemoveModule(mod.id) },
                    dragOffset = if (isBeingDragged) dragOffset else Offset.Zero,
                    modifier = Modifier
                        .zIndex(if (isBeingDragged) 20f else if (isDropTarget) 5f else 0f)
                )
                }
            }
        }
    ) { measurables, constraints ->
        val totalWidth = constraints.maxWidth.coerceAtLeast(1)
        val effectiveTotal = totalWidth + gapPx
        val widths = IntArray(measurables.size) { i ->
            val span = colSpans.getOrElse(i) { 12 }.coerceIn(1, 12)
            ((effectiveTotal * (span / 12f)) - gapPx).roundToInt().coerceIn(1, totalWidth)
        }
        val placeables = measurables.mapIndexed { i, m ->
            m.measure(Constraints.fixedWidth(widths[i]))
        }
        val result = VisualizerLayoutOps.computeBentoPlacements(
            itemIds = modules.map { it.id },
            colSpans = colSpans,
            itemHeightsPx = placeables.map { it.height },
            totalWidthPx = totalWidth,
            gapPx = gapPx
        )
        cardBounds.clear()
        result.placements.forEachIndexed { idx, p ->
            cardBounds[p.moduleId] = Rect(
                left = p.xPx.toFloat(),
                top = p.yPx.toFloat(),
                right = (p.xPx + p.widthPx).toFloat(),
                bottom = (p.yPx + placeables[idx].height).toFloat()
            )
        }
        layout(totalWidth, result.totalHeightPx) {
            result.placements.forEachIndexed { i, p ->
                placeables[i].placeRelative(p.xPx, p.yPx)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisualizerModuleCard(
    config: VisualizerModuleConfig,
    effectiveCols12: Int,
    isCompactScreen: Boolean,
    runtime: StudioVisualizerRuntime,
    snapshot: BluetoothAudioSnapshot,
    editMode: Boolean,
    minimalMode: Boolean,
    allowMultiColumn: Boolean,
    isBeingDragged: Boolean,
    isDropTarget: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onCycleWidthCols12: () -> Unit,
    onDragResizeDeltaDp: (Float) -> Unit,
    onDragReorderStart: () -> Unit,
    onDragReorderDelta: (Offset) -> Unit,
    onDragReorderEnd: () -> Unit,
    onEditConfig: () -> Unit,
    onSoloFullscreen: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    dragOffset: Offset = Offset.Zero,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var isDraggingHeight by remember(config.id) { mutableStateOf(false) }
    var pendingHeightCommit by remember(config.id) { mutableStateOf(false) }
    var liveHeightDp by remember(config.id) { mutableFloatStateOf(config.heightDp.toFloat()) }
    LaunchedEffect(pendingHeightCommit) {
        if (pendingHeightCommit) {
            kotlinx.coroutines.delay(350L)
            pendingHeightCommit = false
        }
    }
    LaunchedEffect(config.heightDp) {
        pendingHeightCommit = false
    }
    LaunchedEffect(config.heightDp, isDraggingHeight, pendingHeightCommit) {
        if (!isDraggingHeight && !pendingHeightCommit) {
            liveHeightDp = config.heightDp.toFloat()
        }
    }
    val latestHeightDp by rememberUpdatedState(config.heightDp)
    val latestOnDragDelta by rememberUpdatedState(onDragResizeDeltaDp)
    val widthRatioLabel = VisualizerLayoutOps.WIDTH_PRESETS_12
        .firstOrNull { it.first == effectiveCols12 }?.second
        ?: "${effectiveCols12}/12"

    var cardCoords by remember(config.id) { mutableStateOf<LayoutCoordinates?>(null) }
    var lastCardWindowPos by remember(config.id) { mutableStateOf<Offset?>(null) }

    val reorderLongPressModifier = Modifier
        .onGloballyPositioned { cardCoords = it }
        .pointerInput(config.id) {
            detectDragGesturesAfterLongPress(
                onDragStart = { startOffset ->
                    lastCardWindowPos = cardCoords?.localToWindow(startOffset)
                    onDragReorderStart()
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    val curWin = cardCoords?.localToWindow(change.position)
                    val prevWin = lastCardWindowPos
                    val delta = if (curWin != null && prevWin != null) curWin - prevWin else dragAmount
                    lastCardWindowPos = curWin
                    onDragReorderDelta(delta)
                },
                onDragEnd = {
                    lastCardWindowPos = null
                    onDragReorderEnd()
                },
                onDragCancel = {
                    lastCardWindowPos = null
                    onDragReorderEnd()
                }
            )
        }

    ElevatedCard(
        modifier = modifier
            .then(reorderLongPressModifier)
            .graphicsLayer {
                if (isBeingDragged) {
                    translationX = dragOffset.x
                    translationY = dragOffset.y
                    scaleX = 1.02f
                    scaleY = 1.02f
                    alpha = 0.92f
                }
            }
            .then(if (isDraggingHeight || isBeingDragged) Modifier else Modifier.animateContentSize())
            .then(
                when {
                    isDropTarget -> Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(16.dp)
                    )
                    isBeingDragged -> Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.tertiary,
                        shape = RoundedCornerShape(16.dp)
                    )
                    else -> Modifier
                }
            ),
        shape = RoundedCornerShape(if (minimalMode) 12.dp else 16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        if (minimalMode && !editMode) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSoloFullscreen)
            ) {
                VisualizerModuleContent(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(liveHeightDp.roundToInt().dp),
                    config = config,
                    runtime = runtime,
                    snapshot = snapshot
                )
            }
        } else {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (editMode) {
                        var handleCoords by remember(config.id) { mutableStateOf<LayoutCoordinates?>(null) }
                        var lastHandleWinPos by remember(config.id) { mutableStateOf<Offset?>(null) }
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = "按住拖动位置",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(22.dp)
                                .onGloballyPositioned { handleCoords = it }
                                .pointerInput(config.id, editMode) {
                                    detectDragGestures(
                                        onDragStart = { startPos ->
                                            lastHandleWinPos = handleCoords?.localToWindow(startPos)
                                            onDragReorderStart()
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val curWin = handleCoords?.localToWindow(change.position)
                                            val prevWin = lastHandleWinPos
                                            val delta = if (curWin != null && prevWin != null) curWin - prevWin else dragAmount
                                            lastHandleWinPos = curWin
                                            onDragReorderDelta(delta)
                                        },
                                        onDragEnd = {
                                            lastHandleWinPos = null
                                            onDragReorderEnd()
                                        },
                                        onDragCancel = {
                                            lastHandleWinPos = null
                                            onDragReorderEnd()
                                        }
                                    )
                                }
                        )
                    }
                    Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(
                            text = config.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isCompactScreen) {
                                "${config.palette.label} • ${liveHeightDp.roundToInt()}dp"
                            } else {
                                "${config.palette.label} • $widthRatioLabel • ${liveHeightDp.roundToInt()}dp"
                            },
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onSoloFullscreen, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Rounded.OpenInFull,
                                contentDescription = "单独特效全屏展示",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        IconButton(onClick = onEditConfig, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Rounded.Tune,
                                contentDescription = "调整组件参数",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除组件",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                if (editMode) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedButton(
                            onClick = onMoveUp,
                            enabled = canMoveUp
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("前移")
                        }
                        OutlinedButton(
                            onClick = onMoveDown,
                            enabled = canMoveDown
                        ) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("后移")
                        }
                        if (allowMultiColumn) {
                            FilledTonalButton(onClick = onCycleWidthCols12) {
                                Text("宽:$widthRatioLabel")
                            }
                        }
                        OutlinedButton(onClick = onDuplicate) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("复制")
                        }
                    }
                }

                VisualizerModuleContent(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(liveHeightDp.roundToInt().dp),
                    config = config,
                    runtime = runtime,
                    snapshot = snapshot
                )

                if (editMode) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .pointerInput(config.id) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        isDraggingHeight = true
                                    },
                                    onDragCancel = {
                                        isDraggingHeight = false
                                        liveHeightDp = latestHeightDp.toFloat()
                                    },
                                    onDragEnd = {
                                        isDraggingHeight = false
                                        pendingHeightCommit = true
                                        latestOnDragDelta(liveHeightDp - latestHeightDp)
                                    }
                                ) { change, dragAmount ->
                                    change.consume()
                                    val deltaDp = with(density) { dragAmount.toDp().value }
                                    liveHeightDp = (liveHeightDp + deltaDp).coerceIn(
                                        VisualizerLayoutOps.MIN_HEIGHT_DP.toFloat(),
                                        VisualizerLayoutOps.MAX_HEIGHT_DP.toFloat()
                                    )
                                }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DragHandle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "上下拖拽调高度 (${liveHeightDp.roundToInt()}dp) · 长按卡片可拖位",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddVisualizerModuleSheetContent(
    onAdd: (VisualizerWidgetType) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("添加 Foobar 可视化模块 (共 ${VisualizerWidgetType.entries.size} 款)", style = MaterialTheme.typography.titleMedium)
        Text(
            "点击任意模块立即添加到当前工作台末尾，随后可在右上角或编辑模式中调整宽高与参数。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        VisualizerWidgetType.entries.forEach { type ->
            OutlinedCard(
                onClick = { onAdd(type) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(type.label, style = MaterialTheme.typography.titleSmall)
                    Text(
                        type.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

private enum class PresetSheetFilter(val label: String) {
    ALL("全部"),
    MY_CUSTOM("我的组合"),
    PRO_AUDIO("专业监听"),
    CINEMATIC("光影舞台"),
    AMBIENT("桌面摆台")
}

private fun presetSwatchColor(palette: VisualizerPalette): Color = when (palette) {
    VisualizerPalette.FOOBAR_CLASSIC -> Color(0xFF22C55E)
    VisualizerPalette.CYBER_CYAN -> Color(0xFF00E5FF)
    VisualizerPalette.THERMAL_FIRE -> Color(0xFFFF6D00)
    VisualizerPalette.STUDIO_MONO -> Color(0xFFE2E8F0)
    VisualizerPalette.NEON_VIOLET -> Color(0xFFC084FC)
    VisualizerPalette.EMERALD_MATRIX -> Color(0xFF10B981)
    VisualizerPalette.SUNSET_GOLD -> Color(0xFFFBBF24)
    VisualizerPalette.AURORA_ICE -> Color(0xFF7DD3FC)
    VisualizerPalette.RAINBOW_PRISM -> Color(0xFFF472B6)
    VisualizerPalette.ALBUM_DYNAMIC -> Color(0xFF38BDF8)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetCenterSheetContent(
    workspaceConfig: VisualizerWorkspaceConfig,
    onApplyBuiltIn: (Int) -> Unit,
    onApplyCustom: (String) -> Unit,
    onRestoreDraft: () -> Unit,
    onOpenSaveCurrent: () -> Unit,
    onOpenShareQr: () -> Unit,
    onOpenExportVideo: () -> Unit,
    onOverwriteCustom: (CustomVisualizerPreset) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    var selectedFilter by rememberSaveable { mutableStateOf(PresetSheetFilter.ALL) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    val draftModules = workspaceConfig.autoSavedCustomModules
    val timeFormatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    val filteredCustom = remember(workspaceConfig.userCustomPresets, selectedFilter, normalizedQuery) {
        if (selectedFilter != PresetSheetFilter.ALL && selectedFilter != PresetSheetFilter.MY_CUSTOM) {
            emptyList()
        } else {
            workspaceConfig.userCustomPresets.filter { preset ->
                normalizedQuery.isBlank() ||
                    preset.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    preset.description.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    preset.modules.any { it.type.label.lowercase(Locale.ROOT).contains(normalizedQuery) }
            }
        }
    }

    val filteredBuiltIn = remember(selectedFilter, normalizedQuery) {
        VisualizerPresets.ALL_PRESETS.filter { spec ->
            val catMatch = when (selectedFilter) {
                PresetSheetFilter.ALL -> true
                PresetSheetFilter.MY_CUSTOM -> false
                PresetSheetFilter.PRO_AUDIO -> spec.category == VisualizerPresetCategory.PRO_AUDIO
                PresetSheetFilter.CINEMATIC -> spec.category == VisualizerPresetCategory.CINEMATIC
                PresetSheetFilter.AMBIENT -> spec.category == VisualizerPresetCategory.AMBIENT
            }
            if (!catMatch) return@filter false
            if (normalizedQuery.isBlank()) return@filter true
            spec.name.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                spec.subtitle.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                spec.highlightBadge.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                spec.builder().any { it.type.label.lowercase(Locale.ROOT).contains(normalizedQuery) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "频谱预置与组合中心",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "当前方案：${VisualizerPresets.resolveActiveLabel(workspaceConfig)}（${workspaceConfig.modules.size} 个组件）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onOpenSaveCurrent,
                enabled = workspaceConfig.modules.isNotEmpty()
            ) {
                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("保存当前组合")
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OutlinedButton(
                onClick = onOpenShareQr,
                enabled = workspaceConfig.modules.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("二维码/局域网秒传组合", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = onOpenExportVideo,
                enabled = workspaceConfig.modules.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("导出纯特效 MP4", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { com.bha.assistant.service.VisualizerWallpaperService.openLiveWallpaperPicker(ctx) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("设为系统动态壁纸", maxLines = 1, softWrap = false)
            }
        }

        // 自定义保护草稿卡片：即便未手动另存，手调过的布局也会在切换预置前自动保留
        if (!draftModules.isNullOrEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                "最近一次自定义手调草稿（自动保护）",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        val timeText = if (workspaceConfig.autoSavedCustomAtMs > 0L) {
                            timeFormatter.format(Date(workspaceConfig.autoSavedCustomAtMs))
                        } else "最近编辑"
                        Text(
                            "$timeText · ${draftModules.size} 个组件：" +
                                draftModules.take(3).joinToString(" / ") { it.title },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onRestoreDraft,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("一键恢复", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                    }
                }
            },
            placeholder = { Text("搜索预置名、组件（如 喷泉 / AGSL / 示波器 / 专辑）") },
            modifier = Modifier.fillMaxWidth()
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(PresetSheetFilter.entries) { filter ->
                val countSuffix = when (filter) {
                    PresetSheetFilter.ALL -> " (${VisualizerPresets.ALL_PRESETS.size + workspaceConfig.userCustomPresets.size})"
                    PresetSheetFilter.MY_CUSTOM -> " (${workspaceConfig.userCustomPresets.size})"
                    PresetSheetFilter.PRO_AUDIO -> " (${VisualizerPresets.ALL_PRESETS.count { it.category == VisualizerPresetCategory.PRO_AUDIO }})"
                    PresetSheetFilter.CINEMATIC -> " (${VisualizerPresets.ALL_PRESETS.count { it.category == VisualizerPresetCategory.CINEMATIC }})"
                    PresetSheetFilter.AMBIENT -> " (${VisualizerPresets.ALL_PRESETS.count { it.category == VisualizerPresetCategory.AMBIENT }})"
                }
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { selectedFilter = filter },
                    label = { Text("${filter.label}$countSuffix", softWrap = false) }
                )
            }
        }

        if (filteredCustom.isNotEmpty() || selectedFilter == PresetSheetFilter.MY_CUSTOM) {
            Text(
                "我的自定义组合 (${filteredCustom.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            if (filteredCustom.isEmpty()) {
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("还没有保存过自定义组合", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "把画布调整到顺眼后点右上角「保存当前组合」，就能永久固定在这里，与内置预置互不覆盖。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                filteredCustom.forEach { custom ->
                    val isSelected = workspaceConfig.activePresetKey == "user:${custom.id}"
                    PresetCardItem(
                        title = custom.name,
                        subtitle = custom.description.ifBlank { "${custom.modules.size} 个自定义组件" },
                        badge = "我的收藏",
                        categoryLabel = if (custom.updatedAtMs > 0L) timeFormatter.format(Date(custom.updatedAtMs)) else "自定义",
                        modules = custom.modules,
                        isSelected = isSelected,
                        isModified = isSelected && workspaceConfig.hasCustomEditsSincePreset,
                        onApply = { onApplyCustom(custom.id) },
                        extraActions = {
                            if (workspaceConfig.modules.isNotEmpty()) {
                                TextButton(onClick = { onOverwriteCustom(custom) }) {
                                    Text("覆盖保存")
                                }
                            }
                            IconButton(onClick = { onDeleteCustom(custom.id) }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除组合",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    )
                }
            }
        }

        if (filteredBuiltIn.isNotEmpty()) {
            Text(
                "内置精选预置 (${filteredBuiltIn.size} 套)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            filteredBuiltIn.forEach { spec ->
                val modules = remember(spec.id) { spec.builder() }
                val isSelected = workspaceConfig.activePresetKey == spec.key
                PresetCardItem(
                    title = spec.name,
                    subtitle = spec.subtitle,
                    badge = spec.highlightBadge,
                    categoryLabel = spec.category.label,
                    modules = modules,
                    isSelected = isSelected,
                    isModified = isSelected && workspaceConfig.hasCustomEditsSincePreset,
                    onApply = { onApplyBuiltIn(spec.id) }
                )
            }
        }

        if (filteredCustom.isEmpty() && filteredBuiltIn.isEmpty()) {
            Text(
                "没有找到匹配的组合，换个关键词试试。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onClose) {
                Text("关闭")
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetCardItem(
    title: String,
    subtitle: String,
    badge: String,
    categoryLabel: String,
    modules: List<VisualizerModuleConfig>,
    isSelected: Boolean,
    isModified: Boolean,
    onApply: () -> Unit,
    extraActions: (@Composable () -> Unit)? = null
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    OutlinedCard(
        onClick = onApply,
        border = androidx.compose.foundation.BorderStroke(if (isSelected) 1.8.dp else 1.dp, borderColor),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = if (isModified) "$title（已微调）" else title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (badge.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "$categoryLabel · ${modules.size}组",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // 结构与配色色卡预览条：让用户切换前直观看到这套组合的栅格跨度、模块与色调
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                modules.forEach { mod ->
                    val swatch = presetSwatchColor(mod.palette)
                    val spanText = when (mod.widthCols12) {
                        12 -> "全宽"
                        9 -> "3/4"
                        8 -> "2/3"
                        6 -> "1/2"
                        4 -> "1/3"
                        3 -> "1/4"
                        else -> "自动"
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                            )
                            Text(
                                text = "${mod.type.label} ($spanText)",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (extraActions != null || isSelected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    extraActions?.invoke()
                    if (isSelected) {
                        Spacer(modifier = Modifier.width(4.dp))
                        FilledTonalButton(
                            onClick = onApply,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text(if (isModified) "重置回预设" else "使用中", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveCustomPresetDialog(
    currentModules: List<VisualizerModuleConfig>,
    existingCustomPresets: List<CustomVisualizerPreset>,
    onDismiss: () -> Unit,
    onSave: (String, String, String?) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("我的方案 ${existingCustomPresets.size + 1}") }
    var description by rememberSaveable {
        mutableStateOf(
            currentModules.take(3).joinToString(" + ") { it.title } +
                if (currentModules.size > 3) " 等${currentModules.size}组" else ""
        )
    }
    var overwriteId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存为我的频谱组合") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "保存后可随时在预置中心和顶部栏一键切回，再也不会被内置预置覆盖。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("组合名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("备注说明（可选）") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingCustomPresets.isNotEmpty()) {
                    Text("保存方式", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = overwriteId == null,
                            onClick = { overwriteId = null },
                            label = { Text("新建方案") }
                        )
                        existingCustomPresets.forEach { preset ->
                            FilterChip(
                                selected = overwriteId == preset.id,
                                onClick = {
                                    overwriteId = preset.id
                                    name = preset.name
                                },
                                label = { Text("覆盖「${preset.name}」") }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, description, overwriteId) },
                enabled = currentModules.isNotEmpty()
            ) {
                Text("保存组合")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditVisualizerModuleSheetContent(
    config: VisualizerModuleConfig,
    legacyGridColumns: Int,
    onLiveChange: (VisualizerModuleConfig) -> Unit,
    onSoloFullscreen: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    var title by remember(config.id) { mutableStateOf(config.title) }
    var cols12 by remember(config.id) { mutableIntStateOf(config.effectiveCols12(legacyGridColumns)) }
    var heightDp by remember(config.id) { mutableFloatStateOf(config.heightDp.toFloat()) }
    var palette by remember(config.id) { mutableStateOf(config.palette) }
    var renderStyle by remember(config.id) { mutableStateOf(config.renderStyle) }
    var cardTheme by remember(config.id) { mutableStateOf(config.cardTheme) }
    var barCount by remember(config.id) { mutableIntStateOf(config.barCount) }
    var gain by remember(config.id) { mutableFloatStateOf(config.gainMultiplier) }
    var smoothing by remember(config.id) { mutableFloatStateOf(config.smoothingFactor) }
    var peakDecay by remember(config.id) { mutableFloatStateOf(config.peakDecaySpeed) }
    var minFreq by remember(config.id) { mutableIntStateOf(config.minFreqHz) }
    var maxFreq by remember(config.id) { mutableIntStateOf(config.maxFreqHz) }
    var lineWidth by remember(config.id) { mutableFloatStateOf(config.lineWidthDp) }
    var cornerRadiusDp by remember(config.id) { mutableFloatStateOf(config.cornerRadiusDp) }
    var barGapDp by remember(config.id) { mutableFloatStateOf(config.barGapDp) }
    var glowIntensity by remember(config.id) { mutableFloatStateOf(config.glowIntensity) }
    var verticalWaterfall by remember(config.id) { mutableStateOf(config.verticalWaterfall) }
    var showGrid by remember(config.id) { mutableStateOf(config.showGrid) }
    var showPeakHold by remember(config.id) { mutableStateOf(config.showPeakHold) }
    var showLabels by remember(config.id) { mutableStateOf(config.showLabels) }

    LaunchedEffect(config) {
        title = config.title
        cols12 = config.effectiveCols12(legacyGridColumns)
        heightDp = config.heightDp.toFloat()
        palette = config.palette
        renderStyle = config.renderStyle
        cardTheme = config.cardTheme
        barCount = config.barCount
        gain = config.gainMultiplier
        smoothing = config.smoothingFactor
        peakDecay = config.peakDecaySpeed
        minFreq = config.minFreqHz
        maxFreq = config.maxFreqHz
        lineWidth = config.lineWidthDp
        cornerRadiusDp = config.cornerRadiusDp
        barGapDp = config.barGapDp
        glowIntensity = config.glowIntensity
        verticalWaterfall = config.verticalWaterfall
        showGrid = config.showGrid
        showPeakHold = config.showPeakHold
        showLabels = config.showLabels
    }

    fun pushUpdate() {
        onLiveChange(
            config.copy(
                title = title.ifBlank { config.type.label },
                widthCols12 = cols12,
                heightDp = heightDp.roundToInt(),
                palette = palette,
                renderStyle = renderStyle,
                cardTheme = cardTheme,
                barCount = barCount,
                gainMultiplier = gain,
                smoothingFactor = smoothing,
                peakDecaySpeed = peakDecay,
                minFreqHz = minFreq,
                maxFreqHz = maxFreq,
                lineWidthDp = lineWidth,
                cornerRadiusDp = cornerRadiusDp,
                barGapDp = barGapDp,
                glowIntensity = glowIntensity,
                verticalWaterfall = verticalWaterfall,
                showGrid = showGrid,
                showPeakHold = showPeakHold,
                showLabels = showLabels
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("实时参数调校 • ${config.type.label}", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClose) { Text("完成") }
        }

        OutlinedTextField(
            value = title,
            onValueChange = {
                title = it
                pushUpdate()
            },
            label = { Text("组件标题") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text("横向宽度占比 (12列弹性网格)", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VisualizerLayoutOps.WIDTH_PRESETS_12.forEach { (cols, label) ->
                FilterChip(
                    selected = cols12 == cols,
                    onClick = {
                        cols12 = cols
                        pushUpdate()
                    },
                    label = { Text(label) }
                )
            }
        }

        Text("组件高度：${heightDp.roundToInt()} dp", style = MonoMetricStyle)
        Slider(
            value = heightDp,
            onValueChange = { heightDp = it },
            onValueChangeFinished = { pushUpdate() },
            valueRange = VisualizerLayoutOps.MIN_HEIGHT_DP.toFloat()..VisualizerLayoutOps.MAX_HEIGHT_DP.toFloat()
        )

        Text("视觉配色与画布底色", style = MaterialTheme.typography.labelMedium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            VisualizerPalette.entries.forEach { p ->
                FilterChip(
                    selected = palette == p,
                    onClick = {
                        palette = p
                        pushUpdate()
                    },
                    label = { Text(p.label) }
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VisualizerCardTheme.entries.forEach { bg ->
                FilterChip(
                    selected = cardTheme == bg,
                    onClick = {
                        cardTheme = bg
                        pushUpdate()
                    },
                    label = { Text(bg.label) }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.VU_METER ||
            config.type == VisualizerWidgetType.OSCILLOSCOPE
        ) {
            Text("显示风格", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val styles = when (config.type) {
                    VisualizerWidgetType.VU_METER -> listOf(
                        VisualizerRenderStyle.BARS_SOLID to "模拟指针+LED",
                        VisualizerRenderStyle.BARS_LED to "双路分段电平条"
                    )
                    VisualizerWidgetType.RADIAL_SPECTRUM -> listOf(
                        VisualizerRenderStyle.BARS_SOLID to "向外放射",
                        VisualizerRenderStyle.MIRROR_SYMMETRIC to "双向对称放射"
                    )
                    VisualizerWidgetType.OSCILLOSCOPE -> listOf(
                        VisualizerRenderStyle.CURVE_AREA to "波形+光晕填充",
                        VisualizerRenderStyle.BARS_LED to "纯示波器线条"
                    )
                    else -> VisualizerRenderStyle.entries.map { it to it.label }
                }
                styles.forEach { (st, lbl) ->
                    FilterChip(
                        selected = renderStyle == st,
                        onClick = {
                            renderStyle = st
                            pushUpdate()
                        },
                        label = { Text(lbl) }
                    )
                }
            }
        }

        if (config.type == VisualizerWidgetType.SPECTROGRAM) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "垂直瀑布下落（关闭则横向滚屏）",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = verticalWaterfall,
                    onCheckedChange = {
                        verticalWaterfall = it
                        pushUpdate()
                    }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.SPECTROGRAM ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE ||
            config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
            config.type == VisualizerWidgetType.NEON_GALAXY_RIBBON ||
            config.type == VisualizerWidgetType.MATRIX_DIGITAL_RAIN ||
            config.type == VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.DNA_HELIX_WAVE ||
            config.type == VisualizerWidgetType.GALAXY_VORTEX ||
            config.type == VisualizerWidgetType.AURORA_CURTAIN ||
            config.type == VisualizerWidgetType.HORIZON_REFLECTION ||
            config.type == VisualizerWidgetType.CYBER_LASER_TUNNEL ||
            config.type == VisualizerWidgetType.MUSIC_FOUNTAIN ||
            config.type == VisualizerWidgetType.BEAT_FIREWORKS ||
            config.type == VisualizerWidgetType.WATER_RIPPLE_POOL ||
            config.type == VisualizerWidgetType.PLASMA_ARC_FIELD ||
            config.type == VisualizerWidgetType.CHLADNI_RESONANCE ||
            config.type == VisualizerWidgetType.SPHERE_LAT_LON_GLOBE ||
            config.type == VisualizerWidgetType.INK_WASH_DIFFUSION
        ) {
            Text("频段柱数 / 密度（最高 128 段）", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(16, 24, 32, 48, 64, 96, 128).forEach { count ->
                    FilterChip(
                        selected = barCount == count,
                        onClick = {
                            barCount = count
                            pushUpdate()
                        },
                        label = { Text("${count}段") }
                    )
                }
            }
            Text(
                text = "自定义细调柱数：${barCount} 段",
                style = MonoMetricStyle
            )
            Slider(
                value = barCount.toFloat(),
                onValueChange = { barCount = it.roundToInt().coerceIn(16, 128) },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 16f..128f
            )
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.SPECTROGRAM ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.PEAK_CORRELATION_METER ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE ||
            config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
            config.type == VisualizerWidgetType.NEON_GALAXY_RIBBON ||
            config.type == VisualizerWidgetType.MATRIX_DIGITAL_RAIN ||
            config.type == VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.DNA_HELIX_WAVE ||
            config.type == VisualizerWidgetType.GALAXY_VORTEX ||
            config.type == VisualizerWidgetType.AURORA_CURTAIN ||
            config.type == VisualizerWidgetType.HORIZON_REFLECTION ||
            config.type == VisualizerWidgetType.CYBER_LASER_TUNNEL ||
            config.type == VisualizerWidgetType.MUSIC_FOUNTAIN ||
            config.type == VisualizerWidgetType.BEAT_FIREWORKS ||
            config.type == VisualizerWidgetType.WATER_RIPPLE_POOL ||
            config.type == VisualizerWidgetType.PLASMA_ARC_FIELD ||
            config.type == VisualizerWidgetType.CHLADNI_RESONANCE ||
            config.type == VisualizerWidgetType.SPHERE_LAT_LON_GLOBE ||
            config.type == VisualizerWidgetType.INK_WASH_DIFFUSION
        ) {
            Text("专注频段范围", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FrequencyBandRange.entries.forEach { band ->
                    FilterChip(
                        selected = minFreq == band.minHz && maxFreq == band.maxHz,
                        onClick = {
                            minFreq = band.minHz
                            maxFreq = band.maxHz
                            pushUpdate()
                        },
                        label = { Text(band.label) }
                    )
                }
            }
            Text(
                text = "自定义频段下限：${minFreq} Hz",
                style = MonoMetricStyle
            )
            Slider(
                value = minFreq.toFloat().coerceIn(20f, 4000f),
                onValueChange = { minFreq = it.roundToInt().coerceIn(20, (maxFreq - 200).coerceAtLeast(20)) },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 20f..4000f
            )
            Text(
                text = "自定义频段上限：${maxFreq} Hz",
                style = MonoMetricStyle
            )
            Slider(
                value = maxFreq.toFloat().coerceIn(300f, 20000f),
                onValueChange = { maxFreq = it.roundToInt().coerceIn((minFreq + 200).coerceAtMost(20000), 20000) },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 300f..20000f
            )
        }

        if (config.type != VisualizerWidgetType.AUDIO_TELEMETRY &&
            config.type != VisualizerWidgetType.PEAK_CORRELATION_METER
        ) {
            Text(
                text = String.format(Locale.ROOT, "信号增益灵敏度：%.2fx", gain),
                style = MonoMetricStyle
            )
            Slider(
                value = gain,
                onValueChange = { gain = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0.4f..2.2f
            )
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE ||
            config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
            config.type == VisualizerWidgetType.NEON_GALAXY_RIBBON ||
            config.type == VisualizerWidgetType.MATRIX_DIGITAL_RAIN ||
            config.type == VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.DNA_HELIX_WAVE ||
            config.type == VisualizerWidgetType.GALAXY_VORTEX ||
            config.type == VisualizerWidgetType.AURORA_CURTAIN ||
            config.type == VisualizerWidgetType.HORIZON_REFLECTION ||
            config.type == VisualizerWidgetType.CYBER_LASER_TUNNEL ||
            config.type == VisualizerWidgetType.MUSIC_FOUNTAIN ||
            config.type == VisualizerWidgetType.BEAT_FIREWORKS ||
            config.type == VisualizerWidgetType.WATER_RIPPLE_POOL ||
            config.type == VisualizerWidgetType.PLASMA_ARC_FIELD ||
            config.type == VisualizerWidgetType.CHLADNI_RESONANCE ||
            config.type == VisualizerWidgetType.SPHERE_LAT_LON_GLOBE ||
            config.type == VisualizerWidgetType.INK_WASH_DIFFUSION
        ) {
            Text(
                text = String.format(Locale.ROOT, "时间阻尼平滑度：%.0f%%（越大越稳）", smoothing * 100f),
                style = MonoMetricStyle
            )
            Slider(
                value = smoothing,
                onValueChange = { smoothing = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0.1f..0.92f
            )

            if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
                config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
                config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
                config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
                config.type == VisualizerWidgetType.MATRIX_DIGITAL_RAIN ||
                config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
                config.type == VisualizerWidgetType.DNA_HELIX_WAVE ||
                config.type == VisualizerWidgetType.GALAXY_VORTEX ||
                config.type == VisualizerWidgetType.AURORA_CURTAIN ||
                config.type == VisualizerWidgetType.CYBER_LASER_TUNNEL ||
                config.type == VisualizerWidgetType.MUSIC_FOUNTAIN ||
                config.type == VisualizerWidgetType.BEAT_FIREWORKS ||
                config.type == VisualizerWidgetType.WATER_RIPPLE_POOL ||
                config.type == VisualizerWidgetType.PLASMA_ARC_FIELD ||
                config.type == VisualizerWidgetType.CHLADNI_RESONANCE ||
                config.type == VisualizerWidgetType.SPHERE_LAT_LON_GLOBE ||
                config.type == VisualizerWidgetType.INK_WASH_DIFFUSION
            ) {
                Text(
                    text = String.format(
                        Locale.ROOT,
                        when (config.type) {
                            VisualizerWidgetType.MATRIX_DIGITAL_RAIN -> "矩阵雨下落速度：%.2fx"
                            VisualizerWidgetType.RAINBOW_FOUNTAIN -> "彩虹抛射流速倍率：%.2fx"
                            VisualizerWidgetType.MUSIC_FOUNTAIN -> "喷泉水柱流速倍率：%.2fx"
                            VisualizerWidgetType.BEAT_FIREWORKS -> "礼花绽放速度倍率：%.2fx"
                            VisualizerWidgetType.WATER_RIPPLE_POOL -> "水波扩散速度倍率：%.2fx"
                            VisualizerWidgetType.PLASMA_ARC_FIELD,
                            VisualizerWidgetType.DNA_HELIX_WAVE,
                            VisualizerWidgetType.GALAXY_VORTEX,
                            VisualizerWidgetType.AURORA_CURTAIN,
                            VisualizerWidgetType.CYBER_LASER_TUNNEL,
                            VisualizerWidgetType.CHLADNI_RESONANCE,
                            VisualizerWidgetType.SPHERE_LAT_LON_GLOBE,
                            VisualizerWidgetType.INK_WASH_DIFFUSION -> "流光动画速率倍率：%.2fx"
                            else -> "峰值帽下落速度：%.2fx"
                        },
                        peakDecay
                    ),
                    style = MonoMetricStyle
                )
                Slider(
                    value = peakDecay,
                    onValueChange = { peakDecay = it },
                    onValueChangeFinished = { pushUpdate() },
                    valueRange = 0.3f..2.2f
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.WAVE_ENVELOPE ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
            config.type == VisualizerWidgetType.MATRIX_DIGITAL_RAIN ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.GALAXY_VORTEX ||
            config.type == VisualizerWidgetType.MUSIC_FOUNTAIN
        ) {
            Text(
                text = String.format(
                    Locale.ROOT,
                    if (config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
                        config.type == VisualizerWidgetType.GALAXY_VORTEX ||
                        config.type == VisualizerWidgetType.MUSIC_FOUNTAIN
                    ) "丝线 / 微粒粗细：%.1f dp" else "柱体圆角半径：%.1f dp",
                    cornerRadiusDp
                ),
                style = MonoMetricStyle
            )
            Slider(
                value = cornerRadiusDp,
                onValueChange = { cornerRadiusDp = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0f..12f
            )
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.MATRIX_DIGITAL_RAIN
        ) {
            Text(
                text = String.format(Locale.ROOT, "频柱间距：%.1f dp", barGapDp),
                style = MonoMetricStyle
            )
            Slider(
                value = barGapDp,
                onValueChange = { barGapDp = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0.5f..8.0f
            )
        }

        if (config.type != VisualizerWidgetType.AUDIO_TELEMETRY &&
            config.type != VisualizerWidgetType.SPECTROGRAM &&
            config.type != VisualizerWidgetType.PEAK_CORRELATION_METER
        ) {
            Text(
                text = String.format(Locale.ROOT, "光晕 / 辉光强度：%.0f%%", glowIntensity * 100f),
                style = MonoMetricStyle
            )
            Slider(
                value = glowIntensity,
                onValueChange = { glowIntensity = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0f..1.0f
            )
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.VU_METER ||
            config.type == VisualizerWidgetType.OSCILLOSCOPE ||
            config.type == VisualizerWidgetType.LISSAJOUS_PHASE ||
            config.type == VisualizerWidgetType.CIRCULAR_WAVE_ORBIT ||
            config.type == VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE ||
            config.type == VisualizerWidgetType.NEON_GALAXY_RIBBON ||
            config.type == VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.DNA_HELIX_WAVE ||
            config.type == VisualizerWidgetType.GALAXY_VORTEX ||
            config.type == VisualizerWidgetType.HORIZON_REFLECTION ||
            config.type == VisualizerWidgetType.CYBER_LASER_TUNNEL ||
            config.type == VisualizerWidgetType.MUSIC_FOUNTAIN ||
            config.type == VisualizerWidgetType.BEAT_FIREWORKS ||
            config.type == VisualizerWidgetType.WATER_RIPPLE_POOL ||
            config.type == VisualizerWidgetType.PLASMA_ARC_FIELD ||
            config.type == VisualizerWidgetType.SPHERE_LAT_LON_GLOBE
        ) {
            Text(
                text = String.format(Locale.ROOT, "线条 / 光束 / 水柱粗细：%.1f dp", lineWidth),
                style = MonoMetricStyle
            )
            Slider(
                value = lineWidth,
                onValueChange = { lineWidth = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 1.0f..4.5f
            )
        }

        if (config.type != VisualizerWidgetType.AUDIO_TELEMETRY &&
            config.type != VisualizerWidgetType.PEAK_CORRELATION_METER &&
            config.type != VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "显示辅助网格 / 参考线",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = showGrid,
                    onCheckedChange = {
                        showGrid = it
                        pushUpdate()
                    }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.LISSAJOUS_PHASE ||
            config.type == VisualizerWidgetType.WAVE_ENVELOPE ||
            config.type == VisualizerWidgetType.CIRCULAR_WAVE_ORBIT ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.HORIZON_REFLECTION
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "显示频率 / dBFS 标注",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = showLabels,
                    onCheckedChange = {
                        showLabels = it
                        pushUpdate()
                    }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM ||
            config.type == VisualizerWidgetType.RAINBOW_BRIDGE ||
            config.type == VisualizerWidgetType.RAINBOW_FOUNTAIN ||
            config.type == VisualizerWidgetType.MUSIC_FOUNTAIN
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (config.type) {
                        VisualizerWidgetType.MUSIC_FOUNTAIN -> "显示水花飞溅微雾"
                        else -> "显示峰值保持下落帽 (Peak Hold)"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = showPeakHold,
                    onCheckedChange = {
                        showPeakHold = it
                        pushUpdate()
                    }
                )
            }
        }

        HorizontalDivider()

        FilledTonalButton(
            onClick = onSoloFullscreen,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.OpenInFull, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("单独特效全屏展示")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDuplicate,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("复制一份")
            }
            Button(
                onClick = onDelete,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("删除组件")
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopWidgetStyleDialog(
    currentStyle: WidgetVisualizerStyle,
    currentPalette: VisualizerPalette,
    currentRefreshMode: WidgetRefreshMode,
    currentMinimalMode: Boolean,
    currentOpacityPercent: Int,
    onDismiss: () -> Unit,
    onApply: (WidgetVisualizerStyle, VisualizerPalette, WidgetRefreshMode, Boolean, Int) -> Unit
) {
    var style by remember { mutableStateOf(currentStyle) }
    var palette by remember { mutableStateOf(currentPalette) }
    var refreshMode by remember { mutableStateOf(currentRefreshMode) }
    var minimalMode by remember { mutableStateOf(currentMinimalMode) }
    var opacityPercent by remember { mutableIntStateOf(currentOpacityPercent.coerceIn(0, 100)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同步系统桌面频谱小组件") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "选择「全能频谱」桌面小组件的默认样式、全套桌面小组件配色与实时刷新率（共 ${WidgetVisualizerStyle.entries.size} 款样式可选）：",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text("可视化样式（全能频谱小组件）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WidgetVisualizerStyle.entries.forEach { s ->
                        FilterChip(
                            selected = style == s,
                            onClick = { style = s },
                            label = { Text(s.label) }
                        )
                    }
                }
                Text("小组件配色", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VisualizerPalette.entries.forEach { p ->
                        FilterChip(
                            selected = palette == p,
                            onClick = { palette = p },
                            label = { Text(p.label) }
                        )
                    }
                }
                Text("桌面频谱刷新率（仅亮屏且放歌时生效）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WidgetRefreshMode.entries.forEach { mode ->
                        FilterChip(
                            selected = refreshMode == mode,
                            onClick = { refreshMode = mode },
                            label = { Text(mode.label) }
                        )
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "简洁模式（全画布纯净频谱）",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "隐藏小组件顶部标题、状态徽章与底部文字按钮，频谱画布铺满全框；单击画布可临时展开表头与控制按钮",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = minimalMode,
                        onCheckedChange = { minimalMode = it }
                    )
                }
                HorizontalDivider()
                Text(
                    text = "小组件背景不透明度：$opacityPercent%（0% 为纯透悬浮壁纸）",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = opacityPercent.toFloat(),
                    onValueChange = { opacityPercent = it.roundToInt().coerceIn(0, 100) },
                    valueRange = 0f..100f,
                    steps = 19
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        100 to "100% 实色",
                        75 to "75% 通透",
                        45 to "45% 半透",
                        0 to "0% 全透"
                    ).forEach { (presetVal, label) ->
                        FilterChip(
                            selected = opacityPercent == presetVal,
                            onClick = { opacityPercent = presetVal },
                            label = { Text(label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(style, palette, refreshMode, minimalMode, opacityPercent) }) { Text("同步到桌面") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SamplingAndFpsSettingsDialog(
    currentStudioFps: Int,
    currentWidgetHz: Int,
    currentCaptureSize: Int,
    currentSampleRateOverrideHz: Int,
    hardwareInfo: VisualizerHardwareInfo,
    playbackCaptureState: PlaybackCaptureState,
    onTogglePlaybackCapture: () -> Unit,
    onDismiss: () -> Unit,
    onApply: (Int, Int, Int, Int) -> Unit
) {
    var studioFps by remember { mutableIntStateOf(currentStudioFps.coerceIn(20, 240)) }
    var widgetHz by remember { mutableIntStateOf(currentWidgetHz.coerceIn(2, 120)) }
    var captureSize by remember { mutableIntStateOf(currentCaptureSize) }
    var sampleRateOverride by remember { mutableIntStateOf(currentSampleRateOverrideHz) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义频谱采样率与帧率上限") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "当前硬件探测：FFT=${hardwareInfo.captureSize}pt（支持 ${hardwareInfo.minCaptureSize}–${hardwareInfo.maxCaptureSize}pt） • 混音采样 ${hardwareInfo.mixerSampleRateHz} Hz • 硬件回调上限 ${hardwareInfo.maxCaptureRateHz} Hz",
                        style = MonoMetricStyle,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("采集源：${if (playbackCaptureState.isActive) "内录立体声 (AudioPlaybackCapture)" else "默认全局混音 Visualizer(0)"}", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = playbackCaptureState.errorMessage
                                        ?: "外放开启空间音效/杜比全景声导致无信号时，切换内录可绕过限制并获得真立体声 L/R 波形（需每次授权屏幕捕获）。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (playbackCaptureState.errorMessage != null) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            FilledTonalButton(
                                onClick = onTogglePlaybackCapture,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text(if (playbackCaptureState.isActive) "停止" else "开启", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                Text(
                    text = "工作台动画/轮询帧率：$studioFps FPS（20–240 FPS）",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = studioFps.toFloat(),
                    onValueChange = { studioFps = it.roundToInt().coerceIn(20, 240) },
                    valueRange = 20f..240f
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(30, 60, 90, 120, 144, 165, 240).forEach { fps ->
                        FilterChip(
                            selected = studioFps == fps,
                            onClick = { studioFps = fps },
                            label = { Text("${fps} FPS") }
                        )
                    }
                }

                HorizontalDivider()

                Text(
                    text = "桌面小组件实时刷新率：$widgetHz Hz（2–120 Hz，>30Hz 自动降分辨减载）",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = widgetHz.toFloat(),
                    onValueChange = { widgetHz = it.roundToInt().coerceIn(2, 120) },
                    valueRange = 2f..120f
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(6, 12, 20, 30, 60, 90, 120).forEach { hz ->
                        FilterChip(
                            selected = widgetHz == hz,
                            onClick = { widgetHz = hz },
                            label = { Text("${hz}Hz") }
                        )
                    }
                }

                HorizontalDivider()

                Text("FFT 硬件采样点数（点数越大中低频与瀑布图越细腻）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        0 to "自动最大 (≤4096)",
                        1024 to "1024 点",
                        2048 to "2048 点",
                        4096 to "4096 点"
                    ).forEach { (sz, label) ->
                        FilterChip(
                            selected = captureSize == sz,
                            onClick = { captureSize = sz },
                            label = { Text(label) }
                        )
                    }
                }

                Text("混音频率轴采样率基准（部分高解析 ROM 若仍报 48k 可手动指定）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        0 to "自动检测",
                        44_100 to "44.1 kHz",
                        48_000 to "48 kHz",
                        96_000 to "96 kHz",
                        192_000 to "192 kHz"
                    ).forEach { (sr, label) ->
                        FilterChip(
                            selected = sampleRateOverride == sr,
                            onClick = { sampleRateOverride = sr },
                            label = { Text(label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(studioFps, widgetHz, captureSize, sampleRateOverride) }) {
                Text("立即应用")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun FullscreenAmbientOverlay(
    modifier: Modifier = Modifier,
    nowMs: Long,
    showClock: Boolean,
    showNowPlaying: Boolean,
    showLyrics: Boolean,
    lrcLines: List<LrcLine>,
    nowPlaying: NowPlayingState,
    snapshot: BluetoothAudioSnapshot
) {
    val density = LocalDensity.current
    // OLED 防烧屏像素微移：每 24 秒沿 8 节点轻微环移（±9dp），肉眼几乎无感但保护屏幕不残留残影
    val shiftPhase = ((nowMs / 24_000L) % 8L).toInt()
    val shiftXDp = when (shiftPhase) {
        0, 7 -> -6f
        1, 6 -> 0f
        2, 3 -> 7f
        else -> 3f
    }
    val shiftYDp = when (shiftPhase) {
        0, 1 -> -5f
        2, 5 -> 2f
        3, 4 -> 6f
        else -> -2f
    }
    val shiftXPx = with(density) { shiftXDp.dp.toPx() }
    val shiftYPx = with(density) { shiftYDp.dp.toPx() }

    val timeStr = remember(nowMs / 1000L) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(nowMs))
    }
    val dateStr = remember(nowMs / 60_000L) {
        SimpleDateFormat("MM月dd日 EEEE", Locale.CHINA).format(Date(nowMs))
    }
    val activeLrcIdx = remember(lrcLines, nowMs, nowPlaying.positionMs, nowPlaying.isPlaying) {
        if (showLyrics && lrcLines.isNotEmpty()) {
            LyricsEngine.findActiveLineIndex(lrcLines, nowPlaying.estimatedPositionMs())
        } else -1
    }

    Column(
        modifier = modifier.graphicsLayer {
            translationX = shiftXPx
            translationY = shiftYPx
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showLyrics && activeLrcIdx in lrcLines.indices) {
            val curLine = lrcLines[activeLrcIdx].text
            val nextLine = lrcLines.getOrNull(activeLrcIdx + 1)?.text
            Surface(
                color = Color(0x88080B12),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = curLine,
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!nextLine.isNullOrBlank()) {
                        Text(
                            text = nextLine,
                            style = MaterialTheme.typography.labelSmall.copy(color = Color(0x99CBD5E1)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
        if (showNowPlaying && nowPlaying.isActive && nowPlaying.title.isNotBlank()) {
            Surface(
                color = Color(0xAA0A0E17),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    nowPlaying.artwork?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Column(
                        modifier = Modifier.width(240.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = nowPlaying.title,
                            style = MaterialTheme.typography.titleSmall.copy(color = Color.White),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = buildString {
                            if (nowPlaying.artist.isNotBlank()) append(nowPlaying.artist)
                            if (nowPlaying.album.isNotBlank()) {
                                if (isNotEmpty()) append(" · ")
                                append(nowPlaying.album)
                            }
                        }.ifBlank { nowPlaying.appName.ifBlank { "媒体会话播放中" } }
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall.copy(color = Color(0xB8E2E8F0)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (nowPlaying.durationMs > 0L) {
                            LinearProgressIndicator(
                                progress = { nowPlaying.progressFraction() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp),
                                color = nowPlaying.albumPalette?.let { Color(it.traceArgb) }
                                    ?: MaterialTheme.colorScheme.primary,
                                trackColor = Color(0x33FFFFFF)
                            )
                        }
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.width(1.dp))
        }

        if (showClock) {
            Spacer(modifier = Modifier.width(12.dp))
            Surface(
                color = Color(0xAA0A0E17),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = timeStr,
                        style = MonoMetricStyle.copy(
                            color = Color.White,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Text(
                        text = dateStr,
                        style = MaterialTheme.typography.labelSmall.copy(color = Color(0xCCE2E8F0))
                    )
                    snapshot.activeCodec?.let { codec ->
                        Text(
                            text = "${codec.codecName} · ${com.bha.assistant.bluetooth.CodecTranslator.sampleRateShortName(codec.sampleRate)}",
                            style = MaterialTheme.typography.labelSmall.copy(color = Color(0xFF7DD3FC)),
                            maxLines = 1
                        )
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetShareAndImportDialog(
    discoveredPeers: List<com.bha.assistant.sync.LanPeerInfo>,
    lanLocalEndpoint: String?,
    onBuildShareJson: suspend () -> String,
    onImportShareJson: suspend (String) -> Result<String>,
    onPushToPeer: suspend (String, Int) -> Result<String>,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var shareJson by remember { mutableStateOf("") }
    var importInput by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        shareJson = onBuildShareJson()
    }

    val qrTarget = remember(lanLocalEndpoint, shareJson) {
        when {
            !lanLocalEndpoint.isNullOrBlank() -> "http://$lanLocalEndpoint/api/preset/share/latest"
            shareJson.isNotBlank() && com.bha.assistant.util.QrCodeGenerator.canEncode(shareJson) -> shareJson
            else -> null
        }
    }
    val qrBmp = remember(qrTarget) {
        qrTarget?.let { txt ->
            runCatching { com.bha.assistant.util.QrCodeGenerator.renderBitmap(txt, sizePx = 360) }.getOrNull()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("分享 / 导入频谱与 PEQ 组合") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (qrBmp != null && qrTarget != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBmp.asImageBitmap(),
                            contentDescription = "Preset Share QR",
                            modifier = Modifier.size(190.dp)
                        )
                    }
                    if (!lanLocalEndpoint.isNullOrBlank()) {
                        Text(
                            "局域网秒拉链接（<78 字节标准 QR）：$qrTarget",
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    Text(
                        "完整组合 JSON 为 ${shareJson.length} 字符（超单块二维码容量）；请在设置开启局域网接收即可生成短链接二维码，或直接使用下方一键复制 / 局域网秒传。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    "本组合编码文本 (${shareJson.length} 字符，含模块排版与当前 PEQ/Crossfeed)：",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = shareJson.isNotBlank(),
                        onClick = {
                            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("bha_preset_share", shareJson))
                            statusText = "已复制组合分享文本"
                            onShowMessage("已复制组合分享文本")
                        }
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制分享码")
                    }
                }

                if (discoveredPeers.isNotEmpty()) {
                    Text("局域网一键秒传到另一台设备", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        discoveredPeers.forEach { peer ->
                            FilledTonalButton(onClick = {
                                scope.launch {
                                    onPushToPeer(peer.host, peer.port)
                                        .onSuccess { msg -> statusText = msg; onShowMessage(msg) }
                                        .onFailure { err -> statusText = "推送失败：${err.localizedMessage}" }
                                }
                            }) {
                                Text("秒传至 ${peer.deviceName}")
                            }
                        }
                    }
                }

                HorizontalDivider()
                Text("粘贴接收别人的组合分享文本或局域网链接", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = importInput,
                    onValueChange = { importInput = it },
                    placeholder = { Text("粘贴 http://.../api/preset/share/latest 或 JSON 文本") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = importInput.isNotBlank(),
                    onClick = {
                        scope.launch {
                            onImportShareJson(importInput)
                                .onSuccess { msg -> statusText = msg; onShowMessage(msg); onDismiss() }
                                .onFailure { err -> statusText = "导入失败：${err.localizedMessage}" }
                        }
                    }
                ) {
                    Text("导入并立即应用")
                }

                statusText?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisualizerVideoExportDialog(
    module: VisualizerModuleConfig,
    snapshot: BluetoothAudioSnapshot,
    nowPlaying: NowPlayingState,
    lrcLines: List<LrcLine>,
    useDemoSignal: Boolean,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var durationSec by remember { mutableIntStateOf(8) }
    var exporting by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var resultText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!exporting) onDismiss() },
        title = { Text("导出无弹窗纯特效 MP4 短视频") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "将「${module.title}」按 H.264 1280×720 离屏渲染为纯视频（自动叠显当前歌名与 LRC 歌词，无需整机录屏权限，保存至 Movies/BluetoothHeadsetAssistant）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("片段时长", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 8, 12, 15).forEach { sec ->
                        FilterChip(
                            selected = durationSec == sec,
                            enabled = !exporting,
                            onClick = { durationSec = sec },
                            label = { Text("${sec} 秒") }
                        )
                    }
                }
                if (exporting) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "渲染编码中：${(progress * 100).roundToInt()}%",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                resultText?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !exporting,
                onClick = {
                    exporting = true
                    progress = 0f
                    resultText = null
                    scope.launch {
                        com.bha.assistant.audio.VisualizerVideoExporter.exportMp4Clip(
                            context = ctx,
                            module = module,
                            snapshot = snapshot,
                            nowPlaying = nowPlaying,
                            lrcLines = lrcLines,
                            useDemoSignal = useDemoSignal,
                            durationSec = durationSec,
                            onProgress = { p -> progress = p }
                        ).onSuccess { res ->
                            val kb = res.bytesSize / 1024L
                            resultText = "已保存至系统相册：${res.displayName} (${res.durationSec}s · ${kb} KB)"
                            onShowMessage("已导出 MP4：${res.displayName}")
                        }.onFailure { err ->
                            resultText = "导出失败：${err.localizedMessage ?: "未知错误"}"
                        }
                        exporting = false
                    }
                }
            ) {
                Text(if (exporting) "正在渲染…" else "开始渲染导出")
            }
        },
        dismissButton = {
            TextButton(enabled = !exporting, onClick = onDismiss) { Text("关闭") }
        }
    )
}

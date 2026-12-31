package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.service.MediaSessionRepository
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sin

typealias VizWidgetSizeTier = SharedWidgetSizeTier

/**
 * 桌面频谱/音频可视化小组件公共基类：
 * - fixedType == null 时为「全能切换频谱」，跟随全局配置并在点击右上徽章时在 10 款样式间轮换；
 * - fixedType != null 时为对应单款专属频谱小组件，点击右上徽章直接切换配色主题；
 * - 所有小组件均支持横竖自由拖拽缩放，并按真实宽高动态调整布局与渲染分辨率。
 */
open class BaseVisualizerWidgetProvider(
    val fixedType: VisualizerWidgetType?,
    val defaultSizeTier: VizWidgetSizeTier
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        AudioVisualizerWidgetProvider.updateProviderWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            fixedType = fixedType,
            defaultSizeTier = defaultSizeTier,
            snapshot = snapshot,
            frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
            forceFull = true
        )
        if (app != null) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val persistedWs = app.settingsRepository.getVisualizerConfigSnapshot()
                    AudioVisualizerWidgetProvider.updateProviderWidgets(
                        context = context,
                        manager = appWidgetManager,
                        appWidgetIds = appWidgetIds,
                        fixedType = fixedType,
                        defaultSizeTier = defaultSizeTier,
                        snapshot = app.bluetoothRepository.snapshot.value,
                        frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                        forceFull = true,
                        wsConfigOverride = persistedWs
                    )
                    if (PermissionHelper.hasBluetoothPermission(context) &&
                        app.settingsRepository.getSettingsSnapshot().backgroundServiceEnabled
                    ) {
                        CodecAutoSwitchService.start(context)
                    }
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        AudioVisualizerWidgetProvider.updateProviderWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = intArrayOf(appWidgetId),
            fixedType = fixedType,
            defaultSizeTier = defaultSizeTier,
            snapshot = snapshot,
            frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
            forceFull = true
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        AudioVisualizerWidgetProvider.markDeleted(appWidgetIds)
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp ?: return
        val deletedKeys = appWidgetIds.map { it.toString() }.toSet()
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.settingsRepository.updateVisualizerConfig { cur ->
                    cur.copy(widgetVisualizerInstances = cur.widgetVisualizerInstances - deletedKeys)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * 全能自适应桌面频谱小组件（单入口自适应 2×1 / 4×1 / 4×2 / 4×3+ 尺寸，支持多实例独立配置样式与参数）。
 */
class AudioVisualizerWidgetProvider :
    BaseVisualizerWidgetProvider(fixedType = null, defaultSizeTier = VizWidgetSizeTier.STANDARD) {

    companion object {
        private data class ProviderSpec(
            val cls: Class<out BaseVisualizerWidgetProvider>,
            val fixedType: VisualizerWidgetType?,
            val defaultSizeTier: VizWidgetSizeTier
        )

        private data class InstanceBitmapKey(
            val type: VisualizerWidgetType,
            val cfg: WidgetVisualizerInstanceConfig,
            val width: Int,
            val height: Int,
            val mediaStamp: Long
        )

        private val ALL_PROVIDERS = listOf(
            ProviderSpec(AudioVisualizerWidgetProvider::class.java, null, VizWidgetSizeTier.STANDARD)
        )

        private val STATIC_BARS_24 = listOf(
            0.16f, 0.28f, 0.44f, 0.36f, 0.58f, 0.72f, 0.52f, 0.84f,
            0.68f, 0.48f, 0.76f, 0.62f, 0.44f, 0.64f, 0.50f, 0.38f,
            0.56f, 0.42f, 0.32f, 0.46f, 0.34f, 0.24f, 0.18f, 0.14f
        )
        private val STATIC_WAVEFORM = List(72) { idx ->
            (0.45f * sin(idx * 0.22f) + 0.22f * sin(idx * 0.47f))
        }

        private data class PreparedVizFrame(
            val isLive: Boolean,
            val bars24: List<Float>,
            val caps24: List<Float>,
            val waveform: List<Float>,
            val rms: Float,
            val peak: Float,
            val dbfs: Float,
            val specHistory: List<List<Float>>,
            val envHistory: List<Float>
        )

        private val dspLock = Any()
        private val renderLock = Any()
        private const val WIDGET_SPECTRUM_BINS = 48
        private const val WIDGET_HISTORY_INTERVAL_MS = 24L
        private val widgetSmoothBars = FloatArray(WIDGET_SPECTRUM_BINS) { 0.08f }
        private val widgetPeakCaps = FloatArray(WIDGET_SPECTRUM_BINS) { 0.08f }
        private val widgetCapVelocity = FloatArray(WIDGET_SPECTRUM_BINS) { 0f }
        private val widgetSmoothedWave = FloatArray(192) { 0f }
        private var widgetSmoothedWaveLen = 72
        private var widgetSmoothedRms = 0.28f
        private var wasLiveStream = false
        private var lastHistoryPushMs = 0L
        private val spectrogramHistory = ArrayDeque<List<Float>>()
        private val envelopeHistory = ArrayDeque<Float>()
        private val initializedWidgetIds = Collections.synchronizedSet(HashSet<Int>())
        private val lastBadgeLiveByWidgetId = ConcurrentHashMap<Int, Boolean>()
        private val lastLayoutIdByWidgetId = ConcurrentHashMap<Int, Int>()
        private val lastHudVisibleByWidgetId = ConcurrentHashMap<Int, Boolean>()
        private val lastOpacityByWidgetId = ConcurrentHashMap<Int, Int>()
        private val lastInstanceCfgByWidgetId = ConcurrentHashMap<Int, WidgetVisualizerInstanceConfig>()
        private val hudExpandedUntilMs = ConcurrentHashMap<Int, Long>()
        private val hudCollapseJobs = ConcurrentHashMap<Int, Job>()
        private val hudScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private const val HUD_AUTO_COLLAPSE_MS = 10_000L

        @Volatile
        private var lastLiveFrame: AudioVisualFrame? = null

        @Volatile
        private var lastLiveFrameMs: Long = 0L

        private val staticSpecHistory: List<List<Float>> by lazy {
            val base48 = AudioSpectrumMonitor.resampleBars(STATIC_BARS_24, WIDGET_SPECTRUM_BINS)
            List(160) { col ->
                val wave = 0.62f + 0.38f * sin(col * 0.14f)
                base48.map { v -> (v * wave).coerceIn(0.06f, 0.92f) }
            }
        }

        fun recentLiveFrameOrNull(maxAgeMs: Long = 2000L): AudioVisualFrame? {
            val frame = lastLiveFrame ?: return null
            return if (SystemClock.elapsedRealtime() - lastLiveFrameMs <= maxAgeMs) frame else null
        }

        fun markDeleted(appWidgetIds: IntArray) {
            for (id in appWidgetIds) {
                initializedWidgetIds.remove(id)
                lastBadgeLiveByWidgetId.remove(id)
                lastLayoutIdByWidgetId.remove(id)
                lastHudVisibleByWidgetId.remove(id)
                lastOpacityByWidgetId.remove(id)
                lastInstanceCfgByWidgetId.remove(id)
                hudExpandedUntilMs.remove(id)
                hudCollapseJobs.remove(id)?.cancel()
            }
        }

        fun isHudExpanded(widgetId: Int, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
            val until = hudExpandedUntilMs[widgetId] ?: return false
            if (until > nowMs) return true
            hudExpandedUntilMs.remove(widgetId)
            hudCollapseJobs.remove(widgetId)?.cancel()
            return false
        }

        fun togglePureHud(context: Context, widgetId: Int) {
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
            if (isHudExpanded(widgetId)) {
                collapsePureHud(context, widgetId)
            } else {
                expandOrExtendPureHud(context, widgetId)
            }
        }

        fun expandOrExtendPureHud(context: Context, widgetId: Int) {
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
            hudExpandedUntilMs[widgetId] = SystemClock.elapsedRealtime() + HUD_AUTO_COLLAPSE_MS
            scheduleHudAutoCollapse(context.applicationContext, widgetId)
            refreshSingleWidget(context, widgetId)
        }

        fun extendPureHudIfExpanded(context: Context, widgetId: Int) {
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
            if (!isHudExpanded(widgetId)) return
            hudExpandedUntilMs[widgetId] = SystemClock.elapsedRealtime() + HUD_AUTO_COLLAPSE_MS
            scheduleHudAutoCollapse(context.applicationContext, widgetId)
        }

        fun collapsePureHud(context: Context, widgetId: Int) {
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                collapseAllPureHuds(context)
                return
            }
            hudExpandedUntilMs.remove(widgetId)
            hudCollapseJobs.remove(widgetId)?.cancel()
            refreshSingleWidget(context, widgetId)
        }

        fun collapseAllPureHuds(context: Context) {
            if (hudExpandedUntilMs.isEmpty()) return
            val activeIds = hudExpandedUntilMs.keys.toList()
            hudExpandedUntilMs.clear()
            hudCollapseJobs.values.forEach { it.cancel() }
            hudCollapseJobs.clear()
            activeIds.forEach { id -> refreshSingleWidget(context, id) }
        }

        private fun scheduleHudAutoCollapse(appContext: Context, widgetId: Int) {
            hudCollapseJobs.remove(widgetId)?.cancel()
            hudCollapseJobs[widgetId] = hudScope.launch {
                delay(HUD_AUTO_COLLAPSE_MS)
                val until = hudExpandedUntilMs[widgetId] ?: 0L
                if (SystemClock.elapsedRealtime() >= until) {
                    hudExpandedUntilMs.remove(widgetId)
                    hudCollapseJobs.remove(widgetId)
                    refreshSingleWidget(appContext, widgetId)
                }
            }
        }

        fun refreshSingleWidget(
            context: Context,
            widgetId: Int,
            wsConfigOverride: VisualizerWorkspaceConfig? = null
        ) {
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
            val prepared = currentPreparedSnapshot()
            val manager = AppWidgetManager.getInstance(context)
            for (spec in ALL_PROVIDERS) {
                val ids = manager.getAppWidgetIds(ComponentName(context, spec.cls))
                if (ids.contains(widgetId)) {
                    renderProviderWidgets(
                        context = context,
                        manager = manager,
                        appWidgetIds = intArrayOf(widgetId),
                        fixedType = spec.fixedType,
                        defaultSizeTier = spec.defaultSizeTier,
                        snapshot = snapshot,
                        prepared = prepared,
                        forceFull = true,
                        wsConfigOverride = wsConfigOverride
                    )
                    return
                }
            }
        }

        private fun currentPreparedSnapshot(): PreparedVizFrame = synchronized(dspLock) {
            val live = recentLiveFrameOrNull()
            if (live != null && wasLiveStream) {
                PreparedVizFrame(
                    isLive = true,
                    bars24 = widgetSmoothBars.toList(),
                    caps24 = widgetPeakCaps.toList(),
                    waveform = List(widgetSmoothedWaveLen.coerceIn(16, widgetSmoothedWave.size)) { idx ->
                        widgetSmoothedWave[idx]
                    },
                    rms = widgetSmoothedRms,
                    peak = live.peakLevel,
                    dbfs = live.peakDbfs,
                    specHistory = spectrogramHistory.toList(),
                    envHistory = envelopeHistory.toList()
                )
            } else {
                PreparedVizFrame(
                    isLive = false,
                    bars24 = STATIC_BARS_24,
                    caps24 = STATIC_BARS_24,
                    waveform = STATIC_WAVEFORM,
                    rms = 0.42f,
                    peak = 0.62f,
                    dbfs = -12.4f,
                    specHistory = staticSpecHistory,
                    envHistory = STATIC_BARS_24
                )
            }
        }

        fun hasWidgets(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            return ALL_PROVIDERS.any { spec ->
                manager.getAppWidgetIds(ComponentName(context, spec.cls)).isNotEmpty()
            }
        }

        fun updateAll(
            context: Context,
            snapshot: BluetoothAudioSnapshot,
            frame: AudioVisualFrame? = null,
            forceFull: Boolean = (frame == null),
            wsConfigOverride: VisualizerWorkspaceConfig? = null,
            preserveLiveOnNull: Boolean = false
        ) {
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val wsCfg = wsConfigOverride ?: app?.settingsRepository?.visualizerConfig?.value
            val intervalMs = wsCfg?.effectiveWidgetIntervalMs() ?: 33L
            val prepared = prepareFrameState(frame, intervalMs, preserveLiveOnNull)
            val manager = AppWidgetManager.getInstance(context)
            for (spec in ALL_PROVIDERS) {
                val ids = manager.getAppWidgetIds(ComponentName(context, spec.cls))
                if (ids.isNotEmpty()) {
                    renderProviderWidgets(
                        context = context,
                        manager = manager,
                        appWidgetIds = ids,
                        fixedType = spec.fixedType,
                        defaultSizeTier = spec.defaultSizeTier,
                        snapshot = snapshot,
                        prepared = prepared,
                        forceFull = forceFull,
                        wsConfigOverride = wsConfigOverride
                    )
                }
            }
        }

        internal fun updateProviderWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            fixedType: VisualizerWidgetType?,
            defaultSizeTier: VizWidgetSizeTier,
            snapshot: BluetoothAudioSnapshot,
            frame: AudioVisualFrame?,
            forceFull: Boolean,
            wsConfigOverride: VisualizerWorkspaceConfig? = null
        ) {
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val wsCfg = wsConfigOverride ?: app?.settingsRepository?.visualizerConfig?.value
            val intervalMs = wsCfg?.effectiveWidgetIntervalMs() ?: 33L
            val prepared = prepareFrameState(frame, intervalMs)
            renderProviderWidgets(
                context = context,
                manager = manager,
                appWidgetIds = appWidgetIds,
                fixedType = fixedType,
                defaultSizeTier = defaultSizeTier,
                snapshot = snapshot,
                prepared = prepared,
                forceFull = forceFull,
                wsConfigOverride = wsConfigOverride
            )
        }

        private fun prepareFrameState(
            frame: AudioVisualFrame?,
            intervalMs: Long = 33L,
            preserveLiveOnNull: Boolean = false
        ): PreparedVizFrame = synchronized(dspLock) {
            if (frame == null && preserveLiveOnNull && wasLiveStream) {
                val len = widgetSmoothedWaveLen.coerceIn(16, widgetSmoothedWave.size)
                return PreparedVizFrame(
                    isLive = true,
                    bars24 = widgetSmoothBars.toList(),
                    caps24 = widgetPeakCaps.toList(),
                    waveform = List(len) { idx -> widgetSmoothedWave[idx] },
                    rms = widgetSmoothedRms,
                    peak = lastLiveFrame?.peakLevel ?: widgetSmoothedRms,
                    dbfs = lastLiveFrame?.peakDbfs ?: -12f,
                    specHistory = spectrogramHistory.toList(),
                    envHistory = envelopeHistory.toList()
                )
            }
            val liveFrame = frame?.takeUnless { it.isSilent }
            if (liveFrame != null) {
                val nowMs = SystemClock.elapsedRealtime()
                lastLiveFrame = liveFrame
                lastLiveFrameMs = nowMs
                wasLiveStream = true
                val raw48 = AudioSpectrumMonitor.resampleBars(liveFrame.fftBars128, WIDGET_SPECTRUM_BINS)
                val attackA = AudioSpectrumMonitor.scaleAlphaForFps(0.40f, intervalMs)
                val decayA = AudioSpectrumMonitor.scaleAlphaForFps(0.14f, intervalMs)
                val displayBars48 = AudioSpectrumMonitor.smoothSpectrumBars(
                    previous = widgetSmoothBars,
                    target = raw48,
                    attackAlpha = attackA,
                    decayAlpha = decayA
                )

                val dtRatio = (intervalMs.coerceIn(4L, 100L) / 16f).coerceIn(0.35f, 3.0f)
                val decayAccel = 0.0028f * dtRatio
                val maxVel = 0.045f * dtRatio
                for (i in 0 until WIDGET_SPECTRUM_BINS) {
                    val v = displayBars48[i]
                    if (v >= widgetPeakCaps[i]) {
                        widgetPeakCaps[i] = v
                        widgetCapVelocity[i] = 0f
                    } else {
                        widgetCapVelocity[i] = (widgetCapVelocity[i] + decayAccel).coerceAtMost(maxVel)
                        widgetPeakCaps[i] = (widgetPeakCaps[i] - widgetCapVelocity[i]).coerceAtLeast(v)
                    }
                }

                val waveA = AudioSpectrumMonitor.scaleAlphaForFps(0.55f, intervalMs)
                val wLen = liveFrame.waveform.size.coerceIn(16, widgetSmoothedWave.size)
                widgetSmoothedWaveLen = wLen
                for (i in 0 until wLen) {
                    val s = liveFrame.waveform[i]
                    widgetSmoothedWave[i] = widgetSmoothedWave[i] * (1f - waveA) + s * waveA
                }

                val rmsA = AudioSpectrumMonitor.scaleAlphaForFps(
                    if (liveFrame.rmsLevel > widgetSmoothedRms) 0.24f else 0.10f,
                    intervalMs
                )
                widgetSmoothedRms = widgetSmoothedRms * (1f - rmsA) + liveFrame.rmsLevel * rmsA

                // 按真实物理时间节流推进瀑布图/山脊/波包历史（~41 列/秒，180 列覆盖 ~4.3 秒窗口），避免高刷下飞快掠过或重复列成块
                if (spectrogramHistory.isEmpty() || nowMs - lastHistoryPushMs >= WIDGET_HISTORY_INTERVAL_MS) {
                    lastHistoryPushMs = nowMs
                    spectrogramHistory.addLast(displayBars48)
                    while (spectrogramHistory.size > 180) {
                        spectrogramHistory.removeFirst()
                    }
                    envelopeHistory.addLast(liveFrame.peakLevel)
                    while (envelopeHistory.size > 120) {
                        envelopeHistory.removeFirst()
                    }
                }

                PreparedVizFrame(
                    isLive = true,
                    bars24 = displayBars48,
                    caps24 = widgetPeakCaps.toList(),
                    waveform = List(wLen) { idx -> widgetSmoothedWave[idx] },
                    rms = widgetSmoothedRms,
                    peak = liveFrame.peakLevel,
                    dbfs = liveFrame.peakDbfs,
                    specHistory = spectrogramHistory.toList(),
                    envHistory = envelopeHistory.toList()
                )
            } else {
                if (wasLiveStream) {
                    wasLiveStream = false
                    lastLiveFrame = null
                    lastHistoryPushMs = 0L
                    spectrogramHistory.clear()
                    envelopeHistory.clear()
                    widgetSmoothBars.fill(0.08f)
                    widgetPeakCaps.fill(0.08f)
                    widgetCapVelocity.fill(0f)
                    widgetSmoothedWave.fill(0f)
                    widgetSmoothedRms = 0.28f
                }
                PreparedVizFrame(
                    isLive = false,
                    bars24 = STATIC_BARS_24,
                    caps24 = STATIC_BARS_24,
                    waveform = STATIC_WAVEFORM,
                    rms = 0.42f,
                    peak = 0.62f,
                    dbfs = -12.4f,
                    specHistory = staticSpecHistory,
                    envHistory = STATIC_BARS_24
                )
            }
        }

        private fun renderProviderWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            fixedType: VisualizerWidgetType?,
            defaultSizeTier: VizWidgetSizeTier,
            snapshot: BluetoothAudioSnapshot,
            prepared: PreparedVizFrame,
            forceFull: Boolean,
            wsConfigOverride: VisualizerWorkspaceConfig?
        ) = synchronized(renderLock) {
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val wsConfig = wsConfigOverride
                ?: app?.settingsRepository?.visualizerConfig?.value
                ?: VisualizerWorkspaceConfig()
            val customRefreshHz = wsConfig.widgetCustomRefreshHz.coerceIn(2, 120)
            val isLive = prepared.isLive

            val openIntent = PendingIntent.getActivity(
                context,
                210,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val nowPlaying = MediaSessionRepository.state.value
            val mediaProgressBucket = (nowPlaying.progressFraction() * 40f).toInt()
            val mediaStampBase = if (nowPlaying.isActive) {
                (nowPlaying.updatedAtMs shl 6) xor mediaProgressBucket.toLong() xor
                    (nowPlaying.albumPalette?.lowArgb?.toLong() ?: 0L)
            } else {
                0L
            }
            val bitmapCache = HashMap<InstanceBitmapKey, Bitmap>()

            for (widgetId in appWidgetIds) {
                val instCfg = wsConfig.visualizerInstanceOrDefault(widgetId)
                val renderType = fixedType ?: instCfg.style.toWidgetType()
                val palette = instCfg.palette
                val minimalMode = instCfg.minimalMode
                val opacityPercent = instCfg.opacityPercent.coerceIn(0, 100)

                val options = manager.getAppWidgetOptions(widgetId)
                val sizeTier = WidgetSizeResolver.resolveTier(options, defaultSizeTier)
                val (bmpW, bmpH) = resolveBitmapPx(
                    options = options,
                    sizeTier = sizeTier,
                    type = renderType,
                    minimalMode = minimalMode,
                    refreshHz = customRefreshHz,
                    useAlpha = opacityPercent < 100
                )
                val instMediaStamp = if (palette == VisualizerPalette.ALBUM_DYNAMIC || instCfg.showNowPlayingOverlay) {
                    mediaStampBase
                } else {
                    0L
                }
                val cacheKey = InstanceBitmapKey(renderType, instCfg, bmpW, bmpH, instMediaStamp)
                val bitmap = bitmapCache.getOrPut(cacheKey) {
                    WidgetVisualizerRenderer.render(
                        type = renderType,
                        palette = palette,
                        bars24 = prepared.bars24,
                        peakCaps24 = prepared.caps24,
                        waveform = prepared.waveform,
                        spectrogramHistory = prepared.specHistory,
                        envelopeHistory = prepared.envHistory,
                        rmsLevel = prepared.rms,
                        peakLevel = prepared.peak,
                        peakDbfs = prepared.dbfs,
                        snapshot = snapshot,
                        isLive = isLive,
                        widthPx = bmpW,
                        heightPx = bmpH,
                        bgOpacityPercent = opacityPercent,
                        instanceConfig = instCfg,
                        nowPlaying = nowPlaying
                    )
                }

                val layoutId = if (minimalMode) {
                    R.layout.widget_visualizer_pure
                } else {
                    when (sizeTier) {
                        VizWidgetSizeTier.MINI -> R.layout.widget_visualizer_mini
                        VizWidgetSizeTier.BAR -> R.layout.widget_visualizer_bar
                        VizWidgetSizeTier.STANDARD -> R.layout.widget_audio_visualizer
                        VizWidgetSizeTier.LARGE -> R.layout.widget_visualizer_large
                    }
                }

                val hudVisible = minimalMode && isHudExpanded(widgetId)
                val prevHudVisible = lastHudVisibleByWidgetId.put(widgetId, hudVisible)
                val hudChangedForWidget = prevHudVisible != null && prevHudVisible != hudVisible

                val prevOpacity = lastOpacityByWidgetId.put(widgetId, opacityPercent)
                val opacityChangedForWidget = prevOpacity != null && prevOpacity != opacityPercent

                val prevInstCfg = lastInstanceCfgByWidgetId.put(widgetId, instCfg)
                val instCfgChanged = prevInstCfg != null && prevInstCfg != instCfg

                val badgeChangedForWidget = lastBadgeLiveByWidgetId[widgetId] != isLive
                lastBadgeLiveByWidgetId[widgetId] = isLive
                val layoutChangedForWidget = lastLayoutIdByWidgetId[widgetId] != layoutId
                lastLayoutIdByWidgetId[widgetId] = layoutId

                val needsFullUpdate = forceFull || layoutChangedForWidget || hudChangedForWidget ||
                    opacityChangedForWidget || instCfgChanged || !initializedWidgetIds.contains(widgetId)
                if (!needsFullUpdate) {
                    val partial = RemoteViews(context.packageName, layoutId)
                    partial.setImageViewBitmap(R.id.viz_widget_image, bitmap)
                    if ((!minimalMode || hudVisible) && (badgeChangedForWidget || renderType == VisualizerWidgetType.AUDIO_TELEMETRY)) {
                        partial.setTextViewText(
                            R.id.viz_widget_badge,
                            buildBadgeText(renderType, isLive, snapshot, sizeTier)
                        )
                    }
                    manager.partiallyUpdateAppWidget(widgetId, partial)
                } else {
                    val baseReq = (widgetId and 0xFFFF) * 16
                    val cycleStyleIntent = widgetBroadcastIntent(
                        context, baseReq + 1, CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_STYLE, widgetId
                    )
                    val cyclePaletteIntent = widgetBroadcastIntent(
                        context, baseReq + 2, CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_PALETTE, widgetId
                    )
                    val cycleRefreshIntent = widgetBroadcastIntent(
                        context, baseReq + 3, CodecAutoSwitchService.ACTION_WIDGET_CYCLE_REFRESH_MODE, widgetId
                    )
                    val configureIntent = PendingIntent.getActivity(
                        context,
                        widgetId,
                        Intent(context, WidgetConfigureActivity::class.java)
                            .setData(Uri.parse("bha://widget/viz/config/$widgetId"))
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val refreshBadgeText = "${customRefreshHz}Hz"
                    val views = if (minimalMode) {
                        val toggleHudIntent = widgetBroadcastIntent(
                            context, baseReq + 4, CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_PURE_HUD, widgetId
                        )
                        val collapseHudIntent = widgetBroadcastIntent(
                            context, baseReq + 5, CodecAutoSwitchService.ACTION_WIDGET_COLLAPSE_PURE_HUD, widgetId
                        )
                        buildPureViews(
                            context = context,
                            layoutId = layoutId,
                            sizeTier = sizeTier,
                            renderType = renderType,
                            isFixedType = fixedType != null,
                            palette = palette,
                            refreshLabel = refreshBadgeText,
                            opacityPercent = opacityPercent,
                            snapshot = snapshot,
                            isLive = isLive,
                            hudVisible = hudVisible,
                            bitmap = bitmap,
                            openIntent = openIntent,
                            configureIntent = configureIntent,
                            toggleHudIntent = toggleHudIntent,
                            collapseHudIntent = collapseHudIntent,
                            cycleStyleIntent = cycleStyleIntent,
                            cyclePaletteIntent = cyclePaletteIntent,
                            cycleRefreshIntent = cycleRefreshIntent
                        )
                    } else {
                        buildFullViews(
                            context = context,
                            layoutId = layoutId,
                            sizeTier = sizeTier,
                            renderType = renderType,
                            isFixedType = fixedType != null,
                            palette = palette,
                            refreshLabel = refreshBadgeText,
                            opacityPercent = opacityPercent,
                            snapshot = snapshot,
                            isLive = isLive,
                            bitmap = bitmap,
                            openIntent = openIntent,
                            configureIntent = configureIntent,
                            cycleStyleIntent = cycleStyleIntent,
                            cyclePaletteIntent = cyclePaletteIntent,
                            cycleRefreshIntent = cycleRefreshIntent
                        )
                    }
                    manager.updateAppWidget(widgetId, views)
                    initializedWidgetIds.add(widgetId)
                }
            }
        }

        private fun buildPureViews(
            context: Context,
            layoutId: Int,
            sizeTier: VizWidgetSizeTier,
            renderType: VisualizerWidgetType,
            isFixedType: Boolean,
            palette: VisualizerPalette,
            refreshLabel: String,
            opacityPercent: Int,
            snapshot: BluetoothAudioSnapshot,
            isLive: Boolean,
            hudVisible: Boolean,
            bitmap: Bitmap,
            openIntent: PendingIntent,
            configureIntent: PendingIntent,
            toggleHudIntent: PendingIntent,
            collapseHudIntent: PendingIntent,
            cycleStyleIntent: PendingIntent,
            cyclePaletteIntent: PendingIntent,
            cycleRefreshIntent: PendingIntent
        ): RemoteViews {
            val views = RemoteViews(context.packageName, layoutId)
            val bgAlpha = ((opacityPercent.coerceIn(0, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
            views.setInt(R.id.viz_widget_bg_image, "setImageAlpha", bgAlpha)
            views.setImageViewBitmap(R.id.viz_widget_image, bitmap)
            views.setOnClickPendingIntent(R.id.viz_widget_root, toggleHudIntent)
            views.setOnClickPendingIntent(R.id.viz_widget_image, toggleHudIntent)
            views.setOnClickPendingIntent(
                R.id.viz_corner_hotspot_next,
                if (isFixedType) cyclePaletteIntent else cycleStyleIntent
            )
            views.setViewVisibility(R.id.viz_hud_overlay, if (hudVisible) View.VISIBLE else View.GONE)

            if (hudVisible) {
                val isMini = sizeTier == VizWidgetSizeTier.MINI
                views.setTextViewText(R.id.viz_widget_title, resolveHeaderTitle(sizeTier, renderType, snapshot))
                views.setTextViewText(R.id.viz_widget_badge, buildBadgeText(renderType, isLive, snapshot, sizeTier))
                views.setViewVisibility(R.id.viz_widget_refresh_badge, if (isMini) View.GONE else View.VISIBLE)
                views.setTextViewText(R.id.viz_widget_refresh_badge, refreshLabel)

                views.setViewVisibility(R.id.viz_widget_metrics, if (isMini) View.GONE else View.VISIBLE)
                if (!isMini) {
                    views.setTextViewText(R.id.viz_widget_metrics, resolveMetricsText(snapshot))
                }

                val showHint = sizeTier == VizWidgetSizeTier.LARGE
                views.setViewVisibility(R.id.viz_widget_hint, if (showHint) View.VISIBLE else View.GONE)
                if (showHint) {
                    views.setTextViewText(R.id.viz_widget_hint, resolveHintText(renderType, isFixedType, palette, snapshot, isLive))
                }

                views.setViewVisibility(R.id.viz_btn_cycle_style, if (isFixedType || isMini) View.GONE else View.VISIBLE)
                views.setViewVisibility(R.id.viz_btn_cycle_refresh, if (isMini) View.GONE else View.VISIBLE)
                views.setTextViewText(R.id.viz_btn_cycle_style, if (isMini) "样" else "样式")
                views.setTextViewText(R.id.viz_btn_cycle_palette, if (isMini) "色" else "配色")
                views.setTextViewText(
                    R.id.viz_btn_open_studio,
                    when {
                        isMini -> "开"
                        sizeTier == VizWidgetSizeTier.BAR -> "应用"
                        else -> "工作台"
                    }
                )
                views.setTextViewText(R.id.viz_btn_collapse_hud, if (isMini) "收" else "收起")

                // 点击 HUD 空白区域或「收起」立即恢复纯净频谱；点击 ⚙ 打开当前小组件专属配置；点击控制按钮保持并续期 HUD
                views.setOnClickPendingIntent(R.id.viz_hud_overlay, collapseHudIntent)
                views.setOnClickPendingIntent(R.id.viz_hud_spacer, collapseHudIntent)
                views.setOnClickPendingIntent(R.id.viz_widget_title, openIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_configure, configureIntent)
                views.setOnClickPendingIntent(R.id.viz_widget_refresh_badge, cycleRefreshIntent)
                views.setOnClickPendingIntent(
                    R.id.viz_widget_badge,
                    if (isFixedType) cyclePaletteIntent else cycleStyleIntent
                )
                if (!isFixedType) {
                    views.setOnClickPendingIntent(R.id.viz_btn_cycle_style, cycleStyleIntent)
                }
                views.setOnClickPendingIntent(R.id.viz_btn_cycle_palette, cyclePaletteIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_cycle_refresh, cycleRefreshIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_open_studio, openIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_collapse_hud, collapseHudIntent)
            }
            return views
        }

        private fun resolveHeaderTitle(
            sizeTier: VizWidgetSizeTier,
            renderType: VisualizerWidgetType,
            snapshot: BluetoothAudioSnapshot
        ): String = when {
            sizeTier == VizWidgetSizeTier.MINI -> renderType.label
            snapshot.connectionState == ConnectionState.CONNECTED -> {
                val devName = snapshot.device?.name ?: "蓝牙耳机"
                "$devName · ${renderType.label}"
            }
            else -> renderType.label
        }

        private fun resolveMetricsText(snapshot: BluetoothAudioSnapshot): String {
            val codec = snapshot.activeCodec ?: return if (snapshot.device != null) {
                "${snapshot.device.name} · 待伴侣授权读码"
            } else {
                "等待蓝牙音频设备连接"
            }
            val outSr = CodecTranslator.sampleRateShortName(codec.sampleRate)
            val srcText = when {
                !snapshot.hasDumpPermission -> "音源需 DUMP"
                snapshot.sourceSampleRateHz != null ->
                    "音源 ${CodecTranslator.sampleRateShortNameFromHz(snapshot.sourceSampleRateHz)}"
                snapshot.sourceTracks.isNotEmpty() -> "仅暂停/静音流"
                else -> "无活跃音频流"
            }
            return "${codec.codecName} • $outSr | $srcText"
        }

        private fun resolveHintText(
            renderType: VisualizerWidgetType,
            isFixedType: Boolean,
            palette: VisualizerPalette,
            snapshot: BluetoothAudioSnapshot,
            isLive: Boolean
        ): String {
            val codec = snapshot.activeCodec
            return when {
                !snapshot.hasRecordAudioPermission -> "未授录音权限（静态视图，点工作台授权）"
                isLive && codec != null -> {
                    val srcLabel = CodecTranslator.analyzeSrcMatch(
                        snapshot.sourceSampleRateHz,
                        codec.sampleRate
                    ).label
                    "$srcLabel · ${palette.label}"
                }
                isFixedType -> "配色：${palette.label}（点击空白或「收起」返回纯频谱）"
                else -> "${renderType.label} · ${palette.label}（点击空白或「收起」返回纯频谱）"
            }
        }

        private fun buildFullViews(
            context: Context,
            layoutId: Int,
            sizeTier: VizWidgetSizeTier,
            renderType: VisualizerWidgetType,
            isFixedType: Boolean,
            palette: VisualizerPalette,
            refreshLabel: String,
            opacityPercent: Int,
            snapshot: BluetoothAudioSnapshot,
            isLive: Boolean,
            bitmap: Bitmap,
            openIntent: PendingIntent,
            configureIntent: PendingIntent,
            cycleStyleIntent: PendingIntent,
            cyclePaletteIntent: PendingIntent,
            cycleRefreshIntent: PendingIntent
        ): RemoteViews {
            val views = RemoteViews(context.packageName, layoutId)
            val bgAlpha = ((opacityPercent.coerceIn(0, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
            views.setInt(R.id.viz_widget_bg_image, "setImageAlpha", bgAlpha)
            views.setTextViewText(R.id.viz_widget_title, resolveHeaderTitle(sizeTier, renderType, snapshot))
            views.setTextViewText(
                R.id.viz_widget_badge,
                buildBadgeText(renderType, isLive, snapshot, sizeTier)
            )
            views.setImageViewBitmap(R.id.viz_widget_image, bitmap)

            if (sizeTier != VizWidgetSizeTier.MINI) {
                views.setTextViewText(R.id.viz_widget_metrics, resolveMetricsText(snapshot))
            }

            if (sizeTier == VizWidgetSizeTier.STANDARD || sizeTier == VizWidgetSizeTier.LARGE) {
                views.setTextViewText(
                    R.id.viz_widget_hint,
                    resolveHintText(renderType, isFixedType, palette, snapshot, isLive)
                )
            }

            views.setOnClickPendingIntent(R.id.viz_widget_root, openIntent)
            views.setOnClickPendingIntent(R.id.viz_btn_configure, configureIntent)
            views.setOnClickPendingIntent(
                R.id.viz_widget_badge,
                if (isFixedType) cyclePaletteIntent else cycleStyleIntent
            )

            if (sizeTier == VizWidgetSizeTier.LARGE) {
                views.setTextViewText(R.id.viz_widget_refresh_badge, refreshLabel)
                views.setOnClickPendingIntent(R.id.viz_widget_refresh_badge, cycleRefreshIntent)
                views.setViewVisibility(R.id.viz_btn_cycle_style, if (isFixedType) View.GONE else View.VISIBLE)
                if (!isFixedType) {
                    views.setOnClickPendingIntent(R.id.viz_btn_cycle_style, cycleStyleIntent)
                }
                views.setOnClickPendingIntent(R.id.viz_btn_cycle_palette, cyclePaletteIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_cycle_refresh, cycleRefreshIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_open_studio, openIntent)
            }

            return views
        }

        private fun buildBadgeText(
            type: VisualizerWidgetType,
            isLive: Boolean,
            snapshot: BluetoothAudioSnapshot,
            sizeTier: VizWidgetSizeTier
        ): String {
            if (sizeTier == VizWidgetSizeTier.MINI) {
                return when {
                    isLive -> "实时"
                    !snapshot.hasRecordAudioPermission -> "静态"
                    else -> "待机"
                }
            }
            val shortName = type.label.take(6)
            return when {
                isLive -> "$shortName · 实时"
                !snapshot.hasRecordAudioPermission -> "$shortName · 静态"
                snapshot.sourceSampleRateHz != null -> "$shortName · 播放"
                else -> "$shortName · 待机"
            }
        }

        private fun resolveBitmapPx(
            options: Bundle?,
            sizeTier: VizWidgetSizeTier,
            type: VisualizerWidgetType,
            minimalMode: Boolean,
            refreshHz: Int = 20,
            useAlpha: Boolean = false
        ): Pair<Int, Int> {
            val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            // 透明层使用 ARGB_8888，像素体积为 RGB_565 的两倍，高刷下适当收紧分辨率避免 Binder TransactionTooLargeException
            val highFpsCapW = when {
                useAlpha && refreshHz > 30 -> 320
                useAlpha -> 380
                refreshHz > 30 -> 380
                else -> 480
            }
            val highFpsCapH = when {
                useAlpha && refreshHz > 30 -> 176
                useAlpha -> 210
                refreshHz > 30 -> 212
                else -> 270
            }
            if (minW > 0 && minH > 0) {
                val chromeH = if (minimalMode) 6 else when (sizeTier) {
                    VizWidgetSizeTier.MINI -> 34
                    VizWidgetSizeTier.BAR -> 36
                    VizWidgetSizeTier.STANDARD -> 72
                    VizWidgetSizeTier.LARGE -> 114
                }
                val chromeW = if (minimalMode) 6 else 22
                val canvasWdp = (minW - chromeW).coerceAtLeast(80)
                val canvasHdp = (minH - chromeH).coerceAtLeast(32)
                val aspect = (canvasWdp.toFloat() / canvasHdp.toFloat()).coerceIn(0.65f, 6.2f)
                val scale = if (refreshHz > 30) 1.65f else 2.05f
                var targetW = (canvasWdp * scale).toInt().coerceIn(160, highFpsCapW)
                var targetH = (targetW / aspect).toInt()
                if (targetH > highFpsCapH) {
                    targetH = highFpsCapH
                    targetW = (targetH * aspect).toInt().coerceIn(140, highFpsCapW)
                }
                return targetW to targetH.coerceIn(52, highFpsCapH)
            }
            if (minimalMode) {
                val base = when (sizeTier) {
                    VizWidgetSizeTier.MINI -> 240 to 124
                    VizWidgetSizeTier.BAR -> 420 to 108
                    VizWidgetSizeTier.STANDARD -> 400 to 200
                    VizWidgetSizeTier.LARGE -> 460 to 260
                }
                return base.first.coerceAtMost(highFpsCapW) to base.second.coerceAtMost(highFpsCapH)
            }
            val base = when (sizeTier) {
                VizWidgetSizeTier.MINI -> 220 to 72
                VizWidgetSizeTier.BAR -> 380 to 64
                VizWidgetSizeTier.STANDARD -> if (type == VisualizerWidgetType.RADIAL_SPECTRUM ||
                    type == VisualizerWidgetType.LISSAJOUS_PHASE ||
                    type == VisualizerWidgetType.CIRCULAR_WAVE_ORBIT
                ) 320 to 148 else 360 to 126
                VizWidgetSizeTier.LARGE -> 440 to 198
            }
            return base.first.coerceAtMost(highFpsCapW) to base.second.coerceAtMost(highFpsCapH)
        }

        private fun widgetBroadcastIntent(
            context: Context,
            requestCode: Int,
            action: String,
            widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
        ): PendingIntent {
            val intent = Intent(context, WidgetActionReceiver::class.java).setAction(action).apply {
                data = Uri.parse("bha://widget/viz/action/$widgetId/$action")
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                }
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

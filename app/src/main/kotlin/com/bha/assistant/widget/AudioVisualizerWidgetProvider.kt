package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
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
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.util.PermissionHelper
import java.util.Collections
import kotlin.math.sin

enum class VizWidgetSizeTier {
    MINI,
    BAR,
    STANDARD,
    LARGE
}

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
        if (app != null &&
            app.settingsRepository.globalSettings.value.backgroundServiceEnabled &&
            PermissionHelper.hasBluetoothPermission(context)
        ) {
            CodecAutoSwitchService.start(context)
        }
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        AudioVisualizerWidgetProvider.updateProviderWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            fixedType = fixedType,
            defaultSizeTier = defaultSizeTier,
            snapshot = snapshot,
            frame = null,
            forceFull = true
        )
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
            frame = null,
            forceFull = true
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        AudioVisualizerWidgetProvider.markDeleted(appWidgetIds)
    }
}

/**
 * 标准 4×2 全能切换桌面频谱小组件，同时承担整个可视化小组件家族的调度、状态维护与高频局部更新。
 */
class AudioVisualizerWidgetProvider :
    BaseVisualizerWidgetProvider(fixedType = null, defaultSizeTier = VizWidgetSizeTier.STANDARD) {

    companion object {
        private data class ProviderSpec(
            val cls: Class<out BaseVisualizerWidgetProvider>,
            val fixedType: VisualizerWidgetType?,
            val defaultSizeTier: VizWidgetSizeTier
        )

        private val ALL_PROVIDERS = listOf(
            // 4 种尺寸的全能切换频谱小组件
            ProviderSpec(AudioVisualizerMiniWidgetProvider::class.java, null, VizWidgetSizeTier.MINI),
            ProviderSpec(AudioVisualizerBarWidgetProvider::class.java, null, VizWidgetSizeTier.BAR),
            ProviderSpec(AudioVisualizerWidgetProvider::class.java, null, VizWidgetSizeTier.STANDARD),
            ProviderSpec(AudioVisualizerLargeWidgetProvider::class.java, null, VizWidgetSizeTier.LARGE),
            // 全部 10 款独立专属桌面频谱小组件
            ProviderSpec(SpectrumPeakWidgetProvider::class.java, VisualizerWidgetType.SPECTRUM_PEAK, VizWidgetSizeTier.STANDARD),
            ProviderSpec(MusicalSpectrumWidgetProvider::class.java, VisualizerWidgetType.MUSICAL_SPECTRUM, VizWidgetSizeTier.STANDARD),
            ProviderSpec(MirrorWaveWidgetProvider::class.java, VisualizerWidgetType.MIRROR_WAVE_BARS, VizWidgetSizeTier.BAR),
            ProviderSpec(OscilloscopeWidgetProvider::class.java, VisualizerWidgetType.OSCILLOSCOPE, VizWidgetSizeTier.STANDARD),
            ProviderSpec(LissajousPhaseWidgetProvider::class.java, VisualizerWidgetType.LISSAJOUS_PHASE, VizWidgetSizeTier.STANDARD),
            ProviderSpec(SpectrogramWidgetProvider::class.java, VisualizerWidgetType.SPECTROGRAM, VizWidgetSizeTier.STANDARD),
            ProviderSpec(VuMeterWidgetProvider::class.java, VisualizerWidgetType.VU_METER, VizWidgetSizeTier.STANDARD),
            ProviderSpec(RadialSpectrumWidgetProvider::class.java, VisualizerWidgetType.RADIAL_SPECTRUM, VizWidgetSizeTier.STANDARD),
            ProviderSpec(WaveEnvelopeWidgetProvider::class.java, VisualizerWidgetType.WAVE_ENVELOPE, VizWidgetSizeTier.BAR),
            ProviderSpec(AudioTelemetryWidgetProvider::class.java, VisualizerWidgetType.AUDIO_TELEMETRY, VizWidgetSizeTier.STANDARD)
        )

        private val STATIC_BARS_24 = listOf(
            0.16f, 0.28f, 0.44f, 0.36f, 0.58f, 0.72f, 0.52f, 0.84f,
            0.68f, 0.48f, 0.76f, 0.62f, 0.44f, 0.64f, 0.50f, 0.38f,
            0.56f, 0.42f, 0.32f, 0.46f, 0.34f, 0.24f, 0.18f, 0.14f
        )
        private val STATIC_WAVEFORM = List(72) { idx ->
            (0.45f * sin(idx * 0.22f) + 0.22f * sin(idx * 0.47f))
        }

        private val widgetSmoothBars = FloatArray(24) { 0.08f }
        private val widgetPeakCaps = FloatArray(24) { 0.08f }
        private var widgetSmoothedRms = 0.28f
        private val spectrogramHistory = ArrayDeque<List<Float>>()
        private val envelopeHistory = ArrayDeque<Float>()
        private val initializedWidgetIds = Collections.synchronizedSet(HashSet<Int>())

        @Volatile
        private var lastLiveBadgeFlag: Boolean? = null

        fun markDeleted(appWidgetIds: IntArray) {
            for (id in appWidgetIds) {
                initializedWidgetIds.remove(id)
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
            forceFull: Boolean = (frame == null)
        ) {
            val manager = AppWidgetManager.getInstance(context)
            for (spec in ALL_PROVIDERS) {
                val ids = manager.getAppWidgetIds(ComponentName(context, spec.cls))
                if (ids.isNotEmpty()) {
                    updateProviderWidgets(
                        context = context,
                        manager = manager,
                        appWidgetIds = ids,
                        fixedType = spec.fixedType,
                        defaultSizeTier = spec.defaultSizeTier,
                        snapshot = snapshot,
                        frame = frame,
                        forceFull = forceFull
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
            forceFull: Boolean
        ) {
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val wsConfig = app?.settingsRepository?.visualizerConfig?.value
                ?: VisualizerWorkspaceConfig()
            val activeGlobalType = wsConfig.desktopWidgetStyle.toWidgetType()
            val renderType = fixedType ?: activeGlobalType
            val palette = wsConfig.desktopWidgetPalette
            val refreshMode = wsConfig.desktopRefreshMode

            val liveFrame = frame?.takeUnless { it.isSilent }
            val isLive = liveFrame != null

            val displayBars24: List<Float>
            val displayCaps24: List<Float>
            val displayWaveform: List<Float>
            val displayRms: Float
            val displayPeak: Float
            val displayDbfs: Float
            val displaySpecHistory: List<List<Float>>
            val displayEnvHistory: List<Float>

            if (liveFrame != null) {
                val raw24 = AudioSpectrumMonitor.resampleBars(liveFrame.fftBars48, 24)
                displayBars24 = AudioSpectrumMonitor.smoothSpectrumBars(
                    previous = widgetSmoothBars,
                    target = raw24,
                    attackAlpha = 0.56f,
                    decayAlpha = 0.24f
                )
                for (i in 0 until 24) {
                    val v = displayBars24[i]
                    widgetPeakCaps[i] = if (v >= widgetPeakCaps[i]) v else (widgetPeakCaps[i] - 0.045f).coerceAtLeast(v)
                }
                widgetSmoothedRms = widgetSmoothedRms * 0.55f + liveFrame.rmsLevel * 0.45f

                val bars16 = AudioSpectrumMonitor.resampleBars(displayBars24, 16)
                spectrogramHistory.addLast(bars16)
                while (spectrogramHistory.size > 32) {
                    spectrogramHistory.removeFirst()
                }
                envelopeHistory.addLast(liveFrame.peakLevel)
                while (envelopeHistory.size > 40) {
                    envelopeHistory.removeFirst()
                }

                displayCaps24 = widgetPeakCaps.toList()
                displayWaveform = liveFrame.waveform
                displayRms = widgetSmoothedRms
                displayPeak = liveFrame.peakLevel
                displayDbfs = liveFrame.peakDbfs
                displaySpecHistory = spectrogramHistory.toList()
                displayEnvHistory = envelopeHistory.toList()
            } else {
                displayBars24 = STATIC_BARS_24
                displayCaps24 = STATIC_BARS_24
                displayWaveform = STATIC_WAVEFORM
                displayRms = 0.42f
                displayPeak = 0.62f
                displayDbfs = -12.4f
                displaySpecHistory = listOf(AudioSpectrumMonitor.resampleBars(STATIC_BARS_24, 16))
                displayEnvHistory = STATIC_BARS_24
            }

            val badgeStateChanged = lastLiveBadgeFlag != isLive
            lastLiveBadgeFlag = isLive

            val bitmapCache = HashMap<Triple<VisualizerWidgetType, Int, Int>, Bitmap>()

            for (widgetId in appWidgetIds) {
                val options = manager.getAppWidgetOptions(widgetId)
                val sizeTier = resolveSizeTier(options, defaultSizeTier)
                val (bmpW, bmpH) = resolveBitmapPx(options, sizeTier, renderType)
                val cacheKey = Triple(renderType, bmpW, bmpH)
                val bitmap = bitmapCache.getOrPut(cacheKey) {
                    WidgetVisualizerRenderer.render(
                        type = renderType,
                        palette = palette,
                        bars24 = displayBars24,
                        peakCaps24 = displayCaps24,
                        waveform = displayWaveform,
                        spectrogramHistory = displaySpecHistory,
                        envelopeHistory = displayEnvHistory,
                        rmsLevel = displayRms,
                        peakLevel = displayPeak,
                        peakDbfs = displayDbfs,
                        snapshot = snapshot,
                        isLive = isLive,
                        widthPx = bmpW,
                        heightPx = bmpH
                    )
                }

                val layoutId = when (sizeTier) {
                    VizWidgetSizeTier.MINI -> R.layout.widget_visualizer_mini
                    VizWidgetSizeTier.BAR -> R.layout.widget_visualizer_bar
                    VizWidgetSizeTier.STANDARD -> R.layout.widget_audio_visualizer
                    VizWidgetSizeTier.LARGE -> R.layout.widget_visualizer_large
                }

                val needsFullUpdate = forceFull || !initializedWidgetIds.contains(widgetId)
                if (!needsFullUpdate) {
                    val partial = RemoteViews(context.packageName, layoutId)
                    partial.setImageViewBitmap(R.id.viz_widget_image, bitmap)
                    if (badgeStateChanged || renderType == VisualizerWidgetType.AUDIO_TELEMETRY) {
                        partial.setTextViewText(
                            R.id.viz_widget_badge,
                            buildBadgeText(renderType, isLive, snapshot, sizeTier)
                        )
                    }
                    manager.partiallyUpdateAppWidget(widgetId, partial)
                } else {
                    val views = buildFullViews(
                        context = context,
                        layoutId = layoutId,
                        sizeTier = sizeTier,
                        renderType = renderType,
                        isFixedType = fixedType != null,
                        palette = palette,
                        refreshLabel = refreshMode.label.substringAfter(" "),
                        snapshot = snapshot,
                        isLive = isLive,
                        bitmap = bitmap
                    )
                    manager.updateAppWidget(widgetId, views)
                    initializedWidgetIds.add(widgetId)
                }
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
            snapshot: BluetoothAudioSnapshot,
            isLive: Boolean,
            bitmap: Bitmap
        ): RemoteViews {
            val views = RemoteViews(context.packageName, layoutId)
            val codec = snapshot.activeCodec

            val title = when {
                sizeTier == VizWidgetSizeTier.MINI -> renderType.label
                snapshot.connectionState == ConnectionState.CONNECTED -> {
                    val devName = snapshot.device?.name ?: "蓝牙耳机"
                    "$devName · ${renderType.label}"
                }
                else -> renderType.label
            }
            views.setTextViewText(R.id.viz_widget_title, title)
            views.setTextViewText(
                R.id.viz_widget_badge,
                buildBadgeText(renderType, isLive, snapshot, sizeTier)
            )
            views.setImageViewBitmap(R.id.viz_widget_image, bitmap)

            if (sizeTier != VizWidgetSizeTier.MINI) {
                val metricsText = if (codec != null) {
                    val outSr = CodecTranslator.sampleRateShortName(codec.sampleRate)
                    val srcText = when {
                        !snapshot.hasDumpPermission -> "音源需 DUMP"
                        snapshot.sourceSampleRateHz != null -> "音源 ${snapshot.sourceSampleRateHz} Hz"
                        snapshot.sourceTracks.isNotEmpty() -> "仅暂停/静音流"
                        else -> "无活跃音频流"
                    }
                    "${codec.codecName} • $outSr | $srcText"
                } else {
                    "等待蓝牙音频设备连接"
                }
                views.setTextViewText(R.id.viz_widget_metrics, metricsText)
            }

            if (sizeTier == VizWidgetSizeTier.STANDARD || sizeTier == VizWidgetSizeTier.LARGE) {
                val hintText = when {
                    !snapshot.hasRecordAudioPermission -> "未授录音权限（静态视图，点工作台授权）"
                    isLive && codec != null -> {
                        val srcLabel = CodecTranslator.analyzeSrcMatch(
                            snapshot.sourceSampleRateHz,
                            codec.sampleRate
                        ).label
                        "$srcLabel · ${palette.label}"
                    }
                    else -> if (isFixedType) {
                        "配色：${palette.label}（点右上徽章切换）"
                    } else {
                        "点右上徽章切换 10 款样式 · 当前：${palette.label}"
                    }
                }
                views.setTextViewText(R.id.viz_widget_hint, hintText)
            }

            val openIntent = PendingIntent.getActivity(
                context,
                210,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cycleStyleIntent = serviceIntent(
                context, 211, CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_STYLE
            )
            val cyclePaletteIntent = serviceIntent(
                context, 212, CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_PALETTE
            )
            val cycleRefreshIntent = serviceIntent(
                context, 213, CodecAutoSwitchService.ACTION_WIDGET_CYCLE_REFRESH_MODE
            )

            views.setOnClickPendingIntent(R.id.viz_widget_root, openIntent)
            views.setOnClickPendingIntent(
                R.id.viz_widget_badge,
                if (isFixedType) cyclePaletteIntent else cycleStyleIntent
            )

            if (sizeTier == VizWidgetSizeTier.LARGE) {
                views.setTextViewText(R.id.viz_widget_refresh_badge, refreshLabel)
                views.setOnClickPendingIntent(R.id.viz_widget_refresh_badge, cycleRefreshIntent)
                views.setOnClickPendingIntent(R.id.viz_btn_cycle_style, cycleStyleIntent)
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

        private fun resolveSizeTier(options: Bundle?, defaultSizeTier: VizWidgetSizeTier): VizWidgetSizeTier {
            if (options == null) return defaultSizeTier
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            if (minW <= 0 && minH <= 0) return defaultSizeTier

            return when {
                minH >= 165 -> VizWidgetSizeTier.LARGE
                minW < 200 && minH < 85 -> VizWidgetSizeTier.MINI
                minH < 95 && minW >= 200 -> VizWidgetSizeTier.BAR
                else -> VizWidgetSizeTier.STANDARD
            }
        }

        private fun resolveBitmapPx(
            options: Bundle?,
            sizeTier: VizWidgetSizeTier,
            type: VisualizerWidgetType
        ): Pair<Int, Int> {
            val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            val isSquareWidget = minW in 90..195 && minH >= 85
            if (isSquareWidget) {
                return 220 to 150
            }
            return when (sizeTier) {
                VizWidgetSizeTier.MINI -> 220 to 68
                VizWidgetSizeTier.BAR -> 380 to 68
                VizWidgetSizeTier.STANDARD -> if (type == VisualizerWidgetType.RADIAL_SPECTRUM ||
                    type == VisualizerWidgetType.LISSAJOUS_PHASE
                ) 320 to 140 else 360 to 124
                VizWidgetSizeTier.LARGE -> 440 to 190
            }
        }

        private fun serviceIntent(context: Context, requestCode: Int, action: String): PendingIntent {
            val intent = Intent(context, CodecAutoSwitchService::class.java).setAction(action)
            return PendingIntent.getForegroundService(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

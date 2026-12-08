package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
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
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.service.CodecAutoSwitchService
import kotlin.math.sin

/**
 * 桌面小组件 2：音频状态与 Foobar 多样式可视化小组件。
 * 支持频谱柱状+峰值帽、锁相示波器、瀑布热力图与双通道 VU 电平条；
 * 点击右上角徽章可在桌面直接切换可视化样式；未授录音权限或静音时优雅降级为静态音频波形卡片。
 */
class AudioVisualizerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        updateWidgets(context, appWidgetManager, appWidgetIds, snapshot, null)
    }

    companion object {
        private val STATIC_WAVE_BARS = listOf(
            0.18f, 0.34f, 0.56f, 0.42f, 0.72f, 0.88f, 0.64f, 0.94f,
            0.76f, 0.52f, 0.82f, 0.60f, 0.46f, 0.68f, 0.36f, 0.22f
        )
        private val STATIC_WAVEFORM = List(64) { idx ->
            (0.45f * sin(idx * 0.22f) + 0.22f * sin(idx * 0.47f))
        }
        private val widgetPeakCaps = FloatArray(16) { 0.08f }
        private val spectrogramHistory = ArrayDeque<List<Float>>()
        private val envelopeHistory = ArrayDeque<Float>()

        fun hasWidgets(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AudioVisualizerWidgetProvider::class.java)
            )
            return ids.isNotEmpty()
        }

        fun updateAll(
            context: Context,
            snapshot: BluetoothAudioSnapshot,
            frame: AudioVisualFrame? = null
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AudioVisualizerWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            updateWidgets(context, manager, ids, snapshot, frame)
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            snapshot: BluetoothAudioSnapshot,
            frame: AudioVisualFrame?
        ) {
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val wsConfig = app?.settingsRepository?.visualizerConfig?.value
                ?: VisualizerWorkspaceConfig()
            val style = wsConfig.desktopWidgetStyle
            val palette = wsConfig.desktopWidgetPalette

            val liveFrame = frame?.takeUnless { it.isSilent }
            val isLive = liveFrame != null
            val bars16 = if (liveFrame != null) {
                AudioSpectrumMonitor.resampleBars(liveFrame.fftBars48, 16)
            } else {
                STATIC_WAVE_BARS
            }

            if (liveFrame != null) {
                for (i in 0 until 16) {
                    val v = bars16.getOrElse(i) { 0f }
                    widgetPeakCaps[i] = if (v >= widgetPeakCaps[i]) v else (widgetPeakCaps[i] - 0.06f).coerceAtLeast(v)
                }
                spectrogramHistory.addLast(bars16)
                while (spectrogramHistory.size > 28) {
                    spectrogramHistory.removeFirst()
                }
                envelopeHistory.addLast(liveFrame.peakLevel)
                while (envelopeHistory.size > 36) {
                    envelopeHistory.removeFirst()
                }
            }

            val bitmap = when (style) {
                WidgetVisualizerStyle.SPECTRUM_PEAK -> renderSpectrumBitmap(
                    bars = bars16,
                    peakCaps = if (isLive) widgetPeakCaps.toList() else bars16,
                    palette = palette,
                    isLive = isLive
                )
                WidgetVisualizerStyle.OSCILLOSCOPE -> renderOscilloscopeBitmap(
                    waveform = liveFrame?.waveform ?: STATIC_WAVEFORM,
                    palette = palette,
                    isLive = isLive
                )
                WidgetVisualizerStyle.SPECTROGRAM -> renderSpectrogramBitmap(
                    history = if (spectrogramHistory.isNotEmpty()) spectrogramHistory.toList() else listOf(STATIC_WAVE_BARS),
                    palette = palette,
                    isLive = isLive
                )
                WidgetVisualizerStyle.VU_LEVELS -> renderVuLevelsBitmap(
                    rms = liveFrame?.rmsLevel ?: 0.42f,
                    peak = liveFrame?.peakLevel ?: 0.62f,
                    palette = palette,
                    isLive = isLive
                )
                WidgetVisualizerStyle.RADIAL_SPECTRUM -> renderRadialBitmap(
                    bars = bars16,
                    palette = palette,
                    isLive = isLive
                )
                WidgetVisualizerStyle.WAVE_ENVELOPE -> renderWaveEnvelopeBitmap(
                    history = if (envelopeHistory.isNotEmpty()) envelopeHistory.toList() else STATIC_WAVE_BARS,
                    palette = palette,
                    isLive = isLive
                )
            }

            val codec = snapshot.activeCodec
            val title = if (snapshot.connectionState == ConnectionState.CONNECTED) {
                snapshot.device?.name ?: "音频状态与频谱"
            } else {
                "音频状态与频谱"
            }

            val badgeText = when {
                isLive -> style.label
                !snapshot.hasRecordAudioPermission -> "${style.label} · 静态"
                snapshot.sourceSampleRateHz != null -> "${style.label} · 播放"
                else -> "${style.label} · 待机"
            }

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

            val hintText = when {
                !snapshot.hasRecordAudioPermission -> "未授录音权限（已降级为静态视图，点徽章可切样式）"
                isLive && codec != null -> CodecTranslator.analyzeSrcMatch(
                    snapshot.sourceSampleRateHz,
                    codec.sampleRate
                ).label
                else -> codec?.bitrateLabel ?: "点击卡片打开工作台，点击右上徽章切样式"
            }

            val openIntent = PendingIntent.getActivity(
                context,
                210,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cycleStyleIntent = PendingIntent.getForegroundService(
                context,
                211,
                Intent(context, CodecAutoSwitchService::class.java)
                    .setAction(CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_STYLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_audio_visualizer)
                views.setTextViewText(R.id.viz_widget_title, title)
                views.setTextViewText(R.id.viz_widget_badge, badgeText)
                views.setTextViewText(R.id.viz_widget_metrics, metricsText)
                views.setTextViewText(R.id.viz_widget_hint, hintText)
                views.setImageViewBitmap(R.id.viz_widget_image, bitmap)
                views.setOnClickPendingIntent(R.id.viz_widget_root, openIntent)
                views.setOnClickPendingIntent(R.id.viz_widget_badge, cycleStyleIntent)
                manager.updateAppWidget(widgetId, views)
            }
        }

        private data class WidgetColors(
            val low: Int,
            val mid: Int,
            val high: Int,
            val cap: Int,
            val trace: Int
        )

        private fun colorsFor(palette: VisualizerPalette): WidgetColors = when (palette) {
            VisualizerPalette.FOOBAR_CLASSIC -> WidgetColors(
                low = 0xFF22C55E.toInt(),
                mid = 0xFFF59E0B.toInt(),
                high = 0xFFEF4444.toInt(),
                cap = 0xFFFDE68A.toInt(),
                trace = 0xFF4ADE80.toInt()
            )
            VisualizerPalette.CYBER_CYAN -> WidgetColors(
                low = 0xFF0284C7.toInt(),
                mid = 0xFF22D3EE.toInt(),
                high = 0xFF2DD4BF.toInt(),
                cap = 0xFFE0F2FE.toInt(),
                trace = 0xFF38BDF8.toInt()
            )
            VisualizerPalette.THERMAL_FIRE -> WidgetColors(
                low = 0xFF7E22CE.toInt(),
                mid = 0xFFEC4899.toInt(),
                high = 0xFFFACC15.toInt(),
                cap = 0xFFFEF08A.toInt(),
                trace = 0xFFF472B6.toInt()
            )
            VisualizerPalette.STUDIO_MONO -> WidgetColors(
                low = 0xFF64748B.toInt(),
                mid = 0xFFCBD5E1.toInt(),
                high = 0xFFF8FAFC.toInt(),
                cap = 0xFF38BDF8.toInt(),
                trace = 0xFFE2E8F0.toInt()
            )
        }

        private fun renderSpectrumBitmap(
            bars: List<Float>,
            peakCaps: List<Float>,
            palette: VisualizerPalette,
            isLive: Boolean
        ): Bitmap {
            val width = 560
            val height = 136
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = colorsFor(palette)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f,
                height.toFloat(),
                0f,
                0f,
                intArrayOf(c.low, c.mid, c.high),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            paint.alpha = if (isLive) 245 else 135

            val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.cap
                alpha = if (isLive) 250 else 140
            }

            val count = bars.size.coerceAtLeast(1)
            val gap = 10f
            val barWidth = ((width - gap * (count - 1)) / count).coerceAtLeast(6f)
            val rect = RectF()

            for (i in 0 until count) {
                val amp = bars[i].coerceIn(0.06f, 1f)
                val barHeight = (height - 12f) * amp
                val left = i * (barWidth + gap)
                val top = height - barHeight
                rect.set(left, top, left + barWidth, height.toFloat())
                canvas.drawRoundRect(rect, barWidth / 3f, barWidth / 3f, paint)

                val capAmp = peakCaps.getOrElse(i) { amp }.coerceIn(0.07f, 1f)
                val capTop = (height - (height - 12f) * capAmp - 4f).coerceIn(0f, height - 5f)
                rect.set(left, capTop, left + barWidth, capTop + 4f)
                canvas.drawRoundRect(rect, 2f, 2f, capPaint)
            }
            return bitmap
        }

        private fun renderOscilloscopeBitmap(
            waveform: List<Float>,
            palette: VisualizerPalette,
            isLive: Boolean
        ): Bitmap {
            val width = 560
            val height = 136
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = colorsFor(palette)

            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x3364748B
                strokeWidth = 2f
            }
            canvas.drawLine(0f, height / 2f, width.toFloat(), height / 2f, gridPaint)

            if (waveform.size >= 2) {
                val path = Path()
                val stepX = width.toFloat() / (waveform.size - 1)
                waveform.forEachIndexed { idx, s ->
                    val x = idx * stepX
                    val y = height / 2f - s.coerceIn(-1f, 1f) * (height * 0.42f)
                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 10f
                    strokeCap = Paint.Cap.ROUND
                    color = c.trace
                    alpha = if (isLive) 90 else 45
                }
                val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 4f
                    strokeCap = Paint.Cap.ROUND
                    color = c.trace
                    alpha = if (isLive) 250 else 150
                }
                canvas.drawPath(path, glowPaint)
                canvas.drawPath(path, linePaint)
            }
            return bitmap
        }

        private fun renderSpectrogramBitmap(
            history: List<List<Float>>,
            palette: VisualizerPalette,
            isLive: Boolean
        ): Bitmap {
            val width = 560
            val height = 136
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = colorsFor(palette)
            val paint = Paint()

            val cols = history.size.coerceAtLeast(1)
            val colW = width.toFloat() / 28f
            val rows = 16
            val rowH = height.toFloat() / rows

            history.forEachIndexed { colIdx, bands ->
                val x = width - (cols - colIdx) * colW
                if (x + colW < 0f) return@forEachIndexed
                for (r in 0 until rows) {
                    val amp = bands.getOrElse(r) { 0f }.coerceIn(0f, 1f)
                    val cellColor = when {
                        amp > 0.72f -> c.high
                        amp > 0.38f -> c.mid
                        amp > 0.12f -> c.low
                        else -> 0x160F172A
                    }
                    paint.color = cellColor
                    paint.alpha = if (isLive) ((60 + amp * 195).toInt().coerceIn(24, 255)) else 120
                    val y = height - (r + 1) * rowH
                    canvas.drawRect(x, y, x + colW + 1f, y + rowH + 1f, paint)
                }
            }
            return bitmap
        }

        private fun renderVuLevelsBitmap(
            rms: Float,
            peak: Float,
            palette: VisualizerPalette,
            isLive: Boolean
        ): Bitmap {
            val width = 560
            val height = 136
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = colorsFor(palette)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = RectF()

            val segCount = 22
            val gap = 7f
            val segW = (width - gap * (segCount - 1)) / segCount
            val alphaActive = if (isLive) 245 else 135

            fun drawRow(level: Float, top: Float, rowH: Float) {
                val activeCount = (level.coerceIn(0.05f, 1f) * segCount).toInt()
                for (i in 0 until segCount) {
                    val color = when {
                        i >= 18 -> c.high
                        i >= 13 -> c.mid
                        else -> c.low
                    }
                    paint.color = if (i < activeCount) color else 0xFF1E293B.toInt()
                    paint.alpha = if (i < activeCount) alphaActive else 160
                    val left = i * (segW + gap)
                    rect.set(left, top, left + segW, top + rowH)
                    canvas.drawRoundRect(rect, 6f, 6f, paint)
                }
            }

            drawRow(rms, 18f, 42f)
            drawRow(peak, 76f, 42f)
            return bitmap
        }

        private fun renderRadialBitmap(
            bars: List<Float>,
            palette: VisualizerPalette,
            isLive: Boolean
        ): Bitmap {
            val width = 560
            val height = 136
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = colorsFor(palette)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 6f
                alpha = if (isLive) 245 else 145
            }
            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(cx, cy) - 8f
            val innerR = maxR * 0.42f
            val count = bars.size.coerceAtLeast(8)
            val step = (2.0 * Math.PI) / count
            for (i in 0 until count) {
                val amp = bars[i].coerceIn(0.08f, 1f)
                val angle = -Math.PI / 2.0 + i * step
                val len = (maxR - innerR) * amp
                paint.color = when {
                    amp > 0.7f -> c.high
                    amp > 0.4f -> c.mid
                    else -> c.low
                }
                canvas.drawLine(
                    cx + (innerR * kotlin.math.cos(angle)).toFloat(),
                    cy + (innerR * kotlin.math.sin(angle)).toFloat(),
                    cx + ((innerR + len) * kotlin.math.cos(angle)).toFloat(),
                    cy + ((innerR + len) * kotlin.math.sin(angle)).toFloat(),
                    paint
                )
            }
            return bitmap
        }

        private fun renderWaveEnvelopeBitmap(
            history: List<Float>,
            palette: VisualizerPalette,
            isLive: Boolean
        ): Bitmap {
            val width = 560
            val height = 136
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val c = colorsFor(palette)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    0f,
                    height.toFloat(),
                    intArrayOf(c.high, c.low, c.high),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                alpha = if (isLive) 245 else 140
            }
            val count = history.size.coerceAtLeast(1)
            val slots = count.coerceAtLeast(24)
            val step = width.toFloat() / slots
            val barW = (step * 0.72f).coerceAtLeast(4f)
            val midY = height / 2f
            val rect = RectF()
            history.forEachIndexed { idx, amp ->
                val x = width - (count - idx) * step
                if (x < 0f) return@forEachIndexed
                val halfH = (midY * 0.88f) * amp.coerceIn(0.06f, 1f)
                rect.set(x, midY - halfH, x + barW, midY + halfH)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
            }
            return bitmap
        }
    }
}

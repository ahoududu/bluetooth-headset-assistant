package com.bha.assistant.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerWidgetType
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * 桌面小组件专用的轻量化 Canvas -> RGB_565 Bitmap 绘图引擎。
 * 全面覆盖工作台 10 款音频可视化模块，并按小组件当前尺寸自动适配宽高与细节密度，减小 Binder IPC 体积以支撑 12–20Hz 流畅刷新。
 */
object WidgetVisualizerRenderer {

    private data class WidgetColors(
        val background: Int,
        val grid: Int,
        val low: Int,
        val mid: Int,
        val high: Int,
        val cap: Int,
        val trace: Int
    )

    private fun colorsFor(palette: VisualizerPalette): WidgetColors = when (palette) {
        VisualizerPalette.FOOBAR_CLASSIC -> WidgetColors(
            background = 0xFF0E1418.toInt(),
            grid = 0xFF23323B.toInt(),
            low = 0xFF22C55E.toInt(),
            mid = 0xFFF59E0B.toInt(),
            high = 0xFFEF4444.toInt(),
            cap = 0xFFFDE68A.toInt(),
            trace = 0xFF4ADE80.toInt()
        )
        VisualizerPalette.CYBER_CYAN -> WidgetColors(
            background = 0xFF0B1622.toInt(),
            grid = 0xFF1A3147.toInt(),
            low = 0xFF0284C7.toInt(),
            mid = 0xFF22D3EE.toInt(),
            high = 0xFF2DD4BF.toInt(),
            cap = 0xFFE0F2FE.toInt(),
            trace = 0xFF38BDF8.toInt()
        )
        VisualizerPalette.THERMAL_FIRE -> WidgetColors(
            background = 0xFF140D1A.toInt(),
            grid = 0xFF301E3D.toInt(),
            low = 0xFF7E22CE.toInt(),
            mid = 0xFFEC4899.toInt(),
            high = 0xFFFACC15.toInt(),
            cap = 0xFFFEF08A.toInt(),
            trace = 0xFFF472B6.toInt()
        )
        VisualizerPalette.STUDIO_MONO -> WidgetColors(
            background = 0xFF121417.toInt(),
            grid = 0xFF2A2E35.toInt(),
            low = 0xFF64748B.toInt(),
            mid = 0xFFCBD5E1.toInt(),
            high = 0xFFF8FAFC.toInt(),
            cap = 0xFF38BDF8.toInt(),
            trace = 0xFFE2E8F0.toInt()
        )
    }

    fun render(
        type: VisualizerWidgetType,
        palette: VisualizerPalette,
        bars24: List<Float>,
        peakCaps24: List<Float>,
        waveform: List<Float>,
        spectrogramHistory: List<List<Float>>,
        envelopeHistory: List<Float>,
        rmsLevel: Float,
        peakLevel: Float,
        peakDbfs: Float,
        snapshot: BluetoothAudioSnapshot,
        isLive: Boolean,
        widthPx: Int,
        heightPx: Int,
        bgOpacityPercent: Int = 100
    ): Bitmap {
        val opacity = bgOpacityPercent.coerceIn(0, 100)
        val useAlpha = opacity < 100
        val w = widthPx.coerceIn(140, if (useAlpha) 380 else 480)
        val h = heightPx.coerceIn(48, if (useAlpha) 216 else 260)
        val bitmap = createBitmap(
            w,
            h,
            if (useAlpha) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        )
        val canvas = Canvas(bitmap)
        val c = colorsFor(palette)
        if (useAlpha) {
            bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
        } else {
            canvas.drawColor(c.background)
        }

        when (type) {
            VisualizerWidgetType.SPECTRUM_PEAK -> drawSpectrumPeak(canvas, w, h, bars24, peakCaps24, c, isLive)
            VisualizerWidgetType.MUSICAL_SPECTRUM -> drawMusicalSpectrum(canvas, w, h, bars24, peakCaps24, c, isLive)
            VisualizerWidgetType.MIRROR_WAVE_BARS -> drawMirrorBars(canvas, w, h, bars24, c, isLive)
            VisualizerWidgetType.OSCILLOSCOPE -> drawOscilloscope(canvas, w, h, waveform, c, isLive)
            VisualizerWidgetType.LISSAJOUS_PHASE -> drawLissajous(canvas, w, h, waveform, c, isLive)
            VisualizerWidgetType.SPECTROGRAM -> drawSpectrogram(canvas, w, h, spectrogramHistory, c, isLive)
            VisualizerWidgetType.VU_METER -> drawVuMeter(canvas, w, h, rmsLevel, peakLevel, peakDbfs, c, isLive)
            VisualizerWidgetType.RADIAL_SPECTRUM -> drawRadial(canvas, w, h, bars24, rmsLevel, c, isLive)
            VisualizerWidgetType.WAVE_ENVELOPE -> drawWaveEnvelope(canvas, w, h, envelopeHistory, c, isLive)
            VisualizerWidgetType.AUDIO_TELEMETRY -> drawTelemetry(canvas, w, h, snapshot, rmsLevel, peakDbfs, c, isLive)
        }
        return bitmap
    }

    private fun drawSpectrumPeak(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        peakCaps: List<Float>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val targetCount = if (w >= 320) 24 else 16
        val displayBars = AudioSpectrumMonitor.resampleBars(bars, targetCount)
        val displayCaps = AudioSpectrumMonitor.resampleBars(peakCaps, targetCount)

        val gridPaint = Paint().apply {
            color = c.grid
            strokeWidth = 1.2f
            alpha = 110
        }
        if (h >= 72) {
            canvas.drawLine(0f, h * 0.33f, w.toFloat(), h * 0.33f, gridPaint)
            canvas.drawLine(0f, h * 0.66f, w.toFloat(), h * 0.66f, gridPaint)
        }

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h.toFloat(), 0f, 0f,
                intArrayOf(c.low, c.mid, c.high),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 250 else 155
        }
        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.cap
            alpha = if (isLive) 255 else 150
        }

        val padX = 6f
        val padY = 4f
        val availW = (w - padX * 2).coerceAtLeast(10f)
        val availH = (h - padY * 2).coerceAtLeast(10f)
        val gap = (availW / (targetCount * 3.8f)).coerceIn(3f, 8f)
        val barW = ((availW - gap * (targetCount - 1)) / targetCount).coerceAtLeast(3f)
        val rect = RectF()

        for (i in 0 until targetCount) {
            val amp = displayBars[i].coerceIn(0.06f, 1f)
            val barH = availH * amp
            val left = padX + i * (barW + gap)
            val bottom = h - padY
            rect.set(left, bottom - barH, left + barW, bottom)
            canvas.drawRoundRect(rect, barW / 3f, barW / 3f, barPaint)

            val capAmp = displayCaps.getOrElse(i) { amp }.coerceIn(0.07f, 1f)
            val capTop = (bottom - availH * capAmp - 3f).coerceIn(padY, bottom - 4f)
            rect.set(left, capTop, left + barW, capTop + 3.5f)
            canvas.drawRoundRect(rect, 2f, 2f, capPaint)
        }
    }

    private fun drawMusicalSpectrum(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        peakCaps: List<Float>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val count = if (w >= 300) 24 else 12
        val noteBars = AudioSpectrumMonitor.resampleBars(bars, count)
        val noteCaps = AudioSpectrumMonitor.resampleBars(peakCaps, count)
        val padX = 6f
        val padY = 4f
        val availW = w - padX * 2
        val availH = h - padY * 2
        val gap = (availW / (count * 4f)).coerceIn(2.5f, 7f)
        val colW = ((availW - gap * (count - 1)) / count).coerceAtLeast(3f)

        val gridPaint = Paint().apply {
            color = c.grid
            strokeWidth = 1.2f
            alpha = 130
        }
        val stepOctave = if (count >= 24) 4 else 3
        for (i in 0 until count step stepOctave) {
            val x = padX + i * (colW + gap) - gap / 2f
            canvas.drawLine(x, padY, x, h - padY, gridPaint)
        }

        val dominantIdx = noteBars.indices.maxByOrNull { noteBars[it] } ?: -1
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.cap
            alpha = if (isLive) 250 else 145
        }
        val rect = RectF()
        val bottom = h - padY

        for (i in 0 until count) {
            val amp = noteBars[i].coerceIn(0.06f, 1f)
            val barH = availH * amp
            val x = padX + i * (colW + gap)
            barPaint.color = when {
                i == dominantIdx && amp > 0.25f -> c.high
                amp > 0.55f -> c.mid
                else -> c.low
            }
            barPaint.alpha = if (isLive) 250 else 150
            rect.set(x, bottom - barH, x + colW, bottom)
            canvas.drawRoundRect(rect, colW / 2.6f, colW / 2.6f, barPaint)

            val capTop = (bottom - availH * noteCaps[i].coerceIn(0.07f, 1f) - 3f).coerceIn(padY, bottom - 4f)
            rect.set(x, capTop, x + colW, capTop + 3f)
            canvas.drawRoundRect(rect, 1.5f, 1.5f, capPaint)
        }
    }

    private fun drawMirrorBars(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val count = if (w >= 320) 24 else 16
        val displayBars = AudioSpectrumMonitor.resampleBars(bars, count)
        val midY = h / 2f
        val gridPaint = Paint().apply {
            color = c.grid
            strokeWidth = 1.2f
            alpha = 120
        }
        canvas.drawLine(0f, midY, w.toFloat(), midY, gridPaint)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(c.high, c.mid, c.low, c.mid, c.high),
                floatArrayOf(0f, 0.35f, 0.5f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 250 else 150
        }
        val padX = 6f
        val availW = w - padX * 2
        val gap = (availW / (count * 3.8f)).coerceIn(3f, 8f)
        val barW = ((availW - gap * (count - 1)) / count).coerceAtLeast(3f)
        val rect = RectF()
        for (i in 0 until count) {
            val halfH = (midY - 4f) * displayBars[i].coerceIn(0.06f, 1f)
            val x = padX + i * (barW + gap)
            rect.set(x, midY - halfH, x + barW, midY + halfH)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }

    private fun drawOscilloscope(
        canvas: Canvas,
        w: Int,
        h: Int,
        waveform: List<Float>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val gridPaint = Paint().apply {
            color = c.grid
            strokeWidth = 1.2f
            alpha = 125
        }
        val midY = h / 2f
        canvas.drawLine(0f, midY, w.toFloat(), midY, gridPaint)
        if (h >= 84) {
            canvas.drawLine(0f, h * 0.25f, w.toFloat(), h * 0.25f, gridPaint)
            canvas.drawLine(0f, h * 0.75f, w.toFloat(), h * 0.75f, gridPaint)
            for (step in 1..3) {
                val gx = w * (step / 4f)
                canvas.drawLine(gx, 0f, gx, h.toFloat(), gridPaint)
            }
        }

        if (waveform.size < 2) return
        val linePath = Path()
        val fillPath = Path()
        val stepX = w.toFloat() / (waveform.size - 1)
        val ampScale = h * 0.43f

        fun ptY(s: Float) = midY - s.coerceIn(-1f, 1f) * ampScale
        linePath.moveTo(0f, ptY(waveform[0]))
        fillPath.moveTo(0f, midY)
        fillPath.lineTo(0f, ptY(waveform[0]))
        for (i in 1 until waveform.size) {
            val prevX = (i - 1) * stepX
            val prevY = ptY(waveform[i - 1])
            val currX = i * stepX
            val currY = ptY(waveform[i])
            val mx = (prevX + currX) / 2f
            val my = (prevY + currY) / 2f
            linePath.quadTo(prevX, prevY, mx, my)
            fillPath.quadTo(prevX, prevY, mx, my)
        }
        val lastY = ptY(waveform.last())
        linePath.lineTo(w.toFloat(), lastY)
        fillPath.lineTo(w.toFloat(), lastY)
        fillPath.lineTo(w.toFloat(), midY)
        fillPath.close()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    (c.trace and 0x00FFFFFF) or 0x44000000,
                    (c.low and 0x00FFFFFF) or 0x10000000,
                    (c.trace and 0x00FFFFFF) or 0x44000000
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 220 else 110
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) 90 else 45
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) 255 else 160
        }
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, glowPaint)
        canvas.drawPath(linePath, linePaint)
    }

    private fun drawLissajous(
        canvas: Canvas,
        w: Int,
        h: Int,
        waveform: List<Float>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val radius = minOf(cx, cy) * 0.86f
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            color = c.grid
            alpha = 180
        }
        canvas.drawCircle(cx, cy, radius, gridPaint)
        canvas.drawLine(cx - radius, cy, cx + radius, cy, gridPaint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, gridPaint)
        val diag = radius * 0.707f
        gridPaint.alpha = 100
        canvas.drawLine(cx - diag, cy + diag, cx + diag, cy - diag, gridPaint)
        canvas.drawLine(cx - diag, cy - diag, cx + diag, cy + diag, gridPaint)

        if (waveform.size < 8) return
        val lag = (waveform.size / 12).coerceAtLeast(3)
        val path = Path()
        for (i in lag until waveform.size) {
            val px = cx + waveform[i].coerceIn(-1f, 1f) * radius * 0.86f
            val py = cy - waveform[i - lag].coerceIn(-1f, 1f) * radius * 0.86f
            if (i == lag) path.moveTo(px, py) else path.lineTo(px, py)
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) 95 else 50
        }
        val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) 255 else 155
        }
        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, tracePaint)
    }

    private fun drawSpectrogram(
        canvas: Canvas,
        w: Int,
        h: Int,
        history: List<List<Float>>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val cols = history.size.coerceAtLeast(1)
        val maxSlots = 32
        val colW = w.toFloat() / maxSlots
        val rows = 16
        val rowH = h.toFloat() / rows
        val paint = Paint()

        history.forEachIndexed { colIdx, bands ->
            val x = w - (cols - colIdx) * colW
            if (x + colW < 0f) return@forEachIndexed
            for (r in 0 until rows) {
                val amp = bands.getOrElse(r) { 0f }.coerceIn(0f, 1f)
                paint.color = when {
                    amp > 0.72f -> c.high
                    amp > 0.38f -> c.mid
                    amp > 0.10f -> c.low
                    else -> c.grid
                }
                paint.alpha = when {
                    amp <= 0.10f -> 45
                    isLive -> (70 + amp * 185).toInt().coerceIn(50, 255)
                    else -> 130
                }
                val y = h - (r + 1) * rowH
                canvas.drawRect(x, y, x + colW + 0.8f, y + rowH + 0.8f, paint)
            }
        }
    }

    private fun drawVuMeter(
        canvas: Canvas,
        w: Int,
        h: Int,
        rms: Float,
        peak: Float,
        peakDbfs: Float,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()

        // 高度足够时渲染模拟机械指针表盘 + 下方双排 LED 电平，窄条模式退化为紧凑双排 LED 条
        if (h >= 96) {
            val pivotX = w / 2f
            val pivotY = h * 0.74f
            val radius = minOf(w * 0.38f, h * 0.62f)
            val startDeg = 215f
            val sweepDeg = 110f

            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f
                strokeCap = Paint.Cap.ROUND
                alpha = if (isLive) 235 else 145
            }
            rect.set(pivotX - radius, pivotY - radius, pivotX + radius, pivotY + radius)
            arcPaint.color = c.low
            canvas.drawArc(rect, startDeg, sweepDeg * 0.75f, false, arcPaint)
            arcPaint.color = c.high
            canvas.drawArc(rect, startDeg + sweepDeg * 0.77f, sweepDeg * 0.23f, false, arcPaint)

            val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2f }
            for (tick in 0..10) {
                val rad = Math.toRadians((startDeg + sweepDeg * (tick / 10f)).toDouble())
                val rIn = radius * if (tick % 2 == 0) 0.80f else 0.87f
                val rOut = radius * 0.96f
                tickPaint.color = if (tick >= 8) c.high else c.grid
                canvas.drawLine(
                    pivotX + (rIn * cos(rad)).toFloat(),
                    pivotY + (rIn * sin(rad)).toFloat(),
                    pivotX + (rOut * cos(rad)).toFloat(),
                    pivotY + (rOut * sin(rad)).toFloat(),
                    tickPaint
                )
            }

            val needleRad = Math.toRadians((startDeg + sweepDeg * rms.coerceIn(0f, 1f)).toDouble())
            val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.cap
                strokeWidth = 3.5f
                strokeCap = Paint.Cap.ROUND
                alpha = if (isLive) 255 else 160
            }
            canvas.drawLine(
                pivotX,
                pivotY,
                pivotX + (radius * 0.90f * cos(needleRad)).toFloat(),
                pivotY + (radius * 0.90f * sin(needleRad)).toFloat(),
                needlePaint
            )
            paint.color = c.trace
            canvas.drawCircle(pivotX, pivotY, 6f, paint)

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.cap
                textSize = (h * 0.13f).coerceIn(14f, 22f)
                textAlign = Paint.Align.RIGHT
                alpha = 210
            }
            canvas.drawText(String.format(Locale.ROOT, "%.1f dB", peakDbfs), w - 10f, h - 22f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = c.trace
            canvas.drawText("VU", 10f, h - 22f, textPaint)

            drawLedRow(canvas, 10f, h - 14f, w - 20f, 8f, peak, 20, c, isLive)
        } else {
            val rowH = ((h - 18f) / 2f).coerceIn(10f, 28f)
            drawLedRow(canvas, 8f, 6f, w - 16f, rowH, rms, 18, c, isLive)
            drawLedRow(canvas, 8f, 12f + rowH, w - 16f, rowH, peak, 18, c, isLive)
        }
    }

    private fun drawLedRow(
        canvas: Canvas,
        startX: Float,
        top: Float,
        totalW: Float,
        rowH: Float,
        level: Float,
        segCount: Int,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val gap = 4f
        val segW = ((totalW - gap * (segCount - 1)) / segCount).coerceAtLeast(2f)
        val activeCount = (level.coerceIn(0.05f, 1f) * segCount).toInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        for (i in 0 until segCount) {
            val color = when {
                i >= (segCount * 0.8f).toInt() -> c.high
                i >= (segCount * 0.58f).toInt() -> c.mid
                else -> c.low
            }
            paint.color = if (i < activeCount) color else c.grid
            paint.alpha = when {
                i >= activeCount -> 120
                isLive -> 250
                else -> 145
            }
            val x = startX + i * (segW + gap)
            rect.set(x, top, x + segW, top + rowH)
            canvas.drawRoundRect(rect, 3f, 3f, paint)
        }
    }

    private fun drawRadial(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rmsLevel: Float,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = minOf(cx, cy) - 6f
        val innerR = maxR * (0.40f + rmsLevel.coerceIn(0f, 1f) * 0.06f)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = c.grid
            alpha = 140
        }
        canvas.drawCircle(cx, cy, innerR, ringPaint)
        canvas.drawCircle(cx, cy, maxR, ringPaint)

        val displayBars = AudioSpectrumMonitor.resampleBars(bars, 24)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = if (minOf(w, h) >= 130) 4.5f else 3.2f
            alpha = if (isLive) 250 else 150
        }
        val step = (2.0 * Math.PI) / displayBars.size
        for (i in displayBars.indices) {
            val amp = displayBars[i].coerceIn(0.08f, 1f)
            val angle = -Math.PI / 2.0 + i * step
            val len = (maxR - innerR) * amp
            paint.color = when {
                amp > 0.7f -> c.high
                amp > 0.4f -> c.mid
                else -> c.low
            }
            canvas.drawLine(
                cx + (innerR * cos(angle)).toFloat(),
                cy + (innerR * sin(angle)).toFloat(),
                cx + ((innerR + len) * cos(angle)).toFloat(),
                cy + ((innerR + len) * sin(angle)).toFloat(),
                paint
            )
        }

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.trace
            alpha = if (isLive) (55 + rmsLevel * 95).toInt().coerceIn(45, 160) else 45
        }
        canvas.drawCircle(cx, cy, innerR * 0.70f, corePaint)
    }

    private fun drawWaveEnvelope(
        canvas: Canvas,
        w: Int,
        h: Int,
        history: List<Float>,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val gridPaint = Paint().apply {
            color = c.grid
            strokeWidth = 1.2f
            alpha = 120
        }
        val midY = h / 2f
        canvas.drawLine(0f, midY, w.toFloat(), midY, gridPaint)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(c.high, c.low, c.high),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 250 else 145
        }
        val count = history.size.coerceAtLeast(1)
        val slots = count.coerceAtLeast(32)
        val step = w.toFloat() / slots
        val barW = (step * 0.72f).coerceAtLeast(2.5f)
        val rect = RectF()
        history.forEachIndexed { idx, amp ->
            val x = w - (count - idx) * step
            if (x < 0f) return@forEachIndexed
            val halfH = (midY * 0.88f) * amp.coerceIn(0.06f, 1f)
            rect.set(x, midY - halfH, x + barW, midY + halfH)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }

    private fun drawTelemetry(
        canvas: Canvas,
        w: Int,
        h: Int,
        snapshot: BluetoothAudioSnapshot,
        rmsLevel: Float,
        peakDbfs: Float,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val codec = snapshot.activeCodec
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.trace
            textSize = (h * 0.18f).coerceIn(15f, 24f)
            isFakeBoldText = true
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2E8F0.toInt()
            textSize = (h * 0.14f).coerceIn(13f, 19f)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.mid
            textSize = (h * 0.13f).coerceIn(12f, 17f)
        }

        val padX = 12f
        val codecText = codec?.codecName ?: "未连接蓝牙"
        canvas.drawText(codecText, padX, h * 0.25f, titlePaint)

        val dbfsPaint = Paint(titlePaint).apply {
            color = c.cap
            textAlign = Paint.Align.RIGHT
            textSize = (h * 0.15f).coerceIn(13f, 19f)
        }
        canvas.drawText(String.format(Locale.ROOT, "%.1f dBFS", peakDbfs), w - padX, h * 0.25f, dbfsPaint)

        if (h >= 84) {
            val outText = if (codec != null) {
                "${CodecTranslator.sampleRateShortName(codec.sampleRate)} · ${CodecTranslator.bitsPerSampleName(codec.bitsPerSample)}"
            } else {
                "等待蓝牙音频设备连接…"
            }
            canvas.drawText(outText, padX, h * 0.48f, bodyPaint)

            val srcLine = if (codec != null) {
                val srcInfo = CodecTranslator.analyzeSrcMatch(snapshot.sourceSampleRateHz, codec.sampleRate)
                val tracks = if (snapshot.sourceTracks.isNotEmpty()) {
                    snapshot.sourceTracks.take(2).joinToString(" | ") { t ->
                        val name = t.appName ?: t.packageName ?: "音轨"
                        "$name ${CodecTranslator.sampleRateShortNameFromHz(t.sampleRateHz)}"
                    }
                } else srcInfo.label
                tracks
            } else {
                "打开播放器或刷新音源状态"
            }
            canvas.drawText(srcLine, padX, h * 0.68f, subPaint)
        }

        drawLedRow(
            canvas = canvas,
            startX = padX,
            top = (h - 14f).coerceAtLeast(h * 0.78f),
            totalW = w - padX * 2,
            rowH = 8f,
            level = rmsLevel,
            segCount = 20,
            c = c,
            isLive = isLive
        )
    }
}

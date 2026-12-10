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
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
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
        VisualizerPalette.NEON_VIOLET -> WidgetColors(
            background = 0xFF100B1C.toInt(),
            grid = 0xFF2B1D47.toInt(),
            low = 0xFF7C3AED.toInt(),
            mid = 0xFFE879F9.toInt(),
            high = 0xFF38BDF8.toInt(),
            cap = 0xFFFDE047.toInt(),
            trace = 0xFFF472B6.toInt()
        )
        VisualizerPalette.EMERALD_MATRIX -> WidgetColors(
            background = 0xFF06130D.toInt(),
            grid = 0xFF133625.toInt(),
            low = 0xFF059669.toInt(),
            mid = 0xFF10B981.toInt(),
            high = 0xFF6EE7B7.toInt(),
            cap = 0xFFECFEFF.toInt(),
            trace = 0xFF34D399.toInt()
        )
        VisualizerPalette.SUNSET_GOLD -> WidgetColors(
            background = 0xFF170E0A.toInt(),
            grid = 0xFF3A2318.toInt(),
            low = 0xFFEA580C.toInt(),
            mid = 0xFFF59E0B.toInt(),
            high = 0xFFFDE047.toInt(),
            cap = 0xFFFFFBEB.toInt(),
            trace = 0xFFFB923C.toInt()
        )
        VisualizerPalette.AURORA_ICE -> WidgetColors(
            background = 0xFF07131B.toInt(),
            grid = 0xFF163547.toInt(),
            low = 0xFF0369A1.toInt(),
            mid = 0xFF38BDF8.toInt(),
            high = 0xFFA78BFA.toInt(),
            cap = 0xFFF0FDFA.toInt(),
            trace = 0xFF67E8F9.toInt()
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
        bgOpacityPercent: Int = 100,
        instanceConfig: WidgetVisualizerInstanceConfig = WidgetVisualizerInstanceConfig()
    ): Bitmap {
        val cleanCfg = instanceConfig.sanitized()
        val opacity = bgOpacityPercent.coerceIn(0, 100)
        val useAlpha = opacity < 100
        val w = widthPx.coerceIn(140, if (useAlpha) 420 else 500)
        val h = heightPx.coerceIn(48, if (useAlpha) 240 else 280)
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

        val needsFreqExtract = cleanCfg.minFreqHz > 20 || cleanCfg.maxFreqHz < 20_000 ||
            kotlin.math.abs(cleanCfg.gainMultiplier - 1.0f) > 0.02f
        val effectiveBars = if (needsFreqExtract) {
            AudioSpectrumMonitor.extractModuleBars(
                bars48 = bars24,
                targetCount = cleanCfg.barCount,
                minFreqHz = cleanCfg.minFreqHz,
                maxFreqHz = cleanCfg.maxFreqHz,
                gainMultiplier = cleanCfg.gainMultiplier
            )
        } else {
            bars24
        }
        val effectiveCaps = if (needsFreqExtract) {
            AudioSpectrumMonitor.extractModuleBars(
                bars48 = peakCaps24,
                targetCount = cleanCfg.barCount,
                minFreqHz = cleanCfg.minFreqHz,
                maxFreqHz = cleanCfg.maxFreqHz,
                gainMultiplier = cleanCfg.gainMultiplier
            )
        } else {
            peakCaps24
        }

        when (type) {
            VisualizerWidgetType.SPECTRUM_PEAK -> drawSpectrumPeak(canvas, w, h, effectiveBars, effectiveCaps, c, isLive, cleanCfg)
            VisualizerWidgetType.MUSICAL_SPECTRUM -> drawMusicalSpectrum(canvas, w, h, effectiveBars, effectiveCaps, c, isLive, cleanCfg)
            VisualizerWidgetType.MIRROR_WAVE_BARS -> drawMirrorBars(canvas, w, h, effectiveBars, c, isLive, cleanCfg)
            VisualizerWidgetType.OSCILLOSCOPE -> drawOscilloscope(canvas, w, h, waveform, c, isLive)
            VisualizerWidgetType.LISSAJOUS_PHASE -> drawLissajous(canvas, w, h, waveform, c, isLive)
            VisualizerWidgetType.SPECTROGRAM -> drawSpectrogram(canvas, w, h, spectrogramHistory, palette, c, isLive, useAlpha, cleanCfg)
            VisualizerWidgetType.VU_METER -> drawVuMeter(canvas, w, h, rmsLevel, peakLevel, peakDbfs, c, isLive)
            VisualizerWidgetType.RADIAL_SPECTRUM -> drawRadial(canvas, w, h, effectiveBars, rmsLevel, c, isLive, cleanCfg)
            VisualizerWidgetType.WAVE_ENVELOPE -> drawWaveEnvelope(canvas, w, h, envelopeHistory, c, isLive, cleanCfg)
            VisualizerWidgetType.AUDIO_TELEMETRY -> drawTelemetry(canvas, w, h, snapshot, rmsLevel, peakDbfs, c, isLive)
            VisualizerWidgetType.CIRCULAR_WAVE_ORBIT -> drawCircularWaveOrbit(canvas, w, h, waveform, rmsLevel, c, isLive)
            VisualizerWidgetType.PEAK_CORRELATION_METER -> drawBandCorrelation(
                canvas, w, h, bars24, effectiveBars, rmsLevel, peakDbfs, c, isLive, cleanCfg
            )
            VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM -> drawFloatingParticles(canvas, w, h, effectiveBars, effectiveCaps, c, isLive, cleanCfg)
            VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE -> drawRidgeTerrain(canvas, w, h, spectrogramHistory, c, isLive, useAlpha, cleanCfg)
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
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val widthCap = when {
            w >= 340 -> 64
            w >= 250 -> 48
            else -> 28
        }
        val targetCount = cfg.barCount.coerceIn(16, widthCap)
        val displayBars = AudioSpectrumMonitor.resampleBars(bars, targetCount)
        val displayCaps = AudioSpectrumMonitor.resampleBars(peakCaps, targetCount)

        if (cfg.showGrid && h >= 72) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 1.0f
                alpha = 95
            }
            canvas.drawLine(0f, h * 0.25f, w.toFloat(), h * 0.25f, gridPaint)
            canvas.drawLine(0f, h * 0.50f, w.toFloat(), h * 0.50f, gridPaint)
            canvas.drawLine(0f, h * 0.75f, w.toFloat(), h * 0.75f, gridPaint)
            for (step in 1..4) {
                val gx = w * (step / 5f)
                canvas.drawLine(gx, 0f, gx, h.toFloat(), gridPaint)
            }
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
        val gap = (cfg.barGapDp * 1.15f).coerceIn(1.0f, (availW / (targetCount * 2.2f)).coerceAtLeast(1.2f))
        val barW = ((availW - gap * (targetCount - 1)) / targetCount).coerceAtLeast(1.8f)
        val corner = (cfg.cornerRadiusDp * 0.9f).coerceIn(0f, barW / 2f)
        val glowAlpha = if (isLive) (cfg.glowIntensity * 90f).toInt().coerceIn(0, 110) else 0
        val glowPaint = if (glowAlpha > 0) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.trace
                alpha = glowAlpha
            }
        } else null
        val rect = RectF()

        for (i in 0 until targetCount) {
            val amp = displayBars[i].coerceIn(0.05f, 1f)
            val barH = availH * amp
            val left = padX + i * (barW + gap)
            val bottom = h - padY
            if (glowPaint != null && amp > 0.22f) {
                rect.set(left - 1.2f, (bottom - barH - 2f).coerceAtLeast(padY), left + barW + 1.2f, bottom)
                canvas.drawRoundRect(rect, corner + 1f, corner + 1f, glowPaint)
            }
            rect.set(left, bottom - barH, left + barW, bottom)
            canvas.drawRoundRect(rect, corner, corner, barPaint)

            if (cfg.showPeakHold) {
                val capAmp = displayCaps.getOrElse(i) { amp }.coerceIn(0.06f, 1f)
                val capTop = (bottom - availH * capAmp - 2.5f).coerceIn(padY, bottom - 3.5f)
                rect.set(left, capTop, left + barW, capTop + 2.5f)
                canvas.drawRoundRect(rect, 1.5f, 1.5f, capPaint)
            }
        }
    }

    private fun drawMusicalSpectrum(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        peakCaps: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val count = cfg.barCount.coerceIn(16, if (w >= 340) 40 else if (w >= 240) 28 else 18)
        val noteBars = AudioSpectrumMonitor.resampleBars(bars, count)
        val noteCaps = AudioSpectrumMonitor.resampleBars(peakCaps, count)
        val padX = 6f
        val padY = 4f
        val availW = w - padX * 2
        val availH = h - padY * 2
        val gap = (cfg.barGapDp * 1.15f).coerceIn(1.2f, (availW / (count * 2.2f)).coerceAtLeast(1.4f))
        val colW = ((availW - gap * (count - 1)) / count).coerceAtLeast(2.2f)

        if (cfg.showGrid) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 1.0f
                alpha = 115
            }
            val stepOctave = if (count >= 24) 4 else 3
            for (i in 0 until count step stepOctave) {
                val x = padX + i * (colW + gap) - gap / 2f
                canvas.drawLine(x, padY, x, h - padY, gridPaint)
            }
        }

        val dominantIdx = noteBars.indices.maxByOrNull { noteBars[it] } ?: -1
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h.toFloat(), 0f, 0f,
                intArrayOf(c.low, c.mid, c.high),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 248 else 150
        }
        val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h.toFloat(), 0f, 0f,
                intArrayOf(c.mid, c.high, c.cap),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 255 else 160
        }
        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.cap
            alpha = if (isLive) 250 else 145
        }
        val rect = RectF()
        val bottom = h - padY
        val corner = (cfg.cornerRadiusDp * 0.9f).coerceIn(0f, colW / 2f)

        for (i in 0 until count) {
            val amp = noteBars[i].coerceIn(0.05f, 1f)
            val barH = availH * amp
            val x = padX + i * (colW + gap)
            rect.set(x, bottom - barH, x + colW, bottom)
            canvas.drawRoundRect(
                rect,
                corner,
                corner,
                if (i == dominantIdx && amp > 0.25f) highlightPaint else barPaint
            )

            if (cfg.showPeakHold) {
                val capTop = (bottom - availH * noteCaps[i].coerceIn(0.06f, 1f) - 2.5f).coerceIn(padY, bottom - 3.5f)
                rect.set(x, capTop, x + colW, capTop + 2.5f)
                canvas.drawRoundRect(rect, 1.5f, 1.5f, capPaint)
            }
        }
    }

    private fun drawMirrorBars(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val widthCap = when {
            w >= 340 -> 56
            w >= 240 -> 40
            else -> 26
        }
        val count = cfg.barCount.coerceIn(16, widthCap)
        val displayBars = AudioSpectrumMonitor.resampleBars(bars, count)
        val midY = h / 2f
        if (cfg.showGrid) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 1.0f
                alpha = 110
            }
            canvas.drawLine(0f, midY, w.toFloat(), midY, gridPaint)
        }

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
        val gap = (cfg.barGapDp * 1.15f).coerceIn(1.0f, (availW / (count * 2.2f)).coerceAtLeast(1.2f))
        val barW = ((availW - gap * (count - 1)) / count).coerceAtLeast(1.8f)
        val corner = (cfg.cornerRadiusDp * 0.9f).coerceIn(0f, barW / 2f)
        val rect = RectF()
        for (i in 0 until count) {
            val halfH = (midY - 4f) * displayBars[i].coerceIn(0.05f, 1f)
            val x = padX + i * (barW + gap)
            rect.set(x, midY - halfH, x + barW, midY + halfH)
            canvas.drawRoundRect(rect, corner, corner, paint)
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

    private fun lerpColorArgb(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val aa = (a ushr 24) and 0xFF
        val ar = (a ushr 16) and 0xFF
        val ag = (a ushr 8) and 0xFF
        val ab = a and 0xFF
        val ba = (b ushr 24) and 0xFF
        val br = (b ushr 16) and 0xFF
        val bg = (b ushr 8) and 0xFF
        val bb = b and 0xFF
        val ra = (aa + (ba - aa) * f).toInt()
        val rr = (ar + (br - ar) * f).toInt()
        val rg = (ag + (bg - ag) * f).toInt()
        val rb = (ab + (bb - ab) * f).toInt()
        return (ra shl 24) or (rr shl 16) or (rg shl 8) or rb
    }

    private val thermalLutCache = HashMap<Int, IntArray>()

    private fun getOrBuildThermalLut(
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        useAlpha: Boolean
    ): IntArray {
        val key = (palette.ordinal shl 2) or (if (isLive) 2 else 0) or (if (useAlpha) 1 else 0)
        return synchronized(thermalLutCache) {
            thermalLutCache.getOrPut(key) {
                val shadow = lerpColorArgb(c.background, c.grid, 0.55f)
                val lowTone = lerpColorArgb(shadow, c.low, 0.78f)
                val hotTip = lerpColorArgb(c.high, c.cap, 0.65f)
                val alphaScale = if (isLive) 1f else 0.62f
                IntArray(256) { idx ->
                    val t = idx / 255f
                    val baseRgb = when {
                        t < 0.04f -> c.background
                        t < 0.22f -> lerpColorArgb(c.background, shadow, (t - 0.04f) / 0.18f)
                        t < 0.46f -> lerpColorArgb(shadow, lowTone, (t - 0.22f) / 0.24f)
                        t < 0.70f -> lerpColorArgb(lowTone, c.mid, (t - 0.46f) / 0.24f)
                        t < 0.88f -> lerpColorArgb(c.mid, c.high, (t - 0.70f) / 0.18f)
                        else -> lerpColorArgb(c.high, hotTip, (t - 0.88f) / 0.12f)
                    } and 0x00FFFFFF
                    val alpha = if (useAlpha) {
                        val aFrac = when {
                            t < 0.03f -> 0f
                            t < 0.24f -> ((t - 0.03f) / 0.21f) * 0.75f
                            else -> 0.75f + 0.25f * ((t - 0.24f) / 0.76f)
                        }
                        (255f * aFrac * alphaScale).toInt().coerceIn(0, 255)
                    } else {
                        255
                    }
                    (alpha shl 24) or baseRgb
                }
            }
        }
    }

    private fun drawSpectrogram(
        canvas: Canvas,
        w: Int,
        h: Int,
        history: List<List<Float>>,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        useAlpha: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val texW = 160
        val texH = 72
        val cols = history.size.coerceAtLeast(1)
        val pixels = IntArray(texW * texH)
        val lut = getOrBuildThermalLut(palette, c, isLive, useAlpha)
        val bgPixel = if (useAlpha) 0x00000000 else c.background
        pixels.fill(bgPixel)

        val needSlice = cfg.minFreqHz > 20 || cfg.maxFreqHz < 20_000 || kotlin.math.abs(cfg.gainMultiplier - 1f) > 0.02f
        val startHistoryIdx = (cols - texW).coerceAtLeast(0)
        val visibleCols = cols - startHistoryIdx
        for (i in 0 until visibleCols) {
            val x = texW - visibleCols + i
            val rawBands = history[startHistoryIdx + i]
            val bands = if (needSlice) {
                AudioSpectrumMonitor.extractModuleBars(rawBands, cfg.barCount, cfg.minFreqHz, cfg.maxFreqHz, cfg.gainMultiplier)
            } else {
                rawBands
            }
            val srcSize = bands.size.coerceAtLeast(1)
            for (r in 0 until texH) {
                val pos = (r.toFloat() / (texH - 1).coerceAtLeast(1)) * (srcSize - 1)
                val i0 = pos.toInt().coerceIn(0, srcSize - 1)
                val i1 = (i0 + 1).coerceAtMost(srcSize - 1)
                val frac = pos - i0
                val amp = (bands[i0] * (1f - frac) + bands[i1] * frac).coerceIn(0f, 1f)
                val lutIdx = (Math.pow(amp.toDouble(), 0.76) * 255.0).toInt().coerceIn(0, 255)
                val y = texH - 1 - r
                pixels[y * texW + x] = lut[lutIdx]
            }
        }
        val bmp = createBitmap(texW, texH, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, texW, 0, 0, texW, texH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
        bmp.recycle()

        if (cfg.showGrid && h >= 72) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 1.0f
                alpha = 90
            }
            for (step in 1..3) {
                val gy = h * (step / 4f)
                canvas.drawLine(0f, gy, w.toFloat(), gy, gridPaint)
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
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = minOf(cx, cy) - 6f
        val innerR = maxR * (0.38f + rmsLevel.coerceIn(0f, 1f) * 0.06f)

        if (cfg.showGrid) {
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
                color = c.grid
                alpha = 140
            }
            canvas.drawCircle(cx, cy, innerR, ringPaint)
            canvas.drawCircle(cx, cy, (innerR + maxR) * 0.5f, ringPaint)
            canvas.drawCircle(cx, cy, maxR, ringPaint)
        }

        val displayBars = AudioSpectrumMonitor.resampleBars(bars, cfg.barCount.coerceIn(24, 64))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = if (minOf(w, h) >= 130) 2.8f else 2.0f
            alpha = if (isLive) 250 else 150
        }
        val step = (2.0 * Math.PI) / displayBars.size
        for (i in displayBars.indices) {
            val amp = displayBars[i].coerceIn(0.06f, 1f)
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

        val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.trace
            alpha = if (isLive) ((25 + rmsLevel * 45) * (0.5f + cfg.glowIntensity)).toInt().coerceIn(20, 120) else 25
        }
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.trace
            alpha = if (isLive) (65 + rmsLevel * 95).toInt().coerceIn(55, 175) else 50
        }
        canvas.drawCircle(cx, cy, innerR * 0.84f, coreGlow)
        canvas.drawCircle(cx, cy, innerR * 0.62f, corePaint)
    }

    private fun drawWaveEnvelope(
        canvas: Canvas,
        w: Int,
        h: Int,
        history: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val midY = h / 2f
        if (cfg.showGrid) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 1.0f
                alpha = 110
            }
            canvas.drawLine(0f, midY, w.toFloat(), midY, gridPaint)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(c.high, c.mid, c.low, c.mid, c.high),
                floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 250 else 145
        }
        val count = history.size.coerceAtLeast(1)
        val slots = count.coerceAtLeast(96)
        val step = w.toFloat() / slots
        val barW = (step * 0.72f).coerceAtLeast(1.8f)
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val rect = RectF()
        history.forEachIndexed { idx, amp ->
            val x = w - (count - idx) * step
            if (x < 0f) return@forEachIndexed
            val halfH = (midY * 0.88f) * (amp * gain).coerceIn(0.05f, 1f)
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

            val srcLine = when {
                codec == null -> "打开播放器或刷新音源状态"
                !snapshot.hasDumpPermission ->
                    if (isLive) "频谱活跃中 · 探测音源需授 DUMP" else "音源探测需 ADB 授 DUMP 权限"
                snapshot.sourceTracks.isNotEmpty() ->
                    snapshot.sourceTracks.take(2).joinToString(" | ") { t ->
                        val name = t.appName ?: t.packageName ?: "音轨"
                        val stateTag = if (t.isPlaying && t.isAudible) "" else "(停)"
                        "$name ${CodecTranslator.sampleRateShortNameFromHz(t.sampleRateHz)}$stateTag"
                    }
                isLive -> "音频输出活跃中（未捕获 PCM 音轨）"
                else -> CodecTranslator.analyzeSrcMatch(snapshot.sourceSampleRateHz, codec.sampleRate).label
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

    private fun drawCircularWaveOrbit(
        canvas: Canvas,
        w: Int,
        h: Int,
        waveform: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = minOf(cx, cy) * 0.88f
        val baseR = maxR * (0.56f + rms.coerceIn(0f, 1f) * 0.12f)
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = c.grid
            strokeWidth = 1.2f
            alpha = 130
        }
        canvas.drawCircle(cx, cy, baseR, gridPaint)
        canvas.drawCircle(cx, cy, maxR, gridPaint)

        val n = waveform.size.coerceAtLeast(16)
        val path = Path()
        var firstX = 0f
        var firstY = 0f
        val ampSpan = maxR * 0.36f
        for (i in 0 until n) {
            val angle = -Math.PI / 2.0 + (i.toDouble() / n) * 2.0 * Math.PI
            val r = (baseR + waveform[i % waveform.size].coerceIn(-1f, 1f) * ampSpan).coerceIn(maxR * 0.2f, maxR)
            val px = cx + (r * cos(angle)).toFloat()
            val py = cy + (r * sin(angle)).toFloat()
            if (i == 0) {
                firstX = px
                firstY = py
                path.moveTo(px, py)
            } else {
                path.lineTo(px, py)
            }
        }
        path.lineTo(firstX, firstY)
        path.close()

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            color = c.trace
            alpha = if (isLive) 90 else 45
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            color = c.trace
            alpha = if (isLive) 255 else 160
        }
        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, linePaint)
    }

    private fun drawBandCorrelation(
        canvas: Canvas,
        w: Int,
        h: Int,
        fullBars: List<Float>,
        focusedBars: List<Float>,
        rms: Float,
        peakDbfs: Float,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(fullBars.toFloatArray(), rms, rms)
        val (peakHz, peakNote) = AudioSpectrumMonitor.detectPeakFrequencyAndNote(
            focusedBars.toFloatArray(),
            cfg.minFreqHz,
            cfg.maxFreqHz
        )
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.cap
            textSize = (h * 0.14f).coerceIn(11f, 17f)
            isFakeBoldText = true
        }
        val padX = 10f
        val compactSlim = h < 88
        val title = if (peakHz > 0) "${peakHz}Hz ($peakNote)" else "三频能量"
        if (!compactSlim) {
            canvas.drawText(title, padX, (h * 0.20f).coerceAtLeast(14f), textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = c.trace
            canvas.drawText(String.format(Locale.ROOT, "%.1f dBFS", peakDbfs), w - padX, (h * 0.20f).coerceAtLeast(14f), textPaint)
        }

        val rowColors = intArrayOf(c.low, c.mid, c.high)
        val rowVals = floatArrayOf(lowE, midE, highE)
        val rowLabels = arrayOf("L", "M", "H")
        val barLeft = padX + 16f
        val barTotalW = (w - barLeft - padX).coerceAtLeast(24f)
        val startY = if (compactSlim) h * 0.14f else h * 0.34f
        val rowGap = if (compactSlim) 4f else 6f
        val rowH = (((h - startY - 8f) - rowGap * 2) / 3f).coerceIn(5f, 16f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        for (idx in 0 until 3) {
            val y = startY + idx * (rowH + rowGap)
            paint.color = c.grid
            paint.alpha = 140
            rect.set(barLeft, y, barLeft + barTotalW, y + rowH)
            canvas.drawRoundRect(rect, rowH / 2f, rowH / 2f, paint)

            paint.color = rowColors[idx]
            paint.alpha = if (isLive) 240 else 150
            rect.set(barLeft, y, barLeft + barTotalW * rowVals[idx].coerceIn(0.04f, 1f), y + rowH)
            canvas.drawRoundRect(rect, rowH / 2f, rowH / 2f, paint)

            paint.color = 0xFFCBD5E1.toInt()
            paint.textSize = (rowH * 0.95f).coerceIn(8f, 13f)
            canvas.drawText(rowLabels[idx], padX, y + rowH * 0.85f, paint)
        }
    }

    private fun drawFloatingParticles(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        caps: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        drawSpectrumPeak(canvas, w, h, bars, caps, c, isLive, cfg)
        val widthCap = when {
            w >= 340 -> 64
            w >= 250 -> 48
            else -> 28
        }
        val count = cfg.barCount.coerceIn(16, widthCap)
        val displayCaps = AudioSpectrumMonitor.resampleBars(caps, count)
        val padX = 6f
        val availW = (w - padX * 2).coerceAtLeast(10f)
        val gap = (cfg.barGapDp * 1.15f).coerceIn(1.0f, (availW / (count * 2.2f)).coerceAtLeast(1.2f))
        val barW = ((availW - gap * (count - 1)) / count).coerceAtLeast(1.8f)

        val haloAlpha = if (isLive) ((40 + cfg.glowIntensity * 80f).toInt().coerceIn(20, 120)) else 30
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.cap
            alpha = haloAlpha
        }
        val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.cap
            alpha = if (isLive) 235 else 120
        }
        for (i in 0 until count) {
            val capV = displayCaps.getOrElse(i) { 0f }
            if (capV > 0.30f) {
                val cx = padX + i * (barW + gap) + barW * 0.5f
                val cy = (h - 4f - (h - 8f) * (capV + 0.08f)).coerceAtLeast(4f)
                canvas.drawCircle(cx, cy, 4.4f, haloPaint)
                canvas.drawCircle(cx, cy, 2.0f, sparkPaint)
            }
        }
    }

    private fun drawRidgeTerrain(
        canvas: Canvas,
        w: Int,
        h: Int,
        history: List<List<Float>>,
        c: WidgetColors,
        isLive: Boolean,
        useAlpha: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val layers = 9
        val histSize = history.size.coerceAtLeast(1)
        val stride = (histSize / layers).coerceAtLeast(1)
        val topOffset = h * 0.12f
        val stepY = (h * 0.74f) / layers
        val ridgeH = h * 0.36f * cfg.gainMultiplier.coerceIn(0.4f, 1.8f)
        val needSlice = cfg.minFreqHz > 20 || cfg.maxFreqHz < 20_000
        val fillPaint = if (!useAlpha) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = c.background
                alpha = 225
            }
        } else null
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        for (layer in 0 until layers) {
            val ageIdx = (layers - 1 - layer) * stride
            val rawFrame = history[(histSize - 1 - ageIdx).coerceIn(0, histSize - 1)]
            val frame = if (needSlice) {
                AudioSpectrumMonitor.extractModuleBars(rawFrame, cfg.barCount, cfg.minFreqHz, cfg.maxFreqHz, 1.0f)
            } else {
                rawFrame
            }
            val pts = frame.size.coerceAtLeast(2)
            val baseY = topOffset + (layer + 1) * stepY
            val depth = layer / (layers - 1).toFloat()
            val stepX = w.toFloat() / (pts - 1)

            val path = Path()
            val fill = Path()
            var prevX = 0f
            var prevY = baseY - frame[0].coerceIn(0f, 1f) * ridgeH
            path.moveTo(prevX, prevY)
            fill.moveTo(0f, baseY)
            fill.lineTo(prevX, prevY)
            for (i in 1 until pts) {
                val currX = i * stepX
                val currY = baseY - frame[i].coerceIn(0f, 1f) * ridgeH
                val midX = (prevX + currX) * 0.5f
                val midY = (prevY + currY) * 0.5f
                path.quadTo(prevX, prevY, midX, midY)
                fill.quadTo(prevX, prevY, midX, midY)
                prevX = currX
                prevY = currY
            }
            path.lineTo(prevX, prevY)
            fill.lineTo(prevX, prevY)
            fill.lineTo(w.toFloat(), baseY)
            fill.close()
            if (fillPaint != null) {
                canvas.drawPath(fill, fillPaint)
            }

            linePaint.color = lerpColorArgb(c.grid, if (depth > 0.7f) c.cap else c.trace, 0.25f + depth * 0.75f)
            linePaint.strokeWidth = 1.1f + depth * 1.3f
            linePaint.alpha = if (isLive) 245 else 155
            canvas.drawPath(path, linePaint)
        }
    }
}

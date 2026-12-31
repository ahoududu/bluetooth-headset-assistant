package com.bha.assistant.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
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
import com.bha.assistant.service.AlbumColorPalette
import com.bha.assistant.service.MediaSessionRepository
import com.bha.assistant.service.NowPlayingState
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

    private fun colorsFor(
        palette: VisualizerPalette,
        albumPalette: AlbumColorPalette? = null
    ): WidgetColors = when (palette) {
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
        VisualizerPalette.RAINBOW_PRISM -> WidgetColors(
            background = 0xFF090B14.toInt(),
            grid = 0xFF252842.toInt(),
            low = 0xFFFB7185.toInt(),
            mid = 0xFF34D399.toInt(),
            high = 0xFF60A5FA.toInt(),
            cap = 0xFFFEF08A.toInt(),
            trace = 0xFFF472B6.toInt()
        )
        VisualizerPalette.ALBUM_DYNAMIC -> if (albumPalette != null) {
            WidgetColors(
                background = albumPalette.backgroundArgb,
                grid = albumPalette.gridArgb,
                low = albumPalette.lowArgb,
                mid = albumPalette.midArgb,
                high = albumPalette.highArgb,
                cap = albumPalette.peakCapArgb,
                trace = albumPalette.traceArgb
            )
        } else {
            WidgetColors(
                background = 0xFF0A111D.toInt(),
                grid = 0xFF1D2C45.toInt(),
                low = 0xFF38BDF8.toInt(),
                mid = 0xFFE879F9.toInt(),
                high = 0xFFFDE047.toInt(),
                cap = 0xFFF8FAFC.toInt(),
                trace = 0xFF67E8F9.toInt()
            )
        }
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
        instanceConfig: WidgetVisualizerInstanceConfig = WidgetVisualizerInstanceConfig(),
        nowPlaying: NowPlayingState = MediaSessionRepository.state.value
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
        val c = colorsFor(palette, nowPlaying.albumPalette)
        if (useAlpha) {
            bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
        } else {
            canvas.drawColor(c.background)
        }

        val needsFreqExtract = cleanCfg.minFreqHz > 20 ||
            cleanCfg.maxFreqHz < 20_000 ||
            kotlin.math.abs(cleanCfg.gainMultiplier - 1.0f) > 0.02f ||
            cleanCfg.barCount != bars24.size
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
            VisualizerWidgetType.OSCILLOSCOPE -> drawOscilloscope(canvas, w, h, waveform, c, isLive, cleanCfg)
            VisualizerWidgetType.LISSAJOUS_PHASE -> drawLissajous(canvas, w, h, waveform, c, isLive, cleanCfg)
            VisualizerWidgetType.SPECTROGRAM -> drawSpectrogram(canvas, w, h, spectrogramHistory, palette, c, isLive, useAlpha, cleanCfg)
            VisualizerWidgetType.VU_METER -> drawVuMeter(canvas, w, h, rmsLevel, peakLevel, peakDbfs, c, isLive, cleanCfg)
            VisualizerWidgetType.RADIAL_SPECTRUM -> drawRadial(canvas, w, h, effectiveBars, rmsLevel, c, isLive, cleanCfg)
            VisualizerWidgetType.WAVE_ENVELOPE -> drawWaveEnvelope(canvas, w, h, envelopeHistory, c, isLive, cleanCfg)
            VisualizerWidgetType.AUDIO_TELEMETRY -> drawTelemetry(canvas, w, h, snapshot, rmsLevel, peakDbfs, c, isLive)
            VisualizerWidgetType.CIRCULAR_WAVE_ORBIT -> drawCircularWaveOrbit(canvas, w, h, waveform, rmsLevel, c, isLive, cleanCfg)
            VisualizerWidgetType.PEAK_CORRELATION_METER -> drawBandCorrelation(
                canvas, w, h, effectiveBars, rmsLevel, peakDbfs, c, isLive, cleanCfg
            )
            VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM -> drawFloatingParticles(canvas, w, h, effectiveBars, effectiveCaps, c, isLive, cleanCfg)
            VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE -> drawRidgeTerrain(canvas, w, h, spectrogramHistory, c, isLive, useAlpha, cleanCfg)
            VisualizerWidgetType.RAINBOW_BRIDGE -> drawRainbowBridge(canvas, w, h, effectiveBars, effectiveCaps, rmsLevel, palette, c, isLive, cleanCfg)
            VisualizerWidgetType.NEON_GALAXY_RIBBON -> drawNeonRibbon(canvas, w, h, effectiveBars, rmsLevel, palette, c, isLive, cleanCfg)
            VisualizerWidgetType.MATRIX_DIGITAL_RAIN -> drawMatrixRain(canvas, w, h, effectiveBars, spectrogramHistory, palette, c, isLive, cleanCfg)
            VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE -> drawKaleidoscope(canvas, w, h, effectiveBars, rmsLevel, palette, c, isLive, cleanCfg)
            VisualizerWidgetType.RAINBOW_FOUNTAIN -> drawRainbowFountain(canvas, w, h, effectiveBars, spectrogramHistory, palette, c, isLive, cleanCfg)
            VisualizerWidgetType.DNA_HELIX_WAVE -> drawDnaHelix(canvas, w, h, effectiveBars, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.GALAXY_VORTEX -> drawGalaxyVortex(canvas, w, h, effectiveBars, rmsLevel, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.AURORA_CURTAIN -> drawAuroraCurtain(canvas, w, h, effectiveBars, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.HORIZON_REFLECTION -> drawHorizonReflection(canvas, w, h, effectiveBars, c, isLive, cleanCfg)
            VisualizerWidgetType.CYBER_LASER_TUNNEL -> drawCyberTunnel(canvas, w, h, effectiveBars, rmsLevel, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.MUSIC_FOUNTAIN -> drawMusicFountain(canvas, w, h, effectiveBars, spectrogramHistory, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.BEAT_FIREWORKS -> drawBeatFireworks(canvas, w, h, effectiveBars, rmsLevel, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.WATER_RIPPLE_POOL -> drawWaterRipplePool(canvas, w, h, effectiveBars, rmsLevel, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.PLASMA_ARC_FIELD -> drawPlasmaArcField(canvas, w, h, effectiveBars, rmsLevel, c, isLive, palette, cleanCfg)
            VisualizerWidgetType.AGSL_LIQUID_NEBULA,
            VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA -> drawAgslFallbackFluid(
                canvas, w, h, effectiveBars, rmsLevel, c, isLive, type == VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA
            )
            VisualizerWidgetType.CHLADNI_RESONANCE -> drawChladniResonance(canvas, w, h, effectiveBars, rmsLevel, palette, c, isLive)
            VisualizerWidgetType.SPHERE_LAT_LON_GLOBE -> drawSphereLatLonGlobe(canvas, w, h, effectiveBars, rmsLevel, palette, c, isLive)
            VisualizerWidgetType.INK_WASH_DIFFUSION -> drawInkWashDiffusion(canvas, w, h, effectiveBars, rmsLevel, c, isLive)
        }
        if (cleanCfg.showNowPlayingOverlay && nowPlaying.isActive && nowPlaying.title.isNotBlank() && h >= 80) {
            drawNowPlayingOverlay(canvas, w, h, nowPlaying, c)
        }
        return bitmap
    }

    private fun drawNowPlayingOverlay(
        canvas: Canvas,
        w: Int,
        h: Int,
        nowPlaying: NowPlayingState,
        c: WidgetColors
    ) {
        val barH = (h * 0.22f).coerceIn(20f, 30f)
        val top = h - barH
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, top - 8f, 0f, h.toFloat(),
                android.graphics.Color.TRANSPARENT, 0xCC06090F.toInt(), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, top - 8f, w.toFloat(), h.toFloat(), bgPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF1F5F9.toInt()
            textSize = (barH * 0.50f).coerceIn(10.5f, 13.5f)
            isFakeBoldText = true
        }
        val label = if (nowPlaying.artist.isNotBlank()) {
            "♪ ${nowPlaying.title} · ${nowPlaying.artist}"
        } else {
            "♪ ${nowPlaying.title}"
        }
        val maxTextW = (w - 16f).coerceAtLeast(30f)
        val clipped = android.text.TextUtils.ellipsize(
            label,
            android.text.TextPaint(textPaint),
            maxTextW,
            android.text.TextUtils.TruncateAt.END
        ).toString()
        canvas.drawText(clipped, 8f, h - 7f, textPaint)

        val prog = nowPlaying.progressFraction()
        if (nowPlaying.durationMs > 0L) {
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x44FFFFFF
            }
            canvas.drawRect(0f, h - 2.2f, w.toFloat(), h.toFloat(), trackPaint)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.trace
            }
            canvas.drawRect(0f, h - 2.2f, (w * prog).coerceIn(0f, w.toFloat()), h.toFloat(), fillPaint)
        }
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
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val midY = h / 2f
        if (cfg.showGrid) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 1.2f
                alpha = 125
            }
            canvas.drawLine(0f, midY, w.toFloat(), midY, gridPaint)
            if (h >= 84) {
                canvas.drawLine(0f, h * 0.25f, w.toFloat(), h * 0.25f, gridPaint)
                canvas.drawLine(0f, h * 0.75f, w.toFloat(), h * 0.75f, gridPaint)
                for (step in 1..3) {
                    val gx = w * (step / 4f)
                    canvas.drawLine(gx, 0f, gx, h.toFloat(), gridPaint)
                }
            }
        }

        if (waveform.size < 2) return
        val linePath = Path()
        val fillPath = Path()
        val stepX = w.toFloat() / (waveform.size - 1)
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val ampScale = h * 0.43f * gain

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
            strokeWidth = 4.5f + cfg.glowIntensity * 5.5f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) (40 + cfg.glowIntensity * 115f).toInt().coerceIn(20, 155) else 45
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) 255 else 160
        }
        canvas.drawPath(fillPath, fillPaint)
        if (cfg.glowIntensity > 0.05f) {
            canvas.drawPath(linePath, glowPaint)
        }
        canvas.drawPath(linePath, linePaint)
    }

    private fun drawLissajous(
        canvas: Canvas,
        w: Int,
        h: Int,
        waveform: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val radius = minOf(cx, cy) * 0.86f
        if (cfg.showGrid) {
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
        }

        if (waveform.size < 8) return
        val lag = (waveform.size / 12).coerceAtLeast(3)
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val path = Path()
        for (i in lag until waveform.size) {
            val px = cx + (waveform[i] * gain).coerceIn(-1f, 1f) * radius * 0.86f
            val py = cy - (waveform[i - lag] * gain).coerceIn(-1f, 1f) * radius * 0.86f
            if (i == lag) path.moveTo(px, py) else path.lineTo(px, py)
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.0f + cfg.glowIntensity * 5.0f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) (45 + cfg.glowIntensity * 110f).toInt().coerceIn(20, 155) else 50
        }
        val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeCap = Paint.Cap.ROUND
            color = c.trace
            alpha = if (isLive) 255 else 155
        }
        if (cfg.glowIntensity > 0.05f) {
            canvas.drawPath(path, glowPaint)
        }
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
        val texH = cfg.barCount.coerceIn(16, 96)
        val cols = history.size
        val pixels = IntArray(texW * texH)
        val lut = getOrBuildThermalLut(palette, c, isLive, useAlpha)
        val bgPixel = if (useAlpha) 0x00000000 else c.background
        pixels.fill(bgPixel)

        if (cols > 0) {
            val needSlice = cfg.minFreqHz > 20 || cfg.maxFreqHz < 20_000 || kotlin.math.abs(cfg.gainMultiplier - 1f) > 0.02f
            val startHistoryIdx = (cols - texW).coerceAtLeast(0)
            val visibleCols = cols - startHistoryIdx
            for (i in 0 until visibleCols) {
                val x = texW - visibleCols + i
                val rawBands = history[startHistoryIdx + i]
                if (rawBands.isEmpty()) continue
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
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val scaledRms = (rms * gain).coerceIn(0f, 1f)
        val scaledPeak = (peak * gain).coerceIn(0f, 1f)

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

            if (cfg.showGrid) {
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
            }

            val needleRad = Math.toRadians((startDeg + sweepDeg * scaledRms).toDouble())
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

            drawLedRow(canvas, 10f, h - 14f, w - 20f, 8f, scaledPeak, 20, c, isLive)
        } else {
            val rowH = ((h - 18f) / 2f).coerceIn(10f, 28f)
            drawLedRow(canvas, 8f, 6f, w - 16f, rowH, scaledRms, 18, c, isLive)
            drawLedRow(canvas, 8f, 12f + rowH, w - 16f, rowH, scaledPeak, 18, c, isLive)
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
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val step = (2.0 * Math.PI) / displayBars.size
        for (i in displayBars.indices) {
            val amp = displayBars[i].coerceIn(0.06f, 1f)
            val angle = -Math.PI / 2.0 + i * step
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            val len = (maxR - innerR) * amp
            paint.color = when {
                amp > 0.7f -> c.high
                amp > 0.4f -> c.mid
                else -> c.low
            }
            canvas.drawLine(
                cx + innerR * cosA,
                cy + innerR * sinA,
                cx + (innerR + len) * cosA,
                cy + (innerR + len) * sinA,
                paint
            )
            if (cfg.showPeakHold && amp > 0.35f) {
                val capR = (innerR + len + 2.5f).coerceAtMost(maxR * 1.02f)
                dotPaint.color = c.cap
                dotPaint.alpha = if (isLive) 220 else 120
                canvas.drawCircle(cx + capR * cosA, cy + capR * sinA, 1.5f, dotPaint)
            }
        }

        val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, innerR * 0.92f,
                intArrayOf(c.trace, c.low, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) (110 + rmsLevel * 120f).toInt().coerceIn(85, 230) else 65
        }
        canvas.drawCircle(cx, cy, innerR * 0.90f, coreGlow)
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
        val corner = cfg.cornerRadiusDp.coerceIn(0f, 12f).coerceAtMost(barW / 2f)
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val glowPaint = if (cfg.glowIntensity > 0.08f) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = c.trace
                alpha = if (isLive) (cfg.glowIntensity * 90f).toInt().coerceIn(20, 105) else 25
            }
        } else null
        val rect = RectF()
        history.forEachIndexed { idx, amp ->
            val x = w - (count - idx) * step
            if (x < 0f) return@forEachIndexed
            val normA = (amp * gain).coerceIn(0.05f, 1f)
            val halfH = (midY * 0.88f) * normA
            if (glowPaint != null && normA > 0.25f) {
                rect.set(x - 0.8f, midY - halfH - 1f, x + barW + 0.8f, midY + halfH + 1f)
                canvas.drawRoundRect(rect, corner + 0.8f, corner + 0.8f, glowPaint)
            }
            rect.set(x, midY - halfH, x + barW, midY + halfH)
            canvas.drawRoundRect(rect, corner, corner, paint)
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
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val cx = w / 2f
        val cy = h / 2f
        val maxR = minOf(cx, cy) * 0.88f
        val baseR = maxR * (0.56f + rms.coerceIn(0f, 1f) * 0.12f)
        if (cfg.showGrid) {
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = c.grid
                strokeWidth = 1.2f
                alpha = 130
            }
            canvas.drawCircle(cx, cy, baseR, gridPaint)
            canvas.drawCircle(cx, cy, maxR, gridPaint)
        }

        val n = waveform.size.coerceAtLeast(16)
        val ptX = FloatArray(n)
        val ptY = FloatArray(n)
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val ampSpan = maxR * 0.36f * gain
        for (i in 0 until n) {
            val frac = i.toDouble() / n
            val angle = -Math.PI / 2.0 + frac * 2.0 * Math.PI
            val seamBlend = sin(frac * Math.PI).toFloat()
            val sample = if (waveform.isEmpty()) 0f else waveform[i % waveform.size].coerceIn(-1f, 1f) * (0.65f + 0.35f * seamBlend)
            val r = (baseR + sample * ampSpan).coerceIn(maxR * 0.22f, maxR)
            ptX[i] = cx + (r * cos(angle)).toFloat()
            ptY[i] = cy + (r * sin(angle)).toFloat()
        }
        val path = Path()
        path.moveTo((ptX[n - 1] + ptX[0]) * 0.5f, (ptY[n - 1] + ptY[0]) * 0.5f)
        for (i in 0 until n) {
            val next = (i + 1) % n
            path.quadTo(ptX[i], ptY[i], (ptX[i] + ptX[next]) * 0.5f, (ptY[i] + ptY[next]) * 0.5f)
        }
        path.close()

        val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, (baseR * 0.90f).coerceAtLeast(1f),
                intArrayOf(c.high, c.mid, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) (75 + rms * 110f).toInt().coerceIn(55, 185) else 45
        }
        canvas.drawCircle(cx, cy, baseR * 0.90f, coreGlow)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.0f + cfg.glowIntensity * 5.0f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = c.trace
            alpha = if (isLive) (45 + cfg.glowIntensity * 110f).toInt().coerceIn(20, 155) else 45
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = c.trace
            alpha = if (isLive) 255 else 160
        }
        if (cfg.glowIntensity > 0.05f) {
            canvas.drawPath(path, glowPaint)
        }
        canvas.drawPath(path, linePaint)
    }

    private fun drawBandCorrelation(
        canvas: Canvas,
        w: Int,
        h: Int,
        focusedBars: List<Float>,
        rms: Float,
        peakDbfs: Float,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val barArr = focusedBars.toFloatArray()
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(barArr, rms, rms)
        val (peakHz, peakNote) = AudioSpectrumMonitor.detectPeakFrequencyAndNote(
            barArr,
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
        val corner = cfg.cornerRadiusDp.coerceIn(0f, rowH / 2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        for (idx in 0 until 3) {
            val y = startY + idx * (rowH + rowGap)
            paint.color = c.grid
            paint.alpha = 140
            rect.set(barLeft, y, barLeft + barTotalW, y + rowH)
            canvas.drawRoundRect(rect, corner, corner, paint)

            paint.color = rowColors[idx]
            paint.alpha = if (isLive) 240 else 150
            rect.set(barLeft, y, barLeft + barTotalW * rowVals[idx].coerceIn(0.04f, 1f), y + rowH)
            canvas.drawRoundRect(rect, corner, corner, paint)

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
        val phaseShift = (System.currentTimeMillis() / 36L % 10_000L) * 0.08f
        for (i in 0 until count) {
            val capV = displayCaps.getOrElse(i) { 0f }
            if (capV > 0.24f) {
                val baseCx = padX + i * (barW + gap) + barW * 0.5f
                val drift = sin((phaseShift + i * 0.7f).toDouble()).toFloat() * 3.5f
                val cx = (baseCx + drift).coerceIn(3f, w - 3f)
                val cy = (h - 4f - (h - 8f) * (capV + 0.08f)).coerceAtLeast(4f)
                haloPaint.color = c.cap
                haloPaint.alpha = haloAlpha
                canvas.drawCircle(cx, cy, 4.4f, haloPaint)
                canvas.drawCircle(cx, cy, 1.9f, sparkPaint)
                if (capV > 0.45f) {
                    val drift2 = cos((phaseShift * 1.3f + i * 1.1f).toDouble()).toFloat() * 5.0f
                    val cy2 = (cy - h * (0.08f + (capV - 0.4f) * 0.14f)).coerceAtLeast(3f)
                    sparkPaint.alpha = if (isLive) 175 else 85
                    canvas.drawCircle((baseCx + drift2).coerceIn(3f, w - 3f), cy2, 1.3f, sparkPaint)
                    sparkPaint.alpha = if (isLive) 235 else 120
                }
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
        if (history.isEmpty()) return
        val layers = (cfg.barCount / 10 + 5).coerceIn(6, 14)
        val histSize = history.size
        val stride = (histSize / layers).coerceAtLeast(1)
        val topOffset = h * 0.12f
        val stepY = (h * 0.74f) / layers
        val ridgeH = h * 0.36f * cfg.gainMultiplier.coerceIn(0.4f, 1.8f)
        val needSlice = cfg.minFreqHz > 20 || cfg.maxFreqHz < 20_000 || cfg.barCount != history.last().size
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            if (useAlpha) {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            } else {
                color = c.background
                alpha = 235
            }
        }
        val ridgeTintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        for (layer in 0 until layers) {
            val ageIdx = (layers - 1 - layer) * stride
            val rawFrame = history[(histSize - 1 - ageIdx).coerceIn(0, histSize - 1)]
            if (rawFrame.isEmpty()) continue
            val frame = if (needSlice) {
                AudioSpectrumMonitor.extractModuleBars(rawFrame, cfg.barCount, cfg.minFreqHz, cfg.maxFreqHz, 1.0f)
            } else {
                rawFrame
            }
            val pts = frame.size
            if (pts < 2) continue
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
            canvas.drawPath(fill, fillPaint)
            ridgeTintPaint.color = lerpColorArgb(c.low, c.high, depth)
            ridgeTintPaint.alpha = if (isLive) (16 + depth * 32f).toInt() else 12
            canvas.drawPath(fill, ridgeTintPaint)

            linePaint.color = lerpColorArgb(c.grid, if (depth > 0.7f) c.cap else c.trace, 0.25f + depth * 0.75f)
            linePaint.strokeWidth = 1.1f + depth * 1.3f
            linePaint.alpha = if (isLive) 245 else 155
            canvas.drawPath(path, linePaint)
        }
    }

    private val widgetRainbowStops = intArrayOf(
        0xFFFF3B6B.toInt(),
        0xFFFF8A2B.toInt(),
        0xFFFFDF38.toInt(),
        0xFF3CE87A.toInt(),
        0xFF28E5F5.toInt(),
        0xFF4C88FF.toInt(),
        0xFFB85CFF.toInt()
    )

    private fun sampleWidgetRainbowArgb(t: Float): Int {
        val clamped = t.coerceIn(0f, 1f)
        val scaled = clamped * (widgetRainbowStops.size - 1)
        val idx = scaled.toInt().coerceIn(0, widgetRainbowStops.lastIndex - 1)
        val frac = (scaled - idx).coerceIn(0f, 1f)
        return lerpColorArgb(widgetRainbowStops[idx], widgetRainbowStops[idx + 1], frac)
    }

    private fun drawRainbowBridge(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        caps: List<Float>,
        rms: Float,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val cx = w * 0.5f
        val horizonY = h * 0.74f
        val maxArchR = minOf(w * 0.45f, horizonY * 0.90f).coerceAtLeast(18f)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val useRainbow = palette == VisualizerPalette.RAINBOW_PRISM
        if (cfg.showGrid) {
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.0f
                color = c.grid
                alpha = 115
            }
            val gr = maxArchR * 0.62f
            canvas.drawArc(cx - gr, horizonY - gr, cx + gr, horizonY + gr, 180f, 180f, false, gridPaint)
            canvas.drawLine(0f, horizonY, w.toFloat(), horizonY, gridPaint)
        }
        val count = cfg.barCount.coerceIn(16, 64)
        val resampled = AudioSpectrumMonitor.resampleBars(bars, count)
        val resampledCaps = AudioSpectrumMonitor.resampleBars(caps, count)

        val archSamples = 32
        val ribbonStroke = (maxArchR * 0.055f).coerceIn(1.5f, 4.5f)
        val archPath = Path()
        val reflPath = Path()
        for (b in widgetRainbowStops.indices) {
            val bandFrac = b / (widgetRainbowStops.size - 1f)
            val baseR = maxArchR * (0.42f + (1f - bandFrac) * 0.40f)
            val col = if (useRainbow) {
                widgetRainbowStops[b]
            } else {
                lerpColorArgb(widgetRainbowStops[b], c.trace, 0.25f)
            }
            archPath.reset()
            reflPath.reset()
            for (s in 0..archSamples) {
                val u = s / archSamples.toFloat()
                val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                val amp = resampled[bin].coerceIn(0.02f, 1f)
                val r = baseR + amp * maxArchR * (0.14f + 0.08f * (1f - bandFrac))
                val a = Math.PI * (1.0 - u.toDouble())
                val px = cx + (r * cos(a)).toFloat()
                val py = horizonY - (r * sin(a)).toFloat()
                val ry = horizonY + (r * sin(a)).toFloat() * 0.26f
                if (s == 0) {
                    archPath.moveTo(px, py)
                    reflPath.moveTo(px, ry)
                } else {
                    archPath.lineTo(px, py)
                    reflPath.lineTo(px, ry)
                }
            }
            linePaint.color = col
            linePaint.strokeWidth = ribbonStroke
            linePaint.alpha = if (isLive) 210 else 130
            canvas.drawPath(archPath, linePaint)
            linePaint.strokeWidth = ribbonStroke * 0.8f
            linePaint.alpha = if (isLive) 65 else 35
            canvas.drawPath(reflPath, linePaint)
        }

        val innerR = maxArchR * 0.34f
        val maxBeam = maxArchR * 0.62f
        val beamW = ((Math.PI.toFloat() * innerR) / count * 0.6f).coerceIn(1.2f, 3.8f)
        linePaint.strokeWidth = beamW
        for (i in 0 until count) {
            val u = (i + 0.5f) / count.toFloat()
            val a = Math.PI * (1.0 - u.toDouble())
            val cosA = cos(a).toFloat()
            val sinA = sin(a).toFloat()
            val amp = resampled[i].coerceIn(0.03f, 1f)
            val endR = innerR + amp * maxBeam
            linePaint.color = if (useRainbow) sampleWidgetRainbowArgb(u) else lerpColorArgb(c.low, c.high, u)
            linePaint.alpha = if (isLive) 240 else 150
            canvas.drawLine(
                cx + innerR * cosA,
                horizonY - innerR * sinA,
                cx + endR * cosA,
                horizonY - endR * sinA,
                linePaint
            )
            if (cfg.showPeakHold && i < resampledCaps.size) {
                val capR = (innerR + resampledCaps[i].coerceIn(0.05f, 1f) * maxBeam + 2f).coerceAtMost(maxArchR * 1.04f)
                dotPaint.color = 0xFFFFFFFF.toInt()
                dotPaint.alpha = if (isLive) 235 else 130
                canvas.drawCircle(cx + capR * cosA, horizonY - capR * sinA, (beamW * 0.52f).coerceIn(1.2f, 2.4f), dotPaint)
            }
        }

        val pulseW = w * (0.28f + rms.coerceIn(0f, 1f) * 0.55f)
        linePaint.color = c.cap
        linePaint.strokeWidth = 2.0f
        linePaint.alpha = if (isLive) 190 else 100
        canvas.drawLine(cx - pulseW * 0.5f, horizonY, cx + pulseW * 0.5f, horizonY, linePaint)
    }

    private fun drawNeonRibbon(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val count = bars.size.coerceAtLeast(8)
        val centerY = h * 0.5f
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val layers = (cfg.barCount / 16 + 2).coerceIn(3, 7)
        val samples = cfg.barCount.coerceIn(20, 72)
        val phaseShift = (System.currentTimeMillis() / 22L % 10_000L) * 0.04f
        val linePath = Path()
        val fillPath = Path()

        for (layer in 0 until layers) {
            val frac = layer / (layers - 1f).coerceAtLeast(1f)
            val col = if (palette == VisualizerPalette.RAINBOW_PRISM) {
                sampleWidgetRainbowArgb(frac)
            } else {
                if (frac < 0.5f) lerpColorArgb(c.low, c.mid, frac * 2f) else lerpColorArgb(c.mid, c.high, (frac - 0.5f) * 2f)
            }
            val yOff = (frac - 0.5f) * h * 0.22f
            val ampMax = h * (0.18f + rms.coerceIn(0f, 1f) * 0.26f)
            linePath.reset()
            fillPath.reset()
            fillPath.moveTo(0f, centerY + yOff)
            var px = 0f
            var py = centerY + yOff
            for (s in 0..samples) {
                val u = s / samples.toFloat()
                val x = u * w
                val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                val env = sin(Math.PI * u.toDouble()).toFloat()
                val wave = sin((u * 6.28318f * (2f + layer * 0.8f) + phaseShift + layer * 1.1f).toDouble()).toFloat()
                val y = centerY + yOff + wave * ampMax * (0.35f + bars[bin] * 0.95f) * env
                if (s == 0) {
                    linePath.moveTo(x, y)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.quadTo(px, py, (px + x) * 0.5f, (py + y) * 0.5f)
                    fillPath.quadTo(px, py, (px + x) * 0.5f, (py + y) * 0.5f)
                }
                px = x
                py = y
            }
            linePath.lineTo(w.toFloat(), centerY + yOff)
            fillPath.lineTo(w.toFloat(), centerY + yOff)
            fillPath.close()

            fillPaint.color = col
            fillPaint.alpha = if (isLive) 48 else 26
            canvas.drawPath(fillPath, fillPaint)

            linePaint.color = col
            linePaint.strokeWidth = 2.0f + cfg.glowIntensity * 1.5f
            linePaint.alpha = if (isLive) 235 else 145
            canvas.drawPath(linePath, linePaint)
        }
    }

    private fun drawMatrixRain(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        history: List<List<Float>>,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val cols = cfg.barCount.coerceIn(16, 80)
        val resampled = AudioSpectrumMonitor.resampleBars(bars, cols)
        val gap = cfg.barGapDp.coerceIn(0.8f, 4f)
        val colW = ((w - gap * (cols - 1)) / cols).coerceAtLeast(2f)
        val cellH = (colW * 0.85f).coerceIn(2.5f, 7f)
        val cellStep = cellH + 2f
        val rows = (h / cellStep).toInt().coerceAtLeast(5)
        val cellCorner = cfg.cornerRadiusDp.coerceIn(0f, 4f).coerceAtMost(cellH / 2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        val timeStep = (System.currentTimeMillis() / 42L % 10_000L).toInt()
        val histSize = history.size
        if (cfg.showGrid) {
            val gridPaint = Paint().apply {
                color = c.grid
                strokeWidth = 0.8f
                alpha = 90
            }
            for (s in 1..3) {
                val gy = h * (s / 4f)
                canvas.drawLine(0f, gy, w.toFloat(), gy, gridPaint)
            }
        }

        for (i in 0 until cols) {
            val amp = resampled[i].coerceIn(0.02f, 1f)
            val histBoost = if (histSize > 0) {
                history[(histSize - 1 - (i % histSize)).coerceIn(0, histSize - 1)].getOrElse(i % 24) { 0f }
            } else 0f
            val speedFactor = 1 + ((amp + histBoost) * 1.6f).toInt()
            val headRow = ((timeStep * speedFactor + i * 7) % (rows + 8))
            val trailLen = (4 + (amp * 10f).toInt()).coerceIn(3, rows)
            val x = i * (colW + gap)
            val baseCol = if (palette == VisualizerPalette.RAINBOW_PRISM) {
                sampleWidgetRainbowArgb(i / (cols - 1f).coerceAtLeast(1f))
            } else {
                when {
                    amp > 0.7f -> c.high
                    amp > 0.4f -> c.mid
                    else -> c.trace
                }
            }

            paint.color = baseCol
            paint.alpha = if (isLive) (55 + (amp * 90f).toInt()).coerceIn(40, 145) else 40
            val baseH = h * amp * 0.25f
            rect.set(x, h - baseH, x + colW, h.toFloat())
            canvas.drawRoundRect(rect, cellCorner, cellCorner, paint)

            for (t in 0 until trailLen) {
                val rIdx = headRow - t
                if (rIdx !in 0 until rows) continue
                val y = rIdx * cellStep
                paint.color = if (t == 0) c.cap else baseCol
                val alphaRatio = (1f - t / trailLen.toFloat())
                paint.alpha = if (t == 0) {
                    if (isLive) 240 else 140
                } else {
                    ((alphaRatio * (110 + amp * 130f)).toInt()).coerceIn(18, 235)
                }
                rect.set(x, y, x + colW, y + cellH)
                canvas.drawRoundRect(rect, cellCorner, cellCorner, paint)
            }
        }
    }

    private fun drawKaleidoscope(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val count = bars.size.coerceAtLeast(8)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = minOf(cx, cy) * 0.88f
        val symmetry = (cfg.barCount / 12 + 4).coerceIn(5, 12)
        val sectorSteps = (cfg.barCount / 6).coerceIn(6, 14)
        val totalPts = symmetry * sectorSteps
        val rot = (System.currentTimeMillis() / 30L % 10_000L) * 0.015f
        val outerPath = Path()
        val innerPath = Path()

        for (idx in 0 until totalPts) {
            val sStep = idx % sectorSteps
            val half = sectorSteps / 2
            val mIdx = if (sStep <= half) sStep else sectorSteps - sStep
            val bin = ((mIdx / half.toFloat()) * (count - 1)).toInt().coerceIn(0, count - 1)
            val amp = bars[bin].coerceIn(0.04f, 1f)
            val angle = rot + idx * ((2.0 * Math.PI) / totalPts)
            val rOut = maxR * (0.34f + rms.coerceIn(0f, 1f) * 0.14f + amp * 0.50f)
            val px = cx + rOut * cos(angle).toFloat()
            val py = cy + rOut * sin(angle).toFloat()
            if (idx == 0) outerPath.moveTo(px, py) else outerPath.lineTo(px, py)

            val inA = -rot * 1.4f + idx * ((2.0 * Math.PI) / totalPts)
            val rIn = maxR * (0.16f + amp * 0.30f)
            val ix = cx + rIn * cos(inA).toFloat()
            val iy = cy + rIn * sin(inA).toFloat()
            if (idx == 0) innerPath.moveTo(ix, iy) else innerPath.lineTo(ix, iy)
        }
        outerPath.close()
        innerPath.close()

        val huePhase = ((System.currentTimeMillis() / 24L % 360L) / 360f)
        val mainColor = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(huePhase) else c.trace
        val innerColor = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb((huePhase + 0.45f) % 1f) else c.high

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fillPaint.color = mainColor
        fillPaint.alpha = if (isLive) 55 else 30
        canvas.drawPath(outerPath, fillPaint)
        strokePaint.color = mainColor
        strokePaint.strokeWidth = 2.0f + cfg.glowIntensity
        strokePaint.alpha = if (isLive) 235 else 145
        canvas.drawPath(outerPath, strokePaint)

        fillPaint.color = innerColor
        fillPaint.alpha = if (isLive) 70 else 35
        canvas.drawPath(innerPath, fillPaint)
        strokePaint.color = c.cap
        strokePaint.strokeWidth = 1.4f
        strokePaint.alpha = if (isLive) 220 else 125
        canvas.drawPath(innerPath, strokePaint)
    }

    private val fountainLedColors = intArrayOf(
        0xFFFF3366.toInt(),
        0xFFFF8C24.toInt(),
        0xFFFFE135.toInt(),
        0xFF2AE876.toInt(),
        0xFF1FE6F2.toInt(),
        0xFF4285FF.toInt(),
        0xFFB45CFF.toInt()
    )

    private fun drawRainbowFountain(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        history: List<List<Float>>,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val streams = fountainLedColors.size
        val samples = cfg.barCount.coerceIn(24, 96)
        val histTotal = history.size
        val useRainbow = palette == VisualizerPalette.RAINBOW_PRISM
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val gravity = 0.94f
        val baseStroke = (minOf(w, h) * 0.011f + cfg.cornerRadiusDp.coerceIn(0f, 6f) * 0.14f).coerceIn(1.2f, 2.8f)
        val bandPath = Path()

        val originGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.03f, h * 0.96f, (minOf(w, h) * 0.16f).coerceAtLeast(1f),
                intArrayOf(0xCCFFFFFF.toInt(), c.trace, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.4f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 210 else 110
        }
        canvas.drawCircle(w * 0.03f, h * 0.96f, (minOf(w, h) * 0.16f).coerceAtLeast(1f), originGlow)

        for (b in 0 until streams) {
            val bandFrac = b / (streams - 1f)
            val col = if (useRainbow) {
                fountainLedColors[b]
            } else {
                if (bandFrac < 0.5f) lerpColorArgb(c.high, c.mid, bandFrac * 2f)
                else lerpColorArgb(c.mid, c.low, (bandFrac - 0.5f) * 2f)
            }
            bandPath.reset()
            var hasPrev = false
            var prevX = 0f
            var prevY = 0f

            for (step in 0 until samples) {
                val ageFrac = step / (samples - 1f).coerceAtLeast(1f)
                val tSec = ageFrac * 1.65f
                val histIdx = if (histTotal > 0) {
                    (histTotal - 1 - (ageFrac * (histTotal - 1)).toInt()).coerceIn(0, histTotal - 1)
                } else -1
                val frame = if (histIdx >= 0) history[histIdx] else bars
                val fSize = frame.size.coerceAtLeast(1)
                val bStart = (b * fSize) / streams
                val bEnd = (((b + 1) * fSize) / streams).coerceAtLeast(bStart + 1).coerceAtMost(fSize)
                var eSum = 0f
                for (k in bStart until bEnd) eSum += frame[k]
                val e = ((eSum / (bEnd - bStart)) * gain).coerceIn(0f, 1.3f)

                val x0 = 0.022f + b * 0.006f
                val y0 = 0.965f - (1f - bandFrac) * 0.010f
                val vx = 0.49f + bandFrac * 0.17f + e * 0.08f
                val vy = -((1.00f - bandFrac * 0.30f) + e * (0.48f - bandFrac * 0.15f))

                val xNorm = x0 + vx * tSec
                var yNorm = y0 + vy * tSec + 0.5f * gravity * tSec * tSec
                if (yNorm < 0.045f) {
                    yNorm = 0.045f + (0.045f - yNorm) * 0.28f
                }
                if (xNorm !in -0.02f..1.03f || yNorm !in 0.0f..1.05f) continue

                val px = xNorm * w
                val py = yNorm * h
                if (!hasPrev) {
                    bandPath.moveTo(px, py)
                    hasPrev = true
                } else {
                    bandPath.quadTo(prevX, prevY, (prevX + px) * 0.5f, (prevY + py) * 0.5f)
                }
                prevX = px
                prevY = py

                if (e > 0.20f && step % 3 == 0) {
                    val dAlpha = ((1f - ageFrac * 0.65f) * if (isLive) 215f else 120f).toInt().coerceIn(25, 220)
                    dotPaint.color = col
                    dotPaint.alpha = dAlpha
                    canvas.drawCircle(px, py, baseStroke * 0.68f, dotPaint)
                }
                if (cfg.showPeakHold && e > 0.44f && step % 6 == 0) {
                    sparkPaint.alpha = ((1f - ageFrac * 0.7f) * if (isLive) 195f else 95f).toInt().coerceIn(20, 205)
                    canvas.drawCircle(px + baseStroke * 1.1f, py - baseStroke * 0.9f, baseStroke * 0.58f, sparkPaint)
                }
            }

            if (cfg.glowIntensity > 0.06f) {
                linePaint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, col, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP)
                linePaint.strokeWidth = baseStroke * 2.8f
                linePaint.alpha = if (isLive) (cfg.glowIntensity * 95f).toInt().coerceIn(20, 100) else 25
                canvas.drawPath(bandPath, linePaint)
            }
            linePaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), 0f,
                intArrayOf(col, col, lerpColorArgb(col, c.background, 0.78f)),
                floatArrayOf(0f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            linePaint.strokeWidth = baseStroke
            linePaint.alpha = if (isLive) 235 else 140
            canvas.drawPath(bandPath, linePaint)

            linePaint.shader = null
            linePaint.color = c.cap
            linePaint.strokeWidth = (baseStroke * 0.40f).coerceAtLeast(0.7f)
            linePaint.alpha = if (isLive) 85 else 42
            canvas.drawPath(bandPath, linePaint)
        }
    }

    private fun drawDnaHelix(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val count = bars.size.coerceAtLeast(8)
        val cy = h * 0.5f
        val samples = 44
        val phase = (System.currentTimeMillis() / 24L % 10_000L) * 0.06f
        val pathA = Path()
        val pathB = Path()
        val rungPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val xs = FloatArray(samples + 1)
        val yas = FloatArray(samples + 1)
        val ybs = FloatArray(samples + 1)
        val amps = FloatArray(samples + 1)

        for (i in 0..samples) {
            val u = i / samples.toFloat()
            val x = u * w
            val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
            val amp = bars[bin].coerceIn(0.03f, 1f)
            val angle = u * 6.28318f * 2.5f - phase
            val off = sin(angle.toDouble()).toFloat() * (0.28f + amp * 0.72f) * h * 0.38f
            xs[i] = x
            yas[i] = cy + off
            ybs[i] = cy - off
            amps[i] = amp
            if (i == 0) {
                pathA.moveTo(x, yas[i])
                pathB.moveTo(x, ybs[i])
            } else {
                val mx = (xs[i - 1] + x) * 0.5f
                pathA.quadTo(xs[i - 1], yas[i - 1], mx, (yas[i - 1] + yas[i]) * 0.5f)
                pathB.quadTo(xs[i - 1], ybs[i - 1], mx, (ybs[i - 1] + ybs[i]) * 0.5f)
            }
        }
        linePaint.strokeWidth = 2.0f + cfg.glowIntensity
        linePaint.color = c.low
        linePaint.alpha = if (isLive) 185 else 110
        canvas.drawPath(pathB, linePaint)

        for (i in 3 until samples step 3) {
            val u = i / samples.toFloat()
            val col = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(u) else lerpColorArgb(c.low, c.high, u)
            rungPaint.color = col
            rungPaint.strokeWidth = 1.1f + amps[i]
            rungPaint.alpha = if (isLive) 140 else 80
            canvas.drawLine(xs[i], yas[i], xs[i], ybs[i], rungPaint)
            dotPaint.color = col
            dotPaint.alpha = if (isLive) 225 else 135
            canvas.drawCircle(xs[i], yas[i], 1.8f + amps[i] * 1.4f, dotPaint)
            dotPaint.color = c.cap
            canvas.drawCircle(xs[i], ybs[i], 1.6f + amps[i] * 1.2f, dotPaint)
        }
        linePaint.strokeWidth = 2.2f + cfg.glowIntensity
        linePaint.color = c.high
        linePaint.alpha = if (isLive) 245 else 150
        canvas.drawPath(pathA, linePaint)
    }

    private fun drawGalaxyVortex(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val count = bars.size.coerceAtLeast(8)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = minOf(cx, cy) * 0.90f
        val coreR = maxR * (0.14f + rms.coerceIn(0f, 1f) * 0.12f)
        val rot = (System.currentTimeMillis() / 32L % 10_000L) * 0.03f
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = c.mid
            strokeWidth = 2.2f + rms * 1.6f
            alpha = if (isLive) 95 else 45
        }
        val ringRect = RectF(cx - coreR * 2.3f, cy - coreR * 0.68f, cx + coreR * 2.3f, cy + coreR * 0.68f)
        canvas.drawOval(ringRect, ringPaint)

        val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, coreR * 2.8f,
                intArrayOf(c.cap, c.high, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) 210 else 110
        }
        canvas.drawCircle(cx, cy, coreR * 2.8f, coreGlow)

        val armPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f + cfg.glowIntensity
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val arms = (cfg.barCount / 18 + 2).coerceIn(3, 7)
        val armSteps = (cfg.barCount * 0.65f).toInt().coerceIn(16, 56)
        val armPath = Path()
        for (arm in 0 until arms) {
            val baseA = rot + arm * (6.28318f / arms)
            val col = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(arm / arms.toFloat()) else lerpColorArgb(c.low, c.high, arm / (arms - 1f).coerceAtLeast(1f))
            armPath.reset()
            for (s in 0 until armSteps) {
                val u = s / (armSteps - 1f).coerceAtLeast(1f)
                val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                val amp = bars[bin].coerceIn(0.02f, 1f)
                val r = coreR + u * (maxR - coreR) * (0.76f + amp * 0.25f)
                val a = baseA + u * 3.1f
                val px = cx + r * cos(a.toDouble()).toFloat()
                val py = cy + r * sin(a.toDouble()).toFloat() * 0.88f
                if (s == 0) armPath.moveTo(px, py) else armPath.lineTo(px, py)
                if (s % 2 == 0) {
                    dotPaint.color = if (amp > 0.55f) c.cap else col
                    dotPaint.alpha = if (isLive) ((1f - u * 0.6f) * 220f).toInt().coerceIn(30, 225) else 100
                    canvas.drawCircle(px, py, 1.4f + amp * 1.4f, dotPaint)
                }
            }
            armPaint.color = col
            armPaint.alpha = if (isLive) 195 else 115
            canvas.drawPath(armPath, armPaint)
        }
        dotPaint.color = 0xFF03050C.toInt()
        dotPaint.alpha = 255
        canvas.drawCircle(cx, cy, coreR * 0.74f, dotPaint)
        ringPaint.color = c.cap
        ringPaint.strokeWidth = 1.4f
        ringPaint.alpha = if (isLive) 225 else 130
        canvas.drawCircle(cx, cy, coreR * 0.78f, ringPaint)
    }

    private fun drawAuroraCurtain(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val ribbons = cfg.barCount.coerceIn(22, 48)
        val resampled = AudioSpectrumMonitor.resampleBars(bars, ribbons)
        val colW = w.toFloat() / ribbons
        val t = (System.currentTimeMillis() / 36L % 10_000L) * 0.04f
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        for (s in 0 until 14) {
            val sx = ((s * 73 + 19) % 100) / 100f * w
            val sy = ((s * 41 + 7) % 45) / 100f * h
            starPaint.alpha = if (isLive) (55 + kotlin.math.abs(sin((t + s).toDouble())).toFloat() * 145f).toInt() else 60
            canvas.drawCircle(sx, sy, 1.0f, starPaint)
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        val edgePath = Path()
        var px = 0f
        var py = h * 0.82f
        for (i in 0 until ribbons) {
            val u = i / (ribbons - 1f)
            val amp = resampled[i].coerceIn(0.03f, 1f)
            val by = (h * 0.84f + sin((u * 8f + t).toDouble()).toFloat() * h * 0.06f - amp * h * 0.14f).coerceIn(h * 0.30f, h * 0.94f)
            val ty = (by - h * (0.28f + amp * 0.56f)).coerceAtLeast(2f)
            val x = i * colW + colW * 0.5f
            val col = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(u) else lerpColorArgb(c.low, c.high, u)
            linePaint.shader = LinearGradient(x, ty, x, by, android.graphics.Color.TRANSPARENT, col, Shader.TileMode.CLAMP)
            linePaint.strokeWidth = (colW * 1.35f).coerceAtLeast(2.4f)
            linePaint.alpha = if (isLive) (85 + amp * 130f).toInt().coerceIn(45, 220) else 75
            canvas.drawLine(x, ty, x, by, linePaint)
            if (i == 0) edgePath.moveTo(x, by) else edgePath.quadTo(px, py, (px + x) * 0.5f, (py + by) * 0.5f)
            px = x
            py = by
        }
        linePaint.shader = null
        linePaint.style = Paint.Style.STROKE
        linePaint.color = c.cap
        linePaint.strokeWidth = 1.6f
        linePaint.alpha = if (isLive) 220 else 115
        canvas.drawPath(edgePath, linePaint)
    }

    private fun drawHorizonReflection(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        c: WidgetColors,
        isLive: Boolean,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        if (bars.isEmpty()) return
        val resampled = if (bars.size < 12) AudioSpectrumMonitor.resampleBars(bars, 16) else bars
        val count = resampled.size
        val horizonY = h * 0.62f
        val upSpan = horizonY * 0.86f
        val lowSpan = (h - horizonY) * 0.84f
        val stepX = w.toFloat() / (count - 1).coerceAtLeast(1)
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            alpha = if (isLive) 125 else 60
        }
        for (s in 0 until 12) {
            canvas.drawCircle(((s * 67 + 23) % 100) / 100f * w, ((s * 37 + 11) % 44) / 100f * horizonY, 0.9f, starPaint)
        }
        val upLine = Path()
        val upFill = Path()
        val dnFill = Path()
        upFill.moveTo(0f, horizonY)
        dnFill.moveTo(0f, horizonY)
        var px = 0f
        var pyu = horizonY - resampled[0].coerceIn(0.02f, 1f) * upSpan
        var pyd = horizonY + resampled[0].coerceIn(0.02f, 1f) * lowSpan * 0.6f
        upLine.moveTo(px, pyu)
        upFill.lineTo(px, pyu)
        dnFill.lineTo(px, pyd)
        for (i in 1 until count) {
            val x = i * stepX
            val amp = resampled[i].coerceIn(0.02f, 1f)
            val yu = horizonY - amp * upSpan
            val yd = horizonY + amp * lowSpan * 0.62f
            val mx = (px + x) * 0.5f
            upLine.quadTo(px, pyu, mx, (pyu + yu) * 0.5f)
            upFill.quadTo(px, pyu, mx, (pyu + yu) * 0.5f)
            dnFill.quadTo(px, pyd, mx, (pyd + yd) * 0.5f)
            px = x
            pyu = yu
            pyd = yd
        }
        upLine.lineTo(w.toFloat(), pyu)
        upFill.lineTo(w.toFloat(), pyu)
        upFill.lineTo(w.toFloat(), horizonY)
        upFill.close()
        dnFill.lineTo(w.toFloat(), pyd)
        dnFill.lineTo(w.toFloat(), horizonY)
        dnFill.close()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 4f, 0f, horizonY, c.high, c.low, Shader.TileMode.CLAMP)
            alpha = if (isLive) 150 else 85
        }
        canvas.drawPath(upFill, fillPaint)
        fillPaint.shader = LinearGradient(0f, horizonY, 0f, h.toFloat(), c.low, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP)
        fillPaint.alpha = if (isLive) 105 else 55
        canvas.drawPath(dnFill, fillPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = c.cap
            strokeWidth = 1.7f + cfg.glowIntensity * 0.6f
            alpha = if (isLive) 240 else 140
        }
        canvas.drawPath(upLine, linePaint)
        linePaint.strokeWidth = 1.0f
        linePaint.alpha = if (isLive) 155 else 80
        canvas.drawLine(0f, horizonY, w.toFloat(), horizonY, linePaint)
    }

    private fun drawCyberTunnel(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val count = bars.size.coerceAtLeast(1)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = minOf(cx, cy) * 1.15f
        val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, maxR * 0.34f,
                intArrayOf(0xCCFFFFFF.toInt(), c.high, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = if (isLive) (125 + rms * 100f).toInt().coerceIn(90, 230) else 75
        }
        canvas.drawCircle(cx, cy, maxR * 0.34f, coreGlow)

        val rings = (cfg.barCount / 6 + 4).coerceIn(6, 18)
        val sides = when {
            cfg.barCount <= 24 -> 6
            cfg.barCount <= 64 -> 8
            else -> 12
        }
        val phase = ((System.currentTimeMillis() / 36L) % 10_000L) * (0.015f + rms * 0.02f)
        val dBase = phase % 1f
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        val ringPath = Path()
        for (r in 0 until rings) {
            val z = ((r + dBase) / rings.toFloat()).coerceIn(0.05f, 1f)
            val amp = if (bars.isEmpty()) 0.1f else bars[((r * count) / rings).coerceIn(0, bars.lastIndex)].coerceIn(0.02f, 1f)
            val radius = maxR * z * z * (0.88f + amp * 0.22f)
            val twist = phase * 0.35f + (1f - z) * 0.5f
            ringPath.reset()
            for (s in 0 until sides) {
                val a = twist + s * (6.28318f / sides)
                val px = cx + radius * cos(a.toDouble()).toFloat()
                val py = cy + radius * sin(a.toDouble()).toFloat()
                if (s == 0) ringPath.moveTo(px, py) else ringPath.lineTo(px, py)
            }
            ringPath.close()
            strokePaint.color = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(z) else lerpColorArgb(c.low, c.high, z)
            strokePaint.strokeWidth = 0.9f + z * 1.7f + cfg.glowIntensity * 0.5f
            strokePaint.alpha = if (isLive) (z * (135 + amp * 115f)).toInt().coerceIn(30, 245) else 85
            canvas.drawPath(ringPath, strokePaint)
        }
    }

    private fun drawMusicFountain(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        history: List<List<Float>>,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val nozzles = (cfg.barCount / 6).coerceIn(5, 15)
        val waterYNorm = 0.82f
        val waterY = h * waterYNorm
        val poolDepth = h - waterY
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        val phase = (System.currentTimeMillis() / 36L % 10_000L) * 0.045f
        val densityWidthScale = (9f / nozzles.toFloat()).coerceIn(0.55f, 1.35f)
        val lineScale = (0.85f + cfg.cornerRadiusDp.coerceIn(0f, 8f) * 0.06f).coerceIn(0.8f, 1.4f)
        val glowFactor = cfg.glowIntensity.coerceIn(0f, 1f)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val sprayPath = Path()
        val splashPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. 暗夜景观水池底部渐变
        fillPaint.shader = LinearGradient(
            0f, waterY, 0f, h.toFloat(),
            c.low, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        fillPaint.alpha = if (isLive) 62 else 34
        canvas.drawRect(0f, waterY, w.toFloat(), h.toFloat(), fillPaint)
        fillPaint.shader = null

        val mid = (nozzles - 1) * 0.5f
        val histLast = history.lastOrNull() ?: bars
        val wind = (sin((phase * 0.34f).toDouble()).toFloat() * 0.68f +
            sin((phase * 0.83f + 1.15f).toDouble()).toFloat() * 0.32f).coerceIn(-1f, 1f)
        val windSign = if (wind >= 0f) 1f else -1f
        val windMag = kotlin.math.abs(wind)

        for (n in 0 until nozzles) {
            val u = n / (nozzles - 1f)
            val dist = kotlin.math.abs(n - nozzles / 2) / (nozzles / 2f)
            val centerScale = 1.15f - dist * 0.36f
            val baseX = w * (0.09f + u * 0.82f)
            val fSize = histLast.size.coerceAtLeast(1)
            val bin = ((1f - dist) * (fSize - 1) * 0.36f + dist * (fSize - 1) * 0.82f).toInt().coerceIn(0, fSize - 1)
            val amp = ((bars.getOrElse(bin) { 0.1f } * 0.72f + histLast.getOrElse(bin) { 0.1f } * 0.28f) * gain).coerceIn(0.06f, 1.25f)

            val hPx = (waterY * (0.18f + amp * 0.68f * centerScale)).coerceIn(h * 0.10f, waterY * 0.90f)
            val d = (n - mid) / mid
            val sweep = sin((phase * 0.55f).toDouble()).toFloat() * 0.060f - 0.010f
            val tilt = d * sweep + sin((phase * 0.92f + kotlin.math.abs(d) * 1.4f).toDouble()).toFloat() * 0.014f * d
            val windLeanPx = wind * hPx * 0.15f
            val apexX = (baseX + tilt * hPx * 1.20f + windLeanPx * 0.38f).coerceIn(6f, w - 6f)
            val apexY = (waterY - hPx).coerceAtLeast(4f)
            val col = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(u) else lerpColorArgb(c.low, c.high, 1f - dist)

            // 2a. 贴水面的柔和喷口微光（无垂直实心光柱/光锥）
            val glowR = (9f + amp * 8f) * densityWidthScale
            fillPaint.shader = RadialGradient(
                baseX, waterY + 1f, glowR,
                intArrayOf(lerpColorArgb(col, 0xFFFFFFFF.toInt(), 0.45f), col, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            fillPaint.alpha = if (isLive) (72 + (glowFactor * 64f).toInt()).coerceIn(48, 150) else 45
            canvas.drawOval(baseX - glowR, waterY - glowR * 0.34f, baseX + glowR, waterY + glowR * 0.34f, fillPaint)
            fillPaint.shader = null

            // 2b. 多股收束细长通透上冲水丝 + 随风偏斜摇曳水帘（忽左忽右）
            val strandCount = 7
            for (s in 0 until strandCount) {
                val sf = (s - (strandCount - 1) * 0.5f) / ((strandCount - 1) * 0.5f) // -1..+1
                val sway = sin((phase * 2.3f + n * 1.1f + s * 0.9f).toDouble()).toFloat() * (1.6f + amp * 1.8f)
                val heightVar = (0.72f + (1f - kotlin.math.abs(sf)) * 0.28f) * hPx
                val topX = (baseX + (apexX - baseX) * (heightVar / hPx) + sf * (2.1f + amp * 2.8f) * densityWidthScale + windLeanPx * 0.48f + sway * 0.35f)
                    .coerceIn(4f, w - 4f)
                val topY = (waterY - heightVar).coerceAtLeast(3f)
                val ctrlX = baseX + (topX - baseX) * 0.42f + sway * 0.45f
                val ctrlY = waterY - heightVar * 0.54f

                sprayPath.reset()
                sprayPath.moveTo(baseX + sf * 1.1f * densityWidthScale, waterY)
                sprayPath.quadTo(ctrlX, ctrlY, topX, topY)
                strokePaint.color = lerpColorArgb(col, 0xFFFFFFFF.toInt(), if (kotlin.math.abs(sf) < 0.35f) 0.52f else 0.36f)
                strokePaint.strokeWidth = (1.15f * densityWidthScale * lineScale).coerceIn(0.7f, 1.8f)
                strokePaint.alpha = if (isLive) (95 - kotlin.math.abs(sf) * 35f).toInt().coerceIn(42, 125) else 55
                canvas.drawPath(sprayPath, strokePaint)
            }

            // 2c. 随风向单侧偏重飘落的收束水花微雾与大水珠（一边水多一边水少，完整自由落回水面）
            val dropletCount = if (isLive) 20 else 12
            val curtainSpread = (w * 0.036f + amp * w * 0.018f) * densityWidthScale
            for (dIdx in 0 until dropletCount) {
                val uDrop = ((phase * 0.26f + n * 0.31f + dIdx / dropletCount.toFloat()) % 1.0f)
                val side = if (windMag > 0.16f && (dIdx % 4) != 0) windSign else if ((dIdx and 1) == 0) 1f else -1f
                val sideBias = if (side == windSign) (1.05f + windMag * 0.45f) else (0.52f - windMag * 0.20f).coerceAtLeast(0.25f)
                val flutter = sin((phase * 2.1f + dIdx * 1.7f + n).toDouble()).toFloat() * 1.8f
                val px: Float
                val py: Float
                if (uDrop < 0.44f) {
                    // 上冲分散水珠（随高度微微向顺风侧倾斜）
                    val riseT = uDrop / 0.44f
                    val easeRise = 1f - (1f - riseT) * (1f - riseT)
                    px = baseX + (apexX - baseX) * easeRise + side * easeRise * curtainSpread * 0.24f * sideBias + windLeanPx * easeRise * 0.45f + flutter * 0.45f
                    py = waterY - hPx * easeRise
                } else {
                    // 顶冠被风吹偏并自由落体直达水面（绝不半路截断）
                    val fallT = (uDrop - 0.44f) / 0.56f
                    val fallQuad = fallT * fallT
                    px = apexX + side * curtainSpread * (0.24f + fallT * 0.85f) * sideBias + windLeanPx * (0.45f + fallT * 0.75f) + flutter
                    py = apexY + hPx * fallQuad
                }
                if (px in 2f..(w - 2f) && py in 2f..waterY) {
                    val isNearCrest = uDrop in 0.35f..0.60f
                    val isCoalescedBead = (dIdx % 5 == 0) && uDrop in 0.34f..0.92f
                    if (isCoalescedBead) {
                        val dropR = (1.85f + (dIdx % 3) * 0.40f) * lineScale
                        val hlX = px - dropR * 0.28f
                        val hlY = py - dropR * 0.28f
                        fillPaint.shader = RadialGradient(
                            hlX, hlY, dropR * 1.15f,
                            intArrayOf(lerpColorArgb(col, 0xFFFFFFFF.toInt(), 0.72f), lerpColorArgb(col, 0xFFFFFFFF.toInt(), 0.22f), col),
                            floatArrayOf(0f, 0.55f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        fillPaint.alpha = if (isLive) 225 else 125
                        canvas.drawCircle(px, py, dropR, fillPaint)
                        fillPaint.shader = null
                        splashPaint.color = 0xFFFFFFFF.toInt()
                        splashPaint.alpha = if (isLive) 235 else 135
                        canvas.drawCircle(hlX, hlY, (dropR * 0.34f).coerceAtLeast(0.75f), splashPaint)
                    } else {
                        splashPaint.color = lerpColorArgb(col, 0xFFFFFFFF.toInt(), if (isNearCrest) 0.48f else 0.32f)
                        splashPaint.alpha = if (isLive) (if (isNearCrest) 145 else 165) else 85
                        val dr = (if (isNearCrest) 1.05f else 0.90f) * lineScale
                        canvas.drawCircle(px, py, dr, splashPaint)
                    }
                }
            }

            // 2d. 飘落回水面激起的碎水花与涟漪 + 水面以下轻晃碎波倒影
            if (cfg.showPeakHold) {
                for (side in -1..1 step 2) {
                    val landX = (apexX + side * curtainSpread).coerceIn(4f, w - 4f)
                    splashPaint.color = 0xFFFFFFFF.toInt()
                    splashPaint.alpha = if (isLive) 140 else 70
                    canvas.drawCircle(landX, waterY - 1.5f, 1.3f * lineScale, splashPaint)
                    strokePaint.color = lerpColorArgb(col, 0xFFFFFFFF.toInt(), 0.45f)
                    strokePaint.strokeWidth = 0.9f
                    strokePaint.alpha = if (isLive) 115 else 55
                    canvas.drawOval(landX - 6f, waterY - 1.8f, landX + 6f, waterY + 1.8f, strokePaint)
                }
            }

            val maxRefl = minOf(poolDepth * 0.85f, hPx * 0.24f)
            val waveShift = sin((phase * 2.8f + n * 1.1f).toDouble()).toFloat() * 3.0f
            for (rStep in 1..3) {
                val rf = rStep / 3f
                val ry = waterY + maxRefl * rf
                val rx = baseX + waveShift * rf
                val halfSpan = (3.5f + amp * 2.2f) * (1.05f - rf * 0.45f) * densityWidthScale
                strokePaint.color = lerpColorArgb(col, 0xFFFFFFFF.toInt(), 0.35f)
                strokePaint.strokeWidth = 1.2f
                strokePaint.alpha = if (isLive) (68 * (1f - rf * 0.65f)).toInt().coerceIn(14, 68) else 25
                canvas.drawLine(rx - halfSpan, ry, rx + halfSpan, ry, strokePaint)
            }
        }

        // 3. 池面基准高光线
        strokePaint.color = c.trace
        strokePaint.strokeWidth = 1.2f
        strokePaint.alpha = 155
        canvas.drawLine(0f, waterY, w.toFloat(), waterY, strokePaint)
    }

    private fun drawBeatFireworks(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val phase = ((System.currentTimeMillis() / 900L) % 100L).toInt()
        val burstProgress = ((System.currentTimeMillis() % 900L) / 900f)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val floorY = h * 0.90f
        linePaint.color = c.grid
        linePaint.strokeWidth = 1.0f
        linePaint.alpha = 135
        canvas.drawLine(0f, floorY, w.toFloat(), floorY, linePaint)

        for (b in 0 until 2) {
            val cx = w * (0.28f + ((phase + b * 37) % 44) / 100f)
            val cy = h * (0.26f + ((phase * 3 + b * 23) % 34) / 100f)
            val maxR = minOf(w, h) * (0.30f + rms.coerceIn(0f, 1f) * 0.28f) * burstProgress
            val burstHue = ((phase + b * 43) % 100) / 100f
            val baseCol = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(burstHue) else c.high

            if (burstProgress < 0.35f) {
                val flashAlpha = ((1f - burstProgress / 0.35f) * 165f).toInt().coerceIn(20, 175)
                dotPaint.shader = RadialGradient(
                    cx, cy, (maxR * 0.65f).coerceAtLeast(10f),
                    intArrayOf(0xFFFFFFFF.toInt(), baseCol, android.graphics.Color.TRANSPARENT),
                    floatArrayOf(0f, 0.4f, 1f),
                    Shader.TileMode.CLAMP
                )
                dotPaint.alpha = if (isLive) flashAlpha else flashAlpha / 2
                canvas.drawCircle(cx, cy, (maxR * 0.65f).coerceAtLeast(10f), dotPaint)
                dotPaint.shader = null
            }

            val rays = (cfg.barCount * 0.55f).toInt().coerceIn(12, 52)
            for (r in 0 until rays) {
                val a = (r.toFloat() / rays) * 6.28318f + b * 0.45f
                val amp = if (bars.isEmpty()) 0.25f else bars[r % bars.size].coerceIn(0.12f, 1f)
                val layerScale = if (r % 2 == 0) 1f else 0.62f
                val rad = maxR * (0.68f + amp * 0.42f) * layerScale
                val gravDrop = burstProgress * burstProgress * h * 0.14f
                val px = cx + rad * cos(a.toDouble()).toFloat()
                val py = cy + rad * sin(a.toDouble()).toFloat() + gravDrop
                val sx = cx + rad * 0.42f * cos(a.toDouble()).toFloat()
                val sy = cy + rad * 0.42f * sin(a.toDouble()).toFloat() + gravDrop * 0.35f
                val col = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(r / rays.toFloat()) else lerpColorArgb(c.mid, c.high, (r % 4) / 3f)
                val alpha = if (isLive) ((1f - burstProgress * 0.72f) * 230f).toInt().coerceIn(28, 235) else 105

                linePaint.color = col
                linePaint.strokeWidth = 1.4f
                linePaint.alpha = alpha
                canvas.drawLine(sx, sy, px, py, linePaint)
                dotPaint.color = lerpColorArgb(col, 0xFFFFFFFF.toInt(), 0.55f)
                dotPaint.alpha = alpha
                canvas.drawCircle(px, py, 1.55f + cfg.glowIntensity * 0.55f, dotPaint)
            }
        }
    }

    private fun drawWaterRipplePool(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val maxR = minOf(w, h) * 0.68f
        val basePhase = ((System.currentTimeMillis() / 32L) % 10_000L) * 0.02f
        val ringCount = (cfg.barCount / 10 + 3).coerceIn(4, 12)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val gain = cfg.gainMultiplier.coerceIn(0.4f, 2.2f)
        if (cfg.showGrid) {
            strokePaint.color = c.grid
            strokePaint.strokeWidth = 0.8f
            strokePaint.alpha = 85
            canvas.drawLine(0f, h * 0.5f, w.toFloat(), h * 0.5f, strokePaint)
            canvas.drawLine(w * 0.5f, 0f, w * 0.5f, h.toFloat(), strokePaint)
        }
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(bars.toFloatArray(), rms, rms)
        val bandCentersX = floatArrayOf(w * 0.50f, w * 0.28f, w * 0.72f)
        val bandCentersY = floatArrayOf(h * 0.50f, h * 0.44f, h * 0.56f)
        val bandEnergies = floatArrayOf(lowE, midE, highE)
        for (ring in 0 until ringCount) {
            val b = ring % 3
            val z = ((ring / ringCount.toFloat()) + (basePhase % 1f)) % 1f
            val e = (bandEnergies[b] * gain).coerceIn(0.15f, 1.25f)
            val rad = z * maxR * (0.72f + e * 0.35f)
            val col = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(z) else when (b) {
                0 -> c.low
                1 -> c.mid
                else -> c.high
            }
            val alpha = if (isLive) ((1f - z) * (120 + e * 120f)).toInt().coerceIn(25, 240) else 85
            strokePaint.color = col
            strokePaint.strokeWidth = 1.1f + (1f - z) * 1.4f * e + cfg.glowIntensity * 0.8f
            strokePaint.alpha = alpha
            canvas.drawCircle(bandCentersX[b], bandCentersY[b], rad, strokePaint)
            if (rad > 12f) {
                strokePaint.strokeWidth = 0.8f
                strokePaint.alpha = (alpha * 0.45f).toInt()
                canvas.drawCircle(bandCentersX[b], bandCentersY[b], rad * 0.72f, strokePaint)
            }
        }
    }

    private fun drawPlasmaArcField(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean,
        palette: VisualizerPalette,
        cfg: WidgetVisualizerInstanceConfig
    ) {
        val lx = w * 0.08f
        val rx = w * 0.92f
        val cy = h * 0.5f
        val nodeR = 6f + rms * 5f
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (ex in listOf(lx, rx)) {
            glowPaint.shader = RadialGradient(
                ex, cy, nodeR * 2.2f,
                intArrayOf(0xEEFFFFFF.toInt(), c.trace, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            glowPaint.alpha = if (isLive) 235 else 130
            canvas.drawCircle(ex, cy, nodeR * 2.2f, glowPaint)
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = Path()
        val clock = (System.currentTimeMillis() / 55L).toInt()
        val arcCount = (cfg.barCount / 16 + 2).coerceIn(3, 7)
        val segCount = cfg.barCount.coerceIn(14, 48)
        for (aIdx in 0 until arcCount) {
            path.reset()
            path.moveTo(lx, cy)
            for (s in 1 until segCount) {
                val u = s / segCount.toFloat()
                val amp = if (bars.isEmpty()) 0.1f else bars[(u * (bars.size - 1)).toInt().coerceIn(0, bars.lastIndex)]
                val env = sin(Math.PI * u.toDouble()).toFloat()
                val hash = sin((s * 17.3 + aIdx * 31.7 + clock * 2.1)) * cos((s * 7.1 - clock * 1.4))
                val px = lx + (rx - lx) * u
                val py = cy + ((aIdx - (arcCount - 1) * 0.5f) * h * (0.48f / arcCount) + hash.toFloat() * h * (0.14f + amp * 0.34f)) * env
                path.lineTo(px, py)
            }
            path.lineTo(rx, cy)
            linePaint.color = if (palette == VisualizerPalette.RAINBOW_PRISM) sampleWidgetRainbowArgb(aIdx / (arcCount - 1f).coerceAtLeast(1f)) else if (aIdx == arcCount / 2) c.high else c.low
            linePaint.strokeWidth = (if (aIdx == arcCount / 2) 2.0f else 1.4f) + cfg.glowIntensity * 0.7f
            linePaint.alpha = if (isLive) (175 + rms * 75f).toInt().coerceIn(110, 250) else 120
            canvas.drawPath(path, linePaint)
            if (aIdx == arcCount / 2) {
                linePaint.color = 0xFFFFFFFF.toInt()
                linePaint.strokeWidth = 0.8f
                linePaint.alpha = if (isLive) 185 else 90
                canvas.drawPath(path, linePaint)
            }
        }
    }

    private fun drawAgslFallbackFluid(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean,
        holographic: Boolean
    ) {
        val t = ((System.currentTimeMillis() / 36L) % 10_000L) * 0.045f
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(bars.toFloatArray(), rms, rms)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = minOf(w, h) * (0.48f + lowE * 0.30f)
        val cx1 = w * (0.5f + 0.20f * cos((t * (if (holographic) 1.2f else 0.8f)).toDouble()).toFloat())
        val cy1 = h * (0.5f + 0.16f * sin((t * 0.9f).toDouble()).toFloat())
        paint.shader = RadialGradient(
            cx1, cy1, r.coerceAtLeast(16f),
            intArrayOf(if (holographic) c.mid else c.low, c.mid, android.graphics.Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.alpha = if (isLive) 200 else 120
        canvas.drawCircle(cx1, cy1, r.coerceAtLeast(16f), paint)

        val cx2 = w * (0.5f - 0.20f * sin((t * 1.1f).toDouble()).toFloat())
        val cy2 = h * (0.5f - 0.14f * cos((t * 0.7f).toDouble()).toFloat())
        paint.shader = RadialGradient(
            cx2, cy2, (r * 0.85f).coerceAtLeast(14f),
            intArrayOf(c.high, c.trace, android.graphics.Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.alpha = if (isLive) (140 + (highE * 90f).toInt()).coerceIn(90, 235) else 95
        canvas.drawCircle(cx2, cy2, (r * 0.85f).coerceAtLeast(14f), paint)
    }

    private fun drawChladniResonance(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val t = ((System.currentTimeMillis() / 36L) % 10_000L) * 0.03f
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(bars.toFloatArray(), rms, rms)
        val nMode = (2 + (lowE * 4.5f).toInt()).coerceIn(2, 6)
        val mMode = (3 + (midE * 5.0f).toInt()).coerceIn(3, 8)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val scaleR = minOf(w, h) * 0.44f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val useRainbow = palette == VisualizerPalette.RAINBOW_PRISM
        val pi = kotlin.math.PI.toFloat()

        // 在网格上求解近似零振幅线以点描克拉尼沙粒图案（无状态确定性可完美支持 Widget 与 MP4 导出）
        val steps = 22
        for (ix in -steps..steps step 2) {
            for (iy in -steps..steps step 2) {
                val ux = ix.toFloat() / steps
                val uy = iy.toFloat() / steps
                val valF = cos((nMode * pi * ux + t * 0.25f).toDouble()).toFloat() *
                    cos((mMode * pi * uy).toDouble()).toFloat() -
                    cos((mMode * pi * ux).toDouble()).toFloat() *
                    cos((nMode * pi * uy + t * 0.25f).toDouble()).toFloat()
                if (kotlin.math.abs(valF) < 0.26f) {
                    val radial = kotlin.math.sqrt(ux * ux + uy * uy).coerceIn(0f, 1.4f) / 1.4f
                    paint.color = if (useRainbow) {
                        android.graphics.Color.HSVToColor(floatArrayOf((radial * 280f + t * 40f) % 360f, 0.85f, 0.98f))
                    } else {
                        when {
                            radial < 0.35f -> c.low
                            radial < 0.72f -> c.mid
                            else -> c.high
                        }
                    }
                    paint.alpha = if (isLive) ((1f - kotlin.math.abs(valF) / 0.26f) * 230).toInt().coerceIn(80, 245) else 110
                    val dotR = (1.6f + highE * 1.8f) * (minOf(w, h) / 240f).coerceIn(0.8f, 1.8f)
                    canvas.drawCircle(cx + ux * scaleR, cy + uy * scaleR, dotR, paint)
                }
            }
        }
    }

    private fun drawSphereLatLonGlobe(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        palette: VisualizerPalette,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val t = ((System.currentTimeMillis() / 36L) % 10_000L) * 0.035f
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(bars.toFloatArray(), rms, rms)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val baseR = minOf(w, h) * (0.33f + lowE * 0.07f)
        val cosY = cos(t.toDouble()).toFloat()
        val sinY = sin(t.toDouble()).toFloat()
        val tiltX = 0.35f
        val cosX = cos(tiltX.toDouble()).toFloat()
        val sinX = sin(tiltX.toDouble()).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (minOf(w, h) / 140f).coerceIn(1.2f, 2.8f)
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val useRainbow = palette == VisualizerPalette.RAINBOW_PRISM
        val latCount = 8
        val lonCount = 18

        for (lat in 1 until latCount) {
            val phi = (lat.toFloat() / latCount) * kotlin.math.PI.toFloat() - (kotlin.math.PI.toFloat() * 0.5f)
            val cosPhi = cos(phi.toDouble()).toFloat()
            val sinPhi = sin(phi.toDouble()).toFloat()
            val eLat = bars[(lat * 2).coerceIn(0, bars.lastIndex)]
            paint.color = if (useRainbow) {
                android.graphics.Color.HSVToColor(floatArrayOf((lat * 42f + t * 50f) % 360f, 0.85f, 0.96f))
            } else {
                when {
                    eLat > 0.6f -> c.high
                    eLat > 0.3f -> c.mid
                    else -> c.low
                }
            }
            var prevX = 0f
            var prevY = 0f
            var hasPrev = false
            for (lon in 0..lonCount) {
                val theta = (lon.toFloat() / lonCount) * (kotlin.math.PI.toFloat() * 2f)
                val bIdx = (lon * 2 + lat * 3) % bars.size.coerceAtLeast(1)
                val rL = baseR * (1f + bars[bIdx] * 0.32f)
                val x0 = rL * cosPhi * cos(theta.toDouble()).toFloat()
                val y0 = rL * sinPhi
                val z0 = rL * cosPhi * sin(theta.toDouble()).toFloat()
                val xr = x0 * cosY + z0 * sinY
                val zr = -x0 * sinY + z0 * cosY
                val yr = y0 * cosX - zr * sinX
                val zf = y0 * sinX + zr * cosX
                val persp = 1f / (1f - zf / (baseR * 3.8f)).coerceAtLeast(0.45f)
                val sx = cx + xr * persp
                val sy = cy + yr * persp
                val a = if (isLive) ((zf / baseR + 1.15f) / 2.3f * 230).toInt().coerceIn(45, 240) else 100
                paint.alpha = a
                if (hasPrev) canvas.drawLine(prevX, prevY, sx, sy, paint)
                if (lon < lonCount && zf > -baseR * 0.2f) {
                    dotPaint.color = c.cap
                    dotPaint.alpha = a
                    canvas.drawCircle(sx, sy, 1.5f + bars[bIdx] * 2.2f + midE * 0.6f, dotPaint)
                }
                prevX = sx
                prevY = sy
                hasPrev = true
            }
        }
    }

    private fun drawInkWashDiffusion(
        canvas: Canvas,
        w: Int,
        h: Int,
        bars: List<Float>,
        rms: Float,
        c: WidgetColors,
        isLive: Boolean
    ) {
        val t = ((System.currentTimeMillis() / 36L) % 10_000L) * 0.03f
        val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(bars.toFloatArray(), rms, rms)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        val layers = 5
        val steps = 30
        for (layer in 0 until layers) {
            val depth = layer.toFloat() / (layers - 1)
            val baseY = h * (0.34f + depth * 0.36f)
            val amp = h * (0.14f + (1f - depth) * 0.10f) * (0.45f + (if (layer % 2 == 0) lowE else midE) * 0.85f)
            val baseColor = when (layer) {
                0 -> c.high
                1 -> c.mid
                2 -> c.low
                3 -> android.graphics.Color.parseColor("#1E293B")
                else -> c.background
            }
            path.reset()
            path.moveTo(0f, h.toFloat())
            for (s in 0..steps) {
                val u = s.toFloat() / steps
                val x = u * w
                val bIdx = (u * (bars.size - 1)).toInt().coerceIn(0, bars.lastIndex)
                val w1 = sin((u * 5.5f + t * (0.5f + depth * 0.35f) + layer * 1.4f).toDouble()).toFloat()
                val y = (baseY - amp * (0.4f + bars[bIdx] * 0.75f) + w1 * h * 0.032f).coerceIn(h * 0.08f, h * 0.88f)
                path.lineTo(x, y)
            }
            path.lineTo(w.toFloat(), h.toFloat())
            path.close()
            fillPaint.color = baseColor
            fillPaint.alpha = when (layer) {
                0 -> if (isLive) 75 else 45
                1 -> if (isLive) 95 else 55
                2 -> if (isLive) 125 else 75
                3 -> 175
                else -> 230
            }
            canvas.drawPath(path, fillPaint)
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.cap }
        for (k in 0 until 26) {
            val u = ((k * 0.173f + t * 0.025f * (0.6f + (k % 3) * 0.3f)) % 1f + 1f) % 1f
            val bIdx = (u * (bars.size - 1)).toInt().coerceIn(0, bars.lastIndex)
            val sx = u * w
            val sy = h * (0.16f + ((k * 0.317f) % 0.62f)) - bars[bIdx] * h * 0.08f
            dotPaint.alpha = if (isLive) (90 + (highE * 130f).toInt()).coerceIn(60, 240) else 80
            canvas.drawCircle(sx, sy.coerceIn(4f, h - 4f), 1.4f + (k % 3) * 0.7f, dotPaint)
        }
    }
}

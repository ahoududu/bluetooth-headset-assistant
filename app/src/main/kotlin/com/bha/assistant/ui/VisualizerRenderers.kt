package com.bha.assistant.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.pow
import kotlin.math.roundToInt
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.VisualizerCardTheme
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerRenderStyle
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.ui.theme.MonoMetricStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class VisualizerPaletteColors(
    val background: Color,
    val grid: Color,
    val low: Color,
    val mid: Color,
    val high: Color,
    val peakCap: Color,
    val trace: Color
)

/**
 * 频谱工作台 90/120 FPS 原位实时渲染运行时状态：
 * - drawTick 仅在 Canvas DrawScope 内部读取，高频更新时零 Compose 重组；
 * - telemetryTick 以约 6Hz 节流刷新数值文本；
 * - 所有数组/环形队列均预先分配并在原位覆写，避免每帧产生 GC 抖动。
 */
@Stable
class StudioVisualizerRuntime {
    var drawTick by mutableLongStateOf(0L)
    var telemetryTick by mutableLongStateOf(0L)

    val baseSmoothBars = FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) { 0.02f }
    val smoothedWave = FloatArray(192)

    val historyCapacity = 240
    private val historyRing = Array(historyCapacity) { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    private var historyHead = 0
    var historySize = 0
        private set

    val envelopeCapacity = 160
    private val envelopeRing = FloatArray(envelopeCapacity)
    private var envelopeHead = 0
    var envelopeSize = 0
        private set

    var smoothedRms: Float = 0f
    var peakLevel: Float = 0f
    var peakDbfs: Float = -60f
    var waveformLen: Int = 192

    private val perModBars = HashMap<String, FloatArray>()
    private val perModCaps = HashMap<String, FloatArray>()
    private val perModVel = HashMap<String, FloatArray>()

    fun retainActiveModuleIds(activeIds: Set<String>) {
        perModBars.keys.retainAll(activeIds)
        perModCaps.keys.retainAll(activeIds)
        perModVel.keys.retainAll(activeIds)
    }

    fun barsArrayFor(moduleId: String): FloatArray =
        perModBars.getOrPut(moduleId) { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) { 0.02f } }

    fun capsArrayFor(moduleId: String): FloatArray =
        perModCaps.getOrPut(moduleId) { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) { 0.03f } }

    fun velocityArrayFor(moduleId: String): FloatArray =
        perModVel.getOrPut(moduleId) { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }

    fun pushHistoryFrame(sourceBars: FloatArray, peak: Float) {
        val writeIdx = if (historySize < historyCapacity) {
            val slot = (historyHead + historySize) % historyCapacity
            historySize++
            slot
        } else {
            val slot = historyHead
            historyHead = (historyHead + 1) % historyCapacity
            slot
        }
        val dest = historyRing[writeIdx]
        val copyLen = minOf(dest.size, sourceBars.size)
        System.arraycopy(sourceBars, 0, dest, 0, copyLen)
        if (copyLen < dest.size) dest.fill(0f, copyLen, dest.size)

        val envSlot = if (envelopeSize < envelopeCapacity) {
            val slot = (envelopeHead + envelopeSize) % envelopeCapacity
            envelopeSize++
            slot
        } else {
            val slot = envelopeHead
            envelopeHead = (envelopeHead + 1) % envelopeCapacity
            slot
        }
        envelopeRing[envSlot] = peak
    }

    fun historyFrameAt(index: Int): FloatArray =
        historyRing[(historyHead + index) % historyCapacity]

    fun envelopeAt(index: Int): Float =
        envelopeRing[(envelopeHead + index) % envelopeCapacity]
}

private class CanvasBrushCache {
    private var lastWidth = -1f
    private var lastHeight = -1f
    private var lastColors: VisualizerPaletteColors? = null
    private var barBrush: Brush? = null
    private var areaBrush: Brush? = null
    private var mirrorBrush: Brush? = null
    private var oscFillBrush: Brush? = null
    private var envBrush: Brush? = null

    private fun ensureValid(w: Float, h: Float, c: VisualizerPaletteColors) {
        if (w != lastWidth || h != lastHeight || c != lastColors) {
            lastWidth = w
            lastHeight = h
            lastColors = c
            barBrush = null
            areaBrush = null
            mirrorBrush = null
            oscFillBrush = null
            envBrush = null
        }
    }

    fun verticalBarBrush(w: Float, h: Float, c: VisualizerPaletteColors): Brush {
        ensureValid(w, h, c)
        return barBrush ?: Brush.verticalGradient(
            0f to c.high,
            0.48f to c.mid,
            1f to c.low
        ).also { barBrush = it }
    }

    fun curveAreaBrush(w: Float, h: Float, c: VisualizerPaletteColors): Brush {
        ensureValid(w, h, c)
        return areaBrush ?: Brush.verticalGradient(
            0f to c.high.copy(alpha = 0.55f),
            0.5f to c.mid.copy(alpha = 0.35f),
            1f to c.low.copy(alpha = 0.14f)
        ).also { areaBrush = it }
    }

    fun mirrorWaveBrush(w: Float, h: Float, c: VisualizerPaletteColors): Brush {
        ensureValid(w, h, c)
        return mirrorBrush ?: Brush.verticalGradient(
            0f to c.high,
            0.35f to c.mid,
            0.5f to c.low,
            0.65f to c.mid,
            1f to c.high
        ).also { mirrorBrush = it }
    }

    fun oscFillBrush(w: Float, h: Float, c: VisualizerPaletteColors): Brush {
        ensureValid(w, h, c)
        return oscFillBrush ?: Brush.verticalGradient(
            0f to c.trace.copy(alpha = 0.28f),
            0.5f to c.low.copy(alpha = 0.08f),
            1f to c.trace.copy(alpha = 0.28f)
        ).also { oscFillBrush = it }
    }

    fun envelopeBrush(w: Float, h: Float, c: VisualizerPaletteColors): Brush {
        ensureValid(w, h, c)
        return envBrush ?: Brush.verticalGradient(
            0f to c.high,
            0.5f to c.low,
            1f to c.high
        ).also { envBrush = it }
    }
}

fun resolveVisualizerPalette(
    palette: VisualizerPalette,
    cardTheme: VisualizerCardTheme = VisualizerCardTheme.DARK_SLATE
): VisualizerPaletteColors {
    val bgOverride = when (cardTheme) {
        VisualizerCardTheme.OLED_BLACK -> Color(0xFF050709)
        VisualizerCardTheme.DARK_SLATE -> null
        VisualizerCardTheme.CHARCOAL_MATTE -> Color(0xFF1A1D21)
        VisualizerCardTheme.GLASS_NAVY -> Color(0xFF0A1424)
    }
    val base = when (palette) {
        VisualizerPalette.FOOBAR_CLASSIC -> VisualizerPaletteColors(
            background = Color(0xFF0E1418),
            grid = Color(0xFF23323B),
            low = Color(0xFF22C55E),
            mid = Color(0xFFF59E0B),
            high = Color(0xFFEF4444),
            peakCap = Color(0xFFFDE68A),
            trace = Color(0xFF4ADE80)
        )
        VisualizerPalette.CYBER_CYAN -> VisualizerPaletteColors(
            background = Color(0xFF0B1622),
            grid = Color(0xFF1A3147),
            low = Color(0xFF0284C7),
            mid = Color(0xFF22D3EE),
            high = Color(0xFF2DD4BF),
            peakCap = Color(0xFFE0F2FE),
            trace = Color(0xFF38BDF8)
        )
        VisualizerPalette.THERMAL_FIRE -> VisualizerPaletteColors(
            background = Color(0xFF140D1A),
            grid = Color(0xFF301E3D),
            low = Color(0xFF7E22CE),
            mid = Color(0xFFEC4899),
            high = Color(0xFFFACC15),
            peakCap = Color(0xFFFEF08A),
            trace = Color(0xFFF472B6)
        )
        VisualizerPalette.STUDIO_MONO -> VisualizerPaletteColors(
            background = Color(0xFF121417),
            grid = Color(0xFF2A2E35),
            low = Color(0xFF64748B),
            mid = Color(0xFFCBD5E1),
            high = Color(0xFFF8FAFC),
            peakCap = Color(0xFF38BDF8),
            trace = Color(0xFFE2E8F0)
        )
        VisualizerPalette.NEON_VIOLET -> VisualizerPaletteColors(
            background = Color(0xFF100B1C),
            grid = Color(0xFF2B1D47),
            low = Color(0xFF7C3AED),
            mid = Color(0xFFE879F9),
            high = Color(0xFF38BDF8),
            peakCap = Color(0xFFFDE047),
            trace = Color(0xFFF472B6)
        )
        VisualizerPalette.EMERALD_MATRIX -> VisualizerPaletteColors(
            background = Color(0xFF06130D),
            grid = Color(0xFF133625),
            low = Color(0xFF059669),
            mid = Color(0xFF10B981),
            high = Color(0xFF6EE7B7),
            peakCap = Color(0xFFECFEFF),
            trace = Color(0xFF34D399)
        )
        VisualizerPalette.SUNSET_GOLD -> VisualizerPaletteColors(
            background = Color(0xFF170E0A),
            grid = Color(0xFF3A2318),
            low = Color(0xFFEA580C),
            mid = Color(0xFFF59E0B),
            high = Color(0xFFFDE047),
            peakCap = Color(0xFFFFFBEB),
            trace = Color(0xFFFB923C)
        )
        VisualizerPalette.AURORA_ICE -> VisualizerPaletteColors(
            background = Color(0xFF07131B),
            grid = Color(0xFF163547),
            low = Color(0xFF0369A1),
            mid = Color(0xFF38BDF8),
            high = Color(0xFFA78BFA),
            peakCap = Color(0xFFF0FDFA),
            trace = Color(0xFF67E8F9)
        )
        VisualizerPalette.RAINBOW_PRISM -> VisualizerPaletteColors(
            background = Color(0xFF090B14),
            grid = Color(0xFF252842),
            low = Color(0xFFFB7185),
            mid = Color(0xFF34D399),
            high = Color(0xFF60A5FA),
            peakCap = Color(0xFFFEF08A),
            trace = Color(0xFFF472B6)
        )
    }
    return if (bgOverride != null) base.copy(background = bgOverride) else base
}

@Composable
fun VisualizerModuleContent(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    snapshot: BluetoothAudioSnapshot
) {
    val colors = remember(config.palette, config.cardTheme) {
        resolveVisualizerPalette(config.palette, config.cardTheme)
    }

    when (config.type) {
        VisualizerWidgetType.SPECTRUM_PEAK -> SpectrumPeakCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.MUSICAL_SPECTRUM -> MusicalSpectrumCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.MIRROR_WAVE_BARS -> MirrorWaveBarsCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.OSCILLOSCOPE -> OscilloscopeCanvas(
            modifier = modifier,
            runtime = runtime,
            colors = colors,
            gainMultiplier = config.gainMultiplier,
            lineWidthDp = config.lineWidthDp,
            glowIntensity = config.glowIntensity,
            showGrid = config.showGrid,
            showFill = config.renderStyle != VisualizerRenderStyle.BARS_LED
        )
        VisualizerWidgetType.LISSAJOUS_PHASE -> LissajousPhaseCanvas(
            modifier = modifier,
            runtime = runtime,
            colors = colors,
            gainMultiplier = config.gainMultiplier,
            lineWidthDp = config.lineWidthDp,
            glowIntensity = config.glowIntensity,
            showGrid = config.showGrid,
            showLabels = config.showLabels
        )
        VisualizerWidgetType.SPECTROGRAM -> SpectrogramCanvas(
            modifier = modifier,
            runtime = runtime,
            bandCount = config.barCount,
            minFreqHz = config.minFreqHz,
            maxFreqHz = config.maxFreqHz,
            gainMultiplier = config.gainMultiplier,
            verticalWaterfall = config.verticalWaterfall,
            colors = colors,
            showGrid = config.showGrid
        )
        VisualizerWidgetType.VU_METER -> AnalogVuMeterCanvas(
            modifier = modifier,
            runtime = runtime,
            gainMultiplier = config.gainMultiplier,
            ledBarOnly = config.renderStyle == VisualizerRenderStyle.BARS_LED,
            colors = colors
        )
        VisualizerWidgetType.RADIAL_SPECTRUM -> RadialSpectrumCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            symmetric = config.renderStyle == VisualizerRenderStyle.MIRROR_SYMMETRIC,
            colors = colors,
            showGrid = config.showGrid
        )
        VisualizerWidgetType.WAVE_ENVELOPE -> WaveEnvelopeCanvas(
            modifier = modifier,
            runtime = runtime,
            gainMultiplier = config.gainMultiplier,
            colors = colors,
            showGrid = config.showGrid,
            showLabels = config.showLabels
        )
        VisualizerWidgetType.AUDIO_TELEMETRY -> AudioTelemetryModuleView(
            modifier = modifier,
            snapshot = snapshot,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.CIRCULAR_WAVE_ORBIT -> CircularWaveOrbitCanvas(
            modifier = modifier,
            runtime = runtime,
            gainMultiplier = config.gainMultiplier,
            lineWidthDp = config.lineWidthDp,
            glowIntensity = config.glowIntensity,
            colors = colors,
            showGrid = config.showGrid,
            showLabels = config.showLabels
        )
        VisualizerWidgetType.PEAK_CORRELATION_METER -> PeakCorrelationMeterCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM -> FloatingParticleSpectrumCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE -> RidgeTerrainSpectrumCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.RAINBOW_BRIDGE -> RainbowBridgeCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.NEON_GALAXY_RIBBON -> NeonGalaxyRibbonCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.MATRIX_DIGITAL_RAIN -> MatrixDigitalRainCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE -> SymmetricKaleidoscopeCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.RAINBOW_FOUNTAIN -> RainbowFountainCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.DNA_HELIX_WAVE -> DnaHelixWaveCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.GALAXY_VORTEX -> GalaxyVortexCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.AURORA_CURTAIN -> AuroraCurtainCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.HORIZON_REFLECTION -> HorizonReflectionCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.CYBER_LASER_TUNNEL -> CyberLaserTunnelCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.MUSIC_FOUNTAIN -> MusicFountainCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.BEAT_FIREWORKS -> BeatFireworksCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.WATER_RIPPLE_POOL -> WaterRipplePoolCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.PLASMA_ARC_FIELD -> PlasmaArcFieldCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
    }
}

@Composable
fun SpectrumPeakCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val linePath = remember { Path() }
    val fillPath = remember { Path() }
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val capsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val brushCache = remember { CanvasBrushCache() }
    val density = LocalDensity.current
    val curveStroke = remember(density) {
        Stroke(width = with(density) { 2.2.dp.toPx() }, cap = StrokeCap.Round)
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                runtime.drawTick
                val modBars48 = runtime.barsArrayFor(config.id)
                val modCaps48 = runtime.capsArrayFor(config.id)
                val count = AudioSpectrumMonitor.extractModuleBarsInto(
                    modBars48, barsScratch, config.barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(1)
                AudioSpectrumMonitor.extractModuleBarsInto(
                    modCaps48, capsScratch, count, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                )

                if (config.showGrid) {
                    val gridStroke = 1.dp.toPx()
                    for (step in 1..3) {
                        val y = size.height * (step / 4f)
                        drawLine(
                            color = colors.grid,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = gridStroke
                        )
                    }
                }

                val gap = config.barGapDp.coerceIn(0.5f, 8f).dp.toPx()
                    .coerceAtMost(size.width / (count * 2.4f))
                val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.2f)
                val barCornerPx = config.cornerRadiusDp.coerceIn(0f, 12f).dp.toPx().coerceAtMost(barWidth / 2f)
                val barBrush = brushCache.verticalBarBrush(size.width, size.height, colors)

                when (config.renderStyle) {
                    VisualizerRenderStyle.CURVE_AREA -> {
                        if (count >= 2) {
                            linePath.reset()
                            fillPath.reset()
                            val stepX = size.width / (count - 1)
                            val y0 = size.height * (1f - barsScratch[0].coerceIn(0.02f, 1f))
                            linePath.moveTo(0f, y0)
                            fillPath.moveTo(0f, size.height)
                            fillPath.lineTo(0f, y0)
                            var prevX = 0f
                            var prevY = y0
                            for (i in 1 until count) {
                                val currX = i * stepX
                                val currY = size.height * (1f - barsScratch[i].coerceIn(0.02f, 1f))
                                val midX = (prevX + currX) * 0.5f
                                val midY = (prevY + currY) * 0.5f
                                linePath.quadraticTo(prevX, prevY, midX, midY)
                                fillPath.quadraticTo(prevX, prevY, midX, midY)
                                prevX = currX
                                prevY = currY
                            }
                            linePath.lineTo(prevX, prevY)
                            fillPath.lineTo(prevX, prevY)
                            fillPath.lineTo(size.width, size.height)
                            fillPath.close()

                            drawPath(
                                path = fillPath,
                                brush = brushCache.curveAreaBrush(size.width, size.height, colors)
                            )
                            drawPath(
                                path = linePath,
                                color = colors.trace,
                                style = curveStroke
                            )
                        }
                    }
                    VisualizerRenderStyle.BARS_LED -> {
                        val segments = 16
                        val segGap = 2.dp.toPx()
                        val segH = ((size.height - segGap * (segments - 1)) / segments).coerceAtLeast(2f)
                        val r = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                        val inactiveColor = colors.grid.copy(alpha = 0.28f)
                        val hiThresh = (segments * 0.78f).toInt()
                        val midThresh = (segments * 0.48f).toInt()
                        for (idx in 0 until count) {
                            val amp = barsScratch[idx]
                            val x = idx * (barWidth + gap)
                            val activeSegs = (amp.coerceIn(0.02f, 1f) * segments).toInt().coerceAtLeast(1)
                            for (s in 0 until segments) {
                                val segY = size.height - (s + 1) * (segH + segGap) + segGap
                                val segColor = when {
                                    s >= hiThresh -> colors.high
                                    s >= midThresh -> colors.mid
                                    else -> colors.low
                                }
                                drawRoundRect(
                                    color = if (s < activeSegs) segColor else inactiveColor,
                                    topLeft = Offset(x, segY),
                                    size = Size(barWidth, segH),
                                    cornerRadius = r
                                )
                            }
                            if (config.showPeakHold) {
                                val capSeg = (capsScratch[idx].coerceIn(0.03f, 1f) * (segments - 1))
                                    .toInt()
                                    .coerceIn(0, segments - 1)
                                val capY = size.height - (capSeg + 1) * (segH + segGap) + segGap
                                drawRoundRect(
                                    color = colors.peakCap,
                                    topLeft = Offset(x, capY),
                                    size = Size(barWidth, segH),
                                    cornerRadius = r
                                )
                            }
                        }
                    }
                    VisualizerRenderStyle.MIRROR_SYMMETRIC -> {
                        val midY = size.height / 2f
                        val r = CornerRadius(barWidth / 2f, barWidth / 2f)
                        for (idx in 0 until count) {
                            val amp = barsScratch[idx].coerceIn(0.02f, 1f)
                            val x = idx * (barWidth + gap)
                            val halfH = midY * amp
                            drawRoundRect(
                                brush = barBrush,
                                topLeft = Offset(x, midY - halfH),
                                size = Size(barWidth, halfH * 2f),
                                cornerRadius = r
                            )
                        }
                    }
                    VisualizerRenderStyle.BARS_SOLID -> {
                        val r = CornerRadius(barCornerPx, barCornerPx)
                        val capR = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                        val capH = 2.5.dp.toPx()
                        val minCapY = size.height - 3.dp.toPx()
                        for (idx in 0 until count) {
                            val clamped = barsScratch[idx].coerceIn(0.02f, 1f)
                            val x = idx * (barWidth + gap)
                            val barH = size.height * clamped
                            val top = size.height - barH

                            drawRoundRect(
                                brush = barBrush,
                                topLeft = Offset(x, top),
                                size = Size(barWidth, barH),
                                cornerRadius = r
                            )

                            if (config.showPeakHold) {
                                val capVal = capsScratch[idx].coerceIn(0.03f, 1f)
                                val capY = (size.height - size.height * capVal).coerceIn(0f, minCapY)
                                drawRoundRect(
                                    color = colors.peakCap,
                                    topLeft = Offset(x, capY),
                                    size = Size(barWidth, capH),
                                    cornerRadius = capR
                                )
                            }
                        }
                    }
                }
            }

            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    accentColor = colors.trace
                )
            }
        }
    }
}

@Composable
private fun FrequencyAxisLabels(
    minFreqHz: Int,
    maxFreqHz: Int,
    runtime: StudioVisualizerRuntime? = null,
    accentColor: Color = Color(0xFF7DD3FC)
) {
    runtime?.telemetryTick
    val (peakHz, peakNote) = if (runtime != null) {
        AudioSpectrumMonitor.detectPeakFrequencyAndNote(runtime.baseSmoothBars, 20, 20000)
    } else 0 to "--"

    val midHz = sqrt(minFreqHz.toDouble() * maxFreqHz.toDouble()).toInt()
    fun fmtHz(hz: Int): String = if (hz >= 1000) {
        String.format(Locale.ROOT, "%.1fk", hz / 1000f).replace(".0k", "k")
    } else "${hz}Hz"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val labelColor = Color(0xFF94A3B8)
        Text(fmtHz(minFreqHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
        if (peakHz > 0) {
            Text(
                text = "主峰 ${fmtHz(peakHz)} ($peakNote)",
                style = MaterialTheme.typography.labelSmall,
                color = accentColor,
                maxLines = 1
            )
        } else {
            Text(fmtHz(midHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
        Text(fmtHz(maxFreqHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
    }
}

@Composable
fun MusicalSpectrumCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val noteBarsScratch = remember { FloatArray(24) }
    val noteCapsScratch = remember { FloatArray(24) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                runtime.drawTick
                val modBars48 = runtime.barsArrayFor(config.id)
                val modCaps48 = runtime.capsArrayFor(config.id)
                val count = AudioSpectrumMonitor.extractModuleBarsInto(
                    modBars48, noteBarsScratch, 24, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(1)
                AudioSpectrumMonitor.extractModuleBarsInto(
                    modCaps48, noteCapsScratch, count, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                )

                val gap = config.barGapDp.coerceIn(0.5f, 8f).dp.toPx()
                    .coerceAtMost(size.width / (count * 2.4f))
                val colW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.5f)
                val colCornerPx = config.cornerRadiusDp.coerceIn(0f, 12f).dp.toPx().coerceAtMost(colW / 2f)
                if (config.showGrid) {
                    val strokePx = 1.dp.toPx()
                    for (i in 0 until count step 4) {
                        val x = i * (colW + gap) - gap / 2f
                        drawLine(colors.grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = strokePx)
                    }
                    val hGridColor = colors.grid.copy(alpha = 0.6f)
                    for (s in 1..3) {
                        val y = size.height * (s / 4f)
                        drawLine(hGridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = strokePx)
                    }
                }

                var dominantIdx = -1
                var maxAmp = -1f
                for (i in 0 until count) {
                    if (noteBarsScratch[i] > maxAmp) {
                        maxAmp = noteBarsScratch[i]
                        dominantIdx = i
                    }
                }
                val rBar = CornerRadius(colCornerPx, colCornerPx)
                val rCap = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                val capH = 2.5.dp.toPx()
                val maxCapY = size.height - 3.dp.toPx()
                for (idx in 0 until count) {
                    val amp = noteBarsScratch[idx]
                    val x = idx * (colW + gap)
                    val h = size.height * amp.coerceIn(0.03f, 1f)
                    val isDominant = idx == dominantIdx && amp > 0.25f
                    val barColor = when {
                        isDominant -> colors.high
                        amp > 0.55f -> colors.mid
                        else -> colors.low
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, size.height - h),
                        size = Size(colW, h),
                        cornerRadius = rBar
                    )
                    if (config.showPeakHold) {
                        val capY = (size.height - size.height * noteCapsScratch[idx].coerceIn(0.04f, 1f))
                            .coerceIn(0f, maxCapY)
                        drawRoundRect(
                            color = colors.peakCap,
                            topLeft = Offset(x, capY),
                            size = Size(colW, capH),
                            cornerRadius = rCap
                        )
                    }
                }
            }
            if (config.showLabels) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("C1", "C2", "C3", "C4", "C5", "C6").forEach { note ->
                        Text(note, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                    }
                }
            }
        }
    }
}

@Composable
fun MirrorWaveBarsCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val brushCache = remember { CanvasBrushCache() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            runtime.drawTick
            val midY = size.height / 2f
            if (config.showGrid) {
                val strokePx = 1.dp.toPx()
                val subGrid = colors.grid.copy(alpha = 0.5f)
                drawLine(colors.grid, Offset(0f, midY), Offset(size.width, midY), strokeWidth = strokePx)
                drawLine(subGrid, Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), strokeWidth = strokePx)
                drawLine(subGrid, Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), strokeWidth = strokePx)
            }

            val modBars48 = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars48, barsScratch, config.barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(1)
            val gap = config.barGapDp.coerceIn(0.5f, 8f).dp.toPx()
                .coerceAtMost(size.width / (count * 2.4f))
            val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.4f)
            val brush = brushCache.mirrorWaveBrush(size.width, size.height, colors)
            val mirrorCorner = config.cornerRadiusDp.coerceIn(0f, 12f).dp.toPx().coerceAtMost(barW / 2f)
            val r = CornerRadius(mirrorCorner, mirrorCorner)

            for (idx in 0 until count) {
                val halfH = (midY * 0.94f) * barsScratch[idx].coerceIn(0.03f, 1f)
                val x = idx * (barW + gap)
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(x, midY - halfH),
                    size = Size(barW, halfH * 2f),
                    cornerRadius = r
                )
            }
        }
    }
}

@Composable
fun OscilloscopeCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors,
    gainMultiplier: Float = 1.0f,
    lineWidthDp: Float = 2.2f,
    glowIntensity: Float = 0.35f,
    showGrid: Boolean = true,
    showFill: Boolean = true
) {
    val linePath = remember { Path() }
    val fillPath = remember { Path() }
    val brushCache = remember { CanvasBrushCache() }
    val density = LocalDensity.current
    val baseStrokePx = remember(lineWidthDp, density) {
        with(density) { lineWidthDp.coerceIn(1f, 5f).dp.toPx() }
    }
    val glowStroke = remember(baseStrokePx) { Stroke(width = baseStrokePx * 2.3f, cap = StrokeCap.Round) }
    val mainStroke = remember(baseStrokePx) { Stroke(width = baseStrokePx, cap = StrokeCap.Round) }
    val traceGlowColor = remember(colors.trace, glowIntensity) {
        colors.trace.copy(alpha = (glowIntensity.coerceIn(0f, 1f) * 0.72f))
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            runtime.drawTick
            val midY = size.height / 2f
            val gridStroke = 1.dp.toPx()
            if (showGrid) {
                for (i in 1..3) {
                    val y = size.height * (i / 4f)
                    drawLine(colors.grid, Offset(0f, y), Offset(size.width, y), strokeWidth = gridStroke)
                }
                for (i in 1..5) {
                    val x = size.width * (i / 6f)
                    drawLine(colors.grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = gridStroke)
                }
            } else {
                drawLine(colors.grid, Offset(0f, midY), Offset(size.width, midY), strokeWidth = gridStroke)
            }

            val n = runtime.waveformLen.coerceAtMost(runtime.smoothedWave.size)
            if (n < 2) return@Canvas

            val gain = gainMultiplier.coerceIn(0.3f, 2.5f)
            val ampScale = size.height * 0.42f
            val stepX = size.width / (n - 1)
            linePath.reset()
            fillPath.reset()

            var prevX = 0f
            var prevY = midY - (runtime.smoothedWave[0] * gain).coerceIn(-1f, 1f) * ampScale
            linePath.moveTo(prevX, prevY)
            fillPath.moveTo(prevX, midY)
            fillPath.lineTo(prevX, prevY)

            for (i in 1 until n) {
                val currX = i * stepX
                val currY = midY - (runtime.smoothedWave[i] * gain).coerceIn(-1f, 1f) * ampScale
                val midX = (prevX + currX) * 0.5f
                val midPtY = (prevY + currY) * 0.5f
                linePath.quadraticTo(prevX, prevY, midX, midPtY)
                fillPath.quadraticTo(prevX, prevY, midX, midPtY)
                prevX = currX
                prevY = currY
            }
            linePath.lineTo(prevX, prevY)
            fillPath.lineTo(prevX, prevY)
            fillPath.lineTo(size.width, midY)
            fillPath.close()

            if (showFill) {
                drawPath(
                    path = fillPath,
                    brush = brushCache.oscFillBrush(size.width, size.height, colors)
                )
            }
            drawPath(path = linePath, color = traceGlowColor, style = glowStroke)
            drawPath(path = linePath, color = colors.trace, style = mainStroke)
        }
    }
}

@Composable
fun LissajousPhaseCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors,
    gainMultiplier: Float = 1.0f,
    lineWidthDp: Float = 2.0f,
    glowIntensity: Float = 0.35f,
    showGrid: Boolean = true,
    showLabels: Boolean = true
) {
    val path = remember { Path() }
    val density = LocalDensity.current
    val gridStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }
    val strokePx = remember(lineWidthDp, density) { with(density) { lineWidthDp.coerceIn(1f, 4.5f).dp.toPx() } }
    val glowStroke = remember(strokePx) { Stroke(width = strokePx * 2.2f, cap = StrokeCap.Round) }
    val mainStroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
    val glowColor = remember(colors.trace, glowIntensity) {
        colors.trace.copy(alpha = (glowIntensity.coerceIn(0f, 1f) * 0.70f))
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                runtime.drawTick
                val cx = size.width / 2f
                val cy = size.height / 2f
                val radius = minOf(cx, cy) * 0.9f

                if (showGrid) {
                    val lineStroke = 1.dp.toPx()
                    drawCircle(colors.grid, radius = radius, center = Offset(cx, cy), style = gridStroke)
                    drawLine(colors.grid, Offset(cx - radius, cy), Offset(cx + radius, cy), strokeWidth = lineStroke)
                    drawLine(colors.grid, Offset(cx, cy - radius), Offset(cx, cy + radius), strokeWidth = lineStroke)
                    val diag = radius * 0.707f
                    val diagColor = colors.grid.copy(alpha = 0.6f)
                    drawLine(diagColor, Offset(cx - diag, cy + diag), Offset(cx + diag, cy - diag), strokeWidth = lineStroke)
                    drawLine(diagColor, Offset(cx - diag, cy - diag), Offset(cx + diag, cy + diag), strokeWidth = lineStroke)
                }

                val n = runtime.waveformLen.coerceAtMost(runtime.smoothedWave.size)
                if (n < 8) return@Canvas
                val lag = (n / 12).coerceAtLeast(3)
                val gain = gainMultiplier.coerceIn(0.3f, 2.5f)
                val drawRadius = radius * 0.88f
                path.reset()
                for (i in lag until n) {
                    val xSample = (runtime.smoothedWave[i] * gain).coerceIn(-1f, 1f)
                    val ySample = (runtime.smoothedWave[i - lag] * gain).coerceIn(-1f, 1f)
                    val px = cx + xSample * drawRadius
                    val py = cy - ySample * drawRadius
                    if (i == lag) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path = path, color = glowColor, style = glowStroke)
                drawPath(path = path, color = colors.trace, style = mainStroke)
            }

            if (showLabels) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("PHASE SCOPE", style = MaterialTheme.typography.labelSmall, color = colors.trace)
                    Text("L/R XY", style = MonoMetricStyle, color = colors.peakCap)
                }
            }
        }
    }
}

@Composable
fun SpectrogramCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    bandCount: Int,
    minFreqHz: Int = 50,
    maxFreqHz: Int = 18000,
    gainMultiplier: Float = 1.0f,
    verticalWaterfall: Boolean = false,
    colors: VisualizerPaletteColors,
    showGrid: Boolean = true
) {
    // 像素级频谱分辨率：垂直方向（或横轴频率）至少 128 级平滑插值，结合 240 帧时间轴与 256 级连续热力渐变 LUT
    val freqBins = bandCount.coerceIn(64, AudioSpectrumMonitor.SPECTRUM_BINS)
    val timeDepth = runtime.historyCapacity
    val texW = if (verticalWaterfall) freqBins else timeDepth
    val texH = if (verticalWaterfall) timeDepth else freqBins

    val bitmap = remember(texW, texH) {
        android.graphics.Bitmap.createBitmap(texW, texH, android.graphics.Bitmap.Config.ARGB_8888)
    }
    DisposableEffect(bitmap) {
        onDispose {
            runCatching {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    val pixelBuffer = remember(texW, texH) { IntArray(texW * texH) }
    val columnScratch = remember(freqBins) { FloatArray(freqBins) }
    val colorLut = remember(colors) { buildThermalColorLut(colors) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            runtime.drawTick
            val count = runtime.historySize
            val bgArgb = colors.background.toArgb()
            pixelBuffer.fill(bgArgb)

            if (!verticalWaterfall) {
                for (colOffset in 0 until count) {
                    val x = texW - count + colOffset
                    if (x !in 0 until texW) continue
                    AudioSpectrumMonitor.extractModuleBarsInto(
                        runtime.historyFrameAt(colOffset),
                        columnScratch,
                        freqBins,
                        minFreqHz,
                        maxFreqHz,
                        gainMultiplier
                    )
                    for (bandIdx in 0 until freqBins) {
                        val y = texH - 1 - bandIdx
                        val v = columnScratch[bandIdx].coerceIn(0f, 1f)
                        val lutIdx = (v.pow(0.76f) * 255f).roundToInt().coerceIn(0, 255)
                        pixelBuffer[y * texW + x] = colorLut[lutIdx]
                    }
                }
            } else {
                for (timeIdx in 0 until count) {
                    val y = timeIdx
                    if (y >= texH) break
                    val src = runtime.historyFrameAt(count - 1 - timeIdx)
                    AudioSpectrumMonitor.extractModuleBarsInto(
                        src, columnScratch, freqBins, minFreqHz, maxFreqHz, gainMultiplier
                    )
                    val rowOffset = y * texW
                    for (bandIdx in 0 until freqBins) {
                        val v = columnScratch[bandIdx].coerceIn(0f, 1f)
                        val lutIdx = (v.pow(0.76f) * 255f).roundToInt().coerceIn(0, 255)
                        pixelBuffer[rowOffset + bandIdx] = colorLut[lutIdx]
                    }
                }
            }

            bitmap.setPixels(pixelBuffer, 0, texW, 0, 0, texW, texH)
            drawImage(
                image = imageBitmap,
                dstSize = IntSize(
                    size.width.roundToInt().coerceAtLeast(1),
                    size.height.roundToInt().coerceAtLeast(1)
                ),
                filterQuality = FilterQuality.High
            )

            if (showGrid) {
                val strokePx = 1.dp.toPx()
                val gColor = colors.grid.copy(alpha = 0.45f)
                for (i in 1..3) {
                    val y = size.height * (i / 4f)
                    drawLine(
                        color = gColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokePx
                    )
                }
            }
        }
    }
}

private fun buildThermalColorLut(colors: VisualizerPaletteColors): IntArray {
    // 5 段连续平滑色表：底噪背景 -> 幽深暗影 -> 低能冷色 -> 中频过渡 -> 高频高亮 -> 峰值辉光
    val shadow = lerp(colors.background, colors.grid, 0.55f)
    val lowTone = lerp(shadow, colors.low, 0.78f)
    val hotTip = lerp(colors.high, colors.peakCap, 0.65f)
    return IntArray(256) { idx ->
        val t = idx / 255f
        val c = when {
            t < 0.04f -> colors.background
            t < 0.22f -> lerp(colors.background, shadow, (t - 0.04f) / 0.18f)
            t < 0.46f -> lerp(shadow, lowTone, (t - 0.22f) / 0.24f)
            t < 0.70f -> lerp(lowTone, colors.mid, (t - 0.46f) / 0.24f)
            t < 0.88f -> lerp(colors.mid, colors.high, (t - 0.70f) / 0.18f)
            else -> lerp(colors.high, hotTip, (t - 0.88f) / 0.12f)
        }
        c.toArgb()
    }
}

@Composable
fun AnalogVuMeterCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    gainMultiplier: Float = 1.0f,
    ledBarOnly: Boolean = false,
    colors: VisualizerPaletteColors
) {
    val density = LocalDensity.current
    val arcStroke = remember(density) {
        Stroke(width = with(density) { 6.dp.toPx() }, cap = StrokeCap.Round)
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                runtime.drawTick
                val rmsLevel = (runtime.smoothedRms * gainMultiplier).coerceIn(0f, 1f)
                val peakLevel = (runtime.peakLevel * gainMultiplier).coerceIn(0f, 1f)

                if (!ledBarOnly) {
                    val pivot = Offset(size.width / 2f, size.height * 0.84f)
                    val radius = minOf(size.width * 0.42f, size.height * 0.70f)
                    val startDeg = 215f
                    val sweepDeg = 110f

                    drawArc(
                        color = colors.low,
                        startAngle = startDeg,
                        sweepAngle = sweepDeg * 0.76f,
                        useCenter = false,
                        topLeft = Offset(pivot.x - radius, pivot.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = arcStroke
                    )
                    drawArc(
                        color = colors.high,
                        startAngle = startDeg + sweepDeg * 0.78f,
                        sweepAngle = sweepDeg * 0.22f,
                        useCenter = false,
                        topLeft = Offset(pivot.x - radius, pivot.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = arcStroke
                    )

                    val tickStroke = 2.dp.toPx()
                    val tickGridColor = colors.grid.copy(alpha = 0.95f)
                    for (tick in 0..10) {
                        val deg = startDeg + sweepDeg * (tick / 10f)
                        val rad = Math.toRadians(deg.toDouble())
                        val cosA = cos(rad).toFloat()
                        val sinA = sin(rad).toFloat()
                        val innerR = radius * if (tick % 2 == 0) 0.82f else 0.88f
                        val outerR = radius * 0.96f
                        drawLine(
                            color = if (tick >= 8) colors.high else tickGridColor,
                            start = Offset(pivot.x + innerR * cosA, pivot.y + innerR * sinA),
                            end = Offset(pivot.x + outerR * cosA, pivot.y + outerR * sinA),
                            strokeWidth = tickStroke
                        )
                    }

                    val needleDeg = startDeg + sweepDeg * rmsLevel
                    val needleRad = Math.toRadians(needleDeg.toDouble())
                    val tip = Offset(
                        pivot.x + (radius * 0.90f * cos(needleRad)).toFloat(),
                        pivot.y + (radius * 0.90f * sin(needleRad)).toFloat()
                    )
                    drawLine(
                        color = colors.peakCap,
                        start = pivot,
                        end = tip,
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(color = colors.trace, radius = 6.dp.toPx(), center = pivot)

                    val ledCount = 20
                    val ledGap = 3.dp.toPx()
                    val ledW = (size.width - (ledCount - 1) * ledGap) / ledCount
                    val ledY = size.height - 8.dp.toPx()
                    val ledH = 5.dp.toPx()
                    val r = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    val activeLeds = (peakLevel * ledCount).toInt()
                    val offColor = colors.grid.copy(alpha = 0.5f)
                    for (i in 0 until ledCount) {
                        val segColor = when {
                            i >= 16 -> colors.high
                            i >= 12 -> colors.mid
                            else -> colors.low
                        }
                        drawRoundRect(
                            color = if (i < activeLeds) segColor else offColor,
                            topLeft = Offset(i * (ledW + ledGap), ledY),
                            size = Size(ledW, ledH),
                            cornerRadius = r
                        )
                    }
                } else {
                    val ledCount = 24
                    val ledGap = 3.dp.toPx()
                    val ledW = (size.width - (ledCount - 1) * ledGap) / ledCount
                    val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    val offColor = colors.grid.copy(alpha = 0.45f)
                    fun drawSegRow(level: Float, top: Float, h: Float) {
                        val activeLeds = (level * ledCount).toInt()
                        for (i in 0 until ledCount) {
                            val segColor = when {
                                i >= 19 -> colors.high
                                i >= 14 -> colors.mid
                                else -> colors.low
                            }
                            drawRoundRect(
                                color = if (i < activeLeds) segColor else offColor,
                                topLeft = Offset(i * (ledW + ledGap), top),
                                size = Size(ledW, h),
                                cornerRadius = r
                            )
                        }
                    }
                    val rowH = (size.height * 0.22f).coerceIn(10.dp.toPx(), 24.dp.toPx())
                    drawSegRow(rmsLevel, size.height * 0.34f, rowH)
                    drawSegRow(peakLevel, size.height * 0.64f, rowH)
                }
            }

            VuMeterOverlayHeader(
                runtime = runtime,
                ledBarOnly = ledBarOnly,
                colors = colors
            )
        }
    }
}

@Composable
private fun VuMeterOverlayHeader(
    runtime: StudioVisualizerRuntime,
    ledBarOnly: Boolean,
    colors: VisualizerPaletteColors
) {
    runtime.telemetryTick
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = if (ledBarOnly) "PEAK / RMS METER" else "VU METER",
            style = MaterialTheme.typography.labelMedium,
            color = colors.trace,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = String.format(Locale.ROOT, "%.1f dBFS", runtime.peakDbfs),
            style = MonoMetricStyle,
            color = if (runtime.peakDbfs > -3f) colors.high else colors.peakCap
        )
    }
}

@Composable
fun RadialSpectrumCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    symmetric: Boolean = false,
    colors: VisualizerPaletteColors,
    showGrid: Boolean = true
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val density = LocalDensity.current
    val gridStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
            runtime.drawTick
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = minOf(size.width, size.height) * 0.46f
            val baseRingR = maxR * (0.42f + runtime.smoothedRms.coerceIn(0f, 1f) * 0.06f)

            if (showGrid) {
                drawCircle(color = colors.grid, radius = baseRingR, center = center, style = gridStroke)
                drawCircle(color = colors.grid.copy(alpha = 0.6f), radius = maxR, center = center, style = gridStroke)
            }

            val modBars48 = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars48, barsScratch, config.barCount.coerceAtLeast(8), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(1)
            val angleStep = (2.0 * PI) / count
            val rayWidth = (size.minDimension / (count * 2.2f)).coerceIn(2.dp.toPx(), 6.dp.toPx())
            val outSpan = maxR - baseRingR
            val inSpan = baseRingR * 0.45f

            for (i in 0 until count) {
                val amp = barsScratch[i].coerceIn(0.05f, 1f)
                val angle = -PI / 2.0 + i * angleStep
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                val outLen = outSpan * amp
                val inLen = if (symmetric) inSpan * amp else 0f
                val start = Offset(center.x + (baseRingR - inLen) * cosA, center.y + (baseRingR - inLen) * sinA)
                val end = Offset(center.x + (baseRingR + outLen) * cosA, center.y + (baseRingR + outLen) * sinA)
                val c = when {
                    amp > 0.72f -> colors.high
                    amp > 0.4f -> colors.mid
                    else -> colors.low
                }
                drawLine(color = c, start = start, end = end, strokeWidth = rayWidth, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
fun WaveEnvelopeCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    gainMultiplier: Float = 1.0f,
    colors: VisualizerPaletteColors,
    showGrid: Boolean = true,
    showLabels: Boolean = true
) {
    val brushCache = remember { CanvasBrushCache() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                runtime.drawTick
                val midY = size.height / 2f
                if (showGrid) {
                    val gridStroke = 1.dp.toPx()
                    val subGrid = colors.grid.copy(alpha = 0.5f)
                    drawLine(colors.grid, Offset(0f, midY), Offset(size.width, midY), strokeWidth = gridStroke)
                    drawLine(subGrid, Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), strokeWidth = gridStroke)
                    drawLine(subGrid, Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), strokeWidth = gridStroke)
                }

                val count = runtime.envelopeSize
                val totalSlots = count.coerceAtLeast(64)
                val stepW = size.width / totalSlots
                val barW = (stepW * 0.72f).coerceAtLeast(1.5f)
                val brush = brushCache.envelopeBrush(size.width, size.height, colors)
                val r = CornerRadius(barW / 2f, barW / 2f)
                val gain = gainMultiplier.coerceIn(0.3f, 2.5f)

                for (idx in 0 until count) {
                    val x = size.width - (count - idx) * stepW
                    if (x < 0f) continue
                    val amp = (runtime.envelopeAt(idx) * gain).coerceIn(0.03f, 1f)
                    val halfH = (midY * 0.88f) * amp
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(x, midY - halfH),
                        size = Size(barW, halfH * 2f),
                        cornerRadius = r
                    )
                }
            }

            if (showLabels) {
                WaveEnvelopeOverlayHeader(runtime = runtime, colors = colors)
            }
        }
    }
}

@Composable
private fun WaveEnvelopeOverlayHeader(
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    runtime.telemetryTick
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("WAVE ENVELOPE", style = MaterialTheme.typography.labelSmall, color = colors.trace)
        Text(
            String.format(Locale.ROOT, "%.1f dBFS", runtime.peakDbfs),
            style = MonoMetricStyle,
            color = colors.peakCap
        )
    }
}

@Composable
fun AudioTelemetryModuleView(
    modifier: Modifier = Modifier,
    snapshot: BluetoothAudioSnapshot,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    runtime.telemetryTick
    val codec = snapshot.activeCodec
    val srcAnalysis = codec?.let {
        CodecTranslator.analyzeSrcMatch(snapshot.sourceSampleRateHz, it.sampleRate)
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = codec?.codecName ?: "未连接蓝牙音频",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.trace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = String.format(Locale.ROOT, "PEAK %.1f dBFS", runtime.peakDbfs),
                    style = MonoMetricStyle,
                    color = colors.peakCap,
                    softWrap = false
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (codec != null) {
                        "输出：${CodecTranslator.sampleRateName(codec.sampleRate)} / ${CodecTranslator.bitsPerSampleName(codec.bitsPerSample)}"
                    } else {
                        "等待设备连接…"
                    },
                    style = MonoMetricStyle,
                    color = Color(0xFFE2E8F0),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = srcAnalysis?.label ?: "数据源状态：等待音频",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.mid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (snapshot.sourceTracks.isNotEmpty()) {
                    val summary = snapshot.sourceTracks.take(3).joinToString(" | ") { track ->
                        val name = track.appName ?: track.packageName ?: "轨道"
                        val tag = if (track.isPlaying && track.isAudible) "播" else "静"
                        "$name ${track.sampleRateHz}Hz($tag)"
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF94A3B8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "实时混音电平 (RMS)",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF94A3B8)
                )
                LinearProgressIndicator(
                    progress = { runtime.smoothedRms.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    color = colors.low,
                    trackColor = colors.grid
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
        }
    }
}

@Composable
fun CircularWaveOrbitCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    gainMultiplier: Float = 1.0f,
    lineWidthDp: Float = 2.2f,
    glowIntensity: Float = 0.35f,
    colors: VisualizerPaletteColors,
    showGrid: Boolean = true,
    showLabels: Boolean = true
) {
    val path = remember { Path() }
    val density = LocalDensity.current
    val strokePx = remember(lineWidthDp, density) { with(density) { lineWidthDp.coerceIn(1f, 4.5f).dp.toPx() } }
    val mainStroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
    val glowStroke = remember(strokePx) { Stroke(width = strokePx * 2.5f, cap = StrokeCap.Round) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                runtime.drawTick
                val cx = size.width / 2f
                val cy = size.height / 2f
                val maxR = minOf(size.width, size.height) * 0.45f
                val baseR = maxR * (0.58f + runtime.smoothedRms.coerceIn(0f, 1f) * 0.10f)
                val ampSpan = maxR * 0.36f * gainMultiplier.coerceIn(0.3f, 2.5f)

                if (showGrid) {
                    drawCircle(colors.grid, radius = baseR, center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
                    drawCircle(colors.grid.copy(alpha = 0.55f), radius = maxR, center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
                }

                val n = runtime.waveformLen.coerceIn(16, runtime.smoothedWave.size)
                path.reset()
                var firstX = 0f
                var firstY = 0f
                for (i in 0 until n) {
                    val frac = i.toFloat() / n
                    val angle = -PI / 2.0 + frac * 2.0 * PI
                    // 首尾平滑过渡防止闭合接缝尖刺
                    val seamBlend = sin(frac * PI).toFloat()
                    val sample = runtime.smoothedWave[i] * (0.65f + 0.35f * seamBlend)
                    val r = (baseR + sample * ampSpan).coerceIn(maxR * 0.22f, maxR * 1.02f)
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

                drawPath(path = path, color = colors.trace.copy(alpha = glowIntensity.coerceIn(0f, 1f) * 0.70f), style = glowStroke)
                drawPath(path = path, color = colors.trace, style = mainStroke)
                drawCircle(
                    color = colors.mid.copy(alpha = (0.12f + runtime.smoothedRms * 0.28f).coerceIn(0.1f, 0.45f)),
                    radius = baseR * 0.48f,
                    center = Offset(cx, cy)
                )
            }
            if (showLabels) {
                Text(
                    text = "ORBIT WAVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.trace
                )
            }
        }
    }
}

@Composable
fun PeakCorrelationMeterCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    runtime.telemetryTick
    val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
        runtime.barsArrayFor(config.id),
        runtime.smoothedRms,
        runtime.peakLevel
    )
    val (peakHz, peakNote) = AudioSpectrumMonitor.detectPeakFrequencyAndNote(
        runtime.barsArrayFor(config.id),
        config.minFreqHz,
        config.maxFreqHz
    )
    val rmsDbfs = if (runtime.smoothedRms < 0.001f) -60f else (20f * kotlin.math.log10(runtime.smoothedRms)).coerceIn(-60f, 0f)
    val crestDb = (runtime.peakDbfs - rmsDbfs).coerceIn(0f, 30f)

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("三频与动态余量", style = MaterialTheme.typography.titleSmall, color = colors.trace)
                Text(
                    text = if (peakHz > 0) "${peakHz}Hz ($peakNote)" else "--",
                    style = MonoMetricStyle,
                    color = colors.peakCap
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BandEnergyRow("LOW 低频", lowE, colors.low, colors.grid)
                BandEnergyRow("MID 中频", midE, colors.mid, colors.grid)
                BandEnergyRow("HIGH 高频", highE, colors.high, colors.grid)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format(Locale.ROOT, "Crest %.1f dB", crestDb),
                    style = MonoMetricStyle,
                    color = Color(0xFFE2E8F0)
                )
                Text(
                    text = String.format(Locale.ROOT, "RMS %.1f / Pk %.1f", rmsDbfs, runtime.peakDbfs),
                    style = MonoMetricStyle,
                    color = Color(0xFF94A3B8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BandEnergyRow(
    label: String,
    value: Float,
    barColor: Color,
    trackColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFCBD5E1))
            Text("${(value * 100).toInt()}%", style = MonoMetricStyle, color = barColor)
        }
        LinearProgressIndicator(
            progress = { value.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            color = barColor,
            trackColor = trackColor
        )
    }
}

@Composable
fun FloatingParticleSpectrumCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val capsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val brushCache = remember { CanvasBrushCache() }
    val particleCount = 48
    val pXNorm = remember { FloatArray(particleCount) { -1f } }
    val pYNorm = remember { FloatArray(particleCount) { 1f } }
    val pVy = remember { FloatArray(particleCount) }
    val pAlpha = remember { FloatArray(particleCount) }
    val prevPeakBars = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val particleCursor = remember { intArrayOf(0) }
    var lastParticleTick by remember { mutableLongStateOf(-1L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val curTick = runtime.drawTick
                val shouldStepPhysics = curTick != lastParticleTick
                if (shouldStepPhysics) {
                    lastParticleTick = curTick
                }

                val modBars = runtime.barsArrayFor(config.id)
                val count = AudioSpectrumMonitor.extractModuleBarsInto(
                    modBars, barsScratch, config.barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(1)

                val gap = config.barGapDp.coerceIn(0.5f, 8f).dp.toPx()
                    .coerceAtMost(size.width / (count * 2.4f))
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.2f)
                val barBrush = brushCache.verticalBarBrush(size.width, size.height, colors)
                val cornerPx = config.cornerRadiusDp.coerceIn(0f, 12f).dp.toPx().coerceAtMost(barW / 2f)
                val r = CornerRadius(cornerPx, cornerPx)

                for (i in 0 until count) {
                    val amp = barsScratch[i].coerceIn(0.02f, 1f)
                    val x = i * (barW + gap)
                    val barH = size.height * amp
                    drawRoundRect(
                        brush = barBrush,
                        topLeft = Offset(x, size.height - barH),
                        size = Size(barW, barH),
                        cornerRadius = r
                    )
                    if (shouldStepPhysics) {
                        val spawnThresh = (0.08f - config.glowIntensity * 0.04f).coerceIn(0.03f, 0.08f)
                        if (amp - prevPeakBars[i] > spawnThresh && amp > 0.22f) {
                            val slot = particleCursor[0] % particleCount
                            particleCursor[0]++
                            pXNorm[slot] = (x + barW * 0.5f) / size.width.coerceAtLeast(1f)
                            pYNorm[slot] = 1f - amp
                            pVy[slot] = 0.008f + amp * 0.016f
                            pAlpha[slot] = (0.55f + config.glowIntensity * 0.45f).coerceIn(0.35f, 1f)
                        }
                        prevPeakBars[i] = prevPeakBars[i] * 0.85f + amp * 0.15f
                    }
                }

                if (config.showPeakHold) {
                    val caps = runtime.capsArrayFor(config.id)
                    val capCount = AudioSpectrumMonitor.extractModuleBarsInto(
                        caps, capsScratch, count, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                    )
                    val capH = 2.dp.toPx()
                    for (i in 0 until minOf(count, capCount)) {
                        val capVal = capsScratch[i].coerceIn(0.03f, 1f)
                        val cy = (size.height * (1f - capVal)).coerceIn(0f, size.height - capH)
                        drawRect(color = colors.peakCap, topLeft = Offset(i * (barW + gap), cy), size = Size(barW, capH))
                    }
                }

                val particleRadius = 2.6.dp.toPx()
                for (p in 0 until particleCount) {
                    val a = pAlpha[p]
                    if (a > 0.04f && pXNorm[p] in 0f..1f) {
                        drawCircle(
                            color = colors.peakCap.copy(alpha = a.coerceIn(0f, 1f)),
                            radius = particleRadius * (0.6f + a * 0.6f),
                            center = Offset(pXNorm[p] * size.width, pYNorm[p] * size.height)
                        )
                        if (shouldStepPhysics) {
                            pYNorm[p] = (pYNorm[p] - pVy[p]).coerceAtLeast(-0.05f)
                            pAlpha[p] = (a - 0.022f).coerceAtLeast(0f)
                        }
                    }
                }
            }
            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    accentColor = colors.trace
                )
            }
        }
    }
}

@Composable
fun RidgeTerrainSpectrumCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val linePath = remember { Path() }
    val fillPath = remember { Path() }
    val ridgeScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            runtime.drawTick
            val historyTotal = runtime.historySize
            if (historyTotal <= 0) return@Canvas

            val layers = 10
            val stride = (historyTotal / layers).coerceAtLeast(1)
            val points = config.barCount.coerceIn(24, 96)
            val basePadTop = size.height * 0.12f
            val layerStepY = (size.height * 0.72f) / layers
            val ridgeHeight = size.height * 0.34f * config.gainMultiplier.coerceIn(0.4f, 1.8f)

            for (layer in 0 until layers) {
                // 从远到近绘制：先画后排深色山脉与遮挡，再画前景亮色轮廓
                val ageIdx = (layers - 1 - layer) * stride
                val histIdx = (historyTotal - 1 - ageIdx).coerceIn(0, historyTotal - 1)
                AudioSpectrumMonitor.extractModuleBarsInto(
                    runtime.historyFrameAt(histIdx),
                    ridgeScratch,
                    points,
                    config.minFreqHz,
                    config.maxFreqHz,
                    1.0f
                )

                val baselineY = basePadTop + (layer + 1) * layerStepY
                val depthFrac = layer / (layers - 1).toFloat() // 0(最远) .. 1(最近)
                val stepX = size.width / (points - 1)

                linePath.reset()
                fillPath.reset()
                fillPath.moveTo(0f, baselineY)

                var prevX = 0f
                var prevY = baselineY - ridgeScratch[0].coerceIn(0f, 1f) * ridgeHeight
                linePath.moveTo(prevX, prevY)
                fillPath.lineTo(prevX, prevY)

                for (i in 1 until points) {
                    val x = i * stepX
                    val y = baselineY - ridgeScratch[i].coerceIn(0f, 1f) * ridgeHeight
                    val mx = (prevX + x) * 0.5f
                    val my = (prevY + y) * 0.5f
                    linePath.quadraticTo(prevX, prevY, mx, my)
                    fillPath.quadraticTo(prevX, prevY, mx, my)
                    prevX = x
                    prevY = y
                }
                linePath.lineTo(prevX, prevY)
                fillPath.lineTo(prevX, prevY)
                fillPath.lineTo(size.width, baselineY)
                fillPath.close()

                // 遮挡填充避免后方线穿透前排山体
                drawPath(path = fillPath, color = colors.background)
                val ridgeColor = androidx.compose.ui.graphics.lerp(
                    colors.grid,
                    if (depthFrac > 0.75f) colors.peakCap else colors.trace,
                    (0.28f + depthFrac * 0.72f).coerceIn(0f, 1f)
                )
                drawPath(
                    path = linePath,
                    color = ridgeColor,
                    style = Stroke(width = (1.1f + depthFrac * 1.3f).dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }
}

private val STUDIO_RAINBOW_STOPS = arrayOf(
    Color(0xFFFF3B6B),
    Color(0xFFFF8A2B),
    Color(0xFFFFDF38),
    Color(0xFF3CE87A),
    Color(0xFF28E5F5),
    Color(0xFF4C88FF),
    Color(0xFFB85CFF)
)

private fun sampleRainbowLut(t: Float, alpha: Float = 1f): Color {
    val clamped = t.coerceIn(0f, 1f)
    val scaled = clamped * (STUDIO_RAINBOW_STOPS.size - 1)
    val idx = scaled.toInt().coerceIn(0, STUDIO_RAINBOW_STOPS.lastIndex - 1)
    val frac = (scaled - idx).coerceIn(0f, 1f)
    return lerp(STUDIO_RAINBOW_STOPS[idx], STUDIO_RAINBOW_STOPS[idx + 1], frac).copy(alpha = alpha)
}

@Composable
fun RainbowBridgeCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val capsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val ribbonPath = remember { Path() }
    val reflectPath = remember { Path() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val tick = runtime.drawTick
                val modBars = runtime.barsArrayFor(config.id)
                val count = AudioSpectrumMonitor.extractModuleBarsInto(
                    modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(8)

                val cx = size.width * 0.5f
                val horizonY = size.height * 0.72f
                val maxArchR = minOf(size.width * 0.45f, horizonY * 0.88f).coerceAtLeast(24f)
                val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.28f).coerceIn(0.08f, 0.48f)

                if (config.showGrid) {
                    val gridStroke = 0.8.dp.toPx()
                    val innerGridR = maxArchR * 0.62f
                    drawArc(
                        color = colors.grid.copy(alpha = 0.5f),
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(cx - innerGridR, horizonY - innerGridR),
                        size = Size(innerGridR * 2f, innerGridR * 2f),
                        style = Stroke(width = gridStroke)
                    )
                    drawLine(
                        color = colors.grid.copy(alpha = 0.7f),
                        start = Offset(0f, horizonY),
                        end = Offset(size.width, horizonY),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // 1. 七彩同心彩虹拱桥带（随各频段能量微幅起伏）
                val bandCount = STUDIO_RAINBOW_STOPS.size
                val archSamples = 48
                val phaseShift = (tick % 10_000L) * 0.015f
                val ribbonStrokePx = (maxArchR * 0.048f).coerceIn(2.0.dp.toPx(), 7.0.dp.toPx())
                val haloStrokePx = ribbonStrokePx * 2.4f

                for (b in 0 until bandCount) {
                    val bandFrac = b / (bandCount - 1f)
                    val baseR = maxArchR * (0.42f + (1f - bandFrac) * 0.40f)
                    val baseColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                        STUDIO_RAINBOW_STOPS[b]
                    } else {
                        lerp(STUDIO_RAINBOW_STOPS[b], colors.trace, 0.25f)
                    }

                    ribbonPath.reset()
                    reflectPath.reset()
                    for (sIdx in 0..archSamples) {
                        val u = sIdx / archSamples.toFloat()
                        val binIdx = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                        val amp = barsScratch[binIdx].coerceIn(0.02f, 1f)
                        val wave = sin((u * 3.14159f * 4f + phaseShift + b * 0.45f).toDouble()).toFloat() * 0.04f
                        val r = baseR + amp * maxArchR * (0.14f + 0.08f * (1f - bandFrac)) + wave * maxArchR * amp
                        val angle = Math.PI * (1.0 - u.toDouble())
                        val px = cx + (r * cos(angle)).toFloat()
                        val py = horizonY - (r * sin(angle)).toFloat()
                        val ry = horizonY + (r * sin(angle)).toFloat() * 0.28f
                        if (sIdx == 0) {
                            ribbonPath.moveTo(px, py)
                            reflectPath.moveTo(px, ry)
                        } else {
                            ribbonPath.lineTo(px, py)
                            reflectPath.lineTo(px, ry)
                        }
                    }

                    drawPath(
                        path = ribbonPath,
                        color = baseColor.copy(alpha = glowAlpha),
                        style = Stroke(width = haloStrokePx, cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = ribbonPath,
                        color = baseColor.copy(alpha = 0.86f),
                        style = Stroke(width = ribbonStrokePx, cap = StrokeCap.Round)
                    )
                    // 桥下水面波光倒影
                    drawPath(
                        path = reflectPath,
                        color = baseColor.copy(alpha = 0.16f + runtime.smoothedRms * 0.18f),
                        style = Stroke(width = ribbonStrokePx * 0.85f, cap = StrokeCap.Round)
                    )
                }

                // 2. 沿 180 度拱桥放射的彩虹频谱光柱 + 峰值星点
                val innerRayR = maxArchR * 0.34f
                val maxRayLen = maxArchR * 0.62f
                val rayW = ((Math.PI.toFloat() * innerRayR) / count * 0.62f).coerceIn(1.8.dp.toPx(), 6.dp.toPx())
                val corner = (config.cornerRadiusDp.coerceAtMost(4f)).dp.toPx()
                val caps = runtime.capsArrayFor(config.id)
                val capCount = AudioSpectrumMonitor.extractModuleBarsInto(
                    caps, capsScratch, count, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                )

                for (i in 0 until count) {
                    val u = (i + 0.5f) / count.toFloat()
                    val angle = Math.PI * (1.0 - u.toDouble())
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    val amp = barsScratch[i].coerceIn(0.03f, 1f)
                    val endR = innerRayR + amp * maxRayLen
                    val rayColor = sampleRainbowLut(u, alpha = 0.94f)
                    val x0 = cx + innerRayR * cosA
                    val y0 = horizonY - innerRayR * sinA
                    val x1 = cx + endR * cosA
                    val y1 = horizonY - endR * sinA

                    if (config.glowIntensity > 0.08f) {
                        drawLine(
                            color = rayColor.copy(alpha = glowAlpha),
                            start = Offset(x0, y0),
                            end = Offset(x1, y1),
                            strokeWidth = rayW * 1.9f,
                            cap = StrokeCap.Round
                        )
                    }
                    drawLine(
                        color = rayColor,
                        start = Offset(x0, y0),
                        end = Offset(x1, y1),
                        strokeWidth = rayW + corner * 0.1f,
                        cap = StrokeCap.Round
                    )

                    if (config.showPeakHold && i < capCount) {
                        val capR = (innerRayR + capsScratch[i].coerceIn(0.05f, 1f) * maxRayLen + 3.dp.toPx())
                            .coerceAtMost(maxArchR * 1.04f)
                        drawCircle(
                            color = Color.White.copy(alpha = 0.92f),
                            radius = (rayW * 0.55f).coerceIn(1.6.dp.toPx(), 3.8.dp.toPx()),
                            center = Offset(cx + capR * cosA, horizonY - capR * sinA)
                        )
                    }
                }

                // 3. 桥心水平脉冲光带
                val pulseW = size.width * (0.28f + runtime.smoothedRms.coerceIn(0f, 1f) * 0.56f)
                drawLine(
                    color = colors.peakCap.copy(alpha = 0.72f),
                    start = Offset(cx - pulseW * 0.5f, horizonY),
                    end = Offset(cx + pulseW * 0.5f, horizonY),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    accentColor = colors.trace
                )
            }
        }
    }
}

@Composable
fun NeonGalaxyRibbonCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val linePath = remember { Path() }
    val fillPath = remember { Path() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val tick = runtime.drawTick
            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 64), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(8)

            val centerY = size.height * 0.5f
            if (config.showGrid) {
                drawLine(
                    color = colors.grid.copy(alpha = 0.45f),
                    start = Offset(0f, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val ribbonLayers = 5
            val samples = 64
            val phaseBase = (tick % 10_000L) * 0.045f
            val baseStroke = config.lineWidthDp.coerceIn(1.2f, 4.5f).dp.toPx()
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.48f)

            for (layer in 0 until ribbonLayers) {
                val frac = layer / (ribbonLayers - 1f)
                val bandStart = (layer * count) / ribbonLayers
                val bandEnd = (((layer + 1) * count) / ribbonLayers).coerceAtLeast(bandStart + 1)
                var bandEnergy = 0f
                for (k in bandStart until bandEnd) bandEnergy += barsScratch[k]
                bandEnergy = (bandEnergy / (bandEnd - bandStart)).coerceIn(0.05f, 1f)

                val layerColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                    sampleRainbowLut(frac, alpha = 1f)
                } else {
                    when (layer) {
                        0 -> colors.low
                        1 -> lerp(colors.low, colors.mid, 0.5f)
                        2 -> colors.mid
                        3 -> lerp(colors.mid, colors.high, 0.5f)
                        else -> colors.high
                    }
                }

                val freqCycles = 2.0f + layer * 0.85f
                val speed = phaseBase * (0.7f + layer * 0.25f)
                val yOffset = (frac - 0.5f) * size.height * 0.16f
                val maxAmp = size.height * (0.16f + bandEnergy * 0.30f)

                linePath.reset()
                fillPath.reset()
                fillPath.moveTo(0f, centerY)

                var prevX = 0f
                var prevY = centerY + yOffset
                for (sIdx in 0..samples) {
                    val u = sIdx / samples.toFloat()
                    val x = u * size.width
                    val localBin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                    val envelope = sin(Math.PI * u.toDouble()).toFloat() // 两端自然收拢
                    val localMod = (0.35f + barsScratch[localBin] * 0.95f) * envelope
                    val wave = sin((u * 6.28318f * freqCycles + speed + layer * 1.1f).toDouble()).toFloat()
                    val y = centerY + yOffset * envelope + wave * maxAmp * localMod
                    if (sIdx == 0) {
                        linePath.moveTo(x, y)
                        fillPath.lineTo(x, y)
                    } else {
                        val mx = (prevX + x) * 0.5f
                        val my = (prevY + y) * 0.5f
                        linePath.quadraticTo(prevX, prevY, mx, my)
                        fillPath.quadraticTo(prevX, prevY, mx, my)
                    }
                    prevX = x
                    prevY = y
                }
                linePath.lineTo(size.width, centerY)
                fillPath.lineTo(size.width, centerY)
                fillPath.close()

                drawPath(path = fillPath, color = layerColor.copy(alpha = 0.14f + bandEnergy * 0.14f))
                drawPath(
                    path = linePath,
                    color = layerColor.copy(alpha = glowAlpha),
                    style = Stroke(width = baseStroke * 2.5f, cap = StrokeCap.Round)
                )
                drawPath(
                    path = linePath,
                    color = layerColor.copy(alpha = 0.92f),
                    style = Stroke(width = baseStroke, cap = StrokeCap.Round)
                )
            }
        }
    }
}

@Composable
fun MatrixDigitalRainCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val maxCols = 64
    val dropHeadY = remember { FloatArray(maxCols) { (it * 0.17f) % 1f } }
    val dropSpeed = remember { FloatArray(maxCols) { 0.015f + (it % 5) * 0.004f } }
    val dropTrail = remember { IntArray(maxCols) { 6 + (it % 5) * 2 } }
    var lastMatrixTick by remember { mutableLongStateOf(-1L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val curTick = runtime.drawTick
            val shouldStep = curTick != lastMatrixTick
            if (shouldStep) lastMatrixTick = curTick

            val modBars = runtime.barsArrayFor(config.id)
            val cols = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, maxCols), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceIn(8, maxCols)

            val gap = config.barGapDp.coerceIn(0.8f, 6f).dp.toPx().coerceAtMost(size.width / (cols * 2.2f))
            val colW = ((size.width - gap * (cols - 1)) / cols).coerceAtLeast(2f)
            val cellH = (colW * 0.85f).coerceIn(3.dp.toPx(), 10.dp.toPx())
            val cellStep = cellH + 2.dp.toPx()
            val rows = (size.height / cellStep).toInt().coerceAtLeast(6)
            val cellCorner = CornerRadius((config.cornerRadiusDp.coerceAtMost(3f)).dp.toPx())

            for (c in 0 until cols) {
                val amp = barsScratch[c].coerceIn(0.02f, 1f)
                if (shouldStep) {
                    val v = (0.012f + amp * 0.048f) * config.peakDecaySpeed.coerceIn(0.4f, 2.0f)
                    dropSpeed[c] = dropSpeed[c] * 0.7f + v * 0.3f
                    dropHeadY[c] += dropSpeed[c]
                    dropTrail[c] = (5 + (amp * 13f).toInt()).coerceIn(4, rows)
                    if (dropHeadY[c] > 1.35f) {
                        dropHeadY[c] = -((c * 0.13f + amp * 0.25f) % 0.3f)
                    }
                }

                val x = c * (colW + gap)
                val headRow = (dropHeadY[c] * rows).toInt()
                val trailLen = dropTrail[c]
                val colBaseColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                    sampleRainbowLut(c / (cols - 1f).coerceAtLeast(1f))
                } else {
                    when {
                        amp > 0.72f -> colors.high
                        amp > 0.40f -> colors.mid
                        else -> colors.trace
                    }
                }

                // 底部同步保留一条轻量频谱基座光柱，增强瞬态响应感
                val baseH = size.height * amp * 0.26f
                drawRoundRect(
                    color = colBaseColor.copy(alpha = 0.22f + amp * 0.28f),
                    topLeft = Offset(x, size.height - baseH),
                    size = Size(colW, baseH),
                    cornerRadius = cellCorner
                )

                for (tIdx in 0 until trailLen) {
                    val rowIdx = headRow - tIdx
                    if (rowIdx !in 0 until rows) continue
                    val y = rowIdx * cellStep
                    val tailAlpha = (1f - tIdx / trailLen.toFloat()).pow(1.4f)
                    val cellColor = if (tIdx == 0) {
                        colors.peakCap.copy(alpha = (0.75f + amp * 0.25f).coerceIn(0f, 1f))
                    } else {
                        colBaseColor.copy(alpha = (tailAlpha * (0.45f + amp * 0.55f)).coerceIn(0.06f, 0.95f))
                    }
                    drawRoundRect(
                        color = cellColor,
                        topLeft = Offset(x, y),
                        size = Size(colW, cellH),
                        cornerRadius = cellCorner
                    )
                }
            }
        }
    }
}

@Composable
fun SymmetricKaleidoscopeCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val outerPath = remember { Path() }
    val innerPath = remember { Path() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            val tick = runtime.drawTick
            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 64), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(8)

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = (minOf(cx, cy) * 0.90f).coerceAtLeast(16f)
            val symmetry = 8
            val rot = (tick % 10_000L) * 0.012f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.48f)

            if (config.showGrid) {
                val gridStroke = 0.8.dp.toPx()
                drawCircle(colors.grid.copy(alpha = 0.4f), radius = maxR * 0.48f, center = Offset(cx, cy), style = Stroke(gridStroke))
                drawCircle(colors.grid.copy(alpha = 0.4f), radius = maxR * 0.85f, center = Offset(cx, cy), style = Stroke(gridStroke))
            }

            // 外层对称万花筒花瓣 + 内层反向和声星环
            val sectorSteps = 10
            val totalPts = symmetry * sectorSteps
            val sectorAngle = (2.0 * Math.PI) / symmetry

            outerPath.reset()
            innerPath.reset()

            for (idx in 0 until totalPts) {
                val sectorStep = idx % sectorSteps
                val halfSector = sectorSteps / 2
                val mirrorIdx = if (sectorStep <= halfSector) sectorStep else (sectorSteps - sectorStep)
                val binIdx = ((mirrorIdx / halfSector.toFloat()) * (count - 1)).toInt().coerceIn(0, count - 1)
                val amp = barsScratch[binIdx].coerceIn(0.04f, 1f)

                val angle = rot + idx * ((2.0 * Math.PI) / totalPts)
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()

                val rOuter = maxR * (0.34f + pulse * 0.14f + amp * 0.50f)
                val px = cx + rOuter * cosA
                val py = cy + rOuter * sinA
                if (idx == 0) outerPath.moveTo(px, py) else outerPath.lineTo(px, py)

                val innerAngle = -rot * 1.4f + idx * ((2.0 * Math.PI) / totalPts)
                val rInner = maxR * (0.16f + amp * 0.30f)
                val ix = cx + rInner * cos(innerAngle).toFloat()
                val iy = cy + rInner * sin(innerAngle).toFloat()
                if (idx == 0) innerPath.moveTo(ix, iy) else innerPath.lineTo(ix, iy)
            }
            outerPath.close()
            innerPath.close()

            val huePhase = ((tick % 360L) / 360f)
            val mainColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                sampleRainbowLut(huePhase)
            } else {
                colors.trace
            }
            val innerColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                sampleRainbowLut((huePhase + 0.45f) % 1f)
            } else {
                colors.high
            }

            drawPath(path = outerPath, color = mainColor.copy(alpha = 0.16f + pulse * 0.16f))
            drawPath(path = outerPath, color = mainColor.copy(alpha = glowAlpha), style = Stroke(width = 6.dp.toPx()))
            drawPath(
                path = outerPath,
                color = mainColor.copy(alpha = 0.94f),
                style = Stroke(width = config.lineWidthDp.coerceIn(1.2f, 4f).dp.toPx(), cap = StrokeCap.Round)
            )

            drawPath(path = innerPath, color = innerColor.copy(alpha = 0.22f + pulse * 0.18f))
            drawPath(
                path = innerPath,
                color = colors.peakCap.copy(alpha = 0.9f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )

            // 放射星芒骨干线
            for (k in 0 until symmetry) {
                val a = rot + k * sectorAngle
                val spokeR = maxR * (0.42f + pulse * 0.46f)
                val cSpoke = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                    sampleRainbowLut(k / symmetry.toFloat(), alpha = 0.55f)
                } else {
                    colors.mid.copy(alpha = 0.5f)
                }
                drawLine(
                    color = cSpoke,
                    start = Offset(cx, cy),
                    end = Offset(cx + spokeR * cos(a).toFloat(), cy + spokeR * sin(a).toFloat()),
                    strokeWidth = 1.2.dp.toPx()
                )
            }
            drawCircle(
                color = colors.peakCap.copy(alpha = 0.85f),
                radius = maxR * (0.06f + pulse * 0.06f),
                center = Offset(cx, cy)
            )
        }
    }
}

private val FOUNTAIN_RAINBOW_LEDS = arrayOf(
    Color(0xFFFF3366), // 绯红 (超低/低频外弧)
    Color(0xFFFF8C24), // 橙金
    Color(0xFFFFE135), // 柠檬黄
    Color(0xFF2AE876), // 翠绿
    Color(0xFF1FE6F2), // 冰青
    Color(0xFF4285FF), // 钴蓝
    Color(0xFFB45CFF)  // 极光紫 (极高频内弧)
)

@Composable
fun RainbowFountainCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val streamCount = FOUNTAIN_RAINBOW_LEDS.size
    val historyLen = 96 // 每条色带保留 96 个高密度物理轨迹点以绘制连续丝滑贝塞尔光带
    val pX = remember { Array(streamCount) { FloatArray(historyLen) { -1f } } }
    val pY = remember { Array(streamCount) { FloatArray(historyLen) { 2f } } }
    val pVx = remember { Array(streamCount) { FloatArray(historyLen) } }
    val pVy = remember { Array(streamCount) { FloatArray(historyLen) } }
    val pLife = remember { Array(streamCount) { FloatArray(historyLen) } }
    val pEnergy = remember { Array(streamCount) { FloatArray(historyLen) } }
    val bandHead = remember { IntArray(streamCount) }
    val bandPath = remember { Path() }

    // 细腻星尘微粒与星火（高密度微米级小光点，避免粗颗粒）
    val stardustCapacity = 360
    val sX = remember { FloatArray(stardustCapacity) { -1f } }
    val sY = remember { FloatArray(stardustCapacity) { 2f } }
    val sVx = remember { FloatArray(stardustCapacity) }
    val sVy = remember { FloatArray(stardustCapacity) }
    val sBand = remember { IntArray(stardustCapacity) }
    val sLife = remember { FloatArray(stardustCapacity) }
    val sWhite = remember { BooleanArray(stardustCapacity) }
    val stardustCursor = remember { intArrayOf(0) }

    val prevBandEnergy = remember { FloatArray(streamCount) }
    val smoothedBandEnergy = remember { FloatArray(streamCount) { 0.08f } }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastStepNs by remember { mutableLongStateOf(0L) }
    val emitAccumSec = remember { floatArrayOf(0f) }
    val seeded = remember { booleanArrayOf(false) }

    fun spawnFountainStep(
        bandEnergies: FloatArray,
        speedScale: Float,
        gain: Float,
        spawnStardust: Boolean
    ) {
        val gravity = 0.94f * speedScale * speedScale
        for (b in 0 until streamCount) {
            val bandFrac = b / (streamCount - 1f) // 0=绯红(外弧) .. 1=极光紫(内弧)
            val e = (bandEnergies[b] * gain).coerceIn(0f, 1.4f)
            val slot = bandHead[b]
            bandHead[b] = (slot + 1) % historyLen

            val vx0 = (0.49f + bandFrac * 0.17f + e * 0.08f) * speedScale
            val vy0 = -((1.00f - bandFrac * 0.30f) + e * (0.48f - bandFrac * 0.15f)) * speedScale
            pX[b][slot] = 0.022f + b * 0.006f
            pY[b][slot] = 0.965f - (1f - bandFrac) * 0.010f
            pVx[b][slot] = vx0
            pVy[b][slot] = vy0
            pLife[b][slot] = 1f
            pEnergy[b][slot] = e

            // 沿弧线与波峰飘散细腻微光星尘
            if (spawnStardust && (e > 0.22f || (slot and 1) == 0)) {
                val burstCount = if (e - prevBandEnergy[b] > 0.10f) 3 else 1
                for (k in 0 until burstCount) {
                    val sSlot = stardustCursor[0] % stardustCapacity
                    stardustCursor[0]++
                    val jitter = ((sSlot * 37 + b * 13) % 19 - 9) / 9f
                    val alongT = if (burstCount > 1) (0.30f + ((sSlot % 7) * 0.09f)) else (0.12f + (sSlot % 5) * 0.12f)
                    val sx = 0.022f + vx0 * alongT + jitter * 0.012f
                    val sy = (0.965f + vy0 * alongT + 0.5f * gravity * alongT * alongT + jitter * 0.016f)
                        .coerceIn(0.05f, 0.98f)
                    sX[sSlot] = sx
                    sY[sSlot] = sy
                    sVx[sSlot] = vx0 * (0.42f + (sSlot % 4) * 0.08f)
                    sVy[sSlot] = (-0.18f + jitter * 0.16f) * speedScale
                    sBand[sSlot] = b
                    sLife[sSlot] = 1f
                    sWhite[sSlot] = burstCount > 1 && k == 0
                }
            }
            prevBandEnergy[b] = prevBandEnergy[b] * 0.72f + e * 0.28f
        }
    }

    fun stepAllPhysics(dt: Float, speedScale: Float) {
        val gravity = 0.94f * speedScale * speedScale
        val lifeDecay = dt * 0.54f * speedScale
        for (b in 0 until streamCount) {
            val xs = pX[b]
            val ys = pY[b]
            val vxs = pVx[b]
            val vys = pVy[b]
            val lives = pLife[b]
            for (i in 0 until historyLen) {
                val life = lives[i]
                if (life <= 0f) continue
                vys[i] += gravity * dt
                xs[i] += vxs[i] * dt
                ys[i] += vys[i] * dt
                if (ys[i] < 0.045f) {
                    ys[i] = 0.045f
                    vys[i] = kotlin.math.abs(vys[i]) * 0.28f
                }
                if (xs[i] > 1.05f || ys[i] > 1.08f) {
                    lives[i] = 0f
                } else {
                    lives[i] = (life - lifeDecay).coerceAtLeast(0f)
                }
            }
        }
        val sparkDecay = dt * 0.85f * speedScale
        for (i in 0 until stardustCapacity) {
            val life = sLife[i]
            if (life <= 0f) continue
            sVy[i] += gravity * 0.45f * dt
            sX[i] += sVx[i] * dt
            sY[i] += sVy[i] * dt
            if (sX[i] > 1.05f || sY[i] > 1.06f) {
                sLife[i] = 0f
            } else {
                sLife[i] = (life - sparkDecay).coerceAtLeast(0f)
            }
        }
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val curTick = runtime.drawTick
                val shouldAdvance = curTick != lastTick
                val nowNs = System.nanoTime()
                val rawDt = if (lastStepNs == 0L) 0.016f else ((nowNs - lastStepNs) / 1_000_000_000f)
                val dt = rawDt.coerceIn(0.002f, 0.045f)
                if (shouldAdvance) {
                    lastTick = curTick
                    lastStepNs = nowNs
                }

                val modBars = runtime.barsArrayFor(config.id)
                val count = AudioSpectrumMonitor.extractModuleBarsInto(
                    modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(streamCount)

                val gain = config.gainMultiplier.coerceIn(0.4f, 2.4f)
                val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.1f)
                val emitIntervalSec = (1f / (44f + config.barCount.coerceIn(16, 128) * 0.35f)).coerceIn(0.010f, 0.025f)

                if (!seeded[0]) {
                    seeded[0] = true
                    val baseInit = FloatArray(streamCount) { 0.09f }
                    repeat(historyLen - 4) {
                        spawnFountainStep(baseInit, speedScale, gain = 0.8f, spawnStardust = false)
                        stepAllPhysics(emitIntervalSec, speedScale)
                    }
                }

                if (shouldAdvance) {
                    for (b in 0 until streamCount) {
                        val bStart = (b * count) / streamCount
                        val bEnd = (((b + 1) * count) / streamCount).coerceAtLeast(bStart + 1)
                        var peak = 0f
                        var sum = 0f
                        for (k in bStart until bEnd) {
                            val v = barsScratch[k]
                            sum += v
                            if (v > peak) peak = v
                        }
                        val combined = (peak * 0.65f + (sum / (bEnd - bStart)) * 0.35f).coerceIn(0f, 1f)
                        smoothedBandEnergy[b] = smoothedBandEnergy[b] * 0.35f + combined * 0.65f
                    }

                    stepAllPhysics(dt, speedScale)
                    emitAccumSec[0] += dt
                    var subSteps = 0
                    while (emitAccumSec[0] >= emitIntervalSec && subSteps < 3) {
                        emitAccumSec[0] -= emitIntervalSec
                        spawnFountainStep(smoothedBandEnergy, speedScale, gain, spawnStardust = config.showPeakHold)
                        subSteps++
                    }
                }

                if (config.showGrid) {
                    val gridC = colors.grid.copy(alpha = 0.22f)
                    val gridStroke = 0.7.dp.toPx()
                    for (gx in 1..5) {
                        val x = size.width * (gx / 6f)
                        drawLine(gridC, Offset(x, 0f), Offset(x, size.height), strokeWidth = gridStroke)
                    }
                    for (gy in 1..3) {
                        val y = size.height * (gy / 4f)
                        drawLine(gridC, Offset(0f, y), Offset(size.width, y), strokeWidth = gridStroke)
                    }
                }

                val scaleScale = (0.75f + config.cornerRadiusDp.coerceIn(0f, 10f) * 0.10f).coerceIn(0.65f, 1.85f)
                val coreStrokePx = (1.35f * scaleScale).dp.toPx()
                val glowStrokePx = coreStrokePx * 3.1f
                val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
                val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM ||
                    config.palette == VisualizerPalette.FOOBAR_CLASSIC ||
                    config.palette == VisualizerPalette.THERMAL_FIRE

                // 1. 先绘制 7 条连续顺滑的虹彩流光抛物线曲线（按新->旧轨迹连接，确保丝带连贯无断裂）
                for (b in 0 until streamCount) {
                    val rawColor = if (useRainbow) {
                        FOUNTAIN_RAINBOW_LEDS[b]
                    } else {
                        lerp(FOUNTAIN_RAINBOW_LEDS[b], colors.trace, 0.35f)
                    }
                    bandPath.reset()
                    var hasPrev = false
                    var prevPx = 0f
                    var prevPy = 0f

                    for (age in 0 until historyLen) {
                        val idx = (bandHead[b] - 1 - age + historyLen) % historyLen
                        val life = pLife[b][idx]
                        if (life <= 0.03f) {
                            hasPrev = false
                            continue
                        }
                        val px = pX[b][idx] * size.width
                        val py = pY[b][idx] * size.height
                        if (px < -12f || px > size.width + 12f || py < -12f || py > size.height + 12f) {
                            hasPrev = false
                            continue
                        }
                        if (!hasPrev) {
                            bandPath.moveTo(px, py)
                            hasPrev = true
                        } else {
                            val mx = (prevPx + px) * 0.5f
                            val my = (prevPy + py) * 0.5f
                            bandPath.quadraticTo(prevPx, prevPy, mx, my)
                        }
                        prevPx = px
                        prevPy = py
                    }

                    if (glowFactor > 0.05f) {
                        drawPath(
                            path = bandPath,
                            color = rawColor.copy(alpha = (0.14f + glowFactor * 0.24f).coerceIn(0.08f, 0.42f)),
                            style = Stroke(width = glowStrokePx, cap = StrokeCap.Round)
                        )
                    }
                    drawPath(
                        path = bandPath,
                        color = rawColor.copy(alpha = 0.88f),
                        style = Stroke(width = coreStrokePx, cap = StrokeCap.Round)
                    )
                    // 细亮芯线增强极光质感
                    drawPath(
                        path = bandPath,
                        color = Color.White.copy(alpha = 0.28f),
                        style = Stroke(width = (coreStrokePx * 0.38f).coerceAtLeast(0.6f), cap = StrokeCap.Round)
                    )
                }

                // 2. 再沿轨迹与波峰叠加高密度细腻微粒星尘（细小柔和微光点）
                val microDotR = (0.95f * scaleScale).dp.toPx()
                for (b in 0 until streamCount) {
                    val rawColor = if (useRainbow) FOUNTAIN_RAINBOW_LEDS[b] else lerp(FOUNTAIN_RAINBOW_LEDS[b], colors.trace, 0.35f)
                    for (age in 0 until historyLen step 2) {
                        val idx = (bandHead[b] - 1 - age + historyLen) % historyLen
                        val life = pLife[b][idx]
                        val e = pEnergy[b][idx]
                        if (life <= 0.05f || e < 0.14f) continue
                        val x = pX[b][idx] * size.width
                        val y = pY[b][idx] * size.height
                        if (x !in 0f..size.width || y !in 0f..size.height) continue
                        val a = (life * (0.45f + e * 0.45f)).coerceIn(0.08f, 0.92f)
                        drawCircle(
                            color = rawColor.copy(alpha = a),
                            radius = microDotR * (0.85f + e * 0.45f),
                            center = Offset(x, y)
                        )
                    }
                }

                if (config.showPeakHold) {
                    val sparkR = (1.05f * scaleScale).dp.toPx()
                    for (s in 0 until stardustCapacity) {
                        val life = sLife[s]
                        if (life <= 0.04f) continue
                        val sx = sX[s] * size.width
                        val sy = sY[s] * size.height
                        if (sx !in 0f..size.width || sy !in 0f..size.height) continue
                        val baseCol = FOUNTAIN_RAINBOW_LEDS[sBand[s].coerceIn(0, streamCount - 1)]
                        val sparkColor = if (sWhite[s]) lerp(baseCol, Color.White, 0.72f) else baseCol
                        val a = (life.pow(0.85f) * 0.92f).coerceIn(0.05f, 1f)
                        if (glowFactor > 0.08f) {
                            drawCircle(
                                color = sparkColor.copy(alpha = a * 0.25f),
                                radius = sparkR * 2.1f,
                                center = Offset(sx, sy)
                            )
                        }
                        drawCircle(
                            color = sparkColor.copy(alpha = a),
                            radius = sparkR * (0.55f + life * 0.65f),
                            center = Offset(sx, sy)
                        )
                    }
                }
            }
            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    accentColor = colors.trace
                )
            }
        }
    }
}

@Composable
fun DnaHelixWaveCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val pathA = remember { Path() }
    val pathB = remember { Path() }
    val phaseRef = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            if (tick != lastTick) {
                lastTick = tick
                lastNs = nowNs
                phaseRef[0] = (phaseRef[0] + dt * 2.4f * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)) % 62.8318f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(16)

            val cy = size.height * 0.5f
            if (config.showGrid) {
                drawLine(colors.grid.copy(alpha = 0.45f), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1.dp.toPx())
            }

            val samples = 72
            val phase = phaseRef[0]
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.48f)
            val strokePx = config.lineWidthDp.coerceIn(1.2f, 4.5f).dp.toPx()
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

            pathA.reset()
            pathB.reset()
            var prevX = 0f
            var prevYa = cy
            var prevYb = cy

            // 先绘出垂直能量氢键连杆 + 节点光珠，再在顶层叠加双螺旋丝带
            val rungStride = (samples / (count.coerceIn(16, 40))).coerceAtLeast(2)
            for (i in 0..samples) {
                val u = i / samples.toFloat()
                val x = u * size.width
                val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                val amp = barsScratch[bin].coerceIn(0.03f, 1f)
                val angle = u * 6.28318f * 2.6f - phase
                val depth = cos(angle.toDouble()).toFloat() // 景深 -1..1
                val env = (0.28f + amp * 0.72f) * size.height * 0.38f
                val offset = sin(angle.toDouble()).toFloat() * env
                val ya = cy + offset
                val yb = cy - offset

                if (i == 0) {
                    pathA.moveTo(x, ya)
                    pathB.moveTo(x, yb)
                } else {
                    val mx = (prevX + x) * 0.5f
                    pathA.quadraticTo(prevX, prevYa, mx, (prevYa + ya) * 0.5f)
                    pathB.quadraticTo(prevX, prevYb, mx, (prevYb + yb) * 0.5f)
                }
                prevX = x
                prevYa = ya
                prevYb = yb

                if (i % rungStride == 0 && i in 1 until samples) {
                    val rungColor = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, u)
                    val rungAlpha = (0.20f + amp * 0.55f + kotlin.math.abs(depth) * 0.15f).coerceIn(0.15f, 0.85f)
                    drawLine(
                        color = rungColor.copy(alpha = rungAlpha * 0.55f),
                        start = Offset(x, ya),
                        end = Offset(x, yb),
                        strokeWidth = (1.1f + amp * 1.2f).dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    val beadR = (1.8f + amp * 2.4f).dp.toPx()
                    drawCircle(
                        color = rungColor.copy(alpha = (0.55f + depth * 0.35f).coerceIn(0.25f, 0.98f)),
                        radius = beadR * (0.85f + depth * 0.25f),
                        center = Offset(x, ya)
                    )
                    drawCircle(
                        color = colors.peakCap.copy(alpha = (0.55f - depth * 0.35f).coerceIn(0.25f, 0.98f)),
                        radius = beadR * (0.85f - depth * 0.25f),
                        center = Offset(x, yb)
                    )
                }
            }

            val colA = if (useRainbow) colors.high else colors.trace
            val colB = if (useRainbow) colors.low else colors.mid
            drawPath(pathA, color = colA.copy(alpha = glowAlpha), style = Stroke(strokePx * 2.6f, cap = StrokeCap.Round))
            drawPath(pathB, color = colB.copy(alpha = glowAlpha), style = Stroke(strokePx * 2.6f, cap = StrokeCap.Round))
            drawPath(pathA, color = colA.copy(alpha = 0.94f), style = Stroke(strokePx, cap = StrokeCap.Round))
            drawPath(pathB, color = colB.copy(alpha = 0.94f), style = Stroke(strokePx, cap = StrokeCap.Round))
        }
    }
}

@Composable
fun GalaxyVortexCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val rotRef = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }
    val armPath = remember { Path() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            if (tick != lastTick) {
                lastTick = tick
                lastNs = nowNs
                rotRef[0] = (rotRef[0] + dt * 0.95f * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)) % 628.318f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(16)

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = minOf(cx, cy) * 0.92f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val coreR = maxR * (0.14f + pulse * 0.12f)
            val glowAlpha = (0.16f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.50f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val rot = rotRef[0]

            // 1. 黑洞视界中心光晕
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.high.copy(alpha = (0.35f + pulse * 0.45f).coerceIn(0.15f, 0.85f)),
                        colors.mid.copy(alpha = glowAlpha * 0.7f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = coreR * 2.8f
                ),
                radius = coreR * 2.8f,
                center = Offset(cx, cy)
            )
            drawCircle(color = Color(0xFF020308), radius = coreR * 0.78f, center = Offset(cx, cy))
            drawCircle(
                color = colors.peakCap.copy(alpha = 0.85f),
                radius = coreR * 0.82f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.6.dp.toPx())
            )

            // 2. 4 条阿基米德螺旋星臂光带 + 星尘微粒
            val arms = 4
            val armSteps = 34
            val dotR = (1.1f + config.cornerRadiusDp.coerceIn(0f, 8f) * 0.12f).dp.toPx()
            for (arm in 0 until arms) {
                val baseAngle = rot + arm * (6.28318f / arms)
                val armColor = if (useRainbow) sampleRainbowLut(arm / arms.toFloat()) else lerp(colors.low, colors.high, arm / (arms - 1f))
                armPath.reset()
                for (s in 0 until armSteps) {
                    val u = s / (armSteps - 1f)
                    val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                    val amp = barsScratch[bin].coerceIn(0.02f, 1f)
                    val r = coreR * 0.9f + u * (maxR - coreR * 0.9f) * (0.76f + amp * 0.28f)
                    val a = baseAngle + u * 3.1f + amp * 0.25f
                    val px = cx + r * cos(a.toDouble()).toFloat()
                    val py = cy + r * sin(a.toDouble()).toFloat() * 0.88f
                    if (s == 0) armPath.moveTo(px, py) else armPath.lineTo(px, py)

                    if (amp > 0.16f || s % 2 == 0) {
                        val pAlpha = ((1f - u * 0.65f) * (0.45f + amp * 0.55f)).coerceIn(0.08f, 0.96f)
                        drawCircle(
                            color = if (amp > 0.55f) colors.peakCap.copy(alpha = pAlpha) else armColor.copy(alpha = pAlpha),
                            radius = dotR * (0.75f + amp * 0.95f),
                            center = Offset(px, py)
                        )
                    }
                }
                drawPath(
                    path = armPath,
                    color = armColor.copy(alpha = glowAlpha * 0.85f),
                    style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                )
                drawPath(
                    path = armPath,
                    color = armColor.copy(alpha = 0.72f),
                    style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }
}

@Composable
fun AuroraCurtainCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val timeRef = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            if (tick != lastTick) {
                lastTick = tick
                lastNs = nowNs
                timeRef[0] = (timeRef[0] + dt * 1.3f * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)) % 628.318f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val ribbons = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(16)

            val t = timeRef[0]
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val colW = size.width / ribbons
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)

            // 遥远夜空静谧微星
            for (s in 0 until 24) {
                val sx = ((s * 73 + 19) % 100) / 100f * size.width
                val sy = ((s * 41 + 7) % 45) / 100f * size.height
                val twinkle = 0.25f + 0.55f * kotlin.math.abs(sin((t * 1.5f + s * 0.9f).toDouble()).toFloat())
                drawCircle(Color.White.copy(alpha = twinkle * 0.55f), radius = 1.1.dp.toPx(), center = Offset(sx, sy))
            }

            // 垂直极光光帘丝绸幕布（上方柔和淡出，底缘随旋律扭动高亮）
            val baseBottom = size.height * 0.84f
            val basePath = Path()
            var prevEdgeX = 0f
            var prevEdgeY = baseBottom

            for (i in 0 until ribbons) {
                val u = i / (ribbons - 1f)
                val amp = barsScratch[i].coerceIn(0.03f, 1f)
                val sway = sin((u * 8.5f + t * 1.1f).toDouble()).toFloat() * size.height * 0.06f +
                    cos((u * 4.2f - t * 0.7f).toDouble()).toFloat() * size.height * 0.04f
                val bottomY = (baseBottom + sway - amp * size.height * 0.14f).coerceIn(size.height * 0.28f, size.height * 0.95f)
                val topY = (bottomY - size.height * (0.28f + amp * 0.58f)).coerceAtLeast(size.height * 0.02f)
                val x = i * colW + colW * 0.5f

                val col = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, u)
                val curtainCol = col.copy(alpha = (0.16f + amp * 0.44f + glowFactor * 0.16f).coerceIn(0.08f, 0.78f))

                drawLine(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.42f to curtainCol.copy(alpha = curtainCol.alpha * 0.62f),
                        0.90f to curtainCol,
                        1f to colors.peakCap.copy(alpha = (0.48f + amp * 0.44f).coerceIn(0.22f, 0.92f)),
                        startY = topY,
                        endY = bottomY
                    ),
                    start = Offset(x, topY),
                    end = Offset(x, bottomY),
                    strokeWidth = (colW + 1.2f).coerceAtLeast(2.2f),
                    cap = androidx.compose.ui.graphics.StrokeCap.Butt
                )

                if (i == 0) {
                    basePath.moveTo(0f, bottomY)
                    basePath.lineTo(x, bottomY)
                } else {
                    basePath.quadraticTo(prevEdgeX, prevEdgeY, (prevEdgeX + x) * 0.5f, (prevEdgeY + bottomY) * 0.5f)
                }
                prevEdgeX = x
                prevEdgeY = bottomY
            }
            basePath.lineTo(size.width, prevEdgeY)

            drawPath(
                path = basePath,
                color = colors.trace.copy(alpha = (0.22f + glowFactor * 0.28f).coerceIn(0.10f, 0.55f)),
                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = basePath,
                color = colors.peakCap.copy(alpha = 0.85f),
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun HorizonReflectionCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val upperLine = remember { Path() }
    val upperFill = remember { Path() }
    val reflLine = remember { Path() }
    val reflFill = remember { Path() }
    val phaseRef = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val tick = runtime.drawTick
                val nowNs = System.nanoTime()
                val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
                if (tick != lastTick) {
                    lastTick = tick
                    lastNs = nowNs
                    phaseRef[0] = (phaseRef[0] + dt * 3.2f) % 628.318f
                }

                val modBars = runtime.barsArrayFor(config.id)
                val count = AudioSpectrumMonitor.extractModuleBarsInto(
                    modBars, barsScratch, config.barCount.coerceIn(24, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(16)

                val horizonY = size.height * 0.62f
                val upperSpan = horizonY * 0.88f
                val lowerSpan = (size.height - horizonY) * 0.86f
                val stepX = size.width / (count - 1).coerceAtLeast(1)
                val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
                val waveT = phaseRef[0]

                upperLine.reset()
                upperFill.reset()
                reflLine.reset()
                reflFill.reset()
                upperFill.moveTo(0f, horizonY)
                reflFill.moveTo(0f, horizonY)

                var prevX = 0f
                var prevYu = horizonY - barsScratch[0].coerceIn(0.02f, 1f) * upperSpan
                var prevYl = horizonY + barsScratch[0].coerceIn(0.02f, 1f) * lowerSpan * 0.62f
                upperLine.moveTo(prevX, prevYu)
                upperFill.lineTo(prevX, prevYu)
                reflLine.moveTo(prevX, prevYl)
                reflFill.lineTo(prevX, prevYl)

                for (i in 1 until count) {
                    val x = i * stepX
                    val amp = barsScratch[i].coerceIn(0.02f, 1f)
                    val yu = horizonY - amp * upperSpan
                    val ripple = sin((i * 0.55f + waveT).toDouble()).toFloat() * 0.08f
                    val yl = horizonY + amp * lowerSpan * (0.62f + ripple)

                    val mx = (prevX + x) * 0.5f
                    upperLine.quadraticTo(prevX, prevYu, mx, (prevYu + yu) * 0.5f)
                    upperFill.quadraticTo(prevX, prevYu, mx, (prevYu + yu) * 0.5f)
                    reflLine.quadraticTo(prevX, prevYl, mx, (prevYl + yl) * 0.5f)
                    reflFill.quadraticTo(prevX, prevYl, mx, (prevYl + yl) * 0.5f)
                    prevX = x
                    prevYu = yu
                    prevYl = yl
                }
                upperLine.lineTo(size.width, prevYu)
                upperFill.lineTo(size.width, prevYu)
                upperFill.lineTo(size.width, horizonY)
                upperFill.close()

                reflLine.lineTo(size.width, prevYl)
                reflFill.lineTo(size.width, prevYl)
                reflFill.lineTo(size.width, horizonY)
                reflFill.close()

                // 极光天空区域填充 + 辉光山峰线条
                drawPath(
                    path = upperFill,
                    brush = Brush.verticalGradient(
                        0f to colors.high.copy(alpha = 0.55f),
                        0.55f to colors.mid.copy(alpha = 0.35f),
                        1f to colors.low.copy(alpha = 0.14f),
                        startY = size.height * 0.05f,
                        endY = horizonY
                    )
                )
                drawPath(
                    path = upperLine,
                    color = colors.trace.copy(alpha = 0.18f + glowFactor * 0.32f),
                    style = Stroke(width = 4.6.dp.toPx(), cap = StrokeCap.Round)
                )
                drawPath(
                    path = upperLine,
                    color = colors.peakCap,
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                )

                // 下方水波镜像倒影 + 水平闪烁波纹线
                drawPath(
                    path = reflFill,
                    brush = Brush.verticalGradient(
                        0f to colors.low.copy(alpha = 0.28f),
                        1f to Color.Transparent,
                        startY = horizonY,
                        endY = size.height
                    )
                )
                drawPath(
                    path = reflLine,
                    color = colors.trace.copy(alpha = 0.36f),
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
                )
                for (r in 1..4) {
                    val ry = horizonY + (size.height - horizonY) * (r / 5f)
                    drawLine(
                        color = colors.background.copy(alpha = 0.48f),
                        start = Offset(0f, ry),
                        end = Offset(size.width, ry),
                        strokeWidth = 1.4.dp.toPx()
                    )
                }
                drawLine(
                    color = colors.peakCap.copy(alpha = 0.65f),
                    start = Offset(0f, horizonY),
                    end = Offset(size.width, horizonY),
                    strokeWidth = 1.2.dp.toPx()
                )
            }
            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    accentColor = colors.trace
                )
            }
        }
    }
}

@Composable
fun CyberLaserTunnelCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val depthRef = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }
    val ringPath = remember { Path() }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            if (tick != lastTick) {
                lastTick = tick
                lastNs = nowNs
                val speed = (0.45f + pulse * 0.95f) * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)
                depthRef[0] = (depthRef[0] + dt * speed) % 1000f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 64), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(8)

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = kotlin.math.hypot(cx, cy) * 0.95f
            val rings = 10
            val sides = 8
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.50f)

            // 中心透视激光射线
            val cornerOffset = depthRef[0] * 0.32f
            for (v in 0 until sides) {
                val angle = cornerOffset + v * (6.28318f / sides)
                val rayBin = (v * count) / sides
                val amp = barsScratch[rayBin].coerceIn(0.03f, 1f)
                val rayCol = if (useRainbow) sampleRainbowLut(v / sides.toFloat()) else colors.grid
                drawLine(
                    color = rayCol.copy(alpha = (0.20f + amp * 0.50f).coerceIn(0.15f, 0.75f)),
                    start = Offset(cx, cy),
                    end = Offset(cx + maxR * cos(angle.toDouble()).toFloat(), cy + maxR * sin(angle.toDouble()).toFloat()),
                    strokeWidth = (0.8f + amp * 1.1f).dp.toPx()
                )
            }

            // 由远到近透视飞来的霓虹八角光环
            val dFracBase = depthRef[0] % 1f
            for (rIdx in 0 until rings) {
                val zNorm = ((rIdx + dFracBase) / rings.toFloat()).coerceIn(0.02f, 1f)
                val perspective = zNorm * zNorm
                val bin = (rIdx * count) / rings
                val amp = barsScratch[bin].coerceIn(0.02f, 1f)
                val radius = maxR * perspective * (0.88f + amp * 0.24f)
                val twist = cornerOffset + (1f - zNorm) * 0.55f

                val col = if (useRainbow) {
                    sampleRainbowLut((zNorm + depthRef[0] * 0.12f) % 1f)
                } else {
                    lerp(colors.low, colors.high, zNorm)
                }

                ringPath.reset()
                for (s in 0 until sides) {
                    val a = twist + s * (6.28318f / sides)
                    val px = cx + radius * cos(a.toDouble()).toFloat()
                    val py = cy + radius * sin(a.toDouble()).toFloat()
                    if (s == 0) ringPath.moveTo(px, py) else ringPath.lineTo(px, py)
                }
                ringPath.close()

                val alpha = (zNorm.pow(0.65f) * (0.55f + amp * 0.45f)).coerceIn(0.08f, 0.98f)
                val strokeW = (0.9f + zNorm * 2.2f).dp.toPx()
                drawPath(
                    path = ringPath,
                    color = col.copy(alpha = alpha * glowAlpha * 1.4f),
                    style = Stroke(width = strokeW * 2.6f)
                )
                drawPath(
                    path = ringPath,
                    color = col.copy(alpha = alpha),
                    style = Stroke(width = strokeW)
                )
            }
        }
    }
}

@Composable
fun MusicFountainCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val nozzleCount = 9
    val jetLevel = remember { FloatArray(nozzleCount) { 0.12f } }
    val dropCapacity = 1100
    val dX = remember { FloatArray(dropCapacity) { -1f } }
    val dY = remember { FloatArray(dropCapacity) { 2f } }
    val dVx = remember { FloatArray(dropCapacity) }
    val dVy = remember { FloatArray(dropCapacity) }
    val dLife = remember { FloatArray(dropCapacity) }
    val dNozzle = remember { IntArray(dropCapacity) }
    val dFoam = remember { FloatArray(dropCapacity) }
    val dropCursor = remember { intArrayOf(0) }

    val splashCap = 36
    val spX = remember { FloatArray(splashCap) }
    val spLife = remember { FloatArray(splashCap) }
    val spNozzle = remember { IntArray(splashCap) }
    val splashCursor = remember { intArrayOf(0) }

    val phaseRef = remember { floatArrayOf(0f) }
    val seeded = remember { booleanArrayOf(false) }
    val beamPath = remember { Path() }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    fun spawnFountainParticles(
        levels: FloatArray,
        speedScale: Float,
        phase: Float,
        spawnDrops: Boolean,
        seedStep: Int
    ) {
        val waterYNorm = 0.88f
        for (n in 0 until nozzleCount) {
            val u = n / (nozzleCount - 1f)
            val distFromCenter = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
            val amp = levels[n].coerceIn(0.04f, 1.25f)
            val baseXNorm = 0.10f + u * 0.80f
            val centerBoost = 1.18f - distFromCenter * 0.34f
            val fanAngle = ((n - nozzleCount / 2) * 0.022f + sin((phase + n * 0.7f).toDouble()).toFloat() * 0.014f)

            val particlesPerNozzle = when {
                !spawnDrops -> 1
                amp > 0.55f -> 4
                amp > 0.25f -> 3
                else -> 2
            }
            for (k in 0 until particlesPerNozzle) {
                val slot = dropCursor[0] % dropCapacity
                dropCursor[0]++
                val hash1 = (((slot * 47 + n * 19 + seedStep * 13) % 41) - 20) / 20f // -1..1
                val hash2 = ((slot * 31 + k * 23 + n * 11) % 31) / 31f // 0..1

                dX[slot] = baseXNorm + hash1 * 0.0045f
                dY[slot] = waterYNorm
                val spreadVx = hash1 * (0.042f + amp * 0.048f)
                dVx[slot] = (fanAngle + spreadVx) * speedScale
                val vUp = (0.58f + amp * 0.96f * centerBoost) * (0.86f + hash2 * 0.24f)
                dVy[slot] = -vUp * speedScale
                dLife[slot] = 1f
                dNozzle[slot] = n
                dFoam[slot] = hash2
            }
        }
    }

    fun stepFountainPhysics(dt: Float, speedScale: Float) {
        val waterYNorm = 0.88f
        val gravity = 1.26f * speedScale * speedScale
        val airDrag = (1f - dt * 0.35f).coerceIn(0.92f, 0.998f)
        val lifeDecay = dt * 0.42f * speedScale

        for (i in 0 until dropCapacity) {
            val life = dLife[i]
            if (life <= 0f) continue
            dVx[i] *= airDrag
            dVy[i] += gravity * dt
            dX[i] += dVx[i] * dt
            dY[i] += dVy[i] * dt

            if (dY[i] > 0.04f && dY[i] >= waterYNorm && dVy[i] > 0f) {
                // 落回水面触发池面水花涟漪
                if ((i and 3) == 0 && dVy[i] > 0.35f) {
                    val sSlot = splashCursor[0] % splashCap
                    splashCursor[0]++
                    spX[sSlot] = dX[i].coerceIn(0.02f, 0.98f)
                    spLife[sSlot] = 1f
                    spNozzle[sSlot] = dNozzle[i]
                }
                dLife[i] = 0f
            } else if (dY[i] < 0.04f) {
                dY[i] = 0.04f
                dVy[i] = kotlin.math.abs(dVy[i]) * 0.18f
            } else if (dX[i] !in -0.05f..1.05f) {
                dLife[i] = 0f
            } else {
                dLife[i] = (life - lifeDecay).coerceAtLeast(0f)
            }
        }

        val spFade = dt * 2.1f
        for (s in 0 until splashCap) {
            if (spLife[s] > 0f) {
                spLife[s] = (spLife[s] - spFade).coerceAtLeast(0f)
            }
        }
    }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.042f)
            val shouldStep = tick != lastTick
            if (shouldStep) {
                lastTick = tick
                lastNs = nowNs
                phaseRef[0] = (phaseRef[0] + dt * 1.4f) % 628.318f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(nozzleCount)

            val waterYNorm = 0.88f
            val waterY = size.height * waterYNorm
            val gain = config.gainMultiplier.coerceIn(0.4f, 2.3f)
            val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.1f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)

            if (!seeded[0]) {
                seeded[0] = true
                val initLevels = FloatArray(nozzleCount) { n ->
                    val dist = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
                    0.22f + (1f - dist) * 0.25f
                }
                repeat(48) { step ->
                    spawnFountainParticles(initLevels, speedScale, phaseRef[0], spawnDrops = true, seedStep = step)
                    stepFountainPhysics(0.018f, speedScale)
                }
            }

            if (shouldStep) {
                for (n in 0 until nozzleCount) {
                    val distFromCenter = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
                    val binIdx = ((1f - distFromCenter) * (count - 1) * 0.42f + distFromCenter * (count - 1) * 0.86f)
                        .toInt().coerceIn(0, count - 1)
                    val e = (barsScratch[binIdx] * gain).coerceIn(0.05f, 1.25f)
                    jetLevel[n] = jetLevel[n] * 0.32f + e * 0.68f
                }
                spawnFountainParticles(jetLevel, speedScale, phaseRef[0], spawnDrops = true, seedStep = (tick % 1000L).toInt())
                stepFountainPhysics(dt, speedScale)
            }

            // 1. 水池深色水面 + 水下射灯锥形背景光束（照亮上方飞舞的水柱水花，非实体灯管）
            drawRect(
                brush = Brush.verticalGradient(
                    0f to colors.low.copy(alpha = 0.24f),
                    1f to Color.Transparent,
                    startY = waterY,
                    endY = size.height
                ),
                topLeft = Offset(0f, waterY),
                size = Size(size.width, size.height - waterY)
            )
            for (n in 0 until nozzleCount) {
                val u = n / (nozzleCount - 1f)
                val distFromCenter = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
                val amp = jetLevel[n].coerceIn(0.04f, 1.2f)
                val baseX = size.width * (0.10f + u * 0.80f)
                val col = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, 1f - distFromCenter)
                val beamH = size.height * (0.18f + amp * 0.45f)
                val topSpread = (16f + amp * 26f).dp.toPx()
                val baseSpread = 5.dp.toPx()

                beamPath.reset()
                beamPath.moveTo(baseX - baseSpread, waterY)
                beamPath.lineTo(baseX - topSpread, (waterY - beamH).coerceAtLeast(0f))
                beamPath.lineTo(baseX + topSpread, (waterY - beamH).coerceAtLeast(0f))
                beamPath.lineTo(baseX + baseSpread, waterY)
                beamPath.close()

                drawPath(
                    path = beamPath,
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.65f to col.copy(alpha = (0.04f + amp * 0.08f + glowFactor * 0.05f).coerceIn(0.02f, 0.20f)),
                        1f to col.copy(alpha = (0.16f + amp * 0.22f).coerceIn(0.08f, 0.42f)),
                        startY = (waterY - beamH).coerceAtLeast(0f),
                        endY = waterY
                    )
                )
            }

            // 2. 绘制真实流体水丝与抛落水珠（上升高速度段拉伸成喷射细水丝，顶点接近零速后化作白沫水花与坠落雨滴）
            val trailTime = 0.026f / speedScale.coerceAtLeast(0.5f)
            val baseStreakW = (1.35f + config.cornerRadiusDp.coerceIn(0f, 8f) * 0.12f).dp.toPx()
            val mistR = 1.25.dp.toPx()

            for (i in 0 until dropCapacity) {
                val life = dLife[i]
                if (life <= 0.03f) continue
                val x = dX[i] * size.width
                val y = dY[i] * size.height
                if (x !in -12f..(size.width + 12f) || y !in -12f..(size.height + 12f)) continue

                val vx = dVx[i]
                val vy = dVy[i]
                val nIdx = dNozzle[i]
                val u = nIdx / (nozzleCount - 1f)
                val distFromCenter = kotlin.math.abs(nIdx - nozzleCount / 2) / (nozzleCount / 2f)
                val baseCol = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, 1f - distFromCenter)

                // 顶部接近顶点 (|vy| 小) 或下落雾化时更偏洁白泡沫感，底部上升喷流偏色彩光丝
                val speedMag = kotlin.math.hypot(vx, vy)
                val apexFoam = (1f - (kotlin.math.abs(vy) / (0.65f * speedScale)).coerceIn(0f, 1f))
                val isRising = vy < -0.10f * speedScale
                val dropColor = lerp(baseCol, Color.White, (0.28f + apexFoam * 0.62f).coerceIn(0f, 0.90f))
                val alpha = (life.pow(0.75f) * (if (isRising) 0.85f else 0.72f)).coerceIn(0.05f, 0.92f)

                val prevX = (dX[i] - vx * trailTime) * size.width
                val prevY = (dY[i] - vy * trailTime) * size.height
                val streakLenSq = (x - prevX) * (x - prevX) + (y - prevY) * (y - prevY)

                if (streakLenSq > 4.0f) {
                    // 高速流体拉丝（上冲水柱 / 下坠水线）
                    val w = baseStreakW * (if (isRising) 1.15f else 0.78f) * (0.75f + dFoam[i] * 0.45f)
                    if (glowFactor > 0.12f && isRising) {
                        drawLine(
                            color = baseCol.copy(alpha = alpha * glowFactor * 0.22f),
                            start = Offset(prevX, prevY),
                            end = Offset(x, y),
                            strokeWidth = w * 2.4f,
                            cap = StrokeCap.Round
                        )
                    }
                    drawLine(
                        color = dropColor.copy(alpha = alpha),
                        start = Offset(prevX, prevY),
                        end = Offset(x, y),
                        strokeWidth = w,
                        cap = StrokeCap.Round
                    )
                }

                // 顶部翻涌水花泡沫或离散雨滴亮点
                if (config.showPeakHold && (apexFoam > 0.35f || !isRising || speedMag < 0.35f)) {
                    drawCircle(
                        color = dropColor.copy(alpha = (alpha * (0.65f + apexFoam * 0.35f)).coerceIn(0.05f, 0.95f)),
                        radius = mistR * (0.65f + apexFoam * 0.75f),
                        center = Offset(x, y)
                    )
                }
            }

            // 3. 池面基准线 + 落水激起的涟漪椭圆环
            drawLine(
                color = colors.trace.copy(alpha = 0.55f),
                start = Offset(0f, waterY),
                end = Offset(size.width, waterY),
                strokeWidth = 1.2.dp.toPx()
            )
            for (s in 0 until splashCap) {
                val sl = spLife[s]
                if (sl <= 0.05f) continue
                val sx = spX[s] * size.width
                val rw = (1f - sl) * 26.dp.toPx() + 5.dp.toPx()
                val rh = rw * 0.26f
                val col = if (useRainbow) sampleRainbowLut(spNozzle[s] / (nozzleCount - 1f)) else colors.peakCap
                drawOval(
                    color = col.copy(alpha = (sl * 0.65f).coerceIn(0f, 0.75f)),
                    topLeft = Offset(sx - rw, waterY - rh),
                    size = Size(rw * 2f, rh * 2f),
                    style = Stroke(width = 1.1.dp.toPx())
                )
            }
        }
    }
}

@Composable
fun BeatFireworksCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val sparkCapacity = 380
    val sX = remember { FloatArray(sparkCapacity) { -1f } }
    val sY = remember { FloatArray(sparkCapacity) { 2f } }
    val sPx = remember { FloatArray(sparkCapacity) { -1f } }
    val sPy = remember { FloatArray(sparkCapacity) { 2f } }
    val sVx = remember { FloatArray(sparkCapacity) }
    val sVy = remember { FloatArray(sparkCapacity) }
    val sHue = remember { FloatArray(sparkCapacity) }
    val sLife = remember { FloatArray(sparkCapacity) }
    val cursor = remember { intArrayOf(0) }
    val prevBass = remember { floatArrayOf(0f) }
    val cooldown = remember { floatArrayOf(0f) }
    val burstIdx = remember { intArrayOf(0) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            val shouldStep = tick != lastTick
            if (shouldStep) {
                lastTick = tick
                lastNs = nowNs
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(12)

            val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.2f)
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM || config.palette == VisualizerPalette.THERMAL_FIRE

            if (shouldStep) {
                var energyPeak = 0f
                for (i in 0 until (count / 2).coerceAtLeast(4)) {
                    if (barsScratch[i] > energyPeak) energyPeak = barsScratch[i]
                }
                cooldown[0] = (cooldown[0] - dt).coerceAtLeast(0f)

                val triggered = (energyPeak - prevBass[0] > 0.09f && energyPeak > 0.25f) ||
                    (cooldown[0] <= 0f && energyPeak > 0.12f)
                if (triggered && cooldown[0] <= 0.06f) {
                    cooldown[0] = (0.36f / speedScale).coerceIn(0.16f, 0.55f)
                    val bNum = burstIdx[0]++
                    val cxNorm = 0.18f + ((bNum * 37) % 64) / 100f
                    val cyNorm = 0.22f + ((bNum * 23) % 38) / 100f
                    val hueBase = ((bNum * 29) % 100) / 100f
                    val rays = (22 + (energyPeak * 18f).toInt()).coerceIn(18, 42)
                    val burstSpeed = (0.30f + energyPeak * 0.42f) * speedScale

                    for (r in 0 until rays) {
                        val slot = cursor[0] % sparkCapacity
                        cursor[0]++
                        val angle = (r.toFloat() / rays) * 6.28318f + ((bNum % 7) * 0.15f)
                        val ringLayer = if (r % 2 == 0) 1.0f else 0.62f
                        sX[slot] = cxNorm
                        sY[slot] = cyNorm
                        sPx[slot] = cxNorm
                        sPy[slot] = cyNorm
                        sVx[slot] = cos(angle.toDouble()).toFloat() * burstSpeed * ringLayer
                        sVy[slot] = sin(angle.toDouble()).toFloat() * burstSpeed * ringLayer
                        sHue[slot] = (hueBase + (r % 4) * 0.08f) % 1f
                        sLife[slot] = 1f
                    }
                }
                prevBass[0] = prevBass[0] * 0.72f + energyPeak * 0.28f

                val gravity = 0.36f * speedScale * speedScale
                val drag = (1f - dt * 1.45f).coerceIn(0.85f, 0.99f)
                val decay = dt * 0.88f * speedScale
                for (i in 0 until sparkCapacity) {
                    val life = sLife[i]
                    if (life <= 0f) continue
                    sPx[i] = sX[i]
                    sPy[i] = sY[i]
                    sVx[i] *= drag
                    sVy[i] = sVy[i] * drag + gravity * dt
                    sX[i] += sVx[i] * dt
                    sY[i] += sVy[i] * dt
                    sLife[i] = (life - decay).coerceAtLeast(0f)
                }
            }

            val tailStroke = 1.4.dp.toPx()
            val dotR = 1.35.dp.toPx()
            for (i in 0 until sparkCapacity) {
                val life = sLife[i]
                if (life <= 0.04f) continue
                val x1 = sX[i] * size.width
                val y1 = sY[i] * size.height
                val x0 = (sPx[i] * size.width).let { if (sPx[i] >= 0f) it else x1 }
                val y0 = (sPy[i] * size.height).let { if (sPy[i] >= 0f) it else y1 }
                if (x1 !in -8f..(size.width + 8f) || y1 !in -8f..(size.height + 8f)) continue

                val col = if (useRainbow) sampleRainbowLut(sHue[i]) else lerp(colors.mid, colors.high, sHue[i])
                val alpha = (life.pow(0.7f) * 0.95f).coerceIn(0.05f, 1f)
                drawLine(
                    color = col.copy(alpha = alpha * 0.72f),
                    start = Offset(x0, y0),
                    end = Offset(x1, y1),
                    strokeWidth = tailStroke,
                    cap = StrokeCap.Round
                )
                if (glowFactor > 0.08f) {
                    drawCircle(
                        color = col.copy(alpha = alpha * glowFactor * 0.28f),
                        radius = dotR * 2.2f,
                        center = Offset(x1, y1)
                    )
                }
                drawCircle(
                    color = lerp(col, Color.White, 0.45f).copy(alpha = alpha),
                    radius = dotR * (0.65f + life * 0.45f),
                    center = Offset(x1, y1)
                )
            }
        }
    }
}

@Composable
fun WaterRipplePoolCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val rippleCap = 36
    val rX = remember { FloatArray(rippleCap) { 0.5f } }
    val rY = remember { FloatArray(rippleCap) { 0.5f } }
    val rRadius = remember { FloatArray(rippleCap) }
    val rLife = remember { FloatArray(rippleCap) }
    val rBand = remember { IntArray(rippleCap) }
    val rStrength = remember { FloatArray(rippleCap) }
    val cursor = remember { intArrayOf(0) }
    val prevBand = remember { FloatArray(3) }
    val seeded = remember { booleanArrayOf(false) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            val shouldStep = tick != lastTick
            if (shouldStep) {
                lastTick = tick
                lastNs = nowNs
            }

            if (!seeded[0]) {
                seeded[0] = true
                for (k in 0 until 6) {
                    val slot = cursor[0] % rippleCap
                    cursor[0]++
                    rX[slot] = 0.28f + (k % 3) * 0.22f
                    rY[slot] = 0.45f + (k % 2) * 0.14f
                    rRadius[slot] = 0.08f + k * 0.09f
                    rLife[slot] = (1f - k * 0.13f).coerceAtLeast(0.15f)
                    rBand[slot] = k % 3
                    rStrength[slot] = 0.55f
                }
            }

            val modBars = runtime.barsArrayFor(config.id)
            AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            )
            val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
                barsScratch, runtime.smoothedRms, runtime.peakLevel
            )
            val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.2f)
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

            if (shouldStep) {
                val bandVals = floatArrayOf(lowE, midE, highE)
                val centersX = floatArrayOf(0.50f, 0.27f, 0.73f)
                val centersY = floatArrayOf(0.52f, 0.44f, 0.56f)
                for (b in 0..2) {
                    val curV = bandVals[b]
                    if (curV - prevBand[b] > 0.045f || (curV > 0.22f && tick % (10L + b * 4L) == 0L)) {
                        val slot = cursor[0] % rippleCap
                        cursor[0]++
                        rX[slot] = centersX[b] + (((slot % 5) - 2) * 0.025f)
                        rY[slot] = centersY[b] + (((slot % 3) - 1) * 0.025f)
                        rRadius[slot] = 0.02f
                        rLife[slot] = 1f
                        rBand[slot] = b
                        rStrength[slot] = curV.coerceIn(0.25f, 1f)
                    }
                    prevBand[b] = prevBand[b] * 0.75f + curV * 0.25f
                }

                val expandRate = 0.42f * speedScale
                val fadeRate = dt * 0.62f * speedScale
                for (i in 0 until rippleCap) {
                    val life = rLife[i]
                    if (life <= 0f) continue
                    rRadius[i] += expandRate * dt
                    rLife[i] = (life - fadeRate).coerceAtLeast(0f)
                }
            }

            val maxDim = maxOf(size.width, size.height)
            for (i in 0 until rippleCap) {
                val life = rLife[i]
                if (life <= 0.04f) continue
                val cx = rX[i] * size.width
                val cy = rY[i] * size.height
                val rad = rRadius[i] * maxDim * 0.72f
                val b = rBand[i]
                val baseCol = if (useRainbow) {
                    sampleRainbowLut(b * 0.35f + 0.1f)
                } else {
                    when (b) {
                        0 -> colors.low
                        1 -> colors.mid
                        else -> colors.high
                    }
                }
                val alpha = (life.pow(1.25f) * (0.45f + rStrength[i] * 0.55f)).coerceIn(0.04f, 0.92f)
                val sw = (1.1f + life * 1.8f * rStrength[i]).dp.toPx()

                if (glowFactor > 0.08f) {
                    drawCircle(
                        color = baseCol.copy(alpha = alpha * glowFactor * 0.35f),
                        radius = rad,
                        center = Offset(cx, cy),
                        style = Stroke(width = sw * 2.5f)
                    )
                }
                drawCircle(
                    color = lerp(baseCol, colors.peakCap, life * 0.45f).copy(alpha = alpha),
                    radius = rad,
                    center = Offset(cx, cy),
                    style = Stroke(width = sw)
                )
            }
        }
    }
}

@Composable
fun PlasmaArcFieldCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val arcPath = remember { Path() }
    val seedTick = remember { longArrayOf(0L) }
    var lastTick by remember { mutableLongStateOf(-1L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            val tick = runtime.drawTick
            if (tick != lastTick) {
                lastTick = tick
                seedTick[0] = tick
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(24, 96), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(16)

            val leftX = size.width * 0.08f
            val rightX = size.width * 0.92f
            val cy = size.height * 0.5f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val nodeR = (10f + pulse * 10f).dp.toPx()
            val glowAlpha = (0.16f + config.glowIntensity.coerceIn(0f, 1f) * 0.34f).coerceIn(0.10f, 0.55f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

            // 双电极辉光球
            for (ex in listOf(leftX, rightX)) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.peakCap.copy(alpha = 0.85f), colors.trace.copy(alpha = glowAlpha), Color.Transparent),
                        center = Offset(ex, cy),
                        radius = nodeR * 2.2f
                    ),
                    radius = nodeR * 2.2f,
                    center = Offset(ex, cy)
                )
                drawCircle(colors.peakCap, radius = nodeR * 0.45f, center = Offset(ex, cy))
            }

            // 5 条分形霓虹等离子闪电弧
            val arcs = 5
            val segments = 32
            val jitterClock = ((seedTick[0] / 2L) % 10_000L).toInt()
            for (aIdx in 0 until arcs) {
                val arcCol = if (useRainbow) {
                    sampleRainbowLut(aIdx / (arcs - 1f))
                } else {
                    when (aIdx) {
                        0, 4 -> colors.low
                        1, 3 -> colors.mid
                        else -> colors.high
                    }
                }
                val laneBias = (aIdx - arcs / 2) * (size.height * 0.14f) * (0.45f + pulse * 0.75f)
                arcPath.reset()
                arcPath.moveTo(leftX, cy)
                for (s in 1 until segments) {
                    val u = s / segments.toFloat()
                    val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                    val amp = barsScratch[bin].coerceIn(0.03f, 1f)
                    val envelope = sin(Math.PI * u.toDouble()).toFloat()
                    val hash = sin((s * 17.3 + aIdx * 31.7 + jitterClock * 2.13)) * cos((s * 7.1 - jitterClock * 1.37))
                    val x = leftX + (rightX - leftX) * u
                    val y = cy + (laneBias + hash.toFloat() * size.height * (0.14f + amp * 0.34f)) * envelope
                    arcPath.lineTo(x, y)
                }
                arcPath.lineTo(rightX, cy)

                val strokeBase = (if (aIdx == 2) 2.2f else 1.4f).dp.toPx()
                drawPath(
                    path = arcPath,
                    color = arcCol.copy(alpha = glowAlpha),
                    style = Stroke(width = strokeBase * 3.0f, cap = StrokeCap.Round)
                )
                drawPath(
                    path = arcPath,
                    color = arcCol.copy(alpha = 0.90f),
                    style = Stroke(width = strokeBase, cap = StrokeCap.Round)
                )
                if (aIdx == 2) {
                    drawPath(
                        path = arcPath,
                        color = Color.White.copy(alpha = 0.65f),
                        style = Stroke(width = strokeBase * 0.42f, cap = StrokeCap.Round)
                    )
                }
            }
        }
    }
}

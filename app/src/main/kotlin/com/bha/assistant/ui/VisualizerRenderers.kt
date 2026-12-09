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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

    val baseSmoothBars48 = FloatArray(48) { 0.02f }
    val smoothedWave = FloatArray(96)

    val historyCapacity = 72
    private val historyRing = Array(historyCapacity) { FloatArray(48) }
    private var historyHead = 0
    var historySize = 0
        private set

    val envelopeCapacity = 96
    private val envelopeRing = FloatArray(envelopeCapacity)
    private var envelopeHead = 0
    var envelopeSize = 0
        private set

    var smoothedRms: Float = 0f
    var peakLevel: Float = 0f
    var peakDbfs: Float = -60f
    var waveformLen: Int = 96

    private val perModBars = HashMap<String, FloatArray>()
    private val perModCaps = HashMap<String, FloatArray>()
    private val perModVel = HashMap<String, FloatArray>()

    fun retainActiveModuleIds(activeIds: Set<String>) {
        perModBars.keys.retainAll(activeIds)
        perModCaps.keys.retainAll(activeIds)
        perModVel.keys.retainAll(activeIds)
    }

    fun barsArrayFor(moduleId: String): FloatArray =
        perModBars.getOrPut(moduleId) { FloatArray(48) { 0.02f } }

    fun capsArrayFor(moduleId: String): FloatArray =
        perModCaps.getOrPut(moduleId) { FloatArray(48) { 0.03f } }

    fun velocityArrayFor(moduleId: String): FloatArray =
        perModVel.getOrPut(moduleId) { FloatArray(48) }

    fun pushHistoryFrame(source48: FloatArray, peak: Float) {
        val writeIdx = if (historySize < historyCapacity) {
            val slot = (historyHead + historySize) % historyCapacity
            historySize++
            slot
        } else {
            val slot = historyHead
            historyHead = (historyHead + 1) % historyCapacity
            slot
        }
        System.arraycopy(source48, 0, historyRing[writeIdx], 0, minOf(48, source48.size))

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
            showGrid = config.showGrid,
            showFill = config.renderStyle != VisualizerRenderStyle.BARS_LED
        )
        VisualizerWidgetType.LISSAJOUS_PHASE -> LissajousPhaseCanvas(
            modifier = modifier,
            runtime = runtime,
            colors = colors,
            gainMultiplier = config.gainMultiplier,
            lineWidthDp = config.lineWidthDp,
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
    val barsScratch = remember { FloatArray(48) }
    val capsScratch = remember { FloatArray(48) }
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

                val gap = (2.5.dp.toPx()).coerceAtMost(size.width / (count * 3.5f))
                val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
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
                        val r = CornerRadius(barWidth / 3f, barWidth / 3f)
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
                FrequencyAxisLabels(minFreqHz = config.minFreqHz, maxFreqHz = config.maxFreqHz)
            }
        }
    }
}

@Composable
private fun FrequencyAxisLabels(minFreqHz: Int, maxFreqHz: Int) {
    val midHz = sqrt(minFreqHz.toDouble() * maxFreqHz.toDouble()).toInt()
    fun fmtHz(hz: Int): String = if (hz >= 1000) {
        String.format(Locale.ROOT, "%.1fk", hz / 1000f).replace(".0k", "k")
    } else "${hz}Hz"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val labelColor = Color(0xFF94A3B8)
        Text(fmtHz(minFreqHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
        Text(fmtHz(midHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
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

                val gap = 3.dp.toPx()
                val colW = (size.width - gap * (count - 1)) / count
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
                val rBar = CornerRadius(colW / 2.5f, colW / 2.5f)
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
    val barsScratch = remember { FloatArray(48) }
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
            val gap = (3.dp.toPx()).coerceAtMost(size.width / (count * 3f))
            val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.5f)
            val brush = brushCache.mirrorWaveBrush(size.width, size.height, colors)
            val r = CornerRadius(barW / 2f, barW / 2f)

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
    val traceGlowColor = remember(colors.trace) { colors.trace.copy(alpha = 0.34f) }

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
    showGrid: Boolean = true,
    showLabels: Boolean = true
) {
    val path = remember { Path() }
    val density = LocalDensity.current
    val gridStroke = remember(density) { Stroke(width = with(density) { 1.dp.toPx() }) }
    val strokePx = remember(lineWidthDp, density) { with(density) { lineWidthDp.coerceIn(1f, 4.5f).dp.toPx() } }
    val glowStroke = remember(strokePx) { Stroke(width = strokePx * 2.2f, cap = StrokeCap.Round) }
    val mainStroke = remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
    val glowColor = remember(colors.trace) { colors.trace.copy(alpha = 0.3f) }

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
    val columnScratch = remember { FloatArray(48) }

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
            val rows = bandCount.coerceIn(16, 48)
            val count = runtime.historySize
            val cols = count.coerceAtLeast(1)

            if (!verticalWaterfall) {
                val colW = size.width / cols.coerceAtLeast(36)
                val rowH = size.height / rows
                for (colIdx in 0 until count) {
                    val x = size.width - (count - colIdx) * colW
                    if (x + colW < 0f) continue
                    AudioSpectrumMonitor.extractModuleBarsInto(
                        runtime.historyFrameAt(colIdx),
                        columnScratch,
                        rows,
                        minFreqHz,
                        maxFreqHz,
                        gainMultiplier
                    )
                    for (bandIdx in 0 until rows) {
                        val y = size.height - (bandIdx + 1) * rowH
                        drawRect(
                            color = lerpThermalColor(columnScratch[bandIdx], colors),
                            topLeft = Offset(x, y),
                            size = Size(colW + 0.6f, rowH + 0.6f)
                        )
                    }
                }
            } else {
                val rowH = size.height / cols.coerceAtLeast(36)
                val colW = size.width / rows
                for (timeIdx in 0 until count) {
                    val y = timeIdx * rowH
                    if (y > size.height) break
                    val src = runtime.historyFrameAt(count - 1 - timeIdx)
                    AudioSpectrumMonitor.extractModuleBarsInto(
                        src, columnScratch, rows, minFreqHz, maxFreqHz, gainMultiplier
                    )
                    for (bandIdx in 0 until rows) {
                        val x = bandIdx * colW
                        drawRect(
                            color = lerpThermalColor(columnScratch[bandIdx], colors),
                            topLeft = Offset(x, y),
                            size = Size(colW + 0.6f, rowH + 0.6f)
                        )
                    }
                }
            }

            if (showGrid) {
                val strokePx = 1.dp.toPx()
                val gColor = colors.grid.copy(alpha = 0.65f)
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

private fun lerpThermalColor(v: Float, colors: VisualizerPaletteColors): Color {
    val t = v.coerceIn(0f, 1f)
    return when {
        t < 0.08f -> colors.background
        t < 0.36f -> colors.grid.copy(alpha = 0.7f)
        t < 0.65f -> colors.low.copy(alpha = 0.6f + t * 0.4f)
        t < 0.85f -> colors.mid
        else -> colors.high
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
    val barsScratch = remember { FloatArray(48) }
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

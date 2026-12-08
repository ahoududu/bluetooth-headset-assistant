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
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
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

data class VisualizerPaletteColors(
    val background: Color,
    val grid: Color,
    val low: Color,
    val mid: Color,
    val high: Color,
    val peakCap: Color,
    val trace: Color
)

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
    config: VisualizerModuleConfig,
    frame: AudioVisualFrame,
    moduleBars48: List<Float>,
    peakCaps48: List<Float>,
    historyFrames: List<List<Float>>,
    envelopeHistory: List<Float>,
    smoothedNeedle: Float,
    snapshot: BluetoothAudioSnapshot,
    modifier: Modifier = Modifier
) {
    val colors = remember(config.palette, config.cardTheme) {
        resolveVisualizerPalette(config.palette, config.cardTheme)
    }

    val bars = AudioSpectrumMonitor.extractModuleBars(
        bars48 = moduleBars48,
        targetCount = config.barCount,
        minFreqHz = config.minFreqHz,
        maxFreqHz = config.maxFreqHz,
        gainMultiplier = config.gainMultiplier
    )
    val caps = AudioSpectrumMonitor.extractModuleBars(
        bars48 = peakCaps48,
        targetCount = config.barCount,
        minFreqHz = config.minFreqHz,
        maxFreqHz = config.maxFreqHz,
        gainMultiplier = config.gainMultiplier
    )

    when (config.type) {
        VisualizerWidgetType.SPECTRUM_PEAK -> SpectrumPeakCanvas(
            bars = bars,
            peakCaps = caps,
            colors = colors,
            renderStyle = config.renderStyle,
            showGrid = config.showGrid,
            showPeakHold = config.showPeakHold,
            showLabels = config.showLabels,
            minFreqHz = config.minFreqHz,
            maxFreqHz = config.maxFreqHz,
            modifier = modifier
        )
        VisualizerWidgetType.MUSICAL_SPECTRUM -> MusicalSpectrumCanvas(
            bars = bars,
            peakCaps = caps,
            colors = colors,
            showGrid = config.showGrid,
            showLabels = config.showLabels,
            modifier = modifier
        )
        VisualizerWidgetType.MIRROR_WAVE_BARS -> MirrorWaveBarsCanvas(
            bars = bars,
            colors = colors,
            showGrid = config.showGrid,
            modifier = modifier
        )
        VisualizerWidgetType.OSCILLOSCOPE -> OscilloscopeCanvas(
            waveform = frame.waveform.map { (it * config.gainMultiplier).coerceIn(-1f, 1f) },
            colors = colors,
            lineWidthDp = config.lineWidthDp,
            showGrid = config.showGrid,
            showFill = config.renderStyle != VisualizerRenderStyle.BARS_LED,
            modifier = modifier
        )
        VisualizerWidgetType.LISSAJOUS_PHASE -> LissajousPhaseCanvas(
            waveform = frame.waveform.map { (it * config.gainMultiplier).coerceIn(-1f, 1f) },
            colors = colors,
            lineWidthDp = config.lineWidthDp,
            showGrid = config.showGrid,
            showLabels = config.showLabels,
            modifier = modifier
        )
        VisualizerWidgetType.SPECTROGRAM -> SpectrogramCanvas(
            historyFrames = historyFrames,
            bandCount = config.barCount,
            minFreqHz = config.minFreqHz,
            maxFreqHz = config.maxFreqHz,
            gainMultiplier = config.gainMultiplier,
            verticalWaterfall = config.verticalWaterfall,
            colors = colors,
            showGrid = config.showGrid,
            modifier = modifier
        )
        VisualizerWidgetType.VU_METER -> AnalogVuMeterCanvas(
            rmsLevel = (smoothedNeedle * config.gainMultiplier).coerceIn(0f, 1f),
            peakLevel = (frame.peakLevel * config.gainMultiplier).coerceIn(0f, 1f),
            peakDbfs = frame.peakDbfs,
            ledBarOnly = config.renderStyle == VisualizerRenderStyle.BARS_LED,
            colors = colors,
            modifier = modifier
        )
        VisualizerWidgetType.RADIAL_SPECTRUM -> RadialSpectrumCanvas(
            bars = bars,
            rmsLevel = smoothedNeedle,
            symmetric = config.renderStyle == VisualizerRenderStyle.MIRROR_SYMMETRIC,
            colors = colors,
            showGrid = config.showGrid,
            modifier = modifier
        )
        VisualizerWidgetType.WAVE_ENVELOPE -> WaveEnvelopeCanvas(
            envelopeHistory = envelopeHistory.map { (it * config.gainMultiplier).coerceIn(0f, 1f) },
            colors = colors,
            showGrid = config.showGrid,
            showLabels = config.showLabels,
            peakDbfs = frame.peakDbfs,
            modifier = modifier
        )
        VisualizerWidgetType.AUDIO_TELEMETRY -> AudioTelemetryModuleView(
            snapshot = snapshot,
            frame = frame,
            colors = colors,
            modifier = modifier
        )
    }
}

@Composable
fun SpectrumPeakCanvas(
    bars: List<Float>,
    peakCaps: List<Float>,
    colors: VisualizerPaletteColors,
    renderStyle: VisualizerRenderStyle = VisualizerRenderStyle.BARS_SOLID,
    showGrid: Boolean = true,
    showPeakHold: Boolean = true,
    showLabels: Boolean = false,
    minFreqHz: Int = 50,
    maxFreqHz: Int = 18000,
    modifier: Modifier = Modifier
) {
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
                if (showGrid) {
                    for (step in 1..3) {
                        val y = size.height * (step / 4f)
                        drawLine(
                            color = colors.grid,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                }

                val count = bars.size.coerceAtLeast(1)
                val gap = (2.5.dp.toPx()).coerceAtMost(size.width / (count * 3.5f))
                val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                val brush = Brush.verticalGradient(
                    0f to colors.high,
                    0.48f to colors.mid,
                    1f to colors.low
                )

                when (renderStyle) {
                    VisualizerRenderStyle.CURVE_AREA -> {
                        if (count >= 2) {
                            val linePath = Path()
                            val fillPath = Path()
                            val stepX = size.width / (count - 1)
                            fun pt(i: Int): Offset {
                                val x = i * stepX
                                val y = size.height * (1f - bars[i].coerceIn(0.02f, 1f))
                                return Offset(x, y)
                            }
                            val p0 = pt(0)
                            linePath.moveTo(p0.x, p0.y)
                            fillPath.moveTo(0f, size.height)
                            fillPath.lineTo(p0.x, p0.y)
                            for (i in 1 until count) {
                                val prev = pt(i - 1)
                                val curr = pt(i)
                                val midX = (prev.x + curr.x) / 2f
                                val midY = (prev.y + curr.y) / 2f
                                linePath.quadraticTo(prev.x, prev.y, midX, midY)
                                fillPath.quadraticTo(prev.x, prev.y, midX, midY)
                            }
                            val pLast = pt(count - 1)
                            linePath.lineTo(pLast.x, pLast.y)
                            fillPath.lineTo(pLast.x, pLast.y)
                            fillPath.lineTo(size.width, size.height)
                            fillPath.close()

                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    0f to colors.high.copy(alpha = 0.55f),
                                    0.5f to colors.mid.copy(alpha = 0.35f),
                                    1f to colors.low.copy(alpha = 0.14f)
                                )
                            )
                            drawPath(
                                path = linePath,
                                color = colors.trace,
                                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                    }
                    VisualizerRenderStyle.BARS_LED -> {
                        val segments = 16
                        val segGap = 2.dp.toPx()
                        val segH = ((size.height - segGap * (segments - 1)) / segments).coerceAtLeast(2f)
                        bars.forEachIndexed { idx, amp ->
                            val x = idx * (barWidth + gap)
                            val activeSegs = (amp.coerceIn(0.02f, 1f) * segments).toInt().coerceAtLeast(1)
                            for (s in 0 until segments) {
                                val segY = size.height - (s + 1) * (segH + segGap) + segGap
                                val segColor = when {
                                    s >= (segments * 0.78f).toInt() -> colors.high
                                    s >= (segments * 0.48f).toInt() -> colors.mid
                                    else -> colors.low
                                }
                                drawRoundRect(
                                    color = if (s < activeSegs) segColor else colors.grid.copy(alpha = 0.28f),
                                    topLeft = Offset(x, segY),
                                    size = Size(barWidth, segH),
                                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                                )
                            }
                            if (showPeakHold) {
                                val capSeg = (peakCaps.getOrElse(idx) { amp }.coerceIn(0.03f, 1f) * (segments - 1))
                                    .toInt()
                                    .coerceIn(0, segments - 1)
                                val capY = size.height - (capSeg + 1) * (segH + segGap) + segGap
                                drawRoundRect(
                                    color = colors.peakCap,
                                    topLeft = Offset(x, capY),
                                    size = Size(barWidth, segH),
                                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                                )
                            }
                        }
                    }
                    VisualizerRenderStyle.MIRROR_SYMMETRIC -> {
                        val midY = size.height / 2f
                        bars.forEachIndexed { idx, amp ->
                            val x = idx * (barWidth + gap)
                            val halfH = (midY * amp.coerceIn(0.02f, 1f))
                            drawRoundRect(
                                brush = brush,
                                topLeft = Offset(x, midY - halfH),
                                size = Size(barWidth, halfH * 2f),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                    }
                    VisualizerRenderStyle.BARS_SOLID -> {
                        bars.forEachIndexed { idx, amp ->
                            val clamped = amp.coerceIn(0.02f, 1f)
                            val x = idx * (barWidth + gap)
                            val barH = size.height * clamped
                            val top = size.height - barH

                            drawRoundRect(
                                brush = brush,
                                topLeft = Offset(x, top),
                                size = Size(barWidth, barH),
                                cornerRadius = CornerRadius(barWidth / 3f, barWidth / 3f)
                            )

                            if (showPeakHold) {
                                val capVal = peakCaps.getOrElse(idx) { clamped }.coerceIn(0.03f, 1f)
                                val capY = (size.height - size.height * capVal)
                                    .coerceIn(0f, size.height - 3.dp.toPx())
                                drawRoundRect(
                                    color = colors.peakCap,
                                    topLeft = Offset(x, capY),
                                    size = Size(barWidth, 2.5.dp.toPx()),
                                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                                )
                            }
                        }
                    }
                }
            }

            if (showLabels) {
                FrequencyAxisLabels(minFreqHz = minFreqHz, maxFreqHz = maxFreqHz, color = colors.grid)
            }
        }
    }
}

@Composable
private fun FrequencyAxisLabels(minFreqHz: Int, maxFreqHz: Int, color: Color) {
    val midHz = kotlin.math.sqrt(minFreqHz.toDouble() * maxFreqHz.toDouble()).toInt()
    fun fmtHz(hz: Int): String = if (hz >= 1000) {
        String.format(Locale.ROOT, "%.1fk", hz / 1000f).replace(".0k", "k")
    } else "${hz}Hz"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val labelColor = color.copy(alpha = 1f).let { Color(0xFF94A3B8) }
        Text(fmtHz(minFreqHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
        Text(fmtHz(midHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
        Text(fmtHz(maxFreqHz), style = MaterialTheme.typography.labelSmall, color = labelColor)
    }
}

@Composable
fun MusicalSpectrumCanvas(
    bars: List<Float>,
    peakCaps: List<Float>,
    colors: VisualizerPaletteColors,
    showGrid: Boolean,
    showLabels: Boolean,
    modifier: Modifier = Modifier
) {
    val noteBars = AudioSpectrumMonitor.resampleBars(bars, 24)
    val noteCaps = AudioSpectrumMonitor.resampleBars(peakCaps, 24)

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
                val count = noteBars.size.coerceAtLeast(1)
                val gap = 3.dp.toPx()
                val colW = (size.width - gap * (count - 1)) / count
                if (showGrid) {
                    // 按八度（每 4 栏）绘竖直分隔线
                    for (i in 0 until count step 4) {
                        val x = i * (colW + gap) - gap / 2f
                        drawLine(colors.grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    }
                    for (s in 1..3) {
                        val y = size.height * (s / 4f)
                        drawLine(colors.grid.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    }
                }

                val dominantIdx = noteBars.indices.maxByOrNull { noteBars[it] } ?: -1
                noteBars.forEachIndexed { idx, amp ->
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
                        cornerRadius = CornerRadius(colW / 2.5f, colW / 2.5f)
                    )
                    val capY = (size.height - size.height * noteCaps[idx].coerceIn(0.04f, 1f))
                        .coerceIn(0f, size.height - 3.dp.toPx())
                    drawRoundRect(
                        color = colors.peakCap,
                        topLeft = Offset(x, capY),
                        size = Size(colW, 2.5.dp.toPx()),
                        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                    )
                }
            }
            if (showLabels) {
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
    bars: List<Float>,
    colors: VisualizerPaletteColors,
    showGrid: Boolean,
    modifier: Modifier = Modifier
) {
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
            val midY = size.height / 2f
            if (showGrid) {
                drawLine(colors.grid, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx())
                drawLine(colors.grid.copy(alpha = 0.5f), Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), strokeWidth = 1.dp.toPx())
                drawLine(colors.grid.copy(alpha = 0.5f), Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), strokeWidth = 1.dp.toPx())
            }

            val count = bars.size.coerceAtLeast(1)
            val gap = (3.dp.toPx()).coerceAtMost(size.width / (count * 3f))
            val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.5f)
            val brush = Brush.verticalGradient(
                0f to colors.high,
                0.35f to colors.mid,
                0.5f to colors.low,
                0.65f to colors.mid,
                1f to colors.high
            )

            bars.forEachIndexed { idx, amp ->
                val halfH = (midY * 0.94f) * amp.coerceIn(0.03f, 1f)
                val x = idx * (barW + gap)
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(x, midY - halfH),
                    size = Size(barW, halfH * 2f),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            }
        }
    }
}

@Composable
fun OscilloscopeCanvas(
    waveform: List<Float>,
    colors: VisualizerPaletteColors,
    lineWidthDp: Float = 2.2f,
    showGrid: Boolean = true,
    showFill: Boolean = true,
    modifier: Modifier = Modifier
) {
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
            val midY = size.height / 2f
            if (showGrid) {
                for (i in 1..3) {
                    val y = size.height * (i / 4f)
                    drawLine(colors.grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
                for (i in 1..5) {
                    val x = size.width * (i / 6f)
                    drawLine(colors.grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                }
            } else {
                drawLine(colors.grid, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx())
            }

            if (waveform.size < 2) return@Canvas
            val linePath = Path()
            val fillPath = Path()
            val stepX = size.width / (waveform.size - 1)

            fun pointFor(index: Int): Offset {
                val x = index * stepX
                val y = midY - waveform[index].coerceIn(-1f, 1f) * (size.height * 0.42f)
                return Offset(x, y)
            }

            val firstPt = pointFor(0)
            linePath.moveTo(firstPt.x, firstPt.y)
            fillPath.moveTo(firstPt.x, midY)
            fillPath.lineTo(firstPt.x, firstPt.y)

            for (i in 1 until waveform.size) {
                val prev = pointFor(i - 1)
                val curr = pointFor(i)
                val midX = (prev.x + curr.x) / 2f
                val midPtY = (prev.y + curr.y) / 2f
                linePath.quadraticTo(prev.x, prev.y, midX, midPtY)
                fillPath.quadraticTo(prev.x, prev.y, midX, midPtY)
            }
            val lastPt = pointFor(waveform.lastIndex)
            linePath.lineTo(lastPt.x, lastPt.y)
            fillPath.lineTo(lastPt.x, lastPt.y)
            fillPath.lineTo(size.width, midY)
            fillPath.close()

            if (showFill) {
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        0f to colors.trace.copy(alpha = 0.28f),
                        0.5f to colors.low.copy(alpha = 0.08f),
                        1f to colors.trace.copy(alpha = 0.28f)
                    )
                )
            }
            val strokePx = lineWidthDp.coerceIn(1f, 5f).dp.toPx()
            drawPath(
                path = linePath,
                color = colors.trace.copy(alpha = 0.34f),
                style = Stroke(width = strokePx * 2.3f, cap = StrokeCap.Round)
            )
            drawPath(
                path = linePath,
                color = colors.trace,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun LissajousPhaseCanvas(
    waveform: List<Float>,
    colors: VisualizerPaletteColors,
    lineWidthDp: Float = 2.0f,
    showGrid: Boolean = true,
    showLabels: Boolean = true,
    modifier: Modifier = Modifier
) {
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
                val cx = size.width / 2f
                val cy = size.height / 2f
                val radius = minOf(cx, cy) * 0.9f

                if (showGrid) {
                    drawCircle(colors.grid, radius = radius, center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
                    drawLine(colors.grid, Offset(cx - radius, cy), Offset(cx + radius, cy), strokeWidth = 1.dp.toPx())
                    drawLine(colors.grid, Offset(cx, cy - radius), Offset(cx, cy + radius), strokeWidth = 1.dp.toPx())
                    val diag = radius * 0.707f
                    drawLine(
                        colors.grid.copy(alpha = 0.6f),
                        Offset(cx - diag, cy + diag),
                        Offset(cx + diag, cy - diag),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawLine(
                        colors.grid.copy(alpha = 0.6f),
                        Offset(cx - diag, cy - diag),
                        Offset(cx + diag, cy + diag),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                if (waveform.size < 8) return@Canvas
                val lag = (waveform.size / 12).coerceAtLeast(3)
                val path = Path()
                for (i in lag until waveform.size) {
                    val xSample = waveform[i]
                    val ySample = waveform[i - lag]
                    val px = cx + xSample * radius * 0.88f
                    val py = cy - ySample * radius * 0.88f
                    if (i == lag) path.moveTo(px, py) else path.lineTo(px, py)
                }
                val strokePx = lineWidthDp.coerceIn(1f, 4.5f).dp.toPx()
                drawPath(
                    path = path,
                    color = colors.trace.copy(alpha = 0.3f),
                    style = Stroke(width = strokePx * 2.2f, cap = StrokeCap.Round)
                )
                drawPath(
                    path = path,
                    color = colors.trace,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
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
    historyFrames: List<List<Float>>,
    bandCount: Int,
    minFreqHz: Int = 50,
    maxFreqHz: Int = 18000,
    gainMultiplier: Float = 1.0f,
    verticalWaterfall: Boolean = false,
    colors: VisualizerPaletteColors,
    showGrid: Boolean,
    modifier: Modifier = Modifier
) {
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
            val rows = bandCount.coerceIn(16, 48)
            val cols = historyFrames.size.coerceAtLeast(1)

            if (!verticalWaterfall) {
                val colW = size.width / cols.coerceAtLeast(36)
                val rowH = size.height / rows
                historyFrames.forEachIndexed { colIdx, fft48 ->
                    val bands = AudioSpectrumMonitor.extractModuleBars(
                        fft48,
                        rows,
                        minFreqHz,
                        maxFreqHz,
                        gainMultiplier
                    )
                    val x = size.width - (historyFrames.size - colIdx) * colW
                    if (x + colW < 0f) return@forEachIndexed
                    bands.forEachIndexed { bandIdx, amp ->
                        val y = size.height - (bandIdx + 1) * rowH
                        drawRect(
                            color = lerpThermalColor(amp, colors),
                            topLeft = Offset(x, y),
                            size = Size(colW + 0.6f, rowH + 0.6f)
                        )
                    }
                }
            } else {
                // 垂直瀑布图：最新帧在顶部并向下时间轴推进
                val rowH = size.height / cols.coerceAtLeast(36)
                val colW = size.width / rows
                historyFrames.asReversed().forEachIndexed { timeIdx, fft48 ->
                    val bands = AudioSpectrumMonitor.extractModuleBars(
                        fft48,
                        rows,
                        minFreqHz,
                        maxFreqHz,
                        gainMultiplier
                    )
                    val y = timeIdx * rowH
                    if (y > size.height) return@forEachIndexed
                    bands.forEachIndexed { bandIdx, amp ->
                        val x = bandIdx * colW
                        drawRect(
                            color = lerpThermalColor(amp, colors),
                            topLeft = Offset(x, y),
                            size = Size(colW + 0.6f, rowH + 0.6f)
                        )
                    }
                }
            }

            if (showGrid) {
                for (i in 1..3) {
                    val y = size.height * (i / 4f)
                    drawLine(
                        color = colors.grid.copy(alpha = 0.65f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }
        }
    }
}

private fun lerpThermalColor(amp: Float, colors: VisualizerPaletteColors): Color {
    val v = amp.coerceIn(0f, 1f)
    return when {
        v < 0.08f -> colors.background
        v < 0.42f -> {
            val t = (v - 0.08f) / 0.34f
            androidx.compose.ui.graphics.lerp(colors.background, colors.low, t)
        }
        v < 0.75f -> {
            val t = (v - 0.42f) / 0.33f
            androidx.compose.ui.graphics.lerp(colors.low, colors.mid, t)
        }
        else -> {
            val t = (v - 0.75f) / 0.25f
            androidx.compose.ui.graphics.lerp(colors.mid, colors.high, t)
        }
    }
}

@Composable
fun AnalogVuMeterCanvas(
    rmsLevel: Float,
    peakLevel: Float,
    peakDbfs: Float,
    ledBarOnly: Boolean = false,
    colors: VisualizerPaletteColors,
    modifier: Modifier = Modifier
) {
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
                        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = colors.high,
                        startAngle = startDeg + sweepDeg * 0.78f,
                        sweepAngle = sweepDeg * 0.22f,
                        useCenter = false,
                        topLeft = Offset(pivot.x - radius, pivot.y - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                    )

                    for (tick in 0..10) {
                        val deg = startDeg + sweepDeg * (tick / 10f)
                        val rad = Math.toRadians(deg.toDouble())
                        val innerR = radius * if (tick % 2 == 0) 0.82f else 0.88f
                        val outerR = radius * 0.96f
                        val p1 = Offset(
                            pivot.x + (innerR * cos(rad)).toFloat(),
                            pivot.y + (innerR * sin(rad)).toFloat()
                        )
                        val p2 = Offset(
                            pivot.x + (outerR * cos(rad)).toFloat(),
                            pivot.y + (outerR * sin(rad)).toFloat()
                        )
                        drawLine(
                            color = if (tick >= 8) colors.high else colors.grid.copy(alpha = 0.95f),
                            start = p1,
                            end = p2,
                            strokeWidth = 2.dp.toPx()
                        )
                    }

                    val needleNorm = rmsLevel.coerceIn(0f, 1f)
                    val needleDeg = startDeg + sweepDeg * needleNorm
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
                } else {
                    // 双排 LED 电平条模式（RMS + Peak）
                    val ledCount = 24
                    val ledW = (size.width - (ledCount - 1) * 3.dp.toPx()) / ledCount
                    fun drawSegRow(level: Float, top: Float, h: Float) {
                        val activeLeds = (level.coerceIn(0f, 1f) * ledCount).toInt()
                        for (i in 0 until ledCount) {
                            val segColor = when {
                                i >= 19 -> colors.high
                                i >= 14 -> colors.mid
                                else -> colors.low
                            }
                            drawRoundRect(
                                color = if (i < activeLeds) segColor else colors.grid.copy(alpha = 0.45f),
                                topLeft = Offset(i * (ledW + 3.dp.toPx()), top),
                                size = Size(ledW, h),
                                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                            )
                        }
                    }
                    val rowH = (size.height * 0.22f).coerceIn(10.dp.toPx(), 24.dp.toPx())
                    drawSegRow(rmsLevel, size.height * 0.34f, rowH)
                    drawSegRow(peakLevel, size.height * 0.64f, rowH)
                }

                if (!ledBarOnly) {
                    val ledCount = 20
                    val ledW = (size.width - (ledCount - 1) * 3.dp.toPx()) / ledCount
                    val ledY = size.height - 8.dp.toPx()
                    val activeLeds = (peakLevel.coerceIn(0f, 1f) * ledCount).toInt()
                    for (i in 0 until ledCount) {
                        val active = i < activeLeds
                        val segColor = when {
                            i >= 16 -> colors.high
                            i >= 12 -> colors.mid
                            else -> colors.low
                        }
                        drawRoundRect(
                            color = if (active) segColor else colors.grid.copy(alpha = 0.5f),
                            topLeft = Offset(i * (ledW + 3.dp.toPx()), ledY),
                            size = Size(ledW, 5.dp.toPx()),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                        )
                    }
                }
            }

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
                    text = String.format(Locale.ROOT, "%.1f dBFS", peakDbfs),
                    style = MonoMetricStyle,
                    color = if (peakDbfs > -3f) colors.high else colors.peakCap
                )
            }
        }
    }
}

@Composable
fun RadialSpectrumCanvas(
    bars: List<Float>,
    rmsLevel: Float,
    symmetric: Boolean = false,
    colors: VisualizerPaletteColors,
    showGrid: Boolean,
    modifier: Modifier = Modifier
) {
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
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = minOf(size.width, size.height) * 0.46f
            val baseRingR = maxR * (0.42f + rmsLevel.coerceIn(0f, 1f) * 0.06f)

            if (showGrid) {
                drawCircle(
                    color = colors.grid,
                    radius = baseRingR,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
                drawCircle(
                    color = colors.grid.copy(alpha = 0.6f),
                    radius = maxR,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            val count = bars.size.coerceAtLeast(8)
            val angleStep = (2.0 * PI) / count
            for (i in 0 until count) {
                val amp = bars[i].coerceIn(0.05f, 1f)
                val angle = -PI / 2.0 + i * angleStep
                val outLen = (maxR - baseRingR) * amp
                val inLen = if (symmetric) (baseRingR * 0.45f) * amp else 0f
                val start = Offset(
                    center.x + ((baseRingR - inLen) * cos(angle)).toFloat(),
                    center.y + ((baseRingR - inLen) * sin(angle)).toFloat()
                )
                val end = Offset(
                    center.x + ((baseRingR + outLen) * cos(angle)).toFloat(),
                    center.y + ((baseRingR + outLen) * sin(angle)).toFloat()
                )
                val c = when {
                    amp > 0.72f -> colors.high
                    amp > 0.4f -> colors.mid
                    else -> colors.low
                }
                drawLine(
                    color = c,
                    start = start,
                    end = end,
                    strokeWidth = (3.2.dp.toPx()).coerceAtLeast(1.8f),
                    cap = StrokeCap.Round
                )
            }

            drawCircle(
                color = colors.trace.copy(alpha = 0.22f + rmsLevel * 0.35f),
                radius = baseRingR * (if (symmetric) 0.45f else 0.72f),
                center = center
            )
        }
    }
}

@Composable
fun WaveEnvelopeCanvas(
    envelopeHistory: List<Float>,
    colors: VisualizerPaletteColors,
    showGrid: Boolean,
    showLabels: Boolean,
    peakDbfs: Float,
    modifier: Modifier = Modifier
) {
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
                val midY = size.height / 2f
                if (showGrid) {
                    drawLine(colors.grid, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx())
                    drawLine(colors.grid.copy(alpha = 0.5f), Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), strokeWidth = 1.dp.toPx())
                    drawLine(colors.grid.copy(alpha = 0.5f), Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), strokeWidth = 1.dp.toPx())
                }

                val count = envelopeHistory.size.coerceAtLeast(1)
                val totalSlots = count.coerceAtLeast(64)
                val stepW = size.width / totalSlots
                val barW = (stepW * 0.72f).coerceAtLeast(1.5f)
                val brush = Brush.verticalGradient(
                    0f to colors.high,
                    0.5f to colors.low,
                    1f to colors.high
                )

                envelopeHistory.forEachIndexed { idx, amp ->
                    val x = size.width - (envelopeHistory.size - idx) * stepW
                    if (x < 0f) return@forEachIndexed
                    val halfH = (midY * 0.88f) * amp.coerceIn(0.03f, 1f)
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(x, midY - halfH),
                        size = Size(barW, halfH * 2f),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }

            if (showLabels) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("WAVE ENVELOPE", style = MaterialTheme.typography.labelSmall, color = colors.trace)
                    Text(
                        String.format(Locale.ROOT, "%.1f dBFS", peakDbfs),
                        style = MonoMetricStyle,
                        color = colors.peakCap
                    )
                }
            }
        }
    }
}

@Composable
fun AudioTelemetryModuleView(
    snapshot: BluetoothAudioSnapshot,
    frame: AudioVisualFrame,
    colors: VisualizerPaletteColors,
    modifier: Modifier = Modifier
) {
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
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = String.format(Locale.ROOT, "PEAK %.1f dBFS", frame.peakDbfs),
                    style = MonoMetricStyle,
                    color = colors.peakCap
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
                    color = Color(0xFFE2E8F0)
                )
                Text(
                    text = srcAnalysis?.label ?: "数据源状态：等待音频",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.mid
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
                        color = Color(0xFF94A3B8)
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
                    progress = { frame.rmsLevel.coerceIn(0f, 1f) },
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

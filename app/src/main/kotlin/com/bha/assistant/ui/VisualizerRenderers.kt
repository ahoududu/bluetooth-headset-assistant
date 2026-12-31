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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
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
import com.bha.assistant.service.AlbumColorPalette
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
    val smoothedWaveRight = FloatArray(192)
    @Volatile
    var hasStereoWaveform: Boolean = false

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
    var beatPulse: Float = 0f
    var bassPunch: Float = 0f
    var beatCount: Long = 0L
    @Volatile
    var albumPalette: AlbumColorPalette? = null
    var waveformLen: Int = 192
    var actualMinFreqHz: Double = AudioSpectrumMonitor.BASE_MIN_FREQ_HZ
    var actualMaxFreqHz: Double = AudioSpectrumMonitor.BASE_MAX_FREQ_HZ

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
    cardTheme: VisualizerCardTheme = VisualizerCardTheme.DARK_SLATE,
    albumPalette: AlbumColorPalette? = null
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
        VisualizerPalette.ALBUM_DYNAMIC -> if (albumPalette != null) {
            VisualizerPaletteColors(
                background = Color(albumPalette.backgroundArgb),
                grid = Color(albumPalette.gridArgb),
                low = Color(albumPalette.lowArgb),
                mid = Color(albumPalette.midArgb),
                high = Color(albumPalette.highArgb),
                peakCap = Color(albumPalette.peakCapArgb),
                trace = Color(albumPalette.traceArgb)
            )
        } else {
            VisualizerPaletteColors(
                background = Color(0xFF0A111D),
                grid = Color(0xFF1D2C45),
                low = Color(0xFF38BDF8),
                mid = Color(0xFFE879F9),
                high = Color(0xFFFDE047),
                peakCap = Color(0xFFF8FAFC),
                trace = Color(0xFF67E8F9)
            )
        }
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
    val albumPal = runtime.albumPalette
    val colors = remember(config.palette, config.cardTheme, albumPal) {
        resolveVisualizerPalette(config.palette, config.cardTheme, albumPal)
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
            lineWidthDp = config.lineWidthDp,
            glowIntensity = config.glowIntensity,
            ledBarOnly = config.renderStyle == VisualizerRenderStyle.BARS_LED,
            showGrid = config.showGrid,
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
            glowIntensity = config.glowIntensity,
            cornerRadiusDp = config.cornerRadiusDp,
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
        VisualizerWidgetType.AGSL_LIQUID_NEBULA -> AgslShaderVisualizerCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors,
            holographicMode = false
        )
        VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA -> AgslShaderVisualizerCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors,
            holographicMode = true
        )
        VisualizerWidgetType.CHLADNI_RESONANCE -> ChladniResonanceCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.SPHERE_LAT_LON_GLOBE -> SphereLatLonGlobeCanvas(
            modifier = modifier,
            config = config,
            runtime = runtime,
            colors = colors
        )
        VisualizerWidgetType.INK_WASH_DIFFUSION -> InkWashDiffusionCanvas(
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
    val curveStroke = remember(density, config.lineWidthDp) {
        Stroke(width = with(density) { config.lineWidthDp.coerceIn(1.0f, 5.0f).dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val glowStroke = remember(density, config.lineWidthDp) {
        Stroke(width = with(density) { (config.lineWidthDp.coerceIn(1.0f, 5.0f) * 2.5f).dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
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
                    modBars48, barsScratch, config.barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier,
                    runtime.actualMinFreqHz, runtime.actualMaxFreqHz
                ).coerceAtLeast(1)
                AudioSpectrumMonitor.extractModuleBarsInto(
                    modCaps48, capsScratch, count, config.minFreqHz, config.maxFreqHz, config.gainMultiplier,
                    runtime.actualMinFreqHz, runtime.actualMaxFreqHz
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
                val glowAlpha = config.glowIntensity.coerceIn(0f, 1f)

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
                            if (glowAlpha > 0.05f) {
                                drawPath(
                                    path = linePath,
                                    color = colors.trace.copy(alpha = glowAlpha * 0.45f),
                                    style = glowStroke
                                )
                            }
                            drawPath(
                                path = linePath,
                                color = colors.trace,
                                style = curveStroke
                            )
                            if (config.showPeakHold) {
                                val peakDotR = (curveStroke.width * 0.72f).coerceIn(1.5.dp.toPx(), 3.2.dp.toPx())
                                for (i in 0 until count) {
                                    val px = i * stepX
                                    val py = (size.height * (1f - capsScratch[i].coerceIn(0.03f, 1f))).coerceIn(0f, size.height)
                                    drawCircle(
                                        color = colors.peakCap.copy(alpha = 0.85f),
                                        radius = peakDotR,
                                        center = Offset(px, py)
                                    )
                                }
                            }
                        }
                    }
                    VisualizerRenderStyle.BARS_LED -> {
                        val segments = 16
                        val segGap = 2.dp.toPx()
                        val segH = ((size.height - segGap * (segments - 1)) / segments).coerceAtLeast(2f)
                        val r = CornerRadius(barCornerPx.coerceAtMost(segH / 2f), barCornerPx.coerceAtMost(segH / 2f))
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
                        val r = CornerRadius(barCornerPx, barCornerPx)
                        for (idx in 0 until count) {
                            val amp = barsScratch[idx].coerceIn(0.02f, 1f)
                            val x = idx * (barWidth + gap)
                            val halfH = midY * amp
                            if (glowAlpha > 0.1f && amp > 0.3f) {
                                drawRoundRect(
                                    color = colors.trace.copy(alpha = glowAlpha * 0.24f),
                                    topLeft = Offset(x - 1.dp.toPx(), midY - halfH - 1.dp.toPx()),
                                    size = Size(barWidth + 2.dp.toPx(), halfH * 2f + 2.dp.toPx()),
                                    cornerRadius = r
                                )
                            }
                            drawRoundRect(
                                brush = barBrush,
                                topLeft = Offset(x, midY - halfH),
                                size = Size(barWidth, halfH * 2f),
                                cornerRadius = r
                            )
                            if (config.showPeakHold) {
                                val capHalfH = (midY * capsScratch[idx].coerceIn(0.03f, 1f)).coerceIn(2.dp.toPx(), midY)
                                val capH = 2.dp.toPx()
                                drawRoundRect(
                                    color = colors.peakCap.copy(alpha = 0.9f),
                                    topLeft = Offset(x, (midY - capHalfH - capH * 0.5f).coerceAtLeast(0f)),
                                    size = Size(barWidth, capH),
                                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                                )
                                drawRoundRect(
                                    color = colors.peakCap.copy(alpha = 0.9f),
                                    topLeft = Offset(x, (midY + capHalfH - capH * 0.5f).coerceAtMost(size.height - capH)),
                                    size = Size(barWidth, capH),
                                    cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                                )
                            }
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

                            if (glowAlpha > 0.1f && clamped > 0.28f) {
                                drawRoundRect(
                                    color = colors.mid.copy(alpha = glowAlpha * 0.22f * clamped),
                                    topLeft = Offset(x - 1.dp.toPx(), (top - 2.dp.toPx()).coerceAtLeast(0f)),
                                    size = Size(barWidth + 2.dp.toPx(), barH + 2.dp.toPx()),
                                    cornerRadius = r
                                )
                            }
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
                    moduleId = config.id,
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
    moduleId: String? = null,
    accentColor: Color = Color(0xFF7DD3FC)
) {
    runtime?.telemetryTick
    val (peakHz, peakNote) = if (runtime != null) {
        val sourceBars = moduleId?.let { runtime.barsArrayFor(it) } ?: runtime.baseSmoothBars
        val sliced = FloatArray(32)
        AudioSpectrumMonitor.extractModuleBarsInto(
            bars48 = sourceBars,
            out = sliced,
            targetCount = 32,
            minFreqHz = minFreqHz,
            maxFreqHz = maxFreqHz,
            gainMultiplier = 1f,
            actualMinFreqHz = runtime.actualMinFreqHz,
            actualMaxFreqHz = runtime.actualMaxFreqHz
        )
        AudioSpectrumMonitor.detectPeakFrequencyAndNote(sliced, minFreqHz, maxFreqHz)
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
                val glowAlpha = config.glowIntensity.coerceIn(0f, 1f)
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
                    if (glowAlpha > 0.08f && (isDominant || amp > 0.35f)) {
                        drawRoundRect(
                            color = barColor.copy(alpha = glowAlpha * 0.28f),
                            topLeft = Offset(x - 1.dp.toPx(), (size.height - h - 2.dp.toPx()).coerceAtLeast(0f)),
                            size = Size(colW + 2.dp.toPx(), h + 2.dp.toPx()),
                            cornerRadius = rBar
                        )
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
            val glowAlpha = config.glowIntensity.coerceIn(0f, 1f)

            for (idx in 0 until count) {
                val amp = barsScratch[idx].coerceIn(0.03f, 1f)
                val halfH = (midY * 0.94f) * amp
                val x = idx * (barW + gap)
                if (glowAlpha > 0.08f && amp > 0.28f) {
                    drawRoundRect(
                        color = colors.trace.copy(alpha = glowAlpha * 0.24f),
                        topLeft = Offset(x - 1.dp.toPx(), midY - halfH - 1.dp.toPx()),
                        size = Size(barW + 2.dp.toPx(), halfH * 2f + 2.dp.toPx()),
                        cornerRadius = r
                    )
                }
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
                val gain = gainMultiplier.coerceIn(0.3f, 2.5f)
                val drawRadius = radius * 0.88f
                path.reset()
                if (runtime.hasStereoWaveform) {
                    for (i in 0 until n) {
                        val xSample = (runtime.smoothedWave[i] * gain).coerceIn(-1f, 1f)
                        val ySample = (runtime.smoothedWaveRight[i] * gain).coerceIn(-1f, 1f)
                        val px = cx + xSample * drawRadius
                        val py = cy - ySample * drawRadius
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                } else {
                    val lag = (n / 12).coerceAtLeast(3)
                    for (i in lag until n) {
                        val xSample = (runtime.smoothedWave[i] * gain).coerceIn(-1f, 1f)
                        val ySample = (runtime.smoothedWave[i - lag] * gain).coerceIn(-1f, 1f)
                        val px = cx + xSample * drawRadius
                        val py = cy - ySample * drawRadius
                        if (i == lag) path.moveTo(px, py) else path.lineTo(px, py)
                    }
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
                    Text(
                        if (runtime.hasStereoWaveform) "TRUE L/R" else "L/R XY",
                        style = MonoMetricStyle,
                        color = colors.peakCap
                    )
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
    val freqBins = bandCount.coerceIn(16, AudioSpectrumMonitor.SPECTRUM_BINS)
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
    lineWidthDp: Float = 2.5f,
    glowIntensity: Float = 0.35f,
    ledBarOnly: Boolean = false,
    showGrid: Boolean = true,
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
                val glowFactor = glowIntensity.coerceIn(0f, 1f)

                if (!ledBarOnly) {
                    val pivot = Offset(size.width / 2f, size.height * 0.84f)
                    val radius = minOf(size.width * 0.42f, size.height * 0.70f)
                    val startDeg = 215f
                    val sweepDeg = 110f

                    if (glowFactor > 0.08f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(colors.mid.copy(alpha = glowFactor * 0.24f), Color.Transparent),
                                center = pivot,
                                radius = (radius * 1.15f).coerceAtLeast(1f)
                            ),
                            radius = (radius * 1.15f).coerceAtLeast(1f),
                            center = pivot
                        )
                    }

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

                    if (showGrid) {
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
                    }

                    val needleDeg = startDeg + sweepDeg * rmsLevel
                    val needleRad = Math.toRadians(needleDeg.toDouble())
                    val tip = Offset(
                        pivot.x + (radius * 0.90f * cos(needleRad)).toFloat(),
                        pivot.y + (radius * 0.90f * sin(needleRad)).toFloat()
                    )
                    val needlePx = lineWidthDp.coerceIn(1.2f, 4.5f).dp.toPx()
                    if (glowFactor > 0.08f) {
                        drawLine(
                            color = colors.peakCap.copy(alpha = glowFactor * 0.35f),
                            start = pivot,
                            end = tip,
                            strokeWidth = needlePx * 2.4f,
                            cap = StrokeCap.Round
                        )
                    }
                    drawLine(
                        color = colors.peakCap,
                        start = pivot,
                        end = tip,
                        strokeWidth = needlePx,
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
            val rayWidth = (size.minDimension / (count * 2.15f)).coerceIn(2.dp.toPx(), 6.dp.toPx())
            val outSpan = maxR - baseRingR
            val inSpan = baseRingR * 0.45f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)

            // 中心低频脉冲能量晕
            val haloRad = (baseRingR * 0.96f).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.trace.copy(alpha = (0.18f + pulse * 0.34f).coerceIn(0.10f, 0.55f)),
                        colors.low.copy(alpha = 0.08f + glowFactor * 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = haloRad
                ),
                radius = haloRad,
                center = center
            )

            val rayCap = if (config.cornerRadiusDp <= 1.2f) StrokeCap.Butt else StrokeCap.Round
            for (i in 0 until count) {
                val u = i / count.toFloat()
                val amp = barsScratch[i].coerceIn(0.05f, 1f)
                val angle = -PI / 2.0 + i * angleStep
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                val outLen = outSpan * amp
                val inLen = if (symmetric) inSpan * amp else 0f
                val start = Offset(center.x + (baseRingR - inLen) * cosA, center.y + (baseRingR - inLen) * sinA)
                val end = Offset(center.x + (baseRingR + outLen) * cosA, center.y + (baseRingR + outLen) * sinA)
                val c = if (useRainbow) {
                    sampleRainbowLut(u)
                } else {
                    when {
                        amp > 0.72f -> colors.high
                        amp > 0.4f -> colors.mid
                        else -> colors.low
                    }
                }
                if (glowFactor > 0.08f && amp > 0.25f) {
                    drawLine(
                        color = c.copy(alpha = glowFactor * 0.26f),
                        start = start,
                        end = end,
                        strokeWidth = rayWidth * 2.1f,
                        cap = rayCap
                    )
                }
                drawLine(color = c, start = start, end = end, strokeWidth = rayWidth, cap = rayCap)
                if (config.showPeakHold && amp > 0.36f) {
                    val capR = (baseRingR + outLen + 3.dp.toPx()).coerceAtMost(maxR * 1.02f)
                    drawCircle(
                        color = colors.peakCap.copy(alpha = 0.85f),
                        radius = (rayWidth * 0.48f).coerceIn(1.2.dp.toPx(), 2.8.dp.toPx()),
                        center = Offset(center.x + capR * cosA, center.y + capR * sinA)
                    )
                }
            }
        }
    }
}

@Composable
fun WaveEnvelopeCanvas(
    modifier: Modifier = Modifier,
    runtime: StudioVisualizerRuntime,
    gainMultiplier: Float = 1.0f,
    glowIntensity: Float = 0.35f,
    cornerRadiusDp: Float = 4.0f,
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
                val rPx = cornerRadiusDp.coerceIn(0f, 12f).dp.toPx().coerceAtMost(barW / 2f)
                val r = CornerRadius(rPx, rPx)
                val gain = gainMultiplier.coerceIn(0.3f, 2.5f)
                val glowFactor = glowIntensity.coerceIn(0f, 1f)

                for (idx in 0 until count) {
                    val x = size.width - (count - idx) * stepW
                    if (x < 0f) continue
                    val amp = (runtime.envelopeAt(idx) * gain).coerceIn(0.03f, 1f)
                    val halfH = (midY * 0.88f) * amp
                    if (glowFactor > 0.1f && amp > 0.3f) {
                        drawRoundRect(
                            color = colors.trace.copy(alpha = glowFactor * 0.22f),
                            topLeft = Offset(x - 0.8f, midY - halfH - 1f),
                            size = Size(barW + 1.6f, halfH * 2f + 2f),
                            cornerRadius = r
                        )
                    }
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
    val ptX = remember { FloatArray(192) }
    val ptY = remember { FloatArray(192) }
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

                val n = runtime.waveformLen.coerceIn(16, ptX.size)
                for (i in 0 until n) {
                    val frac = i.toFloat() / n
                    val angle = -PI / 2.0 + frac * 2.0 * PI
                    val seamBlend = sin(frac * PI).toFloat()
                    val sample = runtime.smoothedWave[i] * (0.65f + 0.35f * seamBlend)
                    val r = (baseR + sample * ampSpan).coerceIn(maxR * 0.22f, maxR * 1.02f)
                    ptX[i] = cx + (r * cos(angle)).toFloat()
                    ptY[i] = cy + (r * sin(angle)).toFloat()
                }
                path.reset()
                val startMidX = (ptX[n - 1] + ptX[0]) * 0.5f
                val startMidY = (ptY[n - 1] + ptY[0]) * 0.5f
                path.moveTo(startMidX, startMidY)
                for (i in 0 until n) {
                    val next = (i + 1) % n
                    path.quadraticTo(ptX[i], ptY[i], (ptX[i] + ptX[next]) * 0.5f, (ptY[i] + ptY[next]) * 0.5f)
                }
                path.close()

                val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
                val orbitRad = (baseR * 0.92f).coerceAtLeast(1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colors.high.copy(alpha = (0.14f + pulse * 0.28f).coerceIn(0.08f, 0.45f)),
                            colors.mid.copy(alpha = (0.08f + pulse * 0.16f).coerceIn(0.05f, 0.26f)),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = orbitRad
                    ),
                    radius = orbitRad,
                    center = Offset(cx, cy)
                )
                drawPath(path = path, color = colors.mid.copy(alpha = 0.08f + pulse * 0.12f))
                drawPath(path = path, color = colors.trace.copy(alpha = glowIntensity.coerceIn(0f, 1f) * 0.72f), style = glowStroke)
                drawPath(path = path, color = colors.trace, style = mainStroke)
                drawPath(path = path, color = colors.peakCap.copy(alpha = 0.45f), style = Stroke(width = (strokePx * 0.36f).coerceAtLeast(0.8f)))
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
    val particleCount = 84
    val pXNorm = remember { FloatArray(particleCount) { -1f } }
    val pYNorm = remember { FloatArray(particleCount) { 1f } }
    val pVy = remember { FloatArray(particleCount) }
    val pPhase = remember { FloatArray(particleCount) }
    val pHue = remember { FloatArray(particleCount) }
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
                val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
                val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

                if (config.showGrid) {
                    val gridStroke = 1.dp.toPx()
                    for (step in 1..3) {
                        val y = size.height * (step / 4f)
                        drawLine(colors.grid.copy(alpha = 0.55f), Offset(0f, y), Offset(size.width, y), strokeWidth = gridStroke)
                    }
                }

                for (i in 0 until count) {
                    val amp = barsScratch[i].coerceIn(0.02f, 1f)
                    val x = i * (barW + gap)
                    val barH = size.height * amp
                    val u = i / (count - 1f).coerceAtLeast(1f)
                    if (useRainbow) {
                        val barCol = sampleRainbowLut(u)
                        drawRoundRect(
                            color = barCol.copy(alpha = 0.88f),
                            topLeft = Offset(x, size.height - barH),
                            size = Size(barW, barH),
                            cornerRadius = r
                        )
                    } else {
                        drawRoundRect(
                            brush = barBrush,
                            topLeft = Offset(x, size.height - barH),
                            size = Size(barW, barH),
                            cornerRadius = r
                        )
                    }
                    if (glowFactor > 0.08f && amp > 0.28f) {
                        val tipCol = if (useRainbow) sampleRainbowLut(u) else lerp(colors.mid, colors.high, amp)
                        drawCircle(
                            color = tipCol.copy(alpha = amp * glowFactor * 0.24f),
                            radius = (barW * 1.45f).coerceIn(4.dp.toPx(), 12.dp.toPx()),
                            center = Offset(x + barW * 0.5f, size.height - barH)
                        )
                    }
                    if (shouldStepPhysics) {
                        val spawnThresh = (0.065f - glowFactor * 0.032f).coerceIn(0.025f, 0.07f)
                        if (amp - prevPeakBars[i] > spawnThresh && amp > 0.18f) {
                            val slot = particleCursor[0] % particleCount
                            particleCursor[0]++
                            pXNorm[slot] = (x + barW * 0.5f) / size.width.coerceAtLeast(1f)
                            pYNorm[slot] = (1f - amp).coerceIn(0.04f, 0.96f)
                            pVy[slot] = 0.006f + amp * 0.015f
                            pPhase[slot] = (slot * 0.73f + i * 0.41f) % 6.28318f
                            pHue[slot] = u
                            pAlpha[slot] = (0.62f + glowFactor * 0.38f).coerceIn(0.40f, 1f)
                        }
                        prevPeakBars[i] = prevPeakBars[i] * 0.84f + amp * 0.16f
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
                        drawRoundRect(
                            color = colors.peakCap,
                            topLeft = Offset(i * (barW + gap), cy),
                            size = Size(barW, capH),
                            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                        )
                    }
                }

                val particleRadius = 2.2.dp.toPx()
                for (p in 0 until particleCount) {
                    val a = pAlpha[p]
                    if (a > 0.04f && pXNorm[p] in 0f..1f) {
                        val sway = sin((pPhase[p] + pYNorm[p] * 14f).toDouble()).toFloat() * 0.012f
                        val px = ((pXNorm[p] + sway) * size.width).coerceIn(0f, size.width)
                        val py = pYNorm[p] * size.height
                        val pCol = if (useRainbow) sampleRainbowLut(pHue[p]) else lerp(colors.high, colors.peakCap, a)
                        if (glowFactor > 0.08f) {
                            drawCircle(
                                color = pCol.copy(alpha = (a * 0.28f * (0.4f + glowFactor)).coerceIn(0.02f, 0.36f)),
                                radius = particleRadius * (1.8f + a * 0.9f),
                                center = Offset(px, py)
                            )
                        }
                        drawCircle(
                            color = lerp(pCol, Color.White, 0.38f).copy(alpha = a.coerceIn(0f, 1f)),
                            radius = particleRadius * (0.55f + a * 0.55f),
                            center = Offset(px, py)
                        )
                        if (shouldStepPhysics) {
                            pYNorm[p] = (pYNorm[p] - pVy[p]).coerceAtLeast(-0.05f)
                            pPhase[p] = (pPhase[p] + 0.08f) % 6.28318f
                            pAlpha[p] = (a - 0.018f).coerceAtLeast(0f)
                        }
                    }
                }
            }
            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    moduleId = config.id,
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
    val smoothedLayers = remember { Array(16) { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) } }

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

            val layers = (config.barCount / 10 + 5).coerceIn(6, 16)
            val stride = (historyTotal / layers).coerceAtLeast(1)
            val points = config.barCount.coerceIn(16, 128)
            val lineWidthPx = config.lineWidthDp.coerceIn(1.0f, 4.5f)
            val smoothAlpha = (1f - config.smoothingFactor.coerceIn(0.1f, 0.92f) * 0.85f).coerceIn(0.12f, 0.92f)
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
                val layerBuf = smoothedLayers[layer]
                for (pIdx in 0 until points) {
                    layerBuf[pIdx] = layerBuf[pIdx] * (1f - smoothAlpha) + ridgeScratch[pIdx] * smoothAlpha
                    ridgeScratch[pIdx] = layerBuf[pIdx]
                }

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

                // 遮挡填充 + 山脊层叠雾光渐变，呈现立体声学山脉层次
                drawPath(path = fillPath, color = colors.background)
                val ridgeColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                    sampleRainbowLut(depthFrac)
                } else {
                    androidx.compose.ui.graphics.lerp(
                        colors.grid,
                        if (depthFrac > 0.75f) colors.peakCap else colors.trace,
                        (0.28f + depthFrac * 0.72f).coerceIn(0f, 1f)
                    )
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        0f to ridgeColor.copy(alpha = 0.08f + depthFrac * 0.16f),
                        1f to Color.Transparent,
                        startY = (baselineY - ridgeHeight).coerceAtLeast(0f),
                        endY = baselineY
                    )
                )
                if (depthFrac > 0.65f && config.glowIntensity > 0.08f) {
                    drawPath(
                        path = linePath,
                        color = ridgeColor.copy(alpha = config.glowIntensity * 0.30f),
                        style = Stroke(width = (lineWidthPx * (1.5f + depthFrac * 0.9f)).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
                drawPath(
                    path = linePath,
                    color = ridgeColor,
                    style = Stroke(width = (lineWidthPx * (0.50f + depthFrac * 0.55f)).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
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
                        style = Stroke(width = haloStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = ribbonPath,
                        color = baseColor.copy(alpha = 0.88f),
                        style = Stroke(width = ribbonStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // 细微高光亮芯线
                    drawPath(
                        path = ribbonPath,
                        color = Color.White.copy(alpha = 0.24f),
                        style = Stroke(width = (ribbonStrokePx * 0.34f).coerceAtLeast(0.7f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // 桥下水面波光倒影（叠加纵向渐隐与涟漪感）
                    drawPath(
                        path = reflectPath,
                        color = baseColor.copy(alpha = 0.14f + runtime.smoothedRms * 0.18f),
                        style = Stroke(width = ribbonStrokePx * 0.90f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 中心水景散射微光晕
                val pulseRms = runtime.smoothedRms.coerceIn(0f, 1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colors.peakCap.copy(alpha = (0.16f + pulseRms * 0.30f).coerceIn(0.10f, 0.48f)),
                            colors.trace.copy(alpha = glowAlpha * 0.55f),
                            Color.Transparent
                        ),
                        center = Offset(cx, horizonY),
                        radius = maxArchR * 0.58f
                    ),
                    radius = maxArchR * 0.58f,
                    center = Offset(cx, horizonY)
                )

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
                    val rayColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                        sampleRainbowLut(u, alpha = 0.94f)
                    } else {
                        lerp(colors.low, colors.high, u).copy(alpha = 0.94f)
                    }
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

                // 3. 桥心水平脉冲光带与下方细水波纹遮罩
                for (wLine in 1..3) {
                    val wy = horizonY + (size.height - horizonY) * (wLine / 4.2f)
                    drawLine(
                        color = colors.background.copy(alpha = 0.55f),
                        start = Offset(0f, wy),
                        end = Offset(size.width, wy),
                        strokeWidth = 1.6.dp.toPx()
                    )
                }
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
                    moduleId = config.id,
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
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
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

            val ribbonLayers = (config.barCount / 16 + 2).coerceIn(3, 8)
            val samples = config.barCount.coerceIn(24, 96)
            val phaseBase = (tick % 10_000L) * 0.045f
            val baseStroke = config.lineWidthDp.coerceIn(1.2f, 4.5f).dp.toPx()
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.48f)

            for (layer in 0 until ribbonLayers) {
                val frac = layer / (ribbonLayers - 1f).coerceAtLeast(1f)
                val bandStart = (layer * count) / ribbonLayers
                val bandEnd = (((layer + 1) * count) / ribbonLayers).coerceAtLeast(bandStart + 1)
                var bandEnergy = 0f
                for (k in bandStart until bandEnd) bandEnergy += barsScratch[k]
                bandEnergy = (bandEnergy / (bandEnd - bandStart)).coerceIn(0.05f, 1f)

                val layerColor = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                    sampleRainbowLut(frac, alpha = 1f)
                } else {
                    if (frac < 0.5f) lerp(colors.low, colors.mid, frac * 2f) else lerp(colors.mid, colors.high, (frac - 0.5f) * 2f)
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

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        0f to layerColor.copy(alpha = 0.22f + bandEnergy * 0.18f),
                        0.5f to layerColor.copy(alpha = 0.04f),
                        1f to layerColor.copy(alpha = 0.22f + bandEnergy * 0.18f),
                        startY = centerY - maxAmp,
                        endY = centerY + maxAmp
                    )
                )
                drawPath(
                    path = linePath,
                    color = layerColor.copy(alpha = glowAlpha),
                    style = Stroke(width = baseStroke * 2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = linePath,
                    color = layerColor.copy(alpha = 0.94f),
                    style = Stroke(width = baseStroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = linePath,
                    color = Color.White.copy(alpha = 0.34f),
                    style = Stroke(width = (baseStroke * 0.36f).coerceAtLeast(0.7f), cap = StrokeCap.Round, join = StrokeJoin.Round)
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
    val maxCols = 128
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

            if (config.showGrid) {
                val gridC = colors.grid.copy(alpha = 0.30f)
                val gridStroke = 0.8.dp.toPx()
                for (s in 1..3) {
                    val y = size.height * (s / 4f)
                    drawLine(gridC, Offset(0f, y), Offset(size.width, y), strokeWidth = gridStroke)
                }
            }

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
                        colors.peakCap.copy(alpha = (0.85f + amp * 0.15f).coerceIn(0f, 1f))
                    } else {
                        colBaseColor.copy(alpha = (tailAlpha * (0.45f + amp * 0.55f)).coerceIn(0.05f, 0.94f))
                    }
                    if (tIdx == 0 && config.glowIntensity > 0.08f) {
                        drawCircle(
                            color = colBaseColor.copy(alpha = 0.28f * config.glowIntensity.coerceIn(0.2f, 1f)),
                            radius = (colW * 1.15f).coerceIn(4.dp.toPx(), 10.dp.toPx()),
                            center = Offset(x + colW * 0.5f, y + cellH * 0.5f)
                        )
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
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(8)

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = (minOf(cx, cy) * 0.90f).coerceAtLeast(16f)
            val symmetry = (config.barCount / 12 + 4).coerceIn(5, 14)
            val rot = (tick % 10_000L) * 0.012f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.48f)

            if (config.showGrid) {
                val gridStroke = 0.8.dp.toPx()
                drawCircle(colors.grid.copy(alpha = 0.4f), radius = maxR * 0.48f, center = Offset(cx, cy), style = Stroke(gridStroke))
                drawCircle(colors.grid.copy(alpha = 0.4f), radius = maxR * 0.85f, center = Offset(cx, cy), style = Stroke(gridStroke))
            }

            // 外层对称万花筒花瓣 + 内层反向和声星环（花瓣数量随 barCount 明显变化）
            val sectorSteps = (config.barCount / 6).coerceIn(6, 18)
            val totalPts = symmetry * sectorSteps
            val sectorAngle = (2.0 * Math.PI) / symmetry

            outerPath.reset()
            innerPath.reset()

            var prevOx = 0f
            var prevOy = 0f
            var prevIx = 0f
            var prevIy = 0f
            var firstMidOx = 0f
            var firstMidOy = 0f
            var firstMidIx = 0f
            var firstMidIy = 0f

            for (idx in 0..totalPts) {
                val wrapped = idx % totalPts
                val sectorStep = wrapped % sectorSteps
                val halfSector = sectorSteps / 2
                val mirrorIdx = if (sectorStep <= halfSector) sectorStep else (sectorSteps - sectorStep)
                val binIdx = ((mirrorIdx / halfSector.toFloat()) * (count - 1)).toInt().coerceIn(0, count - 1)
                val amp = barsScratch[binIdx].coerceIn(0.04f, 1f)

                val angle = rot + wrapped * ((2.0 * Math.PI) / totalPts)
                val cosA = cos(angle).toFloat()
                val sinA = sin(angle).toFloat()
                val rOuter = maxR * (0.34f + pulse * 0.14f + amp * 0.52f)
                val px = cx + rOuter * cosA
                val py = cy + rOuter * sinA

                val innerAngle = -rot * 1.4f + wrapped * ((2.0 * Math.PI) / totalPts)
                val rInner = maxR * (0.16f + amp * 0.32f)
                val ix = cx + rInner * cos(innerAngle).toFloat()
                val iy = cy + rInner * sin(innerAngle).toFloat()

                if (idx == 0) {
                    prevOx = px
                    prevOy = py
                    prevIx = ix
                    prevIy = iy
                } else {
                    val mOx = (prevOx + px) * 0.5f
                    val mOy = (prevOy + py) * 0.5f
                    val mIx = (prevIx + ix) * 0.5f
                    val mIy = (prevIy + iy) * 0.5f
                    if (idx == 1) {
                        firstMidOx = mOx
                        firstMidOy = mOy
                        firstMidIx = mIx
                        firstMidIy = mIy
                        outerPath.moveTo(mOx, mOy)
                        innerPath.moveTo(mIx, mIy)
                    } else {
                        outerPath.quadraticTo(prevOx, prevOy, mOx, mOy)
                        innerPath.quadraticTo(prevIx, prevIy, mIx, mIy)
                    }
                    prevOx = px
                    prevOy = py
                    prevIx = ix
                    prevIy = iy
                }
            }
            outerPath.quadraticTo(prevOx, prevOy, firstMidOx, firstMidOy)
            innerPath.quadraticTo(prevIx, prevIy, firstMidIx, firstMidIy)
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

            drawPath(
                path = outerPath,
                brush = Brush.radialGradient(
                    colors = listOf(innerColor.copy(alpha = 0.08f), mainColor.copy(alpha = 0.22f + pulse * 0.18f)),
                    center = Offset(cx, cy),
                    radius = maxR
                )
            )
            drawPath(path = outerPath, color = mainColor.copy(alpha = glowAlpha), style = Stroke(width = 6.dp.toPx(), join = StrokeJoin.Round))
            drawPath(
                path = outerPath,
                color = mainColor.copy(alpha = 0.94f),
                style = Stroke(width = config.lineWidthDp.coerceIn(1.2f, 4f).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            drawPath(path = innerPath, color = innerColor.copy(alpha = 0.22f + pulse * 0.20f))
            drawPath(
                path = innerPath,
                color = colors.peakCap.copy(alpha = 0.92f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 放射星芒骨干线 + 端点头星
            for (k in 0 until symmetry) {
                val a = rot + k * sectorAngle
                val spokeR = maxR * (0.44f + pulse * 0.46f)
                val sx = cx + spokeR * cos(a).toFloat()
                val sy = cy + spokeR * sin(a).toFloat()
                val cSpoke = if (config.palette == VisualizerPalette.RAINBOW_PRISM) {
                    sampleRainbowLut(k / symmetry.toFloat(), alpha = 0.62f)
                } else {
                    colors.mid.copy(alpha = 0.56f)
                }
                drawLine(
                    color = cSpoke,
                    start = Offset(cx, cy),
                    end = Offset(sx, sy),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(colors.peakCap.copy(alpha = 0.72f), radius = 2.dp.toPx(), center = Offset(sx, sy))
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.9f), colors.peakCap.copy(alpha = 0.45f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = maxR * (0.14f + pulse * 0.08f)
                ),
                radius = maxR * (0.14f + pulse * 0.08f),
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
    val historyLen = 180 // 高密度保留 180 个轨迹点，即便 128 段且低流速也能完整抛射横跨画布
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
        spawnStardust: Boolean,
        densityTier: Int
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

            // 沿弧线与波峰飘散细腻微光星尘（数量与密度随采样段位缩放）
            if (spawnStardust && (e > 0.18f || (slot % 2 == 0))) {
                val baseBurst = if (e - prevBandEnergy[b] > 0.10f) 2 else 1
                val burstCount = (baseBurst * densityTier).coerceIn(1, 5)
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
                    modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(streamCount)

                val gain = config.gainMultiplier.coerceIn(0.4f, 2.4f)
                val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.1f)
                val densityTier = when {
                    config.barCount >= 96 -> 3
                    config.barCount >= 48 -> 2
                    else -> 1
                }
                val emitIntervalSec = (1f / (44f + config.barCount.coerceIn(16, 128) * 0.35f)).coerceIn(0.010f, 0.025f)

                if (!seeded[0]) {
                    seeded[0] = true
                    val baseInit = FloatArray(streamCount) { 0.09f }
                    repeat(historyLen - 4) {
                        spawnFountainStep(baseInit, speedScale, gain = 0.8f, spawnStardust = false, densityTier = densityTier)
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
                        spawnFountainStep(smoothedBandEnergy, speedScale, gain, spawnStardust = config.showPeakHold, densityTier = densityTier)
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

                val scaleScale = (0.70f + config.cornerRadiusDp.coerceIn(0f, 10f) * 0.08f + (config.lineWidthDp - 2.0f) * 0.22f).coerceIn(0.60f, 1.95f)
                val coreStrokePx = (1.35f * scaleScale).dp.toPx()
                val glowStrokePx = coreStrokePx * 3.1f
                val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
                val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

                fun resolveStreamColor(bIdx: Int): Color {
                    if (useRainbow) return FOUNTAIN_RAINBOW_LEDS[bIdx.coerceIn(0, streamCount - 1)]
                    val t = bIdx / (streamCount - 1f).coerceAtLeast(1f)
                    return if (t < 0.5f) lerp(colors.high, colors.mid, t * 2f)
                    else lerp(colors.mid, colors.low, (t - 0.5f) * 2f)
                }

                // 0. 左下角极光发射源星芒光晕
                val originCenter = Offset(size.width * 0.04f, size.height * 0.955f)
                val originR = (minOf(size.width, size.height) * (0.10f + runtime.smoothedRms.coerceIn(0f, 1f) * 0.08f)).coerceAtLeast(14.dp.toPx())
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.55f),
                            colors.trace.copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        center = originCenter,
                        radius = originR
                    ),
                    radius = originR,
                    center = originCenter
                )

                // 1. 先绘制 7 条连续顺滑的虹彩流光抛物线曲线（尾部随横向扩展平滑渐隐，消除硬截断）
                for (b in 0 until streamCount) {
                    val rawColor = resolveStreamColor(b)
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

                    val tailFadeBrush = Brush.horizontalGradient(
                        0f to rawColor.copy(alpha = 0.96f),
                        0.68f to rawColor.copy(alpha = 0.85f),
                        1f to rawColor.copy(alpha = 0.16f),
                        startX = 0f,
                        endX = size.width
                    )
                    if (glowFactor > 0.05f) {
                        drawPath(
                            path = bandPath,
                            brush = Brush.horizontalGradient(
                                0f to rawColor.copy(alpha = (0.18f + glowFactor * 0.26f).coerceIn(0.10f, 0.45f)),
                                0.72f to rawColor.copy(alpha = glowFactor * 0.16f),
                                1f to Color.Transparent,
                                startX = 0f,
                                endX = size.width
                            ),
                            style = Stroke(width = glowStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                    drawPath(
                        path = bandPath,
                        brush = tailFadeBrush,
                        style = Stroke(width = coreStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // 细亮芯线增强极光质感
                    drawPath(
                        path = bandPath,
                        brush = Brush.horizontalGradient(
                            0f to Color.White.copy(alpha = 0.42f),
                            0.65f to Color.White.copy(alpha = 0.22f),
                            1f to Color.Transparent,
                            startX = 0f,
                            endX = size.width
                        ),
                        style = Stroke(width = (coreStrokePx * 0.38f).coerceAtLeast(0.6f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 2. 再沿轨迹与波峰叠加高密度细腻微粒星尘（随 barCount 切换稀疏/高密度粒子群）
                val microDotR = (0.95f * scaleScale).dp.toPx()
                val ageStep = if (config.barCount >= 64) 1 else 2
                for (b in 0 until streamCount) {
                    val rawColor = resolveStreamColor(b)
                    for (age in 0 until historyLen step ageStep) {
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
                        val baseCol = resolveStreamColor(sBand[s])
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
                    moduleId = config.id,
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
    val samples = 72
    val xCache = remember { FloatArray(samples + 1) }
    val yaCache = remember { FloatArray(samples + 1) }
    val ybCache = remember { FloatArray(samples + 1) }
    val depthCache = remember { FloatArray(samples + 1) }
    val ampCache = remember { FloatArray(samples + 1) }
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
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(12)

            val cy = size.height * 0.5f
            if (config.showGrid) {
                drawLine(colors.grid.copy(alpha = 0.45f), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1.dp.toPx())
            }

            val phase = phaseRef[0]
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.32f).coerceIn(0.08f, 0.52f)
            val strokePx = config.lineWidthDp.coerceIn(1.2f, 4.5f).dp.toPx()
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val twistCycles = 1.8f + config.barCount.coerceIn(16, 128) / 48f

            pathA.reset()
            pathB.reset()
            for (i in 0..samples) {
                val u = i / samples.toFloat()
                val x = u * size.width
                val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                val amp = barsScratch[bin].coerceIn(0.03f, 1f)
                val angle = u * 6.28318f * twistCycles - phase
                val depth = cos(angle.toDouble()).toFloat()
                val env = (0.28f + amp * 0.72f) * size.height * 0.38f
                val offset = sin(angle.toDouble()).toFloat() * env
                val ya = cy + offset
                val yb = cy - offset

                xCache[i] = x
                yaCache[i] = ya
                ybCache[i] = yb
                depthCache[i] = depth
                ampCache[i] = amp

                if (i == 0) {
                    pathA.moveTo(x, ya)
                    pathB.moveTo(x, yb)
                } else {
                    val mx = (xCache[i - 1] + x) * 0.5f
                    pathA.quadraticTo(xCache[i - 1], yaCache[i - 1], mx, (yaCache[i - 1] + ya) * 0.5f)
                    pathB.quadraticTo(xCache[i - 1], ybCache[i - 1], mx, (ybCache[i - 1] + yb) * 0.5f)
                }
            }
            pathA.lineTo(xCache[samples], yaCache[samples])
            pathB.lineTo(xCache[samples], ybCache[samples])

            val colA = if (useRainbow) colors.high else colors.trace
            val colB = if (useRainbow) colors.low else colors.mid
            val targetRungs = (config.barCount / 2).coerceIn(8, 36)
            val rungStride = (samples / targetRungs).coerceAtLeast(1)

            // 1. 先绘制背面螺旋与连杆底色（建立立体前后穿透关系）
            drawPath(pathB, color = colB.copy(alpha = glowAlpha * 0.75f), style = Stroke(strokePx * 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(pathB, color = colB.copy(alpha = 0.78f), style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))

            for (i in 1 until samples step rungStride) {
                val u = i / samples.toFloat()
                val amp = ampCache[i]
                val depth = depthCache[i]
                val rungColor = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, u)
                val rungAlpha = (0.18f + amp * 0.52f + kotlin.math.abs(depth) * 0.14f).coerceIn(0.14f, 0.85f)
                drawLine(
                    brush = Brush.verticalGradient(
                        0f to rungColor.copy(alpha = rungAlpha * 0.7f),
                        0.5f to colors.peakCap.copy(alpha = rungAlpha * 0.35f),
                        1f to rungColor.copy(alpha = rungAlpha * 0.7f),
                        startY = minOf(yaCache[i], ybCache[i]),
                        endY = maxOf(yaCache[i], ybCache[i])
                    ),
                    start = Offset(xCache[i], yaCache[i]),
                    end = Offset(xCache[i], ybCache[i]),
                    strokeWidth = (1.1f + amp * 1.2f).dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // 2. 再绘制前景强发光螺旋链 + 带光晕的双侧光子节点
            drawPath(pathA, color = colA.copy(alpha = glowAlpha), style = Stroke(strokePx * 2.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(pathA, color = colA.copy(alpha = 0.96f), style = Stroke(strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(pathA, color = Color.White.copy(alpha = 0.32f), style = Stroke((strokePx * 0.35f).coerceAtLeast(0.7f), cap = StrokeCap.Round))

            for (i in 1 until samples step rungStride) {
                val u = i / samples.toFloat()
                val amp = ampCache[i]
                val depth = depthCache[i]
                val rungColor = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, u)
                val beadR = (1.8f + amp * 2.4f).dp.toPx()
                val aR = beadR * (0.85f + depth * 0.28f)
                val bR = beadR * (0.85f - depth * 0.28f)
                if (config.glowIntensity > 0.08f) {
                    drawCircle(rungColor.copy(alpha = 0.26f), radius = aR * 2.0f, center = Offset(xCache[i], yaCache[i]))
                    drawCircle(colors.peakCap.copy(alpha = 0.22f), radius = bR * 1.9f, center = Offset(xCache[i], ybCache[i]))
                }
                drawCircle(
                    color = lerp(rungColor, Color.White, 0.28f).copy(alpha = (0.58f + depth * 0.36f).coerceIn(0.25f, 0.98f)),
                    radius = aR,
                    center = Offset(xCache[i], yaCache[i])
                )
                drawCircle(
                    color = colors.peakCap.copy(alpha = (0.55f - depth * 0.35f).coerceIn(0.22f, 0.98f)),
                    radius = bR,
                    center = Offset(xCache[i], ybCache[i])
                )
            }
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
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(12)

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = minOf(cx, cy) * 0.92f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val coreR = maxR * (0.14f + pulse * 0.12f)
            val glowAlpha = (0.16f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.52f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val rot = rotRef[0]

            if (config.showGrid) {
                val gs = 0.8.dp.toPx()
                drawCircle(colors.grid.copy(alpha = 0.36f), radius = maxR * 0.45f, center = Offset(cx, cy), style = Stroke(gs))
                drawCircle(colors.grid.copy(alpha = 0.36f), radius = maxR * 0.88f, center = Offset(cx, cy), style = Stroke(gs))
            }

            // 0. 深空星野微尘点缀
            for (star in 0 until 28) {
                val a = star * 2.39996f + rot * 0.08f
                val dist = maxR * (0.28f + ((star * 37) % 68) / 100f)
                val sx = cx + dist * cos(a.toDouble()).toFloat()
                val sy = cy + dist * sin(a.toDouble()).toFloat() * 0.9f
                val tw = 0.22f + 0.55f * kotlin.math.abs(sin((rot * 1.4f + star).toDouble()).toFloat())
                drawCircle(Color.White.copy(alpha = tw * 0.5f), radius = 1.0.dp.toPx(), center = Offset(sx, sy))
            }

            // 1. 黑洞视界中心光晕 + 倾斜三维吸积环背景半环
            drawOval(
                color = colors.mid.copy(alpha = 0.18f + pulse * 0.22f),
                topLeft = Offset(cx - coreR * 2.4f, cy - coreR * 0.72f),
                size = Size(coreR * 4.8f, coreR * 1.44f),
                style = Stroke(width = (3.2f + pulse * 2.2f).dp.toPx())
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.peakCap.copy(alpha = (0.40f + pulse * 0.42f).coerceIn(0.20f, 0.88f)),
                        colors.high.copy(alpha = (0.30f + pulse * 0.34f).coerceIn(0.15f, 0.75f)),
                        colors.mid.copy(alpha = glowAlpha * 0.7f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = (coreR * 3.1f).coerceAtLeast(1f)
                ),
                radius = (coreR * 3.1f).coerceAtLeast(1f),
                center = Offset(cx, cy)
            )
            drawCircle(color = Color(0xFF020308), radius = coreR * 0.76f, center = Offset(cx, cy))
            drawCircle(
                color = colors.peakCap.copy(alpha = 0.92f),
                radius = coreR * 0.82f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.8.dp.toPx())
            )

            // 2. 阿基米德螺旋星臂光带 + 星尘簇（星臂数与星点密度受 barCount 控制）
            val arms = (config.barCount / 18 + 2).coerceIn(3, 8)
            val armSteps = (config.barCount * 0.7f).toInt().coerceIn(18, 72)
            val armStrokeW = config.lineWidthDp.coerceIn(1.0f, 4.0f).dp.toPx()
            val dotR = (1.1f + config.cornerRadiusDp.coerceIn(0f, 8f) * 0.12f).dp.toPx()
            for (arm in 0 until arms) {
                val baseAngle = rot + arm * (6.28318f / arms)
                val armColor = if (useRainbow) sampleRainbowLut(arm / arms.toFloat()) else lerp(colors.low, colors.high, arm / (arms - 1f))
                armPath.reset()
                var prevX = cx
                var prevY = cy
                for (s in 0 until armSteps) {
                    val u = s / (armSteps - 1f)
                    val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                    val amp = barsScratch[bin].coerceIn(0.02f, 1f)
                    val r = coreR * 0.88f + u * (maxR - coreR * 0.88f) * (0.76f + amp * 0.28f)
                    val a = baseAngle + u * 3.25f + amp * 0.25f
                    val px = cx + r * cos(a.toDouble()).toFloat()
                    val py = cy + r * sin(a.toDouble()).toFloat() * 0.88f
                    if (s == 0) {
                        armPath.moveTo(px, py)
                    } else {
                        armPath.quadraticTo(prevX, prevY, (prevX + px) * 0.5f, (prevY + py) * 0.5f)
                    }
                    prevX = px
                    prevY = py

                    if (amp > 0.14f || s % 2 == 0) {
                        val pAlpha = ((1f - u * 0.62f) * (0.45f + amp * 0.55f)).coerceIn(0.08f, 0.96f)
                        val starCol = if (amp > 0.52f) lerp(armColor, Color.White, 0.55f) else armColor
                        if (amp > 0.42f && config.glowIntensity > 0.1f) {
                            drawCircle(starCol.copy(alpha = pAlpha * 0.28f), radius = dotR * 2.2f, center = Offset(px, py))
                        }
                        drawCircle(
                            color = starCol.copy(alpha = pAlpha),
                            radius = dotR * (0.75f + amp * 0.95f),
                            center = Offset(px, py)
                        )
                    }
                }
                drawPath(
                    path = armPath,
                    color = armColor.copy(alpha = glowAlpha * 0.9f),
                    style = Stroke(width = armStrokeW * 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = armPath,
                    color = lerp(armColor, Color.White, 0.22f).copy(alpha = 0.78f),
                    style = Stroke(width = armStrokeW * 0.85f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // 吸积盘前景高亮弧
            drawArc(
                color = colors.peakCap.copy(alpha = 0.45f + pulse * 0.35f),
                startAngle = 8f,
                sweepAngle = 164f,
                useCenter = false,
                topLeft = Offset(cx - coreR * 2.25f, cy - coreR * 0.64f),
                size = Size(coreR * 4.5f, coreR * 1.28f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            )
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
    val veilTopPath = remember { Path() }
    val veilBasePath = remember { Path() }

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
                modBars, barsScratch, config.barCount.coerceIn(12, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(12)

            val t = timeRef[0]
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val colW = size.width / ribbons
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)

            if (config.showGrid) {
                val gs = 0.7.dp.toPx()
                val gc = colors.grid.copy(alpha = 0.26f)
                for (gx in 1..4) drawLine(gc, Offset(size.width * (gx / 5f), 0f), Offset(size.width * (gx / 5f), size.height), strokeWidth = gs)
                drawLine(gc, Offset(0f, size.height * 0.84f), Offset(size.width, size.height * 0.84f), strokeWidth = gs)
            }

            // 1. 遥远极地夜空微星
            for (s in 0 until 32) {
                val sx = ((s * 73 + 19) % 100) / 100f * size.width
                val sy = ((s * 41 + 7) % 48) / 100f * size.height
                val twinkle = 0.22f + 0.58f * kotlin.math.abs(sin((t * 1.6f + s * 0.9f).toDouble()).toFloat())
                drawCircle(Color.White.copy(alpha = twinkle * 0.6f), radius = (0.85f + (s % 2) * 0.45f).dp.toPx(), center = Offset(sx, sy))
            }

            // 2. 平滑多层极光丝绸渐变幕布（用闭合渐变多边形 + 细微垂直光线融合，完全消除竖条拼接感）
            val baseBottom = size.height * 0.84f
            veilTopPath.reset()
            veilBasePath.reset()
            var prevEdgeX = 0f
            var prevEdgeY = baseBottom

            for (i in 0 until ribbons) {
                val u = i / (ribbons - 1f)
                val amp = barsScratch[i].coerceIn(0.03f, 1f)
                val sway = sin((u * 8.0f + t * 1.15f).toDouble()).toFloat() * size.height * 0.06f +
                    cos((u * 4.1f - t * 0.72f).toDouble()).toFloat() * size.height * 0.04f
                val bottomY = (baseBottom + sway - amp * size.height * 0.14f).coerceIn(size.height * 0.30f, size.height * 0.94f)
                val topY = (bottomY - size.height * (0.30f + amp * 0.58f)).coerceAtLeast(size.height * 0.02f)
                val x = i * colW + colW * 0.5f

                val col = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, u)
                val curtainAlpha = (0.14f + amp * 0.40f + glowFactor * 0.16f).coerceIn(0.08f, 0.72f)
                drawLine(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.38f to col.copy(alpha = curtainAlpha * 0.55f),
                        0.88f to col.copy(alpha = curtainAlpha),
                        1f to colors.peakCap.copy(alpha = (0.45f + amp * 0.42f).coerceIn(0.20f, 0.88f)),
                        startY = topY,
                        endY = bottomY
                    ),
                    start = Offset(x, topY),
                    end = Offset(x, bottomY),
                    strokeWidth = (colW * 1.38f).coerceAtLeast(2.6f),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                )

                if (i == 0) {
                    veilBasePath.moveTo(0f, bottomY)
                    veilTopPath.moveTo(0f, bottomY)
                } else {
                    val mx = (prevEdgeX + x) * 0.5f
                    val my = (prevEdgeY + bottomY) * 0.5f
                    veilBasePath.quadraticTo(prevEdgeX, prevEdgeY, mx, my)
                    veilTopPath.quadraticTo(prevEdgeX, prevEdgeY - size.height * 0.08f, mx, my - size.height * 0.08f)
                }
                prevEdgeX = x
                prevEdgeY = bottomY
            }
            veilBasePath.lineTo(size.width, prevEdgeY)
            veilTopPath.lineTo(size.width, prevEdgeY - size.height * 0.08f)

            drawPath(
                path = veilTopPath,
                color = colors.high.copy(alpha = 0.18f + glowFactor * 0.22f),
                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = veilBasePath,
                color = colors.trace.copy(alpha = (0.24f + glowFactor * 0.30f).coerceIn(0.12f, 0.58f)),
                style = Stroke(width = 5.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = veilBasePath,
                color = colors.peakCap.copy(alpha = 0.90f),
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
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
                    modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
                ).coerceAtLeast(12)

                val horizonY = size.height * 0.62f
                val upperSpan = horizonY * 0.88f
                val lowerSpan = (size.height - horizonY) * 0.86f
                val stepX = size.width / (count - 1).coerceAtLeast(1)
                val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
                val lineStrokePx = config.lineWidthDp.coerceIn(1.0f, 4.5f).dp.toPx()
                val waveT = phaseRef[0]
                val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

                if (config.showGrid) {
                    val gs = 0.7.dp.toPx()
                    val gc = colors.grid.copy(alpha = 0.30f)
                    for (gx in 1..5) {
                        val x = size.width * (gx / 6f)
                        drawLine(gc, Offset(x, 0f), Offset(x, size.height), strokeWidth = gs)
                    }
                    drawLine(gc, Offset(0f, horizonY * 0.5f), Offset(size.width, horizonY * 0.5f), strokeWidth = gs)
                }

                // 夜空闪烁星海背景
                for (s in 0 until 26) {
                    val sx = ((s * 67 + 23) % 100) / 100f * size.width
                    val sy = ((s * 37 + 11) % 44) / 100f * horizonY
                    val tw = 0.20f + 0.55f * kotlin.math.abs(sin((waveT * 0.45f + s * 1.1f).toDouble()).toFloat())
                    drawCircle(Color.White.copy(alpha = tw * 0.52f), radius = 1.0.dp.toPx(), center = Offset(sx, sy))
                }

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

                val skyFillBrush = if (useRainbow) {
                    Brush.horizontalGradient(
                        colors = STUDIO_RAINBOW_STOPS.map { it.copy(alpha = 0.42f) },
                        startX = 0f,
                        endX = size.width
                    )
                } else {
                    Brush.verticalGradient(
                        0f to colors.high.copy(alpha = 0.58f),
                        0.55f to colors.mid.copy(alpha = 0.36f),
                        1f to colors.low.copy(alpha = 0.14f),
                        startY = size.height * 0.05f,
                        endY = horizonY
                    )
                }
                drawPath(path = upperFill, brush = skyFillBrush)

                val lineBrush = if (useRainbow) {
                    Brush.horizontalGradient(STUDIO_RAINBOW_STOPS.toList(), startX = 0f, endX = size.width)
                } else null

                if (lineBrush != null) {
                    drawPath(
                        path = upperLine,
                        brush = Brush.horizontalGradient(
                            STUDIO_RAINBOW_STOPS.map { it.copy(alpha = 0.22f + glowFactor * 0.30f) },
                            startX = 0f,
                            endX = size.width
                        ),
                        style = Stroke(width = 5.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = upperLine,
                        brush = lineBrush,
                        style = Stroke(width = lineStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                } else {
                    drawPath(
                        path = upperLine,
                        color = colors.trace.copy(alpha = 0.20f + glowFactor * 0.32f),
                        style = Stroke(width = lineStrokePx * 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = upperLine,
                        color = colors.peakCap,
                        style = Stroke(width = lineStrokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 下方水波镜像倒影 + 水平波动光泽切片
                drawPath(
                    path = reflFill,
                    brush = if (useRainbow) {
                        Brush.horizontalGradient(
                            STUDIO_RAINBOW_STOPS.map { it.copy(alpha = 0.20f) },
                            startX = 0f,
                            endX = size.width
                        )
                    } else {
                        Brush.verticalGradient(
                            0f to colors.low.copy(alpha = 0.30f),
                            1f to Color.Transparent,
                            startY = horizonY,
                            endY = size.height
                        )
                    }
                )
                drawPath(
                    path = reflLine,
                    color = colors.trace.copy(alpha = 0.34f),
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                for (r in 1..6) {
                    val ry = horizonY + (size.height - horizonY) * (r / 7f)
                    drawLine(
                        color = colors.background.copy(alpha = 0.56f),
                        start = Offset(0f, ry),
                        end = Offset(size.width, ry),
                        strokeWidth = 1.4.dp.toPx()
                    )
                }
                drawLine(
                    color = colors.peakCap.copy(alpha = 0.68f),
                    start = Offset(0f, horizonY),
                    end = Offset(size.width, horizonY),
                    strokeWidth = 1.3.dp.toPx()
                )
            }
            if (config.showLabels) {
                FrequencyAxisLabels(
                    minFreqHz = config.minFreqHz,
                    maxFreqHz = config.maxFreqHz,
                    runtime = runtime,
                    moduleId = config.id,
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
            val beatBoost = runtime.beatPulse.coerceIn(0f, 1f)
            if (tick != lastTick) {
                lastTick = tick
                lastNs = nowNs
                val speed = (0.45f + pulse * 0.85f + beatBoost * 1.35f) * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)
                depthRef[0] = (depthRef[0] + dt * speed) % 1000f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(8)

            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val maxR = kotlin.math.hypot(cx, cy) * 0.95f
            val rings = (config.barCount / 6 + 4).coerceIn(6, 22)
            val sides = when {
                config.barCount <= 24 -> 6
                config.barCount <= 64 -> 8
                else -> 12
            }
            val lineBaseScale = (config.lineWidthDp / 2.2f).coerceIn(0.55f, 1.85f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val glowAlpha = (0.14f + config.glowIntensity.coerceIn(0f, 1f) * 0.30f).coerceIn(0.08f, 0.52f)

            // 中心远景消失点强光核
            val coreGlowR = (maxR * (0.18f + pulse * 0.14f)).coerceAtLeast(16.dp.toPx())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.45f + pulse * 0.35f),
                        colors.high.copy(alpha = 0.25f + glowAlpha * 0.4f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = coreGlowR
                ),
                radius = coreGlowR,
                center = Offset(cx, cy)
            )

            // 中心透视激光射线 + 高速星芒流线（受 showGrid 开关控制参考骨架线）
            val cornerOffset = depthRef[0] * 0.32f
            if (config.showGrid) {
                for (v in 0 until sides) {
                    val angle = cornerOffset + v * (6.28318f / sides)
                    val rayBin = (v * count) / sides
                    val amp = barsScratch[rayBin].coerceIn(0.03f, 1f)
                    val rayCol = if (useRainbow) sampleRainbowLut(v / sides.toFloat()) else colors.grid
                    val cosA = cos(angle.toDouble()).toFloat()
                    val sinA = sin(angle.toDouble()).toFloat()
                    drawLine(
                        brush = Brush.linearGradient(
                            0f to Color.Transparent,
                            0.28f to rayCol.copy(alpha = (0.24f + amp * 0.52f).coerceIn(0.16f, 0.78f)),
                            1f to rayCol.copy(alpha = 0.65f),
                            start = Offset(cx, cy),
                            end = Offset(cx + maxR * cosA, cy + maxR * sinA)
                        ),
                        start = Offset(cx, cy),
                        end = Offset(cx + maxR * cosA, cy + maxR * sinA),
                        strokeWidth = (0.9f + amp * 1.1f).dp.toPx()
                    )
                }
            }

            // 由远到近透视飞来的霓虹光环（环数与边数均由 barCount 控制）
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
                val strokeW = ((0.9f + zNorm * 2.2f) * lineBaseScale).dp.toPx()
                drawPath(
                    path = ringPath,
                    color = col.copy(alpha = alpha * glowAlpha * 1.45f),
                    style = Stroke(width = strokeW * 2.8f, join = StrokeJoin.Round)
                )
                drawPath(
                    path = ringPath,
                    color = col.copy(alpha = alpha),
                    style = Stroke(width = strokeW, join = StrokeJoin.Round)
                )
                if (zNorm > 0.45f) {
                    drawPath(
                        path = ringPath,
                        color = Color.White.copy(alpha = alpha * 0.34f),
                        style = Stroke(width = (strokeW * 0.35f).coerceAtLeast(0.7f))
                    )
                }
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
    val maxNozzles = 19
    val nozzleCount = (config.barCount / 6).coerceIn(5, maxNozzles)
    val jetLevel = remember { FloatArray(maxNozzles) { 0.14f } }

    // 全粒子飘洒水柱系统（上冲细水丝 + 空中微风飘散微雾 + 重力弧线回落池面，彻底无实心光柱）
    // vKind: 0 = 喷口上冲细水丝，1 = 飘散水雾微珠，2 = 弧线抛落水帘，3 = 顶部凝聚大水珠
    val veilCap = 6400
    val vX = remember { FloatArray(veilCap) { -1f } }
    val vY = remember { FloatArray(veilCap) { 2f } }
    val vVx = remember { FloatArray(veilCap) }
    val vVy = remember { FloatArray(veilCap) }
    val vLife = remember { FloatArray(veilCap) }
    val vHueU = remember { FloatArray(veilCap) }
    val vCenterFactor = remember { FloatArray(veilCap) }
    val vFoam = remember { FloatArray(veilCap) }
    val vPhase = remember { FloatArray(veilCap) }
    val vKind = remember { IntArray(veilCap) }
    val veilCursor = remember { intArrayOf(0) }

    // 落地回弹溅起水珠（水滴撞击池面后轻微弹跳落回）
    val bounceCap = 260
    val bX = remember { FloatArray(bounceCap) { -1f } }
    val bY = remember { FloatArray(bounceCap) { 2f } }
    val bVx = remember { FloatArray(bounceCap) }
    val bVy = remember { FloatArray(bounceCap) }
    val bLife = remember { FloatArray(bounceCap) }
    val bHueU = remember { FloatArray(bounceCap) }
    val bounceCursor = remember { intArrayOf(0) }

    // 池面落水涟漪环
    val splashCap = 108
    val spX = remember { FloatArray(splashCap) }
    val spLife = remember { FloatArray(splashCap) }
    val spHueU = remember { FloatArray(splashCap) }
    val spWidth = remember { FloatArray(splashCap) }
    val splashCursor = remember { intArrayOf(0) }

    val phaseRef = remember { floatArrayOf(0f) }
    val emitAccumSec = remember { floatArrayOf(0f) }
    val seeded = remember { booleanArrayOf(false) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    fun nozzleRestTilt(n: Int, phase: Float): Float {
        val mid = (nozzleCount - 1) * 0.5f
        val d = (n - mid) / mid // -1 .. +1
        // 外侧喷口随音乐优雅对称摇曳，形成水舞扇形
        val sweep = sin((phase * 0.55f).toDouble()).toFloat() * 0.060f - 0.010f
        return d * sweep + sin((phase * 0.92f + kotlin.math.abs(d) * 1.4f).toDouble()).toFloat() * 0.014f * d
    }

    fun windBias(phase: Float): Float {
        // 忽左忽右的阵风场（-1.0 .. +1.0）：主周期缓慢左右摆动 + 次级阵风波，让水帘随风歪向一侧且一边水多一边水少
        return (sin((phase * 0.34f).toDouble()).toFloat() * 0.68f +
            sin((phase * 0.83f + 1.15f).toDouble()).toFloat() * 0.32f).coerceIn(-1f, 1f)
    }

    fun emitFountainParticle(
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        hueU: Float,
        centerFactor: Float,
        foam: Float,
        kind: Int,
        seedPhase: Float
    ) {
        // 绝不覆盖还在空中飘落的活跃粒子！扫描空槽位保证每颗水滴完整自由落回水面，绝不半路消失
        var slot = -1
        val start = veilCursor[0] % veilCap
        for (probe in 0 until 128) {
            val idx = (start + probe) % veilCap
            if (vLife[idx] <= 0f) {
                slot = idx
                veilCursor[0] = (idx + 1) % veilCap
                break
            }
        }
        if (slot < 0) return
        vX[slot] = x.coerceIn(-0.08f, 1.08f)
        vY[slot] = y.coerceIn(-0.12f, 0.819f)
        vVx[slot] = vx
        vVy[slot] = vy
        vLife[slot] = 1f
        vHueU[slot] = hueU.coerceIn(0f, 1f)
        vCenterFactor[slot] = centerFactor.coerceIn(0f, 1f)
        vFoam[slot] = foam.coerceIn(0f, 1f)
        vKind[slot] = kind
        vPhase[slot] = seedPhase
    }

    fun spawnWaterVeil(
        levels: FloatArray,
        speedScale: Float,
        phase: Float,
        seedStep: Int
    ) {
        val waterYNorm = 0.82f
        val maxColSpan = 0.68f
        val gravity = 1.12f * speedScale * speedScale
        val jetBurstCount = if (nozzleCount <= 11) 5 else 4
        val wind = windBias(phase)
        val windSign = if (wind >= 0f) 1f else -1f
        val windMag = kotlin.math.abs(wind)

        for (n in 0 until nozzleCount) {
            val u = n / (nozzleCount - 1f)
            val distFromCenter = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
            val centerFactor = (1f - distFromCenter).coerceIn(0f, 1f)
            val amp = levels[n].coerceIn(0.05f, 1.25f)
            val centerScale = 1.15f - distFromCenter * 0.36f
            val hNorm = (0.12f + (amp / 1.25f).pow(0.85f) * maxColSpan * centerScale).coerceIn(0.10f, 0.74f)
            val baseXNorm = 0.09f + u * 0.82f
            val tilt = nozzleRestTilt(n, phase)
            val heightSpreadBoost = 0.72f + hNorm * 0.55f

            // A. 从水面喷口向上喷射收束紧致的细碎高速水丝（以物理初速度 v0 = sqrt(2*g*h) 决定高度）
            for (k in 0 until jetBurstCount) {
                val hSeed = ((n * 37 + seedStep * 13 + k * 19) % 31) / 31f
                val hSeed2 = ((n * 53 + seedStep * 29 + k * 11) % 37) / 37f
                val side = if (windMag > 0.24f && ((k + seedStep) % 3) != 0) windSign else if (((k + seedStep) and 1) == 0) 1f else -1f
                val liftFrac = if (k < 2) hSeed * 0.14f else 0.12f + hSeed * 0.44f
                val targetHeight = hNorm * (0.76f + hSeed2 * 0.28f)
                val remainingRise = (targetHeight * (1f - liftFrac)).coerceAtLeast(0.03f)
                val upSpeed = kotlin.math.sqrt((2f * gravity * remainingRise).toDouble()).toFloat()
                val startX = baseXNorm + tilt * (targetHeight * liftFrac) * 1.15f + side * (0.0008f + hSeed2 * 0.0028f)
                val startY = (waterYNorm - targetHeight * liftFrac).coerceAtLeast(0.04f)
                val fanSpread = (0.0030f + hSeed * 0.0105f + amp * 0.0055f) * heightSpreadBoost
                val spreadVx = (tilt * 0.12f + side * fanSpread + wind * 0.011f) * speedScale
                emitFountainParticle(
                    x = startX,
                    y = startY,
                    vx = spreadVx,
                    vy = -upSpeed,
                    hueU = u,
                    centerFactor = centerFactor,
                    foam = hSeed2,
                    kind = 0,
                    seedPhase = (n * 1.3f + k * 2.1f + hSeed * 6.28f)
                )
            }

            // B. 上段空中收束飘散水花微珠 & 随风偏斜的非对称水帘（顺风侧水多、逆风侧水少）
            val apexXNorm = (baseXNorm + tilt * hNorm * 1.20f + wind * hNorm * 0.055f).coerceIn(0.04f, 0.96f)
            val mistDrops = if (nozzleCount <= 11 && amp > 0.32f) 4 else 3
            for (k in 0 until mistDrops) {
                val j1 = ((n * 17 + seedStep * 23 + k * 13) % 29) / 29f
                val j2 = ((n * 41 + seedStep * 11 + k * 17) % 23) / 23f
                val downwindRoll = ((k * 7 + seedStep + n * 3) % 5)
                val side = if (windMag > 0.16f) {
                    if (downwindRoll != 0) windSign else -windSign
                } else {
                    if ((k and 1) == 0) 1f else -1f
                }
                val isMist = (k % 3) == 0
                val spawnFrac = if (isMist) (0.58f + j1 * 0.40f) else (0.78f + j1 * 0.22f)
                val sx = baseXNorm + (apexXNorm - baseXNorm) * spawnFrac + side * (0.0025f + j2 * 0.0085f) * heightSpreadBoost
                val sy = waterYNorm - hNorm * spawnFrac + j1 * 0.014f
                val sideBiasSpeed = if (side == windSign) (1.02f + windMag * 0.48f) else (0.52f - windMag * 0.22f).coerceAtLeast(0.24f)
                val svx = if (isMist) {
                    (tilt * 0.07f + side * (0.010f + j2 * 0.020f + amp * 0.009f) * heightSpreadBoost * sideBiasSpeed + wind * 0.024f) * speedScale
                } else {
                    (tilt * 0.06f + side * (0.012f + j2 * 0.022f + amp * 0.010f) * heightSpreadBoost * sideBiasSpeed + wind * 0.019f) * speedScale
                }
                val svy = if (isMist) {
                    (-0.07f - j1 * 0.09f * amp) * speedScale
                } else {
                    (-0.025f - j1 * 0.050f * amp) * speedScale
                }
                emitFountainParticle(
                    x = sx,
                    y = sy,
                    vx = svx,
                    vy = svy,
                    hueU = u,
                    centerFactor = centerFactor,
                    foam = j2,
                    kind = if (isMist) 1 else 2,
                    seedPhase = (j1 * 6.28f + n * 0.9f)
                )
            }

            // C. 顶部失速汇聚的晶莹大水珠（kind = 3）：同样收束围绕主水柱顺风下坠
            val beadChance = ((seedStep + n * 7) % 3) == 0 || amp > 0.52f
            if (beadChance) {
                val beadCount = if (nozzleCount <= 11 && amp > 0.58f) 2 else 1
                for (bIdx in 0 until beadCount) {
                    val b1 = ((n * 31 + seedStep * 19 + bIdx * 11) % 29) / 29f
                    val b2 = ((n * 47 + seedStep * 17 + bIdx * 23) % 31) / 31f
                    val side = if (windMag > 0.18f && ((bIdx + seedStep + n) % 4) != 0) {
                        windSign
                    } else {
                        if (((bIdx + seedStep + n) and 1) == 0) 1f else -1f
                    }
                    val crestFrac = 0.88f + b1 * 0.12f
                    val bx = baseXNorm + (apexXNorm - baseXNorm) * crestFrac + side * (0.0025f + b2 * 0.0080f) * heightSpreadBoost
                    val by = waterYNorm - hNorm * crestFrac + (b1 - 0.5f) * 0.012f
                    val bvx = (tilt * 0.05f + side * (0.006f + b2 * 0.015f) * heightSpreadBoost + wind * 0.016f) * speedScale
                    val bvy = (-0.015f - b1 * 0.036f * amp) * speedScale
                    emitFountainParticle(
                        x = bx,
                        y = by,
                        vx = bvx,
                        vy = bvy,
                        hueU = u,
                        centerFactor = centerFactor,
                        foam = 0.45f + b2 * 0.55f,
                        kind = 3,
                        seedPhase = (b2 * 6.28f + n * 1.1f)
                    )
                }
            }
        }
    }

    fun stepWaterVeil(dt: Float, speedScale: Float, phase: Float) {
        val waterYNorm = 0.82f
        val gravity = 1.12f * speedScale * speedScale
        val jetAirDragX = (1f - dt * 0.42f).coerceIn(0.92f, 0.997f)
        val mistAirDragX = (1f - dt * 0.95f).coerceIn(0.88f, 0.995f)
        val wind = windBias(phase)

        for (i in 0 until veilCap) {
            val life = vLife[i]
            if (life <= 0f) continue
            val kind = vKind[i]
            val swayWave = sin((phase * 2.2f + vPhase[i] + vY[i] * 6.5f).toDouble()).toFloat()
            val altFactor = ((waterYNorm - vY[i]) / 0.72f).coerceIn(0.08f, 1.15f)

            // 收束型整体风场推力（保持风向偏斜与一侧水多，但减少无序大范围散开）
            val dragX = if (kind == 1) mistAirDragX else jetAirDragX
            val windStrength = when (kind) {
                1 -> 0.14f
                2 -> 0.095f
                3 -> 0.068f
                else -> 0.055f
            }
            val breezeScale = when (kind) {
                1 -> 0.032f
                3 -> 0.009f
                else -> 0.014f
            }
            val windAccel = wind * windStrength * altFactor * speedScale
            val turbAccel = swayWave * breezeScale * speedScale
            vVx[i] = vVx[i] * dragX + (windAccel + turbAccel) * dt

            // 细微雾滴下落受空气浮力拖慢（0.82g），大水珠（kind=3）略重（1.06g）更具坠落感
            val gravScale = when {
                kind == 1 && vVy[i] > 0f -> 0.82f
                kind == 3 -> 1.06f
                else -> 1.0f
            }
            vVy[i] += gravity * gravScale * dt
            vX[i] += vVx[i] * dt
            vY[i] += vVy[i] * dt

            // 空中不提前消失！完整自由落体直达水面（vY >= waterYNorm）才激起涟漪与反弹水珠
            if (vY[i] >= waterYNorm && vVy[i] > 0f) {
                val hitX = vX[i].coerceIn(0.02f, 0.98f)
                val hueU = vHueU[i].coerceIn(0f, 1f)
                if (kind == 3 || (i % 3) == 0) {
                    val sSlot = splashCursor[0] % splashCap
                    splashCursor[0]++
                    spX[sSlot] = hitX
                    spLife[sSlot] = 1f
                    spHueU[sSlot] = hueU
                    spWidth[sSlot] = if (kind == 3) (1.15f + vFoam[i] * 0.65f) else (0.70f + vFoam[i] * 0.65f)
                }
                if (kind == 3 || (i % 4) == 0) {
                    val bSlot = bounceCursor[0] % bounceCap
                    bounceCursor[0]++
                    val bDir = if (vVx[i] >= 0f) 1f else -1f
                    bX[bSlot] = hitX
                    bY[bSlot] = waterYNorm - 0.004f
                    bVx[bSlot] = vVx[i] * 0.35f + bDir * 0.012f * speedScale
                    bVy[bSlot] = -(if (kind == 3) 0.16f + vFoam[i] * 0.16f else 0.12f + vFoam[i] * 0.14f) * speedScale
                    bLife[bSlot] = 1f
                    bHueU[bSlot] = hueU
                }
                vLife[i] = 0f
            } else if (vX[i] !in -0.14f..1.14f || vY[i] < -0.25f) {
                vLife[i] = 0f
            }
        }

        // 更新落地反弹水珠
        val bounceGrav = 1.15f * speedScale * speedScale
        val bounceFade = dt * 2.2f * speedScale
        for (b in 0 until bounceCap) {
            val bl = bLife[b]
            if (bl <= 0f) continue
            bVy[b] += bounceGrav * dt
            bX[b] += bVx[b] * dt
            bY[b] += bVy[b] * dt
            if (bY[b] >= waterYNorm && bVy[b] > 0f) {
                bLife[b] = 0f
            } else {
                bLife[b] = (bl - bounceFade).coerceAtLeast(0f)
            }
        }

        val spFade = dt * 1.55f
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
                phaseRef[0] = (phaseRef[0] + dt * 1.25f) % 628.318f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(nozzleCount)

            val waterYNorm = 0.82f
            val waterY = size.height * waterYNorm
            val poolDepth = size.height - waterY
            val gain = config.gainMultiplier.coerceIn(0.4f, 2.3f)
            val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.1f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
            val lineScale = (config.lineWidthDp / 2.2f).coerceIn(0.6f, 1.85f)
            val phase = phaseRef[0]

            if (config.showGrid) {
                val gs = 0.7.dp.toPx()
                val gc = colors.grid.copy(alpha = 0.24f)
                for (g in 1..3) {
                    val y = waterY * (g / 4f)
                    drawLine(gc, Offset(0f, y), Offset(size.width, y), strokeWidth = gs)
                }
            }

            val emitIntervalSec = (nozzleCount / (360f * speedScale.coerceIn(0.55f, 1.55f))).coerceIn(0.020f, 0.048f)

            if (!seeded[0]) {
                seeded[0] = true
                val initLevels = FloatArray(nozzleCount) { n ->
                    val dist = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
                    0.26f + (1f - dist) * 0.34f
                }
                repeat(34) { step ->
                    spawnWaterVeil(initLevels, speedScale, phase, seedStep = step)
                    stepWaterVeil(emitIntervalSec, speedScale, phase)
                }
            }

            if (shouldStep) {
                val beatImpulse = runtime.beatPulse.coerceIn(0f, 1f)
                for (n in 0 until nozzleCount) {
                    val distFromCenter = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
                    val binIdx = ((1f - distFromCenter) * (count - 1) * 0.36f + distFromCenter * (count - 1) * 0.82f)
                        .toInt().coerceIn(0, count - 1)
                    val e = (barsScratch[binIdx] * gain * (1f + beatImpulse * 0.25f)).coerceIn(0.05f, 1.25f)
                    val lerpRate = if (e > jetLevel[n]) (0.46f + beatImpulse * 0.14f).coerceAtMost(0.70f) else 0.18f
                    jetLevel[n] = jetLevel[n] * (1f - lerpRate) + e * lerpRate
                }
                stepWaterVeil(dt, speedScale, phase)
                emitAccumSec[0] += dt
                var subSteps = 0
                while (emitAccumSec[0] >= emitIntervalSec && subSteps < 2) {
                    emitAccumSec[0] -= emitIntervalSec
                    spawnWaterVeil(jetLevel, speedScale, phase, seedStep = (tick % 1000L).toInt())
                    subSteps++
                }
            }

            // 1. 暗夜景观水池背景（底部水色渐变）
            drawRect(
                brush = Brush.verticalGradient(
                    0f to colors.low.copy(alpha = 0.20f),
                    0.55f to colors.grid.copy(alpha = 0.24f),
                    1f to Color.Transparent,
                    startY = waterY,
                    endY = size.height
                ),
                topLeft = Offset(0f, waterY),
                size = Size(size.width, poolDepth)
            )

            // 2. 仅在水面喷口位置保留柔和的水底微光与碎波倒影（不画实心垂直光柱与硬边光锥）
            val densityWidthScale = (9f / nozzleCount.toFloat()).coerceIn(0.55f, 1.35f)
            for (n in 0 until nozzleCount) {
                val u = n / (nozzleCount - 1f)
                val distFromCenter = kotlin.math.abs(n - nozzleCount / 2) / (nozzleCount / 2f)
                val amp = jetLevel[n].coerceIn(0.05f, 1.25f)
                val baseX = size.width * (0.09f + u * 0.82f)
                val col = if (useRainbow) sampleRainbowLut(u) else lerp(colors.low, colors.high, 1f - distFromCenter)

                // 贴近水面的柔和水下射灯晕（无向上拉伸的硬光锥）
                val glowR = (9f + amp * 9f).dp.toPx() * densityWidthScale
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            lerp(col, Color.White, 0.50f).copy(alpha = (0.28f + glowFactor * 0.24f + amp * 0.14f).coerceIn(0.14f, 0.65f)),
                            col.copy(alpha = 0.12f),
                            Color.Transparent
                        ),
                        center = Offset(baseX, waterY + 1.dp.toPx()),
                        radius = glowR
                    ),
                    topLeft = Offset(baseX - glowR, waterY - glowR * 0.34f),
                    size = Size(glowR * 2f, glowR * 0.68f)
                )

                // 喷口水面涌水白沫小环
                val mouthW = (4.5f + amp * 3.0f).dp.toPx() * densityWidthScale
                drawOval(
                    color = lerp(col, Color.White, 0.68f).copy(alpha = (0.38f + amp * 0.26f).coerceIn(0.20f, 0.72f)),
                    topLeft = Offset(baseX - mouthW, waterY - 1.4.dp.toPx()),
                    size = Size(mouthW * 2f, 2.8.dp.toPx())
                )

                // 水下碎波闪烁倒影（横向轻晃短波纹，而非实心矩形柱）
                val maxRefl = minOf(poolDepth * 0.88f, size.height * (0.07f + amp * 0.10f))
                val waveShift = sin((phase * 2.8f + n * 1.1f).toDouble()).toFloat() * 3.2.dp.toPx()
                for (rStep in 1..4) {
                    val rf = rStep / 4f
                    val ry = waterY + maxRefl * rf
                    val rx = baseX + waveShift * rf + sin((phase * 3.5f + rStep * 1.7f + n).toDouble()).toFloat() * 1.8.dp.toPx()
                    val halfSpan = (mouthW * (1.05f - rf * 0.45f)).coerceAtLeast(2.dp.toPx())
                    drawLine(
                        color = lerp(col, Color.White, 0.38f).copy(alpha = (0.26f * (1f - rf * 0.72f)).coerceIn(0.03f, 0.28f)),
                        start = Offset(rx - halfSpan, ry),
                        end = Offset(rx + halfSpan, ry),
                        strokeWidth = 1.3.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // 3. 统一绘制轻盈飘洒的水丝、极淡柔雾晕与细碎亮水珠（无平涂气泡感）
            val trailDt = 0.024f / speedScale.coerceAtLeast(0.5f)
            val baseFilamentW = (1.05f + config.cornerRadiusDp.coerceIn(0f, 8f) * 0.05f).dp.toPx() * lineScale
            val mistHaloR = (4.2f + glowFactor * 2.8f).dp.toPx() * lineScale

            for (i in 0 until veilCap) {
                val life = vLife[i]
                if (life <= 0.04f) continue
                val x = vX[i] * size.width
                val y = vY[i] * size.height
                if (x !in -16f..(size.width + 16f) || y !in -24f..waterY) continue

                val vx = vVx[i]
                val vy = vVy[i]
                val kind = vKind[i]
                val hueU = vHueU[i].coerceIn(0f, 1f)
                val centerFactor = vCenterFactor[i].coerceIn(0f, 1f)
                val baseCol = if (useRainbow) sampleRainbowLut(hueU) else lerp(colors.low, colors.high, centerFactor)
                val nearApex = kotlin.math.abs(vy) < 0.16f * speedScale
                val heightRatio = ((waterY - y) / waterY).coerceIn(0f, 1f) // 0=贴水面, 1=高空
                val isCoalescedBead = kind == 3 || (kind == 0 && nearApex && vFoam[i] > 0.80f)

                if (isCoalescedBead) {
                    // 顶部失速凝聚 & 下坠中的晶莹大水珠：微弱水彩光晕 + 饱满水滴主体 + 偏心高光反射点
                    val dropR = (1.75f + vFoam[i] * 1.45f).dp.toPx() * lineScale
                    if (glowFactor > 0.05f) {
                        val haloR = dropR * 2.15f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    baseCol.copy(alpha = (0.20f + glowFactor * 0.18f).coerceIn(0.10f, 0.42f)),
                                    Color.Transparent
                                ),
                                center = Offset(x, y),
                                radius = haloR
                            ),
                            radius = haloR,
                            center = Offset(x, y)
                        )
                    }
                    // 下坠加速时沿运动方向略拉长呈水滴垂坠尾迹
                    if (vy > 0.14f * speedScale) {
                        val tailX = (vX[i] - vx * trailDt * 0.55f) * size.width
                        val tailY = ((vY[i] - vy * trailDt * 0.55f) * size.height).coerceAtLeast(0f)
                        drawLine(
                            color = lerp(baseCol, Color.White, 0.32f).copy(alpha = 0.50f),
                            start = Offset(tailX, tailY),
                            end = Offset(x, y),
                            strokeWidth = dropR * 1.35f,
                            cap = StrokeCap.Round
                        )
                    }
                    val hlOffset = Offset(x - dropR * 0.28f, y - dropR * 0.28f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                lerp(baseCol, Color.White, 0.72f).copy(alpha = 0.90f),
                                lerp(baseCol, Color.White, 0.22f).copy(alpha = 0.78f),
                                baseCol.copy(alpha = 0.58f)
                            ),
                            center = hlOffset,
                            radius = dropR * 1.15f
                        ),
                        radius = dropR,
                        center = Offset(x, y)
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.94f),
                        radius = (dropR * 0.34f).coerceAtLeast(0.75.dp.toPx()),
                        center = hlOffset
                    )
                } else if (kind == 1 || nearApex) {
                    // 仅用少量极淡径向渐变柔晕模拟水雾（边界彻底虚化，绝不画实心灰圆气泡）
                    if (config.showPeakHold && (i % 5) == 0) {
                        val haloR = mistHaloR * (0.70f + vFoam[i] * 0.65f)
                        val mistTint = lerp(baseCol, Color.White, 0.38f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    mistTint.copy(alpha = (0.11f + glowFactor * 0.09f).coerceIn(0.06f, 0.22f)),
                                    Color.Transparent
                                ),
                                center = Offset(x, y),
                                radius = haloR
                            ),
                            radius = haloR,
                            center = Offset(x, y)
                        )
                    }
                    // 细碎晶莹水珠（微小高光点 + 短促偏折水丝，突出彩色灯光穿透水雾的通透感）
                    val dropletCol = lerp(baseCol, Color.White, if ((i % 3) == 0) 0.52f else 0.24f)
                    val dropAlpha = (0.36f + vFoam[i] * 0.38f).coerceIn(0.24f, 0.78f)
                    drawCircle(
                        color = dropletCol.copy(alpha = dropAlpha),
                        radius = (0.72f + vFoam[i] * 0.58f).dp.toPx() * lineScale,
                        center = Offset(x, y)
                    )
                } else {
                    // 喷涌上冲 & 弧线飘落的通透细水丝（饱和水色与白亮高光丝交错）
                    val isRising = vy < 0f
                    val streakScale = if (isRising) 0.85f else 1.05f
                    val prevX = (vX[i] - vx * trailDt * streakScale) * size.width
                    val prevY = ((vY[i] - vy * trailDt * streakScale) * size.height).coerceAtLeast(0f)
                    val whiteMix = if (isRising) {
                        (0.20f + (1f - heightRatio) * 0.24f).coerceIn(0.18f, 0.45f)
                    } else {
                        if ((i and 1) == 0) 0.34f else 0.16f
                    }
                    val dropColor = lerp(baseCol, Color.White, whiteMix)
                    val fallFactor = (y / waterY).coerceIn(0.20f, 1f)
                    val alpha = if (isRising) {
                        (0.26f + (1f - heightRatio) * 0.26f + glowFactor * 0.10f).coerceIn(0.16f, 0.58f)
                    } else {
                        (0.34f + fallFactor * 0.38f).coerceIn(0.20f, 0.74f)
                    }
                    drawLine(
                        color = dropColor.copy(alpha = alpha),
                        start = Offset(prevX, prevY),
                        end = Offset(x, y),
                        strokeWidth = baseFilamentW * (0.60f + vFoam[i] * 0.42f),
                        cap = StrokeCap.Round
                    )
                    if (config.showPeakHold && (i % 5) == 0) {
                        drawCircle(
                            color = lerp(baseCol, Color.White, 0.68f).copy(alpha = (alpha * 1.1f).coerceAtMost(0.78f)),
                            radius = 0.85.dp.toPx() * lineScale,
                            center = Offset(x, y)
                        )
                    }
                }
            }

            // 3b. 落水撞击水面后反弹跳起的晶莹水珠
            if (config.showPeakHold) {
                val bounceR = 1.20.dp.toPx() * lineScale
                for (b in 0 until bounceCap) {
                    val bl = bLife[b]
                    if (bl <= 0.05f) continue
                    val bx = bX[b] * size.width
                    val by = bY[b] * size.height
                    if (bx !in 0f..size.width || by > waterY) continue
                    val bCol = if (useRainbow) sampleRainbowLut(bHueU[b].coerceIn(0f, 1f)) else colors.peakCap
                    drawCircle(
                        color = lerp(bCol, Color.White, 0.65f).copy(alpha = (bl * 0.80f).coerceIn(0f, 0.86f)),
                        radius = bounceR * (0.60f + bl * 0.50f),
                        center = Offset(bx, by)
                    )
                }
            }

            // 4. 水平池面微光纹线 + 落水激起的水面涟漪椭圆
            for (wRow in 1..3) {
                val ry = waterY + poolDepth * (wRow / 4f)
                drawLine(
                    color = colors.background.copy(alpha = 0.52f),
                    start = Offset(0f, ry),
                    end = Offset(size.width, ry),
                    strokeWidth = 1.4.dp.toPx()
                )
            }
            drawLine(
                color = colors.trace.copy(alpha = 0.60f),
                start = Offset(0f, waterY),
                end = Offset(size.width, waterY),
                strokeWidth = 1.2.dp.toPx()
            )
            for (s in 0 until splashCap) {
                val sl = spLife[s]
                if (sl <= 0.05f) continue
                val sx = spX[s] * size.width
                val rw = ((1f - sl) * 22.dp.toPx() + 5.dp.toPx()) * spWidth[s]
                val rh = rw * 0.24f
                val col = if (useRainbow) sampleRainbowLut(spHueU[s].coerceIn(0f, 1f)) else colors.peakCap
                drawOval(
                    color = lerp(col, Color.White, 0.35f).copy(alpha = (sl * 0.56f).coerceIn(0f, 0.68f)),
                    topLeft = Offset(sx - rw, waterY - rh),
                    size = Size(rw * 2f, rh * 2f),
                    style = Stroke(width = 1.05.dp.toPx())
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

    // 升空礼花弹壳（从地面跃起至高空爆裂点）
    val shellCap = 10
    val shX = remember { FloatArray(shellCap) }
    val shY = remember { FloatArray(shellCap) }
    val shVx = remember { FloatArray(shellCap) }
    val shVy = remember { FloatArray(shellCap) }
    val shTargetY = remember { FloatArray(shellCap) }
    val shHue = remember { FloatArray(shellCap) }
    val shPower = remember { FloatArray(shellCap) }
    val shStyle = remember { IntArray(shellCap) } // 0=菊花长尾 1=双层牡丹 2=垂柳金丝
    val shActive = remember { BooleanArray(shellCap) }
    val shellCursor = remember { intArrayOf(0) }

    // 爆闪光环（绽放瞬间扩散波与余晖中心闪光）
    val flashCap = 10
    val flX = remember { FloatArray(flashCap) }
    val flY = remember { FloatArray(flashCap) }
    val flLife = remember { FloatArray(flashCap) }
    val flHue = remember { FloatArray(flashCap) }
    val flPower = remember { FloatArray(flashCap) }
    val flashCursor = remember { intArrayOf(0) }

    // 高空炸裂流星火花（每粒保存 4 个历史轨迹节点形成真弧线拖尾）
    val sparkCapacity = 460
    val trailLen = 4
    val sX = remember { FloatArray(sparkCapacity) { -1f } }
    val sY = remember { FloatArray(sparkCapacity) { 2f } }
    val sTrailX = remember { Array(sparkCapacity) { FloatArray(trailLen) { -1f } } }
    val sTrailY = remember { Array(sparkCapacity) { FloatArray(trailLen) { 2f } } }
    val sVx = remember { FloatArray(sparkCapacity) }
    val sVy = remember { FloatArray(sparkCapacity) }
    val sHue = remember { FloatArray(sparkCapacity) }
    val sLife = remember { FloatArray(sparkCapacity) }
    val sDrag = remember { FloatArray(sparkCapacity) { 1.8f } }
    val sGrav = remember { FloatArray(sparkCapacity) { 0.34f } }
    val sCrackle = remember { BooleanArray(sparkCapacity) }
    val cursor = remember { intArrayOf(0) }
    val trailPath = remember { Path() }

    val prevBass = remember { floatArrayOf(0f) }
    val cooldown = remember { floatArrayOf(0f) }
    val burstIdx = remember { intArrayOf(0) }
    val seeded = remember { booleanArrayOf(false) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    fun detonateShell(cxNorm: Float, cyNorm: Float, hueBase: Float, power: Float, style: Int, bNum: Int, speedScale: Float, barDensity: Int) {
        val fSlot = flashCursor[0] % flashCap
        flashCursor[0]++
        flX[fSlot] = cxNorm
        flY[fSlot] = cyNorm
        flLife[fSlot] = 1f
        flHue[fSlot] = hueBase
        flPower[fSlot] = power

        val rays = ((barDensity * 0.52f) + (power * 18f)).toInt().coerceIn(14, 68)
        val baseBurstSpeed = (0.30f + power * 0.44f) * speedScale
        for (r in 0 until rays) {
            val slot = cursor[0] % sparkCapacity
            cursor[0]++
            val jitterAngle = (((r * 37 + bNum * 19) % 23) - 11) / 11f * 0.085f
            val angle = (r.toFloat() / rays) * 6.28318f + ((bNum % 7) * 0.14f) + jitterAngle
            val radialVar = 0.78f + ((r * 29 + bNum * 13) % 17) / 40f
            val ringLayer = when {
                style == 1 && (r % 3 == 0) -> 0.56f
                style == 2 -> 0.85f * radialVar
                else -> radialVar
            }
            val vx = cos(angle.toDouble()).toFloat() * baseBurstSpeed * ringLayer
            val vy = sin(angle.toDouble()).toFloat() * baseBurstSpeed * ringLayer
            sX[slot] = cxNorm
            sY[slot] = cyNorm
            for (t in 0 until trailLen) {
                sTrailX[slot][t] = cxNorm
                sTrailY[slot][t] = cyNorm
            }
            sVx[slot] = vx
            sVy[slot] = vy
            sHue[slot] = when (style) {
                1 -> if (r % 3 == 0) (hueBase + 0.48f) % 1f else (hueBase + (r % 3) * 0.05f) % 1f
                2 -> 0.12f + (r % 4) * 0.03f // 金色垂柳
                else -> (hueBase + (r % 5) * 0.05f) % 1f
            }
            sLife[slot] = 1f
            sDrag[slot] = if (style == 2) 2.3f else 1.55f
            sGrav[slot] = if (style == 2) 0.46f else 0.30f
            sCrackle[slot] = (r % 4 == 0) && style != 2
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
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(12)

            val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.2f)
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val barDensity = config.barCount.coerceIn(16, 128)

            if (config.showGrid) {
                val gs = 0.7.dp.toPx()
                val gc = colors.grid.copy(alpha = 0.25f)
                for (gy in 1..2) {
                    val y = size.height * (gy / 3.5f)
                    drawLine(gc, Offset(0f, y), Offset(size.width, y), strokeWidth = gs)
                }
            }

            if (!seeded[0]) {
                seeded[0] = true
                detonateShell(0.34f, 0.34f, 0.08f, 0.72f, style = 0, bNum = 1, speedScale = speedScale, barDensity = barDensity)
                detonateShell(0.68f, 0.28f, 0.54f, 0.64f, style = 1, bNum = 2, speedScale = speedScale, barDensity = barDensity)
            }

            if (shouldStep) {
                var energyPeak = 0f
                for (i in 0 until (count / 2).coerceAtLeast(4)) {
                    if (barsScratch[i] > energyPeak) energyPeak = barsScratch[i]
                }
                cooldown[0] = (cooldown[0] - dt).coerceAtLeast(0f)

                val triggered = (runtime.beatPulse > 0.56f && energyPeak > 0.14f) ||
                    (energyPeak - prevBass[0] > 0.08f && energyPeak > 0.22f) ||
                    (cooldown[0] <= 0f && energyPeak > 0.14f)
                if (triggered && cooldown[0] <= 0.04f) {
                    cooldown[0] = (0.34f / speedScale).coerceIn(0.18f, 0.52f)
                    val bNum = burstIdx[0]++
                    val sIdx = shellCursor[0] % shellCap
                    shellCursor[0]++
                    val startX = 0.16f + ((bNum * 43) % 68) / 100f
                    val driftX = (((bNum * 19) % 21) - 10) / 100f
                    shX[sIdx] = startX
                    shY[sIdx] = 0.94f
                    shVx[sIdx] = driftX * speedScale
                    shVy[sIdx] = -(0.88f + energyPeak * 0.48f) * speedScale
                    shTargetY[sIdx] = 0.18f + ((bNum * 23) % 34) / 100f
                    shHue[sIdx] = ((bNum * 29) % 100) / 100f
                    shPower[sIdx] = energyPeak.coerceIn(0.32f, 1.15f)
                    shStyle[sIdx] = bNum % 3
                    shActive[sIdx] = true
                }
                prevBass[0] = prevBass[0] * 0.72f + energyPeak * 0.28f

                // 更新升空礼花弹壳
                for (s in 0 until shellCap) {
                    if (!shActive[s]) continue
                    shVy[s] += 0.35f * speedScale * speedScale * dt
                    shX[s] += shVx[s] * dt
                    shY[s] += shVy[s] * dt
                    // 留下细微升空尾焰火花
                    if ((tick and 1L) == 0L) {
                        val slot = cursor[0] % sparkCapacity
                        cursor[0]++
                        sX[slot] = shX[s]
                        sY[slot] = shY[s]
                        for (t in 0 until trailLen) {
                            sTrailX[slot][t] = shX[s]
                            sTrailY[slot][t] = shY[s]
                        }
                        sVx[slot] = shVx[s] * 0.15f + (((slot % 5) - 2) * 0.015f)
                        sVy[slot] = 0.06f
                        sHue[slot] = 0.12f
                        sLife[slot] = 0.42f
                        sDrag[slot] = 2.4f
                        sGrav[slot] = 0.22f
                        sCrackle[slot] = false
                    }
                    if (shY[s] <= shTargetY[s] || shVy[s] >= -0.05f) {
                        shActive[s] = false
                        detonateShell(
                            cxNorm = shX[s].coerceIn(0.14f, 0.86f),
                            cyNorm = shY[s].coerceIn(0.14f, 0.56f),
                            hueBase = shHue[s],
                            power = shPower[s],
                            style = shStyle[s],
                            bNum = burstIdx[0] + s,
                            speedScale = speedScale,
                            barDensity = barDensity
                        )
                    }
                }

                // 爆闪光环衰变
                for (f in 0 until flashCap) {
                    if (flLife[f] > 0f) {
                        flLife[f] = (flLife[f] - dt * 2.3f * speedScale).coerceAtLeast(0f)
                    }
                }

                // 流星轨迹星火物理更新
                for (i in 0 until sparkCapacity) {
                    val life = sLife[i]
                    if (life <= 0f) continue
                    for (t in trailLen - 1 downTo 1) {
                        sTrailX[i][t] = sTrailX[i][t - 1]
                        sTrailY[i][t] = sTrailY[i][t - 1]
                    }
                    sTrailX[i][0] = sX[i]
                    sTrailY[i][0] = sY[i]

                    val dragFactor = (1f - dt * sDrag[i]).coerceIn(0.82f, 0.992f)
                    sVx[i] *= dragFactor
                    sVy[i] = sVy[i] * dragFactor + sGrav[i] * speedScale * speedScale * dt
                    sX[i] += sVx[i] * dt
                    sY[i] += sVy[i] * dt
                    sLife[i] = (life - dt * 0.72f * speedScale).coerceAtLeast(0f)
                }
            }

            // 1. 远景湖面微光倒影带（烘托夜空氛围）
            val skyFloorY = size.height * 0.90f
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to colors.mid.copy(alpha = 0.14f),
                    startY = size.height * 0.72f,
                    endY = size.height
                ),
                topLeft = Offset(0f, size.height * 0.72f),
                size = Size(size.width, size.height * 0.28f)
            )
            drawLine(colors.grid.copy(alpha = 0.5f), Offset(0f, skyFloorY), Offset(size.width, skyFloorY), strokeWidth = 1.dp.toPx())

            // 2. 绽放瞬间的中心爆闪与光波环
            for (f in 0 until flashCap) {
                val fl = flLife[f]
                if (fl <= 0.04f) continue
                val fx = flX[f] * size.width
                val fy = flY[f] * size.height
                val col = if (useRainbow) sampleRainbowLut(flHue[f]) else colors.high
                val flashR = (18f + (1f - fl) * 56f * flPower[f]).dp.toPx()
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = fl * 0.55f), col.copy(alpha = fl * 0.25f), Color.Transparent),
                        center = Offset(fx, fy),
                        radius = flashR
                    ),
                    radius = flashR,
                    center = Offset(fx, fy)
                )
                drawCircle(
                    color = col.copy(alpha = fl * 0.38f),
                    radius = flashR * 0.85f,
                    center = Offset(fx, fy),
                    style = Stroke(width = 1.4.dp.toPx())
                )
            }

            // 3. 正在升空的礼花弹核心亮点
            for (s in 0 until shellCap) {
                if (!shActive[s]) continue
                val sx = shX[s] * size.width
                val sy = shY[s] * size.height
                drawCircle(Color.White.copy(alpha = 0.92f), radius = 2.2.dp.toPx(), center = Offset(sx, sy))
                drawCircle(colors.peakCap.copy(alpha = 0.35f), radius = 5.5.dp.toPx(), center = Offset(sx, sy))
            }

            // 4. 多节连贯流星尾迹与星火核心
            val lineScale = (config.lineWidthDp / 2.2f).coerceIn(0.6f, 1.85f)
            val tailStroke = (1.55f * lineScale).dp.toPx()
            val dotR = (1.4f * lineScale).dp.toPx()
            for (i in 0 until sparkCapacity) {
                val life = sLife[i]
                if (life <= 0.04f) continue
                val x1 = sX[i] * size.width
                val y1 = sY[i] * size.height
                if (x1 !in -16f..(size.width + 16f) || y1 !in -16f..(size.height + 16f)) continue

                val col = if (useRainbow) sampleRainbowLut(sHue[i]) else lerp(colors.mid, colors.high, sHue[i])
                val twinkle = if (sCrackle[i] && life < 0.42f && ((tick + i) % 3L == 0L)) 0.35f else 1.0f
                val alpha = (life.pow(0.68f) * 0.96f * twinkle).coerceIn(0.04f, 1f)

                trailPath.reset()
                trailPath.moveTo(x1, y1)
                for (t in 0 until trailLen) {
                    val tx = sTrailX[i][t] * size.width
                    val ty = sTrailY[i][t] * size.height
                    if (sTrailX[i][t] >= 0f) {
                        trailPath.lineTo(tx, ty)
                    }
                }
                drawPath(
                    path = trailPath,
                    color = col.copy(alpha = alpha * 0.56f),
                    style = Stroke(width = tailStroke * (0.55f + life * 0.55f), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                if (glowFactor > 0.08f) {
                    drawCircle(
                        color = col.copy(alpha = alpha * glowFactor * 0.34f),
                        radius = dotR * 2.5f,
                        center = Offset(x1, y1)
                    )
                }
                drawCircle(
                    color = lerp(col, Color.White, 0.58f).copy(alpha = alpha),
                    radius = dotR * (0.65f + life * 0.55f),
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
    val rippleCap = 56
    val rX = remember { FloatArray(rippleCap) { 0.5f } }
    val rY = remember { FloatArray(rippleCap) { 0.5f } }
    val rRadius = remember { FloatArray(rippleCap) }
    val rLife = remember { FloatArray(rippleCap) }
    val rBand = remember { IntArray(rippleCap) }
    val rStrength = remember { FloatArray(rippleCap) }
    val cursor = remember { intArrayOf(0) }
    val prevBand = remember { FloatArray(8) }
    val cooldownBand = remember { FloatArray(8) }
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
                for (k in 0 until 7) {
                    val slot = cursor[0] % rippleCap
                    cursor[0]++
                    rX[slot] = 0.25f + (k % 3) * 0.25f
                    rY[slot] = 0.42f + (k % 2) * 0.16f
                    rRadius[slot] = 0.06f + k * 0.08f
                    rLife[slot] = (1f - k * 0.11f).coerceAtLeast(0.18f)
                    rBand[slot] = k % 3
                    rStrength[slot] = 0.58f
                }
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(8)
            val sourceCount = (config.barCount / 16 + 1).coerceIn(2, 8)
            val speedScale = config.peakDecaySpeed.coerceIn(0.45f, 2.2f)
            val glowFactor = config.glowIntensity.coerceIn(0f, 1f)
            val lineScale = (config.lineWidthDp / 2.2f).coerceIn(0.6f, 1.85f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM

            if (shouldStep) {
                for (b in 0 until sourceCount) {
                    cooldownBand[b] = (cooldownBand[b] - dt).coerceAtLeast(0f)
                    val bin = ((b + 0.5f) / sourceCount * count).toInt().coerceIn(0, count - 1)
                    val curV = barsScratch[bin]
                    if ((curV - prevBand[b] > 0.042f && cooldownBand[b] <= 0.04f) ||
                        (curV > 0.20f && cooldownBand[b] <= 0f)
                    ) {
                        cooldownBand[b] = (0.34f / speedScale).coerceIn(0.18f, 0.65f)
                        val slot = cursor[0] % rippleCap
                        cursor[0]++
                        val angle = b * 2.39996f
                        val distFrac = if (b == 0) 0f else (0.18f + (b / sourceCount.toFloat()) * 0.22f)
                        rX[slot] = (0.50f + distFrac * cos(angle.toDouble()).toFloat() + (((slot % 5) - 2) * 0.018f)).coerceIn(0.14f, 0.86f)
                        rY[slot] = (0.50f + distFrac * sin(angle.toDouble()).toFloat() + (((slot % 3) - 1) * 0.018f)).coerceIn(0.18f, 0.82f)
                        rRadius[slot] = 0.02f
                        rLife[slot] = 1f
                        rBand[slot] = b % 3
                        rStrength[slot] = curV.coerceIn(0.25f, 1f)
                    }
                    prevBand[b] = prevBand[b] * 0.75f + curV * 0.25f
                }

                val expandRate = 0.42f * speedScale
                val fadeRate = dt * 0.60f * speedScale
                for (i in 0 until rippleCap) {
                    val life = rLife[i]
                    if (life <= 0f) continue
                    rRadius[i] += expandRate * dt
                    rLife[i] = (life - fadeRate).coerceAtLeast(0f)
                }
            }

            // 深水池斜向柔光底晕
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(colors.low.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    radius = (maxOf(size.width, size.height) * 0.65f).coerceAtLeast(1f)
                )
            )
            if (config.showGrid) {
                val gs = 0.7.dp.toPx()
                val gc = colors.grid.copy(alpha = 0.34f)
                drawLine(gc, Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), strokeWidth = gs)
                drawLine(gc, Offset(size.width * 0.5f, 0f), Offset(size.width * 0.5f, size.height), strokeWidth = gs)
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
                val alpha = (life.pow(1.2f) * (0.45f + rStrength[i] * 0.55f)).coerceIn(0.04f, 0.94f)
                val sw = ((1.1f + life * 1.9f * rStrength[i]) * lineScale).dp.toPx()

                if (glowFactor > 0.08f) {
                    drawCircle(
                        color = baseCol.copy(alpha = alpha * glowFactor * 0.36f),
                        radius = rad,
                        center = Offset(cx, cy),
                        style = Stroke(width = sw * 2.6f)
                    )
                }
                drawCircle(
                    color = lerp(baseCol, colors.peakCap, life * 0.45f).copy(alpha = alpha),
                    radius = rad,
                    center = Offset(cx, cy),
                    style = Stroke(width = sw)
                )
                // 次生内环谐波回响涟漪 + 初落水星点闪光
                if (rad > 16.dp.toPx()) {
                    drawCircle(
                        color = baseCol.copy(alpha = alpha * 0.42f),
                        radius = rad * 0.74f,
                        center = Offset(cx, cy),
                        style = Stroke(width = (sw * 0.55f).coerceAtLeast(0.8f))
                    )
                }
                if (life > 0.72f) {
                    val dropA = ((life - 0.72f) / 0.28f).coerceIn(0f, 1f)
                    drawCircle(
                        color = Color.White.copy(alpha = dropA * 0.85f),
                        radius = (2.6f * dropA).dp.toPx(),
                        center = Offset(cx, cy)
                    )
                }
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
    val branchPath = remember { Path() }
    val seedTick = remember { floatArrayOf(0f) }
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
                seedTick[0] = (seedTick[0] + dt * 24f * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)) % 10_000f
            }

            val modBars = runtime.barsArrayFor(config.id)
            val count = AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            ).coerceAtLeast(14)

            val leftX = size.width * 0.08f
            val rightX = size.width * 0.92f
            val cy = size.height * 0.5f
            val pulse = runtime.smoothedRms.coerceIn(0f, 1f)
            val nodeR = (10f + pulse * 10f).dp.toPx()
            val glowAlpha = (0.16f + config.glowIntensity.coerceIn(0f, 1f) * 0.34f).coerceIn(0.10f, 0.58f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val jitterClock = (seedTick[0] * 0.5f).toInt()
            val lineScale = (config.lineWidthDp / 2.2f).coerceIn(0.6f, 1.85f)

            if (config.showGrid) {
                val gs = 0.7.dp.toPx()
                val gc = colors.grid.copy(alpha = 0.28f)
                drawLine(gc, Offset(leftX, cy), Offset(rightX, cy), strokeWidth = gs)
                for (gx in 1..4) {
                    val x = leftX + (rightX - leftX) * (gx / 5f)
                    drawLine(gc, Offset(x, size.height * 0.14f), Offset(x, size.height * 0.86f), strokeWidth = gs)
                }
            }

            // 双高压电极球 + 电晕射线环
            for ((eIdx, ex) in listOf(leftX, rightX).withIndex()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.85f), colors.trace.copy(alpha = glowAlpha), Color.Transparent),
                        center = Offset(ex, cy),
                        radius = nodeR * 2.5f
                    ),
                    radius = nodeR * 2.5f,
                    center = Offset(ex, cy)
                )
                drawCircle(
                    color = colors.high.copy(alpha = 0.35f + pulse * 0.4f),
                    radius = nodeR * 1.15f,
                    center = Offset(ex, cy),
                    style = Stroke(width = 1.2.dp.toPx())
                )
                drawCircle(colors.peakCap, radius = nodeR * 0.46f, center = Offset(ex, cy))
                // 电极表面短促电弧放电针刺
                for (spike in 0 until 6) {
                    val sa = (spike * 1.0472f) + (jitterClock * 0.7f + eIdx * 1.1f)
                    val sr = nodeR * (1.25f + pulse * 0.85f)
                    drawLine(
                        color = colors.trace.copy(alpha = 0.55f),
                        start = Offset(ex + nodeR * 0.5f * cos(sa.toDouble()).toFloat(), cy + nodeR * 0.5f * sin(sa.toDouble()).toFloat()),
                        end = Offset(ex + sr * cos(sa.toDouble()).toFloat(), cy + sr * sin(sa.toDouble()).toFloat()),
                        strokeWidth = 1.0.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // 分形霓虹等离子闪电弧（弧数与分段锯齿密度由 barCount 控制）
            val arcs = (config.barCount / 16 + 2).coerceIn(3, 9)
            val segments = config.barCount.coerceIn(14, 64)
            val centerArc = arcs / 2
            for (aIdx in 0 until arcs) {
                val arcCol = if (useRainbow) {
                    sampleRainbowLut(aIdx / (arcs - 1f).coerceAtLeast(1f))
                } else {
                    when {
                        aIdx == centerArc -> colors.high
                        aIdx == 0 || aIdx == arcs - 1 -> colors.low
                        else -> colors.mid
                    }
                }
                val laneBias = (aIdx - centerArc) * (size.height * (0.56f / arcs)) * (0.45f + pulse * 0.75f)
                arcPath.reset()
                arcPath.moveTo(leftX, cy)
                var branchAnchorX = leftX
                var branchAnchorY = cy
                for (s in 1 until segments) {
                    val u = s / segments.toFloat()
                    val bin = (u * (count - 1)).toInt().coerceIn(0, count - 1)
                    val amp = barsScratch[bin].coerceIn(0.03f, 1f)
                    val envelope = sin(Math.PI * u.toDouble()).toFloat()
                    val hash = sin((s * 17.3 + aIdx * 31.7 + jitterClock * 2.13)) * cos((s * 7.1 - jitterClock * 1.37))
                    val x = leftX + (rightX - leftX) * u
                    val y = cy + (laneBias + hash.toFloat() * size.height * (0.14f + amp * 0.34f)) * envelope
                    arcPath.lineTo(x, y)

                    if (aIdx == centerArc && amp > 0.32f && s == (8 + (jitterClock + aIdx * 5) % (segments - 9).coerceAtLeast(4))) {
                        branchAnchorX = x
                        branchAnchorY = y
                    }
                }
                arcPath.lineTo(rightX, cy)

                val strokeBase = ((if (aIdx == centerArc) 2.2f else 1.4f) * lineScale).dp.toPx()
                drawPath(
                    path = arcPath,
                    color = arcCol.copy(alpha = glowAlpha),
                    style = Stroke(width = strokeBase * 3.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = arcPath,
                    color = arcCol.copy(alpha = 0.92f),
                    style = Stroke(width = strokeBase, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                if (aIdx == centerArc) {
                    drawPath(
                        path = arcPath,
                        color = Color.White.copy(alpha = 0.72f),
                        style = Stroke(width = strokeBase * 0.42f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    // 主电弧随机二次闪电分叉枝杈
                    if (pulse > 0.14f) {
                        for (bSide in -1..1 step 2) {
                            branchPath.reset()
                            branchPath.moveTo(branchAnchorX, branchAnchorY)
                            var bx = branchAnchorX
                            var by = branchAnchorY
                            for (stepB in 1..4) {
                                val stepHash = sin((stepB * 19.7 + bSide * 7.3 + jitterClock * 3.1)).toFloat()
                                bx += (rightX - leftX) * 0.045f * bSide
                                by += (bSide * (12f + pulse * 18f) + stepHash * 10f).dp.toPx() * 0.45f
                                branchPath.lineTo(bx, by)
                            }
                            drawPath(
                                path = branchPath,
                                color = colors.peakCap.copy(alpha = 0.62f),
                                style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val AGSL_NEBULA_SOURCE = """
uniform float2 uResolution;
uniform float uTime;
uniform float uBass;
uniform float uMid;
uniform float uHigh;
uniform float uBeat;
uniform vec4 uLowCol;
uniform vec4 uMidCol;
uniform vec4 uHighCol;

half4 main(float2 fragCoord) {
    float2 uv = (fragCoord - 0.5 * uResolution) / min(uResolution.x, uResolution.y);
    float r = length(uv);
    float a = atan(uv.y, uv.x);
    float warp = sin(uv.x * 3.8 + uTime * 0.9) * cos(uv.y * 3.2 - uTime * 0.7) * (0.22 + uBass * 0.45);
    float ring1 = smoothstep(0.45, 0.0, abs(r - (0.32 + uBass * 0.25 + warp * 0.35 + uBeat * 0.08)));
    float swirl = 0.5 + 0.5 * sin(a * 4.0 + r * 7.5 - uTime * (1.8 + uMid * 2.2) + warp * 3.0);
    float shimmer = pow(max(0.0, 1.0 - r * 1.15), 2.2) * (0.25 + uHigh * 0.85);
    vec3 col = mix(uLowCol.rgb * 0.14, uLowCol.rgb, ring1 * 0.85);
    col = mix(col, uMidCol.rgb, swirl * smoothstep(0.9, 0.1, r) * (0.35 + uMid * 0.55));
    col += uHighCol.rgb * shimmer * (0.65 + uBeat * 0.7);
    return half4(clamp(col, 0.0, 1.0), 1.0);
}
"""

private const val AGSL_HOLOGRAPHIC_SOURCE = """
uniform float2 uResolution;
uniform float uTime;
uniform float uBass;
uniform float uMid;
uniform float uHigh;
uniform float uBeat;
uniform vec4 uLowCol;
uniform vec4 uMidCol;
uniform vec4 uHighCol;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / uResolution;
    float wave1 = sin(uv.x * 7.0 + uTime * 1.2 + sin(uv.y * 4.0 - uTime * 0.8)) * (0.14 + uBass * 0.24);
    float wave2 = cos(uv.x * 11.0 - uTime * 1.7 + uv.y * 5.5) * (0.10 + uMid * 0.22);
    float band1 = exp(-abs(uv.y - (0.52 + wave1)) * (7.5 - uBeat * 2.5));
    float band2 = exp(-abs(uv.y - (0.46 + wave2)) * (9.0 - uHigh * 2.5));
    float glass = 0.5 + 0.5 * sin((uv.x * 14.0 + uv.y * 6.0) - uTime * 2.2);
    vec3 col = uLowCol.rgb * (0.10 + 0.85 * band1);
    col += uMidCol.rgb * band2 * (0.55 + uMid * 0.55);
    col += uHighCol.rgb * (band1 * band2 * (0.8 + uHigh + uBeat * 0.5) + glass * 0.06);
    return half4(clamp(col, 0.0, 1.0), 1.0);
}
"""

/**
 * Android 13+ AGSL GPU RuntimeShader 实时光影可视化渲染器（低版本 Android 10–12 平滑降级至双层动态径向光流画布）。
 */
@Composable
fun AgslShaderVisualizerCanvas(
    modifier: Modifier = Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors,
    holographicMode: Boolean
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val timeRef = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    var lastNs by remember { mutableLongStateOf(0L) }

    val shaderObj = remember(holographicMode) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                android.graphics.RuntimeShader(if (holographicMode) AGSL_HOLOGRAPHIC_SOURCE else AGSL_NEBULA_SOURCE)
            }.getOrNull()
        } else {
            null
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
                .padding(6.dp)
        ) {
            val tick = runtime.drawTick
            val nowNs = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.002f, 0.045f)
            if (tick != lastTick) {
                lastTick = tick
                lastNs = nowNs
                timeRef[0] = (timeRef[0] + dt * config.peakDecaySpeed.coerceIn(0.4f, 2.2f)) % 10_000f
            }

            val modBars = runtime.barsArrayFor(config.id)
            AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, config.barCount.coerceIn(16, 128), config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            )
            val (lowE, midE, highE) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
                barsScratch, runtime.smoothedRms, runtime.peakLevel
            )
            val beat = runtime.beatPulse.coerceIn(0f, 1f)
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && shaderObj != null) {
                shaderObj.setFloatUniform("uResolution", w, h)
                shaderObj.setFloatUniform("uTime", timeRef[0])
                shaderObj.setFloatUniform("uBass", (lowE * config.gainMultiplier).coerceIn(0f, 1.5f))
                shaderObj.setFloatUniform("uMid", (midE * config.gainMultiplier).coerceIn(0f, 1.5f))
                shaderObj.setFloatUniform("uHigh", (highE * config.gainMultiplier).coerceIn(0f, 1.5f))
                shaderObj.setFloatUniform("uBeat", beat)
                shaderObj.setColorUniform("uLowCol", colors.low.toArgb())
                shaderObj.setColorUniform("uMidCol", colors.mid.toArgb())
                shaderObj.setColorUniform("uHighCol", colors.high.toArgb())
                drawRect(brush = ShaderBrush(shaderObj), size = size)
            } else {
                // API 29..32（如 SM-T510 Android 11）柔和多层径向光晕流场降级方案
                val t = timeRef[0]
                val rBase = minOf(w, h) * (0.42f + lowE * 0.28f + beat * 0.14f)
                val cx1 = w * (0.5f + 0.18f * cos((t * 0.9f).toDouble()).toFloat())
                val cy1 = h * (0.5f + 0.16f * sin((t * 1.1f).toDouble()).toFloat())
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.low.copy(alpha = 0.65f), colors.mid.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(cx1, cy1),
                        radius = rBase
                    ),
                    radius = rBase,
                    center = Offset(cx1, cy1)
                )
                val cx2 = w * (0.5f - 0.22f * sin((t * 1.3f).toDouble()).toFloat())
                val cy2 = h * (0.5f + 0.18f * cos((t * 0.8f).toDouble()).toFloat())
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.high.copy(alpha = 0.52f + highE * 0.35f), Color.Transparent),
                        center = Offset(cx2, cy2),
                        radius = rBase * 0.85f
                    ),
                    radius = rBase * 0.85f,
                    center = Offset(cx2, cy2)
                )
            }
        }
    }
}

@Composable
fun ChladniResonanceCanvas(
    modifier: Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val bandEma = remember { FloatArray(3) }
    val phaseState = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    val count = 420
    val px = remember { FloatArray(count) { ((it * 37 % 100) / 100f) * 2f - 1f } }
    val py = remember { FloatArray(count) { ((it * 73 % 100) / 100f) * 2f - 1f } }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val tick = runtime.drawTick
            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas

            val modBars = runtime.barsArrayFor(config.id)
            val barCount = config.barCount.coerceIn(16, 128)
            AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            )
            val (rawLow, rawMid, rawHigh) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
                barsScratch, runtime.smoothedRms, runtime.peakLevel
            )
            val smoothKeep = config.smoothingFactor.coerceIn(0.1f, 0.92f)
            val alpha = (1f - smoothKeep * 0.88f).coerceIn(0.08f, 0.9f)
            bandEma[0] = bandEma[0] * (1f - alpha) + rawLow * alpha
            bandEma[1] = bandEma[1] * (1f - alpha) + rawMid * alpha
            bandEma[2] = bandEma[2] * (1f - alpha) + rawHigh * alpha
            val lowE = bandEma[0]
            val midE = bandEma[1]
            val highE = bandEma[2]
            val speedMult = config.peakDecaySpeed.coerceIn(0.3f, 2.2f)
            val glow = config.glowIntensity.coerceIn(0f, 1f)
            val beat = runtime.beatPulse.coerceIn(0f, 1f)
            if (tick != lastTick) {
                lastTick = tick
                phaseState[0] += (0.014f + beat * 0.04f) * speedMult
            }
            val phaseShift = phaseState[0]
            val nMode = (2 + (lowE * 4.5f).toInt()).coerceIn(2, 6)
            val mMode = (3 + (midE * 5.2f).toInt()).coerceIn(3, 8)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val scaleR = minOf(w, h) * 0.44f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val pi = kotlin.math.PI.toFloat()

            if (config.showGrid) {
                drawLine(colors.grid.copy(alpha = 0.55f), Offset(cx - scaleR, cy), Offset(cx + scaleR, cy), strokeWidth = 1f)
                drawLine(colors.grid.copy(alpha = 0.55f), Offset(cx, cy - scaleR), Offset(cx, cy + scaleR), strokeWidth = 1f)
                drawRect(
                    color = colors.grid.copy(alpha = 0.45f),
                    topLeft = Offset(cx - scaleR, cy - scaleR),
                    size = Size(scaleR * 2f, scaleR * 2f),
                    style = Stroke(width = 1f)
                )
            }

            if (glow > 0.02f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.mid.copy(alpha = (0.14f + highE * 0.25f) * (0.4f + glow * 0.8f)), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = scaleR * (0.9f + glow * 0.35f)
                    ),
                    radius = scaleR * (0.9f + glow * 0.35f),
                    center = Offset(cx, cy)
                )
            }

            val settleRate = (0.04f + (lowE + midE) * 0.09f + beat * 0.14f).coerceIn(0.02f, 0.35f)
            val shake = 0.008f + highE * 0.028f + beat * 0.02f
            val eps = 0.02f

            for (i in 0 until count) {
                var x = px[i]
                var y = py[i]
                fun evalField(ux: Float, uy: Float): Float {
                    val c1 = cos((nMode * pi * ux + phaseShift * 0.2f).toDouble()).toFloat()
                    val c2 = cos((mMode * pi * uy).toDouble()).toFloat()
                    val c3 = cos((mMode * pi * ux).toDouble()).toFloat()
                    val c4 = cos((nMode * pi * uy + phaseShift * 0.2f).toDouble()).toFloat()
                    return c1 * c2 - c3 * c4
                }
                val f0 = evalField(x, y)
                val gx = (evalField(x + eps, y) - evalField(x - eps, y)) / (2f * eps)
                val gy = (evalField(x, y + eps) - evalField(x, y - eps)) / (2f * eps)
                x -= f0 * gx * settleRate * 0.015f
                y -= f0 * gy * settleRate * 0.015f
                val jx = sin((i * 19.7f + phaseShift * 11f).toDouble()).toFloat() * shake * 0.35f
                val jy = cos((i * 23.1f + phaseShift * 9f).toDouble()).toFloat() * shake * 0.35f
                x = (x + jx).coerceIn(-0.98f, 0.98f)
                y = (y + jy).coerceIn(-0.98f, 0.98f)
                px[i] = x
                py[i] = y

                val sx = cx + x * scaleR
                val sy = cy + y * scaleR
                val radial = sqrt(x * x + y * y).coerceIn(0f, 1.414f) / 1.414f
                val col = if (useRainbow) {
                    Color.hsv(((radial * 280f + phaseShift * 35f) % 360f + 360f) % 360f, 0.85f, 0.98f)
                } else {
                    when {
                        radial < 0.35f -> colors.low
                        radial < 0.72f -> colors.mid
                        else -> colors.high
                    }
                }
                val dotAlpha = (0.48f + (1f - kotlin.math.abs(f0).coerceIn(0f, 1f)) * 0.45f).coerceIn(0.25f, 0.95f)
                val dotR = (1.6f + (1f - radial * 0.3f) * 1.4f + beat * 1.2f + glow * 0.7f).dp.toPx() * 0.45f
                drawCircle(color = col.copy(alpha = dotAlpha), radius = dotR.coerceIn(1.3f, 5.2f), center = Offset(sx, sy))
            }
        }
    }
}

@Composable
fun SphereLatLonGlobeCanvas(
    modifier: Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val bandEma = remember { FloatArray(3) }
    val rotState = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }
    val latCount = 10
    val lonCount = 22

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val tick = runtime.drawTick
            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas

            val modBars = runtime.barsArrayFor(config.id)
            val barCount = config.barCount.coerceIn(16, 128)
            AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            )
            val (rawLow, rawMid, rawHigh) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
                barsScratch, runtime.smoothedRms, runtime.peakLevel
            )
            val smoothKeep = config.smoothingFactor.coerceIn(0.1f, 0.92f)
            val alpha = (1f - smoothKeep * 0.88f).coerceIn(0.08f, 0.9f)
            bandEma[0] = bandEma[0] * (1f - alpha) + rawLow * alpha
            bandEma[1] = bandEma[1] * (1f - alpha) + rawMid * alpha
            bandEma[2] = bandEma[2] * (1f - alpha) + rawHigh * alpha
            val lowE = bandEma[0]
            val midE = bandEma[1]
            val highE = bandEma[2]
            val speedMult = config.peakDecaySpeed.coerceIn(0.3f, 2.2f)
            val glow = config.glowIntensity.coerceIn(0f, 1f)
            val beat = runtime.beatPulse.coerceIn(0f, 1f)
            if (tick != lastTick) {
                lastTick = tick
                rotState[0] += (0.015f + lowE * 0.032f + beat * 0.03f) * speedMult
            }
            val rotY = rotState[0]
            val cosY = cos(rotY.toDouble()).toFloat()
            val sinY = sin(rotY.toDouble()).toFloat()
            val tiltX = 0.34f + sin((rotY * 0.45f).toDouble()).toFloat() * 0.14f
            val cosX = cos(tiltX.toDouble()).toFloat()
            val sinX = sin(tiltX.toDouble()).toFloat()

            val cx = w * 0.5f
            val cy = h * 0.5f
            val baseR = minOf(w, h) * (0.31f + lowE * 0.06f + beat * 0.04f)
            val useRainbow = config.palette == VisualizerPalette.RAINBOW_PRISM
            val strokePx = config.lineWidthDp.dp.toPx().coerceIn(1.1f, 3.6f) * 0.65f

            if (config.showGrid) {
                drawCircle(color = colors.grid.copy(alpha = 0.5f), radius = baseR * 1.18f, center = Offset(cx, cy), style = Stroke(width = 1f))
                drawLine(colors.grid.copy(alpha = 0.4f), Offset(cx - baseR * 1.25f, cy), Offset(cx + baseR * 1.25f, cy), strokeWidth = 1f)
            }

            if (glow > 0.02f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.low.copy(alpha = (0.16f + midE * 0.22f) * (0.4f + glow * 0.8f)), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = baseR * (1.25f + glow * 0.35f)
                    ),
                    radius = baseR * (1.25f + glow * 0.35f),
                    center = Offset(cx, cy)
                )
            }

            for (latIdx in 1 until latCount) {
                val phi = (latIdx.toFloat() / latCount) * kotlin.math.PI.toFloat() - (kotlin.math.PI.toFloat() * 0.5f)
                val sinPhi = sin(phi.toDouble()).toFloat()
                val cosPhi = cos(phi.toDouble()).toFloat()
                val bandPos = ((latIdx.toFloat() / latCount) * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
                val eLat = barsScratch[bandPos]
                val col = if (useRainbow) {
                    Color.hsv(((latIdx * 36f + rotY * 45f) % 360f + 360f) % 360f, 0.85f, 0.96f)
                } else {
                    when {
                        eLat > 0.65f -> colors.high
                        eLat > 0.35f -> colors.mid
                        else -> colors.low
                    }
                }

                var prevX = 0f
                var prevY = 0f
                var hasPrev = false
                for (lonIdx in 0..lonCount) {
                    val theta = (lonIdx.toFloat() / lonCount) * (kotlin.math.PI.toFloat() * 2f)
                    val bIdx = ((lonIdx * 3 + latIdx * 5) % barCount.coerceAtLeast(1))
                    val rLocal = baseR * (1f + barsScratch[bIdx] * 0.34f)
                    val x0 = rLocal * cosPhi * cos(theta.toDouble()).toFloat()
                    val y0 = rLocal * sinPhi
                    val z0 = rLocal * cosPhi * sin(theta.toDouble()).toFloat()

                    val xr = x0 * cosY + z0 * sinY
                    val zr = -x0 * sinY + z0 * cosY
                    val yr = y0 * cosX - zr * sinX
                    val zf = y0 * sinX + zr * cosX

                    val persp = 1f / (1f - zf / (baseR * 3.8f)).coerceAtLeast(0.45f)
                    val sx = cx + xr * persp
                    val sy = cy + yr * persp
                    val depthAlpha = ((zf / baseR + 1.15f) / 2.3f).coerceIn(0.16f, 0.95f)

                    if (hasPrev) {
                        drawLine(
                            color = col.copy(alpha = depthAlpha * 0.78f),
                            start = Offset(prevX, prevY),
                            end = Offset(sx, sy),
                            strokeWidth = strokePx * (0.7f + depthAlpha * 0.5f)
                        )
                    }
                    if (lonIdx < lonCount && zf > -baseR * 0.25f) {
                        val nodeR = (1.4f + barsScratch[bIdx] * 2.6f + highE * 1.2f).coerceIn(1.4f, 5.2f)
                        drawCircle(color = colors.peakCap.copy(alpha = depthAlpha * 0.9f), radius = nodeR, center = Offset(sx, sy))
                    }
                    prevX = sx
                    prevY = sy
                    hasPrev = true
                }
            }
        }
    }
}

@Composable
fun InkWashDiffusionCanvas(
    modifier: Modifier,
    config: VisualizerModuleConfig,
    runtime: StudioVisualizerRuntime,
    colors: VisualizerPaletteColors
) {
    val barsScratch = remember { FloatArray(AudioSpectrumMonitor.SPECTRUM_BINS) }
    val bandEma = remember { FloatArray(3) }
    val phaseState = remember { floatArrayOf(0f) }
    var lastTick by remember { mutableLongStateOf(-1L) }

    Surface(
        color = colors.background,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val tick = runtime.drawTick
            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas

            val modBars = runtime.barsArrayFor(config.id)
            val barCount = config.barCount.coerceIn(16, 128)
            AudioSpectrumMonitor.extractModuleBarsInto(
                modBars, barsScratch, barCount, config.minFreqHz, config.maxFreqHz, config.gainMultiplier
            )
            val (rawLow, rawMid, rawHigh) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
                barsScratch, runtime.smoothedRms, runtime.peakLevel
            )
            val smoothKeep = config.smoothingFactor.coerceIn(0.1f, 0.92f)
            val alpha = (1f - smoothKeep * 0.88f).coerceIn(0.08f, 0.9f)
            bandEma[0] = bandEma[0] * (1f - alpha) + rawLow * alpha
            bandEma[1] = bandEma[1] * (1f - alpha) + rawMid * alpha
            bandEma[2] = bandEma[2] * (1f - alpha) + rawHigh * alpha
            val lowE = bandEma[0]
            val midE = bandEma[1]
            val highE = bandEma[2]
            val speedMult = config.peakDecaySpeed.coerceIn(0.3f, 2.2f)
            val glow = config.glowIntensity.coerceIn(0f, 1f)
            val beat = runtime.beatPulse.coerceIn(0f, 1f)
            if (tick != lastTick) {
                lastTick = tick
                phaseState[0] += (0.014f + lowE * 0.025f) * speedMult
            }
            val t = phaseState[0]

            val layers = 5
            val stepCount = 36
            val horizonY = h * 0.72f
            val layerPath = Path()

            if (config.showGrid) {
                drawLine(colors.grid.copy(alpha = 0.45f), Offset(0f, horizonY), Offset(w, horizonY), strokeWidth = 1f)
            }

            for (layer in 0 until layers) {
                val depthFrac = layer.toFloat() / (layers - 1)
                val baseY = h * (0.34f + depthFrac * 0.36f)
                val amp = h * (0.14f + (1f - depthFrac) * 0.10f) * (0.45f + (if (layer % 2 == 0) lowE else midE) * 0.85f)
                val glowBoost = 0.75f + glow * 0.45f
                val inkColor = when (layer) {
                    0 -> colors.high.copy(alpha = ((0.22f + highE * 0.12f) * glowBoost).coerceIn(0.1f, 0.7f))
                    1 -> colors.mid.copy(alpha = ((0.28f + midE * 0.16f) * glowBoost).coerceIn(0.12f, 0.78f))
                    2 -> colors.low.copy(alpha = ((0.38f + lowE * 0.18f) * glowBoost).coerceIn(0.15f, 0.85f))
                    3 -> Color(0xFF1E293B).copy(alpha = 0.65f)
                    else -> colors.background.copy(alpha = 0.90f)
                }

                layerPath.reset()
                layerPath.moveTo(0f, h)
                for (s in 0..stepCount) {
                    val u = s.toFloat() / stepCount
                    val x = u * w
                    val bIdx = (u * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
                    val specE = barsScratch[bIdx]
                    val wave1 = sin((u * 5.5f + t * (0.5f + depthFrac * 0.35f) + layer * 1.4f).toDouble()).toFloat()
                    val wave2 = cos((u * 11.2f - t * 0.4f + layer * 0.9f).toDouble()).toFloat()
                    val y = (baseY - amp * (0.4f + specE * 0.75f) + wave1 * h * 0.032f + wave2 * h * 0.015f)
                        .coerceIn(h * 0.08f, horizonY + h * 0.16f)
                    layerPath.lineTo(x, y)
                }
                layerPath.lineTo(w, h)
                layerPath.close()

                drawPath(
                    path = layerPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(inkColor, inkColor.copy(alpha = inkColor.alpha * 0.18f)),
                        startY = h * 0.15f,
                        endY = h
                    )
                )
            }

            val speckCount = 34
            for (k in 0 until speckCount) {
                val u = ((k * 0.173f + t * 0.025f * (0.6f + (k % 3) * 0.3f)) % 1f + 1f) % 1f
                val bIdx = (u * (barCount - 1)).toInt().coerceIn(0, barCount - 1)
                val sx = u * w
                val sy = h * (0.15f + ((k * 0.317f) % 0.62f)) - barsScratch[bIdx] * h * 0.08f - beat * h * 0.04f
                val alphaDot = ((0.25f + highE * 0.45f + barsScratch[bIdx] * 0.25f) * (0.65f + glow * 0.55f)).coerceIn(0.15f, 0.95f)
                drawCircle(
                    color = colors.peakCap.copy(alpha = alphaDot),
                    radius = 1.1f + (k % 3) * 0.7f + beat * 0.9f + glow * 0.6f,
                    center = Offset(sx, sy.coerceIn(4f, h - 4f))
                )
            }
        }
    }
}

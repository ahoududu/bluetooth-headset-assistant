package com.bha.assistant.data.model

import kotlinx.serialization.Serializable

/**
 * 参考 foobar2000 音频可视化插件体系定义的模块化组件类型（共 10 款）。
 */
@Serializable
enum class VisualizerWidgetType(val label: String, val subtitle: String) {
    SPECTRUM_PEAK(
        label = "经典对数频谱仪",
        subtitle = "支持实心渐变、LED 分段格栅、平滑山峰曲线与重力峰值帽"
    ),
    MUSICAL_SPECTRUM(
        label = "音阶和声频谱",
        subtitle = "仿 foo_musical_spectrum，按音名与倍频程展示乐音能量"
    ),
    MIRROR_WAVE_BARS(
        label = "镜像律动声波柱",
        subtitle = "上下中心对称动态音柱与包络轮廓，极具现代播放器质感"
    ),
    OSCILLOSCOPE(
        label = "迟滞锁相示波器",
        subtitle = "上升沿迟滞零交叉触发时域波形，支持曲线/填充与时基缩放"
    ),
    LISSAJOUS_PHASE(
        label = "李萨如相位声场仪",
        subtitle = "以相位正交投影绘制经典李萨如声场轨迹与动态散射度"
    ),
    SPECTROGRAM(
        label = "频谱瀑布热力图",
        subtitle = "时间 × 频率热力图，支持横屏滚屏与纵屏瀑布两种方向"
    ),
    VU_METER(
        label = "模拟指针 / LED VU 表",
        subtitle = "机械阻尼表盘指针 + 分段电平条与过载红区警示"
    ),
    RADIAL_SPECTRUM(
        label = "环形雷达频谱",
        subtitle = "360° 径向能量放射与低频脉冲核心光环"
    ),
    WAVE_ENVELOPE(
        label = "滚动时间波形包络",
        subtitle = "仿 foo_wave_seekbar 从右向左实时滚动记录动态起伏"
    ),
    AUDIO_TELEMETRY(
        label = "编码与多音源看板",
        subtitle = "实时联动显示蓝牙编码、SRC 状态、多音源采样率与 dBFS 电平"
    )
}

/**
 * 可视化渲染子风格。
 */
@Serializable
enum class VisualizerRenderStyle(val label: String) {
    BARS_SOLID("实心渐变"),
    BARS_LED("LED 分段格栅"),
    CURVE_AREA("平滑山峰曲线"),
    MIRROR_SYMMETRIC("双向镜像")
}

/**
 * 组件背景画布风格。
 */
@Serializable
enum class VisualizerCardTheme(val label: String) {
    OLED_BLACK("纯黑 OLED"),
    DARK_SLATE("暗夜深蓝"),
    CHARCOAL_MATTE("磨砂炭灰")
}

/**
 * 可视化模块配色主题。
 */
@Serializable
enum class VisualizerPalette(val label: String) {
    FOOBAR_CLASSIC("Foobar 经典绿琥珀"),
    CYBER_CYAN("赛博青蓝"),
    THERMAL_FIRE("热力炽焰"),
    STUDIO_MONO("录音室极简")
}

/**
 * 频率裁剪预设（在 50Hz ~ 18kHz 内聚焦特定频段）。
 */
enum class FrequencyBandRange(
    val label: String,
    val minHz: Int,
    val maxHz: Int
) {
    FULL("全频 (50Hz–18kHz)", 50, 18000),
    SUB_BASS("超低频 (50–320Hz)", 50, 320),
    VOCAL_MID("人声中频 (250Hz–4kHz)", 250, 4000),
    HIGH_AIR("高频泛音 (3k–18kHz)", 3000, 18000)
}

/**
 * 系统桌面频谱小组件支持的展示样式（全面覆盖工作台全部 10 款组件）。
 */
@Serializable
enum class WidgetVisualizerStyle(val label: String) {
    SPECTRUM_PEAK("频谱柱状+峰值帽"),
    MUSICAL_SPECTRUM("音阶和声频谱"),
    MIRROR_WAVE_BARS("镜像律动声波"),
    OSCILLOSCOPE("实时示波器波形"),
    LISSAJOUS_PHASE("李萨如相位仪"),
    SPECTROGRAM("频谱瀑布热力图"),
    VU_LEVELS("模拟指针 VU 表"),
    RADIAL_SPECTRUM("环形雷达频谱"),
    WAVE_ENVELOPE("滚动波形包络"),
    AUDIO_TELEMETRY("编码与多音源看板");

    fun toWidgetType(): VisualizerWidgetType = when (this) {
        SPECTRUM_PEAK -> VisualizerWidgetType.SPECTRUM_PEAK
        MUSICAL_SPECTRUM -> VisualizerWidgetType.MUSICAL_SPECTRUM
        MIRROR_WAVE_BARS -> VisualizerWidgetType.MIRROR_WAVE_BARS
        OSCILLOSCOPE -> VisualizerWidgetType.OSCILLOSCOPE
        LISSAJOUS_PHASE -> VisualizerWidgetType.LISSAJOUS_PHASE
        SPECTROGRAM -> VisualizerWidgetType.SPECTROGRAM
        VU_LEVELS -> VisualizerWidgetType.VU_METER
        RADIAL_SPECTRUM -> VisualizerWidgetType.RADIAL_SPECTRUM
        WAVE_ENVELOPE -> VisualizerWidgetType.WAVE_ENVELOPE
        AUDIO_TELEMETRY -> VisualizerWidgetType.AUDIO_TELEMETRY
    }
}

/**
 * 桌面频谱小组件实时刷新率档位（仅亮屏且音乐播放时启用高频渲染）。
 */
@Serializable
enum class WidgetRefreshMode(val label: String, val shortLabel: String, val intervalMs: Long) {
    ULTRA_30HZ("高刷 30Hz", "30Hz", 33L),
    HIGH_20HZ("流畅 20Hz", "20Hz", 50L),
    SMOOTH_12HZ("均衡 12Hz", "12Hz", 80L),
    BALANCED_6HZ("省电 6Hz", "6Hz", 160L),
    ECO_2HZ("超省电 2Hz", "2Hz", 500L)
}

/**
 * 应用内「频谱工作台」动画画面帧率档位（可在高刷屏上以 90/120 FPS 平滑插值渲染）。
 */
@Serializable
enum class StudioFpsMode(val label: String, val shortLabel: String, val intervalMs: Long) {
    FPS_120("120 FPS (极速高刷)", "120 FPS", 8L),
    FPS_90("90 FPS (高刷)", "90 FPS", 11L),
    FPS_60("60 FPS (标准)", "60 FPS", 16L),
    FPS_30("30 FPS (省电)", "30 FPS", 33L)
}

/**
 * 工作台内单个可自由拼装、调尺寸与多参数定制的可视化模块配置。
 * widthCols12 采用 12 列网格跨度（3=1/4，4=1/3，6=1/2，8=2/3，9=3/4，12=全宽），
 * 当 widthCols12 == 0 时兼容旧版本按 widthSpan（1..3）自动换算。
 */
@Serializable
data class VisualizerModuleConfig(
    val id: String,
    val type: VisualizerWidgetType,
    val title: String = type.label,
    val widthSpan: Int = 1,
    val widthCols12: Int = 0,
    val heightDp: Int = 220,
    val palette: VisualizerPalette = VisualizerPalette.FOOBAR_CLASSIC,
    val renderStyle: VisualizerRenderStyle = VisualizerRenderStyle.BARS_SOLID,
    val cardTheme: VisualizerCardTheme = VisualizerCardTheme.DARK_SLATE,
    val barCount: Int = 32,
    val gainMultiplier: Float = 1.0f,
    val smoothingFactor: Float = 0.58f,
    val peakDecaySpeed: Float = 1.0f,
    val minFreqHz: Int = 50,
    val maxFreqHz: Int = 18000,
    val lineWidthDp: Float = 2.2f,
    val verticalWaterfall: Boolean = false,
    val showGrid: Boolean = true,
    val showPeakHold: Boolean = true,
    val showLabels: Boolean = true
) {
    fun effectiveCols12(legacyGridColumns: Int): Int {
        if (widthCols12 in 3..12) return widthCols12
        val denom = legacyGridColumns.coerceIn(1, 3)
        return ((widthSpan.coerceIn(1, denom) * 12) / denom).coerceIn(3, 12)
    }

    fun sanitized(): VisualizerModuleConfig {
        val safeMin = minFreqHz.coerceIn(50, 17_900)
        val safeMax = maxFreqHz.coerceIn(safeMin + 100, 18_000)
        return copy(
            widthSpan = widthSpan.coerceIn(1, 3),
            widthCols12 = if (widthCols12 == 0) 0 else widthCols12.coerceIn(3, 12),
            heightDp = heightDp.coerceIn(VisualizerLayoutOps.MIN_HEIGHT_DP, VisualizerLayoutOps.MAX_HEIGHT_DP),
            barCount = barCount.coerceIn(16, 48),
            gainMultiplier = gainMultiplier.coerceIn(0.3f, 2.5f),
            smoothingFactor = smoothingFactor.coerceIn(0.1f, 0.92f),
            peakDecaySpeed = peakDecaySpeed.coerceIn(0.3f, 2.5f),
            minFreqHz = safeMin,
            maxFreqHz = safeMax,
            lineWidthDp = lineWidthDp.coerceIn(1.0f, 5.0f)
        )
    }
}

/**
 * 持久化保存的可视化工作台整体排版与桌面小组件样式配置。
 */
@Serializable
data class VisualizerWorkspaceConfig(
    val gridColumns: Int = 2,
    val modules: List<VisualizerModuleConfig> = VisualizerPresets.foobarClassicFour(),
    val desktopWidgetStyle: WidgetVisualizerStyle = WidgetVisualizerStyle.SPECTRUM_PEAK,
    val desktopWidgetPalette: VisualizerPalette = VisualizerPalette.CYBER_CYAN,
    val desktopRefreshMode: WidgetRefreshMode = WidgetRefreshMode.HIGH_20HZ,
    val studioFpsMode: StudioFpsMode = StudioFpsMode.FPS_90,
    val desktopWidgetMinimalMode: Boolean = false,
    val desktopWidgetOpacityPercent: Int = 100
) {
    fun sanitized(): VisualizerWorkspaceConfig = copy(
        gridColumns = gridColumns.coerceIn(1, 3),
        modules = modules.map { it.sanitized() },
        desktopWidgetOpacityPercent = desktopWidgetOpacityPercent.coerceIn(0, 100)
    )
}

object VisualizerPresets {

    fun foobarClassicFour(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "mod_spectrum",
            type = VisualizerWidgetType.SPECTRUM_PEAK,
            title = "经典对数频谱仪",
            widthCols12 = 6,
            heightDp = 240,
            palette = VisualizerPalette.FOOBAR_CLASSIC,
            renderStyle = VisualizerRenderStyle.BARS_LED,
            barCount = 32
        ),
        VisualizerModuleConfig(
            id = "mod_osc",
            type = VisualizerWidgetType.OSCILLOSCOPE,
            title = "锁相示波器",
            widthCols12 = 6,
            heightDp = 240,
            palette = VisualizerPalette.CYBER_CYAN
        ),
        VisualizerModuleConfig(
            id = "mod_waterfall",
            type = VisualizerWidgetType.SPECTROGRAM,
            title = "横向瀑布频谱图",
            widthCols12 = 8,
            heightDp = 220,
            palette = VisualizerPalette.THERMAL_FIRE,
            barCount = 48
        ),
        VisualizerModuleConfig(
            id = "mod_vu",
            type = VisualizerWidgetType.VU_METER,
            title = "模拟指针 VU 表",
            widthCols12 = 4,
            heightDp = 220,
            palette = VisualizerPalette.FOOBAR_CLASSIC
        )
    )

    fun masteringSuiteSix(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "ms_musical",
            type = VisualizerWidgetType.MUSICAL_SPECTRUM,
            title = "音阶和声频谱 (Musical)",
            widthCols12 = 8,
            heightDp = 240,
            palette = VisualizerPalette.CYBER_CYAN,
            barCount = 36
        ),
        VisualizerModuleConfig(
            id = "ms_phase",
            type = VisualizerWidgetType.LISSAJOUS_PHASE,
            title = "李萨如相位声场",
            widthCols12 = 4,
            heightDp = 240,
            palette = VisualizerPalette.FOOBAR_CLASSIC
        ),
        VisualizerModuleConfig(
            id = "ms_envelope",
            type = VisualizerWidgetType.WAVE_ENVELOPE,
            title = "滚动动态包络",
            widthCols12 = 6,
            heightDp = 200,
            palette = VisualizerPalette.CYBER_CYAN
        ),
        VisualizerModuleConfig(
            id = "ms_telemetry",
            type = VisualizerWidgetType.AUDIO_TELEMETRY,
            title = "蓝牙编码与多音源看板",
            widthCols12 = 6,
            heightDp = 200,
            palette = VisualizerPalette.CYBER_CYAN
        ),
        VisualizerModuleConfig(
            id = "ms_mirror",
            type = VisualizerWidgetType.MIRROR_WAVE_BARS,
            title = "镜像律动声波柱",
            widthCols12 = 12,
            heightDp = 210,
            palette = VisualizerPalette.THERMAL_FIRE,
            barCount = 48
        )
    )

    fun hiResAnalyzer(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "hires_spectrum",
            type = VisualizerWidgetType.SPECTRUM_PEAK,
            title = "全宽 Hi-Res 频谱分析仪",
            widthCols12 = 12,
            heightDp = 270,
            palette = VisualizerPalette.CYBER_CYAN,
            renderStyle = VisualizerRenderStyle.CURVE_AREA,
            barCount = 48
        ),
        VisualizerModuleConfig(
            id = "hires_waterfall",
            type = VisualizerWidgetType.SPECTROGRAM,
            title = "高密度频谱瀑布图",
            widthCols12 = 8,
            heightDp = 230,
            palette = VisualizerPalette.THERMAL_FIRE,
            barCount = 48
        ),
        VisualizerModuleConfig(
            id = "hires_telemetry",
            type = VisualizerWidgetType.AUDIO_TELEMETRY,
            title = "蓝牙编码与多音源看板",
            widthCols12 = 4,
            heightDp = 230,
            palette = VisualizerPalette.CYBER_CYAN
        )
    )

    fun ambientDesk(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "ambient_radial",
            type = VisualizerWidgetType.RADIAL_SPECTRUM,
            title = "环形能量频谱",
            widthCols12 = 6,
            heightDp = 280,
            palette = VisualizerPalette.THERMAL_FIRE,
            renderStyle = VisualizerRenderStyle.MIRROR_SYMMETRIC,
            barCount = 48
        ),
        VisualizerModuleConfig(
            id = "ambient_mirror",
            type = VisualizerWidgetType.MIRROR_WAVE_BARS,
            title = "镜像律动声波",
            widthCols12 = 6,
            heightDp = 280,
            palette = VisualizerPalette.CYBER_CYAN,
            barCount = 40
        ),
        VisualizerModuleConfig(
            id = "ambient_osc",
            type = VisualizerWidgetType.OSCILLOSCOPE,
            title = "实时示波器",
            widthCols12 = 6,
            heightDp = 180,
            palette = VisualizerPalette.STUDIO_MONO
        ),
        VisualizerModuleConfig(
            id = "ambient_vu",
            type = VisualizerWidgetType.VU_METER,
            title = "模拟 VU 表",
            widthCols12 = 6,
            heightDp = 180,
            palette = VisualizerPalette.FOOBAR_CLASSIC
        )
    )
}

/**
 * 12 列弹性网格编排工具：支持自由宽度（3/4/6/8/9/12 列）、任意重排、复制、删改。
 */
object VisualizerLayoutOps {

    const val MIN_HEIGHT_DP = 120
    const val MAX_HEIGHT_DP = 520

    val WIDTH_PRESETS_12 = listOf(
        3 to "1/4",
        4 to "1/3",
        6 to "1/2",
        8 to "2/3",
        9 to "3/4",
        12 to "全宽"
    )

    fun moveModule(
        modules: List<VisualizerModuleConfig>,
        id: String,
        delta: Int
    ): List<VisualizerModuleConfig> {
        val idx = modules.indexOfFirst { it.id == id }
        if (idx == -1) return modules
        val targetIdx = (idx + delta).coerceIn(0, modules.lastIndex)
        if (targetIdx == idx) return modules
        val mutable = modules.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(targetIdx, item)
        return mutable
    }

    fun resizeModule(
        modules: List<VisualizerModuleConfig>,
        id: String,
        widthSpan: Int? = null,
        heightDp: Int? = null,
        widthCols12: Int? = null
    ): List<VisualizerModuleConfig> = modules.map { mod ->
        if (mod.id != id) mod
        else mod.copy(
            widthSpan = (widthSpan ?: mod.widthSpan).coerceIn(1, 3),
            widthCols12 = widthCols12?.coerceIn(3, 12) ?: mod.widthCols12,
            heightDp = (heightDp ?: mod.heightDp).coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
        )
    }

    fun addModule(
        modules: List<VisualizerModuleConfig>,
        type: VisualizerWidgetType,
        newId: String = "mod_${System.nanoTime()}"
    ): List<VisualizerModuleConfig> {
        val defaultCols = when (type) {
            VisualizerWidgetType.SPECTRUM_PEAK,
            VisualizerWidgetType.MIRROR_WAVE_BARS -> 12
            VisualizerWidgetType.MUSICAL_SPECTRUM,
            VisualizerWidgetType.SPECTROGRAM -> 8
            else -> 6
        }
        val defaultStyle = when (type) {
            VisualizerWidgetType.SPECTRUM_PEAK -> VisualizerRenderStyle.BARS_LED
            VisualizerWidgetType.MIRROR_WAVE_BARS -> VisualizerRenderStyle.MIRROR_SYMMETRIC
            else -> VisualizerRenderStyle.BARS_SOLID
        }
        return modules + VisualizerModuleConfig(
            id = newId,
            type = type,
            title = type.label,
            widthCols12 = defaultCols,
            heightDp = 220,
            renderStyle = defaultStyle
        )
    }

    fun duplicateModule(
        modules: List<VisualizerModuleConfig>,
        id: String,
        newId: String = "mod_${System.nanoTime()}"
    ): List<VisualizerModuleConfig> {
        val idx = modules.indexOfFirst { it.id == id }
        if (idx == -1) return modules
        val copy = modules[idx].copy(id = newId, title = "${modules[idx].title} 副本")
        val mutable = modules.toMutableList()
        mutable.add(idx + 1, copy)
        return mutable
    }

    fun removeModule(
        modules: List<VisualizerModuleConfig>,
        id: String
    ): List<VisualizerModuleConfig> = modules.filterNot { it.id == id }

    /**
     * 按 12 列网格自动折行分排（窄屏传入 isCompact = true 时单列全宽排列）。
     */
    fun packIntoRows12(
        modules: List<VisualizerModuleConfig>,
        legacyGridColumns: Int = 2,
        isCompact: Boolean = false
    ): List<List<VisualizerModuleConfig>> {
        if (isCompact) return modules.map { listOf(it) }

        val rows = mutableListOf<List<VisualizerModuleConfig>>()
        var currentRow = mutableListOf<VisualizerModuleConfig>()
        var usedCols = 0

        for (mod in modules) {
            val cols = mod.effectiveCols12(legacyGridColumns)
            if (usedCols + cols > 12 && currentRow.isNotEmpty()) {
                rows.add(currentRow)
                currentRow = mutableListOf()
                usedCols = 0
            }
            currentRow.add(mod)
            usedCols += cols
            if (usedCols >= 12) {
                rows.add(currentRow)
                currentRow = mutableListOf()
                usedCols = 0
            }
        }
        if (currentRow.isNotEmpty()) {
            rows.add(currentRow)
        }
        return rows
    }

    fun packIntoRows(
        modules: List<VisualizerModuleConfig>,
        columns: Int
    ): List<List<VisualizerModuleConfig>> =
        packIntoRows12(modules, legacyGridColumns = columns, isCompact = columns <= 1)
}

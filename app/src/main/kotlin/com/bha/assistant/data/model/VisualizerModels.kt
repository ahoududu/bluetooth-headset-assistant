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
    ),
    CIRCULAR_WAVE_ORBIT(
        label = "圆环声波轨道",
        subtitle = "闭合环形时域声波轨迹 + 低频呼吸光晕，极具电子流体美感"
    ),
    PEAK_CORRELATION_METER(
        label = "三频能量与余量仪",
        subtitle = "低/中/高频能量占比、瞬态动态余量 (Crest) 与主峰音名分析"
    ),
    FLOATING_PARTICLE_SPECTRUM(
        label = "流光粒子星尘频谱",
        subtitle = "对数频谱柱叠加物理重力漂浮光粒，峰值冲击自动迸发星尘"
    ),
    DUAL_CHANNEL_MIRROR_CURVE(
        label = "3D 山脊地形频谱",
        subtitle = "多帧层叠遮挡透视山峰轮廓，随音乐呈现流动的 3D 声学山脉"
    ),
    RAINBOW_BRIDGE(
        label = "彩虹桥频谱穹顶",
        subtitle = "双层七彩半圆拱桥声束与水面波光倒影，支持主峰脉冲光环"
    ),
    NEON_GALAXY_RIBBON(
        label = "霓虹极光流彩丝带",
        subtitle = "低/中/高频多层流体正弦丝带交织律动，自带柔光渐变涟漪"
    ),
    MATRIX_DIGITAL_RAIN(
        label = "赛博矩阵瀑布雨",
        subtitle = "按频段触发的高速垂直数字光束雨与余晖拖尾粒子矩阵"
    ),
    SYMMETRIC_KALEIDOSCOPE(
        label = "星环万花筒脉冲",
        subtitle = "八瓣中心旋转对称几何花瓣与和声星环，随鼓点呼吸绽放"
    ),
    RAINBOW_FOUNTAIN(
        label = "流光抛洒彩虹桥",
        subtitle = "从左下角向右上角斜抛喷涌的多层丝滑虹彩光带与细腻星尘流"
    ),
    DNA_HELIX_WAVE(
        label = "双螺旋光子脉冲",
        subtitle = "两条 3D 透视交织极光螺旋光带与能量氢键，随音频起伏流转"
    ),
    GALAXY_VORTEX(
        label = "星云旋涡吸积盘",
        subtitle = "黑洞视界低频脉冲光环与阿基米德螺旋星臂粒子的深空旋转声场"
    ),
    AURORA_CURTAIN(
        label = "极光垂幕波动流",
        subtitle = "仿极地夜空纵向渐变极光光帘与随旋律飘逸摆动的亮缘波纹"
    ),
    HORIZON_REFLECTION(
        label = "星海极光倒影",
        subtitle = "流畅对数极光山峦轮廓叠加实时水波横向扰动镜像倒影与星点"
    ),
    CYBER_LASER_TUNNEL(
        label = "赛博霓虹穿梭隧道",
        subtitle = "由远及近高速穿梭的 3D 透视多边形光环与节拍射线激光隧道"
    ),
    MUSIC_FOUNTAIN(
        label = "霓虹音乐喷泉",
        subtitle = "多股扇形喷涌水柱与重力抛落晶莹水珠，随节拍冲天绽放水雾"
    ),
    BEAT_FIREWORKS(
        label = "声浪花火礼花",
        subtitle = "随鼓点升空并在夜空绽放的细锐彩色尾迹与重力星火流星雨"
    ),
    WATER_RIPPLE_POOL(
        label = "声波共振水漪",
        subtitle = "低/中/高频各自激起向四周扩散渐隐的同心光波纹与干涉涟漪"
    ),
    PLASMA_ARC_FIELD(
        label = "等离子音频电弧",
        subtitle = "双电极间随音乐跃动的分形霓虹丝状闪电弧与电离微粒力场"
    ),
    AGSL_LIQUID_NEBULA(
        label = "AGSL 流体星云光场",
        subtitle = "Android 13+ GPU RuntimeShader 像素级液态星云（低版本自动回退流体渐变）"
    ),
    AGSL_HOLOGRAPHIC_AURORA(
        label = "AGSL 液态金属极光",
        subtitle = "Android 13+ GPU 全息玻璃极光波纹着色器，120 FPS 超细腻渐变"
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
    CHARCOAL_MATTE("磨砂炭灰"),
    GLASS_NAVY("星夜幽青")
}

/**
 * 可视化模块配色主题（共 8 套）。
 */
@Serializable
enum class VisualizerPalette(val label: String) {
    FOOBAR_CLASSIC("Foobar 经典绿琥珀"),
    CYBER_CYAN("赛博青蓝"),
    THERMAL_FIRE("热力炽焰"),
    STUDIO_MONO("录音室极简"),
    NEON_VIOLET("霓虹紫晶"),
    EMERALD_MATRIX("翡翠矩阵"),
    SUNSET_GOLD("落日鎏金"),
    AURORA_ICE("极光冰蓝"),
    RAINBOW_PRISM("幻彩极光彩虹"),
    ALBUM_DYNAMIC("专辑封面动态取色")
}

/**
 * 频率裁剪预设（在 20Hz ~ 20kHz 内聚焦特定频段）。
 */
enum class FrequencyBandRange(
    val label: String,
    val minHz: Int,
    val maxHz: Int
) {
    ULTRA_WIDE("超宽全频 (20Hz–20kHz)", 20, 20000),
    FULL("全频 (50Hz–18kHz)", 50, 18000),
    SUB_BASS("超低频 (20–320Hz)", 20, 320),
    VOCAL_MID("人声中频 (250Hz–4kHz)", 250, 4000),
    HIGH_AIR("高频泛音 (3k–20kHz)", 3000, 20000)
}

/**
 * 系统桌面频谱小组件支持的展示样式（全面覆盖工作台全部 14 款组件）。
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
    AUDIO_TELEMETRY("编码与多音源看板"),
    CIRCULAR_WAVE_ORBIT("圆环声波轨道"),
    PEAK_CORRELATION_METER("三频能量与余量仪"),
    FLOATING_PARTICLE_SPECTRUM("流光粒子频谱"),
    DUAL_CHANNEL_MIRROR_CURVE("3D 山脊地形频谱"),
    RAINBOW_BRIDGE("彩虹桥频谱穹顶"),
    NEON_GALAXY_RIBBON("霓虹极光丝带"),
    MATRIX_DIGITAL_RAIN("赛博矩阵雨"),
    SYMMETRIC_KALEIDOSCOPE("星环万花筒"),
    RAINBOW_FOUNTAIN("流光抛洒彩虹桥"),
    DNA_HELIX_WAVE("双螺旋光子脉冲"),
    GALAXY_VORTEX("星云旋涡吸积盘"),
    AURORA_CURTAIN("极光垂幕波动流"),
    HORIZON_REFLECTION("星海极光倒影"),
    CYBER_LASER_TUNNEL("赛博霓虹隧道"),
    MUSIC_FOUNTAIN("霓虹音乐喷泉"),
    BEAT_FIREWORKS("声浪花火礼花"),
    WATER_RIPPLE_POOL("声波共振水漪"),
    PLASMA_ARC_FIELD("等离子音频电弧"),
    AGSL_LIQUID_NEBULA("AGSL 流体星云光场"),
    AGSL_HOLOGRAPHIC_AURORA("AGSL 液态金属极光");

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
        CIRCULAR_WAVE_ORBIT -> VisualizerWidgetType.CIRCULAR_WAVE_ORBIT
        PEAK_CORRELATION_METER -> VisualizerWidgetType.PEAK_CORRELATION_METER
        FLOATING_PARTICLE_SPECTRUM -> VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM
        DUAL_CHANNEL_MIRROR_CURVE -> VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE
        RAINBOW_BRIDGE -> VisualizerWidgetType.RAINBOW_BRIDGE
        NEON_GALAXY_RIBBON -> VisualizerWidgetType.NEON_GALAXY_RIBBON
        MATRIX_DIGITAL_RAIN -> VisualizerWidgetType.MATRIX_DIGITAL_RAIN
        SYMMETRIC_KALEIDOSCOPE -> VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE
        RAINBOW_FOUNTAIN -> VisualizerWidgetType.RAINBOW_FOUNTAIN
        DNA_HELIX_WAVE -> VisualizerWidgetType.DNA_HELIX_WAVE
        GALAXY_VORTEX -> VisualizerWidgetType.GALAXY_VORTEX
        AURORA_CURTAIN -> VisualizerWidgetType.AURORA_CURTAIN
        HORIZON_REFLECTION -> VisualizerWidgetType.HORIZON_REFLECTION
        CYBER_LASER_TUNNEL -> VisualizerWidgetType.CYBER_LASER_TUNNEL
        MUSIC_FOUNTAIN -> VisualizerWidgetType.MUSIC_FOUNTAIN
        BEAT_FIREWORKS -> VisualizerWidgetType.BEAT_FIREWORKS
        WATER_RIPPLE_POOL -> VisualizerWidgetType.WATER_RIPPLE_POOL
        PLASMA_ARC_FIELD -> VisualizerWidgetType.PLASMA_ARC_FIELD
        AGSL_LIQUID_NEBULA -> VisualizerWidgetType.AGSL_LIQUID_NEBULA
        AGSL_HOLOGRAPHIC_AURORA -> VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA
    }
}

/**
 * 桌面频谱小组件实时刷新率档位（仅亮屏且音乐播放时启用；默认 20Hz 兼顾流畅与省电，最高可选 120Hz）。
 */
@Serializable
enum class WidgetRefreshMode(
    val label: String,
    val shortLabel: String,
    val intervalMs: Long,
    val hz: Int
) {
    MAX_120HZ("极限 120Hz", "120Hz", 8L, 120),
    ULTRA_90HZ("高刷 90Hz", "90Hz", 11L, 90),
    HIGH_60HZ("极速 60Hz", "60Hz", 16L, 60),
    ULTRA_30HZ("高刷 30Hz", "30Hz", 33L, 30),
    HIGH_20HZ("流畅 20Hz", "20Hz", 50L, 20),
    SMOOTH_12HZ("均衡 12Hz", "12Hz", 80L, 12),
    BALANCED_6HZ("省电 6Hz", "6Hz", 160L, 6),
    ECO_2HZ("超省电 2Hz", "2Hz", 500L, 2)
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
    val showLabels: Boolean = true,
    val cornerRadiusDp: Float = 4.0f,
    val barGapDp: Float = 2.2f,
    val glowIntensity: Float = 0.35f
) {
    fun effectiveCols12(legacyGridColumns: Int): Int {
        if (widthCols12 in 3..12) return widthCols12
        val denom = legacyGridColumns.coerceIn(1, 3)
        return ((widthSpan.coerceIn(1, denom) * 12) / denom).coerceIn(3, 12)
    }

    fun sanitized(): VisualizerModuleConfig {
        val safeMin = minFreqHz.coerceIn(20, 19_900)
        val safeMax = maxFreqHz.coerceIn(safeMin + 100, 20_000)
        return copy(
            widthSpan = widthSpan.coerceIn(1, 3),
            widthCols12 = if (widthCols12 == 0) 0 else widthCols12.coerceIn(3, 12),
            heightDp = heightDp.coerceIn(VisualizerLayoutOps.MIN_HEIGHT_DP, VisualizerLayoutOps.MAX_HEIGHT_DP),
            barCount = barCount.coerceIn(16, 128),
            gainMultiplier = gainMultiplier.coerceIn(0.3f, 2.5f),
            smoothingFactor = smoothingFactor.coerceIn(0.1f, 0.92f),
            peakDecaySpeed = peakDecaySpeed.coerceIn(0.3f, 2.5f),
            minFreqHz = safeMin,
            maxFreqHz = safeMax,
            lineWidthDp = lineWidthDp.coerceIn(1.0f, 5.0f),
            cornerRadiusDp = cornerRadiusDp.coerceIn(0f, 12f),
            barGapDp = barGapDp.coerceIn(0.5f, 8f),
            glowIntensity = glowIntensity.coerceIn(0f, 1f)
        )
    }
}

/**
 * 信息与快捷控制组合台可选展示的信息模块（需求 3 & 可组合能力）。
 */
@Serializable
enum class HubInfoModule(val label: String, val shortLabel: String) {
    CODEC_DETAIL("蓝牙编码与码率", "编码"),
    AUDIO_SOURCE_SRC("AudioFlinger 多音源 & SRC", "音源"),
    AUDIOFX_SPATIAL("AudioFX 调音与空间音频", "调音"),
    DEVICE_LINK_DIAG("电量 / 音量 / 链路与授权", "链路")
}

/**
 * 桌面快捷控制 / 切换开关动作（需求 4 & 可组合能力）。
 */
@Serializable
enum class HubQuickAction(val label: String, val shortLabel: String, val isStateful: Boolean) {
    HIRES("Hi-Res 音质", "Hi-Res", false),
    LOW_LATENCY("游戏低延迟", "低延迟", false),
    SAFE_FALLBACK("安全默认 48k", "安全48k", false),
    APPLY_RULE("立即应用规则", "应用规则", false),
    EQ_TOGGLE("EQ 音效总开关", "EQ开关", true),
    EQ_PRESET_CYCLE("轮换 EQ 预设", "切预设", false),
    AB_BYPASS("A/B 原声盲听", "A/B对比", true),
    BASS_BOOST("重低音增强", "重低音", true),
    ADAPTIVE_SAMPLING("自适应音源采样率", "自适应", true),
    EAR_PROTECTION("防炸耳音量保护", "防炸耳", true),
    VOL_DOWN("音量 -8%", "音量-", false),
    VOL_UP("音量 +8%", "音量+", false),
    AUDIO_RESET("异常无声重置", "声路重置", false),
    REFRESH("刷新链路状态", "刷新", false),
    PEQ_TOGGLE("PEQ 参数均衡开关", "PEQ开关", true),
    OPEN_CLOCK_SCREENSAVER("直达全屏时钟屏保", "时钟屏保", false),
    OPEN_LAN_REMOTE("局域网多端遥控", "遥控器", false)
}

enum class HubWidgetTemplate(
    val title: String,
    val defaultInfoModules: List<HubInfoModule>,
    val defaultQuickActions: List<HubQuickAction>,
    val defaultDarkTheme: Boolean = false
) {
    INFO_LINK(
        title = "音频链路与音源看板",
        defaultInfoModules = listOf(
            HubInfoModule.CODEC_DETAIL,
            HubInfoModule.AUDIO_SOURCE_SRC,
            HubInfoModule.AUDIOFX_SPATIAL,
            HubInfoModule.DEVICE_LINK_DIAG
        ),
        defaultQuickActions = listOf(
            HubQuickAction.REFRESH,
            HubQuickAction.EQ_TOGGLE
        )
    ),
    QUICK_CONTROLS(
        title = "快捷开关控制台",
        defaultInfoModules = emptyList(),
        defaultQuickActions = listOf(
            HubQuickAction.HIRES,
            HubQuickAction.LOW_LATENCY,
            HubQuickAction.EQ_TOGGLE,
            HubQuickAction.EQ_PRESET_CYCLE,
            HubQuickAction.AB_BYPASS,
            HubQuickAction.ADAPTIVE_SAMPLING,
            HubQuickAction.VOL_DOWN,
            HubQuickAction.VOL_UP
        )
    ),
    COMPOSITE_HUB(
        title = "信息与快切组合台",
        defaultInfoModules = listOf(
            HubInfoModule.CODEC_DETAIL,
            HubInfoModule.AUDIO_SOURCE_SRC,
            HubInfoModule.AUDIOFX_SPATIAL
        ),
        defaultQuickActions = listOf(
            HubQuickAction.HIRES,
            HubQuickAction.LOW_LATENCY,
            HubQuickAction.EQ_TOGGLE,
            HubQuickAction.ADAPTIVE_SAMPLING,
            HubQuickAction.AB_BYPASS,
            HubQuickAction.REFRESH
        )
    )
}

/**
 * 单个桌面「全能频谱」小组件实例（按 appWidgetId 隔离）的独立渲染与样式配置。
 */
@Serializable
data class WidgetVisualizerInstanceConfig(
    val style: WidgetVisualizerStyle = WidgetVisualizerStyle.SPECTRUM_PEAK,
    val palette: VisualizerPalette = VisualizerPalette.CYBER_CYAN,
    val minimalMode: Boolean = false,
    val opacityPercent: Int = 100,
    val gainMultiplier: Float = 1.0f,
    val minFreqHz: Int = 20,
    val maxFreqHz: Int = 20_000,
    val barCount: Int = 48,
    val cornerRadiusDp: Float = 4.0f,
    val barGapDp: Float = 2.0f,
    val glowIntensity: Float = 0.35f,
    val showGrid: Boolean = true,
    val showPeakHold: Boolean = true,
    val showNowPlayingOverlay: Boolean = false
) {
    fun sanitized(): WidgetVisualizerInstanceConfig {
        val safeMin = minFreqHz.coerceIn(20, 19_900)
        val safeMax = maxFreqHz.coerceIn(safeMin + 100, 20_000)
        return copy(
            opacityPercent = opacityPercent.coerceIn(0, 100),
            gainMultiplier = gainMultiplier.coerceIn(0.4f, 2.2f),
            minFreqHz = safeMin,
            maxFreqHz = safeMax,
            barCount = barCount.coerceIn(16, 96),
            cornerRadiusDp = cornerRadiusDp.coerceIn(0f, 12f),
            barGapDp = barGapDp.coerceIn(0.5f, 6f),
            glowIntensity = glowIntensity.coerceIn(0f, 1f)
        )
    }
}

/**
 * 单个桌面「信息展示 / 快捷切换 / 自由组合台」小组件实例配置。
 */
@Serializable
data class CompositeWidgetInstanceConfig(
    val customTitle: String = "",
    val infoModules: List<HubInfoModule> = emptyList(),
    val quickActions: List<HubQuickAction> = emptyList(),
    val opacityPercent: Int = 100,
    val darkTheme: Boolean = false
) {
    fun sanitized(): CompositeWidgetInstanceConfig = copy(
        infoModules = infoModules.distinct().take(4),
        quickActions = quickActions.distinct().take(8),
        opacityPercent = opacityPercent.coerceIn(0, 100)
    )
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
    val desktopWidgetOpacityPercent: Int = 100,
    val studioMinimalMode: Boolean = false,
    val studioCustomFps: Int = 120,
    val widgetCustomRefreshHz: Int = 20,
    val visualizerCaptureSize: Int = 0,
    val visualizerSampleRateOverrideHz: Int = 0,
    val compactMultiColumnEnabled: Boolean = false,
    val showNowPlayingOverlay: Boolean = true,
    val showLyricsOverlay: Boolean = true,
    val screensaverClockEnabled: Boolean = false,
    val widgetVisualizerInstances: Map<String, WidgetVisualizerInstanceConfig> = emptyMap(),
    val compositeWidgetInstances: Map<String, CompositeWidgetInstanceConfig> = emptyMap()
) {
    fun sanitized(): VisualizerWorkspaceConfig = copy(
        gridColumns = gridColumns.coerceIn(1, 3),
        modules = modules.map { it.sanitized() },
        desktopWidgetOpacityPercent = desktopWidgetOpacityPercent.coerceIn(0, 100),
        studioCustomFps = studioCustomFps.coerceIn(20, 240),
        widgetCustomRefreshHz = widgetCustomRefreshHz.coerceIn(2, 120),
        visualizerCaptureSize = when (visualizerCaptureSize) {
            1024, 2048, 4096 -> visualizerCaptureSize
            else -> 0
        },
        visualizerSampleRateOverrideHz = when (visualizerSampleRateOverrideHz) {
            44_100, 48_000, 96_000, 192_000 -> visualizerSampleRateOverrideHz
            else -> 0
        },
        widgetVisualizerInstances = widgetVisualizerInstances.mapValues { (_, v) -> v.sanitized() },
        compositeWidgetInstances = compositeWidgetInstances.mapValues { (_, v) -> v.sanitized() }
    )

    fun visualizerInstanceOrDefault(widgetId: Int): WidgetVisualizerInstanceConfig =
        widgetVisualizerInstances[widgetId.toString()]?.sanitized()
            ?: WidgetVisualizerInstanceConfig(
                style = desktopWidgetStyle,
                palette = desktopWidgetPalette,
                minimalMode = desktopWidgetMinimalMode,
                opacityPercent = desktopWidgetOpacityPercent
            ).sanitized()

    fun compositeInstanceOrDefault(
        widgetId: Int,
        template: HubWidgetTemplate
    ): CompositeWidgetInstanceConfig =
        compositeWidgetInstances[widgetId.toString()]?.sanitized()
            ?: CompositeWidgetInstanceConfig(
                customTitle = "",
                infoModules = template.defaultInfoModules,
                quickActions = template.defaultQuickActions,
                opacityPercent = desktopWidgetOpacityPercent,
                darkTheme = template.defaultDarkTheme
            ).sanitized()

    fun effectiveStudioIntervalMs(): Long = (1000.0 / studioCustomFps.coerceIn(20, 240))
        .toLong()
        .coerceIn(4L, 50L)

    fun effectiveWidgetIntervalMs(): Long = (1000.0 / widgetCustomRefreshHz.coerceIn(2, 120))
        .toLong()
        .coerceIn(8L, 500L)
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

    fun cyberRidgeFour(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "cyber_particles",
            type = VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM,
            title = "流光粒子星尘频谱",
            widthCols12 = 12,
            heightDp = 250,
            palette = VisualizerPalette.NEON_VIOLET,
            barCount = 64
        ),
        VisualizerModuleConfig(
            id = "cyber_ridge",
            type = VisualizerWidgetType.DUAL_CHANNEL_MIRROR_CURVE,
            title = "3D 山脊地形频谱",
            widthCols12 = 6,
            heightDp = 260,
            palette = VisualizerPalette.AURORA_ICE,
            barCount = 64
        ),
        VisualizerModuleConfig(
            id = "cyber_orbit",
            type = VisualizerWidgetType.CIRCULAR_WAVE_ORBIT,
            title = "圆环声波轨道",
            widthCols12 = 6,
            heightDp = 260,
            palette = VisualizerPalette.CYBER_CYAN
        )
    )

    fun masteringProSix(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "pro_spectrum",
            type = VisualizerWidgetType.SPECTRUM_PEAK,
            title = "96段母带频谱分析仪",
            widthCols12 = 8,
            heightDp = 280,
            palette = VisualizerPalette.EMERALD_MATRIX,
            renderStyle = VisualizerRenderStyle.BARS_SOLID,
            barCount = 96,
            minFreqHz = 20,
            maxFreqHz = 20000
        ),
        VisualizerModuleConfig(
            id = "pro_corr",
            type = VisualizerWidgetType.PEAK_CORRELATION_METER,
            title = "三频能量与动态余量仪",
            widthCols12 = 4,
            heightDp = 280,
            palette = VisualizerPalette.SUNSET_GOLD
        ),
        VisualizerModuleConfig(
            id = "pro_waterfall",
            type = VisualizerWidgetType.SPECTROGRAM,
            title = "128段精细瀑布热力图",
            widthCols12 = 8,
            heightDp = 240,
            palette = VisualizerPalette.THERMAL_FIRE,
            barCount = 128,
            minFreqHz = 20,
            maxFreqHz = 20000
        ),
        VisualizerModuleConfig(
            id = "pro_telemetry",
            type = VisualizerWidgetType.AUDIO_TELEMETRY,
            title = "编码与多音源看板",
            widthCols12 = 4,
            heightDp = 240,
            palette = VisualizerPalette.CYBER_CYAN
        )
    )

    fun rainbowShowcaseFour(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "rb_fountain",
            type = VisualizerWidgetType.RAINBOW_FOUNTAIN,
            title = "流光抛洒彩虹桥",
            widthCols12 = 12,
            heightDp = 280,
            palette = VisualizerPalette.RAINBOW_PRISM,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 64,
            gainMultiplier = 1.15f,
            glowIntensity = 0.7f
        ),
        VisualizerModuleConfig(
            id = "rb_bridge",
            type = VisualizerWidgetType.RAINBOW_BRIDGE,
            title = "彩虹桥频谱穹顶",
            widthCols12 = 6,
            heightDp = 250,
            palette = VisualizerPalette.RAINBOW_PRISM,
            barCount = 48,
            glowIntensity = 0.65f
        ),
        VisualizerModuleConfig(
            id = "rb_ribbon",
            type = VisualizerWidgetType.NEON_GALAXY_RIBBON,
            title = "霓虹极光流彩丝带",
            widthCols12 = 6,
            heightDp = 250,
            palette = VisualizerPalette.RAINBOW_PRISM,
            barCount = 48,
            glowIntensity = 0.55f
        ),
        VisualizerModuleConfig(
            id = "rb_kaleido",
            type = VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE,
            title = "星环万花筒脉冲",
            widthCols12 = 6,
            heightDp = 230,
            palette = VisualizerPalette.NEON_VIOLET,
            barCount = 32,
            glowIntensity = 0.6f
        ),
        VisualizerModuleConfig(
            id = "rb_matrix",
            type = VisualizerWidgetType.MATRIX_DIGITAL_RAIN,
            title = "赛博矩阵瀑布雨",
            widthCols12 = 6,
            heightDp = 230,
            palette = VisualizerPalette.EMERALD_MATRIX,
            barCount = 48,
            glowIntensity = 0.5f
        )
    )

    fun cosmicShowcaseFive(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "cos_horizon",
            type = VisualizerWidgetType.HORIZON_REFLECTION,
            title = "星海极光倒影",
            widthCols12 = 12,
            heightDp = 260,
            palette = VisualizerPalette.AURORA_ICE,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 64,
            glowIntensity = 0.65f
        ),
        VisualizerModuleConfig(
            id = "cos_galaxy",
            type = VisualizerWidgetType.GALAXY_VORTEX,
            title = "星云旋涡吸积盘",
            widthCols12 = 6,
            heightDp = 250,
            palette = VisualizerPalette.NEON_VIOLET,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.7f
        ),
        VisualizerModuleConfig(
            id = "cos_tunnel",
            type = VisualizerWidgetType.CYBER_LASER_TUNNEL,
            title = "赛博霓虹穿梭隧道",
            widthCols12 = 6,
            heightDp = 250,
            palette = VisualizerPalette.CYBER_CYAN,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.75f
        ),
        VisualizerModuleConfig(
            id = "cos_aurora",
            type = VisualizerWidgetType.AURORA_CURTAIN,
            title = "极光垂幕波动流",
            widthCols12 = 6,
            heightDp = 230,
            palette = VisualizerPalette.EMERALD_MATRIX,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.6f
        ),
        VisualizerModuleConfig(
            id = "cos_dna",
            type = VisualizerWidgetType.DNA_HELIX_WAVE,
            title = "双螺旋光子脉冲",
            widthCols12 = 6,
            heightDp = 230,
            palette = VisualizerPalette.RAINBOW_PRISM,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.65f
        )
    )

    fun fountainShowcaseFour(): List<VisualizerModuleConfig> = listOf(
        VisualizerModuleConfig(
            id = "fn_fountain",
            type = VisualizerWidgetType.MUSIC_FOUNTAIN,
            title = "霓虹音乐喷泉",
            widthCols12 = 12,
            heightDp = 280,
            palette = VisualizerPalette.CYBER_CYAN,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            gainMultiplier = 1.15f,
            glowIntensity = 0.7f
        ),
        VisualizerModuleConfig(
            id = "fn_fireworks",
            type = VisualizerWidgetType.BEAT_FIREWORKS,
            title = "声浪花火礼花",
            widthCols12 = 6,
            heightDp = 250,
            palette = VisualizerPalette.RAINBOW_PRISM,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.75f
        ),
        VisualizerModuleConfig(
            id = "fn_ripple",
            type = VisualizerWidgetType.WATER_RIPPLE_POOL,
            title = "声波共振水漪",
            widthCols12 = 6,
            heightDp = 250,
            palette = VisualizerPalette.AURORA_ICE,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.65f
        ),
        VisualizerModuleConfig(
            id = "fn_plasma",
            type = VisualizerWidgetType.PLASMA_ARC_FIELD,
            title = "等离子音频电弧",
            widthCols12 = 12,
            heightDp = 230,
            palette = VisualizerPalette.NEON_VIOLET,
            cardTheme = VisualizerCardTheme.OLED_BLACK,
            barCount = 48,
            glowIntensity = 0.75f
        )
    )
}

/**
 * 12 列 2D Bento / 类 HTML rowspan 网格编排工具：
 * - 高模块会自动跨越对应纵向空间（占两行甚至三行），相邻窄列可连续向上紧凑堆叠，不会把整行强行顶高；
 * - 支持自由宽度（3/4/6/8/9/12 列）、拖拽重排、复制与删改。
 */
data class BentoPlacement(
    val moduleId: String,
    val colStart: Int,
    val colSpan: Int,
    val xPx: Int,
    val yPx: Int,
    val widthPx: Int,
    val heightPx: Int
)

data class BentoGridResult(
    val placements: List<BentoPlacement>,
    val totalHeightPx: Int
)

object VisualizerLayoutOps {

    const val MIN_HEIGHT_DP = 100
    const val MAX_HEIGHT_DP = 760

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

    /**
     * 将模块 sourceId 拖动移动到 targetId 所在位置。
     */
    fun moveModuleTo(
        modules: List<VisualizerModuleConfig>,
        sourceId: String,
        targetId: String
    ): List<VisualizerModuleConfig> {
        if (sourceId == targetId) return modules
        val fromIdx = modules.indexOfFirst { it.id == sourceId }
        val toIdx = modules.indexOfFirst { it.id == targetId }
        if (fromIdx == -1 || toIdx == -1) return modules
        val mutable = modules.toMutableList()
        val item = mutable.removeAt(fromIdx)
        mutable.add(toIdx, item)
        return mutable
    }

    /**
     * 基于 12 列天际线（Skyline）算法计算每个模块的 (x, y, width, height)：
     * 当某个模块较矮而邻列较高时，后续模块会自动填充矮列下方的剩余空间，形成 HTML rowspan 多行跨度效果。
     */
    fun computeBentoPlacements(
        itemIds: List<String>,
        colSpans: List<Int>,
        itemHeightsPx: List<Int>,
        totalWidthPx: Int,
        gapPx: Int
    ): BentoGridResult {
        val n = minOf(itemIds.size, colSpans.size, itemHeightsPx.size)
        if (n == 0 || totalWidthPx <= 0) {
            return BentoGridResult(emptyList(), 0)
        }
        val colBottomPx = IntArray(12)
        val placements = ArrayList<BentoPlacement>(n)
        val strideDenom = 12f
        val effectiveTotal = totalWidthPx + gapPx

        for (i in 0 until n) {
            val span = colSpans[i].coerceIn(1, 12)
            val hPx = itemHeightsPx[i].coerceAtLeast(1)

            var bestCol = 0
            var bestY = Int.MAX_VALUE
            val maxStart = 12 - span
            for (c in 0..maxStart) {
                var maxColBottom = 0
                for (k in c until (c + span)) {
                    if (colBottomPx[k] > maxColBottom) maxColBottom = colBottomPx[k]
                }
                if (maxColBottom < bestY) {
                    bestY = maxColBottom
                    bestCol = c
                }
            }

            val maxXPx = (totalWidthPx - 1).coerceAtLeast(0)
            val xPx = kotlin.math.round(effectiveTotal * (bestCol / strideDenom)).toInt().coerceIn(0, maxXPx)
            val rawRight = kotlin.math.round(effectiveTotal * ((bestCol + span) / strideDenom) - gapPx).toInt()
            val rightPx = rawRight.coerceIn(minOf(totalWidthPx, xPx + 1), totalWidthPx)
            val wPx = (rightPx - xPx).coerceAtLeast(1)

            placements.add(
                BentoPlacement(
                    moduleId = itemIds[i],
                    colStart = bestCol,
                    colSpan = span,
                    xPx = xPx,
                    yPx = bestY,
                    widthPx = wPx,
                    heightPx = hPx
                )
            )
            val nextBottom = bestY + hPx + gapPx
            for (k in bestCol until (bestCol + span)) {
                colBottomPx[k] = nextBottom
            }
        }
        val maxBottom = colBottomPx.maxOrNull() ?: 0
        val totalHeight = (maxBottom - gapPx).coerceAtLeast(0)
        return BentoGridResult(placements, totalHeight)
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
            VisualizerWidgetType.MIRROR_WAVE_BARS,
            VisualizerWidgetType.RAINBOW_BRIDGE,
            VisualizerWidgetType.RAINBOW_FOUNTAIN,
            VisualizerWidgetType.HORIZON_REFLECTION,
            VisualizerWidgetType.MUSIC_FOUNTAIN,
            VisualizerWidgetType.PLASMA_ARC_FIELD,
            VisualizerWidgetType.AGSL_LIQUID_NEBULA,
            VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA,
            VisualizerWidgetType.NEON_GALAXY_RIBBON -> 12
            VisualizerWidgetType.MUSICAL_SPECTRUM,
            VisualizerWidgetType.SPECTROGRAM,
            VisualizerWidgetType.AURORA_CURTAIN,
            VisualizerWidgetType.DNA_HELIX_WAVE,
            VisualizerWidgetType.MATRIX_DIGITAL_RAIN -> 8
            else -> 6
        }
        val defaultPalette = when (type) {
            VisualizerWidgetType.RAINBOW_BRIDGE,
            VisualizerWidgetType.RAINBOW_FOUNTAIN,
            VisualizerWidgetType.DNA_HELIX_WAVE,
            VisualizerWidgetType.BEAT_FIREWORKS,
            VisualizerWidgetType.NEON_GALAXY_RIBBON -> VisualizerPalette.RAINBOW_PRISM
            VisualizerWidgetType.MATRIX_DIGITAL_RAIN,
            VisualizerWidgetType.AURORA_CURTAIN -> VisualizerPalette.EMERALD_MATRIX
            VisualizerWidgetType.SYMMETRIC_KALEIDOSCOPE,
            VisualizerWidgetType.PLASMA_ARC_FIELD,
            VisualizerWidgetType.GALAXY_VORTEX -> VisualizerPalette.NEON_VIOLET
            VisualizerWidgetType.HORIZON_REFLECTION,
            VisualizerWidgetType.WATER_RIPPLE_POOL -> VisualizerPalette.AURORA_ICE
            VisualizerWidgetType.CYBER_LASER_TUNNEL,
            VisualizerWidgetType.MUSIC_FOUNTAIN -> VisualizerPalette.CYBER_CYAN
            else -> VisualizerPalette.FOOBAR_CLASSIC
        }
        val defaultCardTheme = when (type) {
            VisualizerWidgetType.RAINBOW_FOUNTAIN,
            VisualizerWidgetType.GALAXY_VORTEX,
            VisualizerWidgetType.AURORA_CURTAIN,
            VisualizerWidgetType.HORIZON_REFLECTION,
            VisualizerWidgetType.CYBER_LASER_TUNNEL,
            VisualizerWidgetType.DNA_HELIX_WAVE,
            VisualizerWidgetType.MUSIC_FOUNTAIN,
            VisualizerWidgetType.BEAT_FIREWORKS,
            VisualizerWidgetType.WATER_RIPPLE_POOL,
            VisualizerWidgetType.AGSL_LIQUID_NEBULA,
            VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA,
            VisualizerWidgetType.PLASMA_ARC_FIELD -> VisualizerCardTheme.OLED_BLACK
            else -> VisualizerCardTheme.DARK_SLATE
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
            palette = defaultPalette,
            renderStyle = defaultStyle,
            cardTheme = defaultCardTheme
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

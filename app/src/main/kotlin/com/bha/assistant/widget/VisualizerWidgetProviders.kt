package com.bha.assistant.widget

import com.bha.assistant.data.model.VisualizerWidgetType

// 全能可切换桌面频谱小组件的其余 3 种尺寸配置（标准 4×2 为 AudioVisualizerWidgetProvider）
class AudioVisualizerMiniWidgetProvider :
    BaseVisualizerWidgetProvider(fixedType = null, defaultSizeTier = VizWidgetSizeTier.MINI)

class AudioVisualizerBarWidgetProvider :
    BaseVisualizerWidgetProvider(fixedType = null, defaultSizeTier = VizWidgetSizeTier.BAR)

class AudioVisualizerLargeWidgetProvider :
    BaseVisualizerWidgetProvider(fixedType = null, defaultSizeTier = VizWidgetSizeTier.LARGE)

// 全面覆盖工作台全部 10 款音频可视化组件的独立桌面小组件
class SpectrumPeakWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.SPECTRUM_PEAK, VizWidgetSizeTier.STANDARD)

class MusicalSpectrumWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.MUSICAL_SPECTRUM, VizWidgetSizeTier.STANDARD)

class MirrorWaveWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.MIRROR_WAVE_BARS, VizWidgetSizeTier.BAR)

class OscilloscopeWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.OSCILLOSCOPE, VizWidgetSizeTier.STANDARD)

class LissajousPhaseWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.LISSAJOUS_PHASE, VizWidgetSizeTier.STANDARD)

class SpectrogramWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.SPECTROGRAM, VizWidgetSizeTier.STANDARD)

class VuMeterWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.VU_METER, VizWidgetSizeTier.STANDARD)

class RadialSpectrumWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.RADIAL_SPECTRUM, VizWidgetSizeTier.STANDARD)

class WaveEnvelopeWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.WAVE_ENVELOPE, VizWidgetSizeTier.BAR)

class AudioTelemetryWidgetProvider :
    BaseVisualizerWidgetProvider(VisualizerWidgetType.AUDIO_TELEMETRY, VizWidgetSizeTier.STANDARD)

package com.bha.assistant.audio

import android.content.Context
import android.media.audiofx.Visualizer
import android.os.SystemClock
import com.bha.assistant.util.PermissionHelper
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 单帧完整音频可视化数据包（同时包含 128/48 段 FFT 频谱、锁相时域波形以及 RMS/Peak 电平）。
 */
data class AudioVisualFrame(
    val fftBars48: List<Float>,
    val waveform: List<Float>,
    val rmsLevel: Float,
    val peakLevel: Float,
    val peakDbfs: Float,
    val isSilent: Boolean,
    val fftBars128: List<Float> = fftBars48,
    val activeSampleRateHz: Int = 48_000,
    val activeCaptureSize: Int = 1024,
    val actualMinFreqHz: Double = AudioSpectrumMonitor.BASE_MIN_FREQ_HZ,
    val actualMaxFreqHz: Double = AudioSpectrumMonitor.BASE_MAX_FREQ_HZ
)

data class VisualizerHardwareInfo(
    val captureSize: Int = 1024,
    val minCaptureSize: Int = 128,
    val maxCaptureSize: Int = 1024,
    val mixerSampleRateHz: Int = 48_000,
    val maxCaptureRateHz: Int = 20
)

/**
 * 基于 Android Visualizer (session 0 全局混音) 的双路音频可视化 DSP 引擎。
 * - 支持自动/自定义最高 4096 点 FFT 采样缓冲提高中低频与瀑布图分辨率；
 * - 按实时或用户指定的混音采样率将有效人耳频段（50 Hz ~ 18 kHz）对数映射至 128 段高密度频谱；
 * - 采用带噪底门限的 dB 映射 + 轻度空间 3 点滤波 + 非对称时间平滑，呈现接近 foobar2000 的细腻动态。
 */
object AudioSpectrumMonitor {

    const val SPECTRUM_BINS = 128
    private const val DEFAULT_MIXER_SAMPLE_RATE_HZ = 48_000
    private const val MIN_DB = -44.0
    private const val MAX_DB = 5.0
    const val BASE_MIN_FREQ_HZ = 20.0
    const val BASE_MAX_FREQ_HZ = 20000.0

    fun computeSpectrumFreqBounds(
        fftSize: Int,
        sampleRateHz: Int = DEFAULT_MIXER_SAMPLE_RATE_HZ
    ): Pair<Double, Double> {
        val safeFft = fftSize.coerceAtLeast(16)
        val effectiveSr = sampleRateHz.coerceIn(16_000, 384_000)
        val binHz = effectiveSr.toDouble() / safeFft
        val minFreqHz = maxOf(BASE_MIN_FREQ_HZ, binHz * 0.8)
        val maxFreqHz = minOf(BASE_MAX_FREQ_HZ, effectiveSr * 0.45).coerceAtLeast(minFreqHz * 4.0)
        return minFreqHz to maxFreqHz
    }

    fun computeSpectrumBars(
        fftBytes: ByteArray,
        barCount: Int,
        sampleRateHz: Int = DEFAULT_MIXER_SAMPLE_RATE_HZ
    ): List<Float> {
        if (barCount <= 0) return emptyList()
        if (fftBytes.size < 4) return List(barCount) { 0f }

        val binCount = fftBytes.size / 2
        if (binCount <= 2) return List(barCount) { 0f }

        val magnitudes = DoubleArray(binCount)
        magnitudes[0] = abs(fftBytes[0].toInt()).toDouble()
        for (k in 1 until binCount) {
            val re = fftBytes[2 * k].toDouble()
            val im = fftBytes[2 * k + 1].toDouble()
            magnitudes[k] = hypot(re, im)
        }

        val effectiveSr = sampleRateHz.coerceIn(16_000, 384_000)
        val binHz = effectiveSr.toDouble() / fftBytes.size
        val maxUsableBin = (binCount - 1).coerceAtLeast(1)

        // 将实际 FFT 有效频率范围对数映射至全部柱状条
        val (minFreqHz, maxFreqHz) = computeSpectrumFreqBounds(fftBytes.size, effectiveSr)

        val rawBars = DoubleArray(barCount)
        for (i in 0 until barCount) {
            val fLow = minFreqHz * (maxFreqHz / minFreqHz).pow(i.toDouble() / barCount)
            val fHigh = minFreqHz * (maxFreqHz / minFreqHz).pow((i + 1).toDouble() / barCount)
            val fCenter = sqrt(fLow * fHigh)

            val lowBinF = (fLow / binHz).coerceIn(1.0, maxUsableBin.toDouble())
            val highBinF = (fHigh / binHz).coerceIn(lowBinF, maxUsableBin.toDouble())
            val centerBinF = (fCenter / binHz).coerceIn(1.0, maxUsableBin.toDouble())

            val bandMag = if (highBinF - lowBinF < 1.0) {
                // 低频区间 bins 稀疏时做线性插值，避免前几根柱子完全重复
                val idx0 = centerBinF.toInt().coerceIn(1, maxUsableBin)
                val idx1 = (idx0 + 1).coerceAtMost(maxUsableBin)
                val frac = centerBinF - idx0
                magnitudes[idx0] * (1.0 - frac) + magnitudes[idx1] * frac
            } else {
                val bStart = lowBinF.toInt().coerceIn(1, maxUsableBin)
                val bEnd = highBinF.toInt().coerceIn(bStart, maxUsableBin)
                var sumSq = 0.0
                val count = (bEnd - bStart + 1).coerceAtLeast(1)
                for (b in bStart..bEnd) {
                    sumSq += magnitudes[b] * magnitudes[b]
                }
                sqrt(sumSq / count)
            }

            if (bandMag < 0.7) {
                rawBars[i] = 0.0
                continue
            }

            val rawDb = 20.0 * log10((bandMag / 128.0).coerceAtLeast(1e-4))
            // 轻微粉红噪声斜率补偿，平衡低频能量集中与高频泛音可读性
            val tiltDb = (i.toDouble() / (barCount - 1).coerceAtLeast(1)) * 5.5
            val compensatedDb = rawDb + tiltDb
            val linear = ((compensatedDb - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0.0, 1.0)
            rawBars[i] = linear.pow(1.18)
        }

        // 轻度 3 点空间滤波（[0.16, 0.68, 0.16]），让频谱轮廓自然连贯而非毛刺乱跳
        if (barCount < 3) {
            return rawBars.map { it.toFloat() }
        }
        return List(barCount) { idx ->
            val left = rawBars[(idx - 1).coerceAtLeast(0)]
            val center = rawBars[idx]
            val right = rawBars[(idx + 1).coerceAtMost(barCount - 1)]
            val blended = left * 0.16 + center * 0.68 + right * 0.16
            blended.toFloat().coerceIn(0f, 1f)
        }
    }

    /**
     * 按实际帧间隔（ms）对 60Hz 基准平滑系数做时间步长补偿，确保 30/60/90/120 FPS 下动画手感一致。
     */
    fun scaleAlphaForFps(baseAlphaAt60Fps: Float, intervalMs: Long): Float {
        val alpha = baseAlphaAt60Fps.coerceIn(0.01f, 0.99f)
        val dtRatio = (intervalMs.coerceIn(4L, 100L) / 16.0).coerceIn(0.35, 3.0)
        return (1.0 - (1.0 - alpha).pow(dtRatio)).toFloat().coerceIn(0.02f, 0.95f)
    }

    /**
     * 对连续两帧频谱执行原位非对称平滑（零对象分配，供工作台 90/120 FPS 渲染循环使用）。
     */
    fun smoothSpectrumBarsInPlace(
        previous: FloatArray,
        target: List<Float>,
        attackAlpha: Float = 0.38f,
        decayAlpha: Float = 0.15f
    ) {
        val count = minOf(previous.size, target.size)
        for (i in 0 until count) {
            val t = target[i].coerceIn(0f, 1f)
            val cur = previous[i]
            val alpha = if (t > cur) attackAlpha else decayAlpha
            val next = cur + (t - cur) * alpha
            previous[i] = if (next < 0.008f && t < 0.008f) 0f else next.coerceIn(0f, 1f)
        }
    }

    /**
     * 零分配提取并重采样指定频段能量到预先分配的 FloatArray 缓冲区中。
     */
    fun extractModuleBarsInto(
        bars48: FloatArray,
        out: FloatArray,
        targetCount: Int,
        minFreqHz: Int = 50,
        maxFreqHz: Int = 18000,
        gainMultiplier: Float = 1.0f,
        actualMinFreqHz: Double = BASE_MIN_FREQ_HZ,
        actualMaxFreqHz: Double = BASE_MAX_FREQ_HZ
    ): Int {
        val safeTarget = targetCount.coerceIn(0, out.size)
        if (safeTarget <= 0) return 0
        if (bars48.isEmpty()) {
            for (i in 0 until safeTarget) out[i] = 0f
            return safeTarget
        }

        val baseMin = actualMinFreqHz.coerceIn(BASE_MIN_FREQ_HZ, BASE_MAX_FREQ_HZ * 0.25)
        val baseMax = actualMaxFreqHz.coerceIn(baseMin * 2.0, BASE_MAX_FREQ_HZ)
        val minF = minFreqHz.toDouble().coerceIn(baseMin, baseMax - 100.0)
        val maxF = maxFreqHz.toDouble().coerceIn(minF + 100.0, baseMax)
        val totalSpan = kotlin.math.ln(baseMax / baseMin)
        val startFrac = (kotlin.math.ln(minF / baseMin) / totalSpan).coerceIn(0.0, 0.95)
        val endFrac = (kotlin.math.ln(maxF / baseMin) / totalSpan).coerceIn(startFrac + 0.04, 1.0)

        val startIdx = (startFrac * (bars48.size - 1)).toInt().coerceIn(0, bars48.lastIndex)
        val endIdx = (endFrac * (bars48.size - 1)).toInt().coerceIn(startIdx, bars48.lastIndex)
        val sliceSize = endIdx - startIdx + 1
        val gain = gainMultiplier.coerceIn(0.3f, 2.5f)

        if (sliceSize == safeTarget) {
            for (i in 0 until safeTarget) {
                out[i] = (bars48[startIdx + i] * gain).coerceIn(0f, 1f)
            }
        } else if (sliceSize < safeTarget) {
            val denom = (safeTarget - 1).coerceAtLeast(1)
            for (idx in 0 until safeTarget) {
                val pos = (idx.toFloat() / denom) * (sliceSize - 1)
                val i0 = pos.toInt().coerceIn(0, sliceSize - 1)
                val i1 = (i0 + 1).coerceAtMost(sliceSize - 1)
                val frac = pos - i0
                val raw = bars48[startIdx + i0] * (1f - frac) + bars48[startIdx + i1] * frac
                out[idx] = (raw * gain).coerceIn(0f, 1f)
            }
        } else {
            for (idx in 0 until safeTarget) {
                val start = (idx * sliceSize) / safeTarget
                val end = (((idx + 1) * sliceSize) / safeTarget)
                    .coerceAtLeast(start + 1)
                    .coerceAtMost(sliceSize)
                var sum = 0f
                for (k in start until end) {
                    sum += bars48[startIdx + k]
                }
                val raw = sum / (end - start)
                out[idx] = (raw * gain).coerceIn(0f, 1f)
            }
        }
        return safeTarget
    }

    /**
     * 对连续两帧频谱执行非对称攻防平滑（上冲适度响应，下落柔和阻尼），消除帧间剧烈闪烁。
     */
    fun smoothSpectrumBars(
        previous: FloatArray,
        target: List<Float>,
        attackAlpha: Float = 0.38f,
        decayAlpha: Float = 0.15f
    ): List<Float> {
        if (target.isEmpty()) return emptyList()
        smoothSpectrumBarsInPlace(previous, target, attackAlpha, decayAlpha)
        return if (previous.size == target.size) {
            previous.toList()
        } else {
            List(target.size) { idx ->
                if (idx < previous.size) previous[idx] else target[idx].coerceIn(0f, 1f)
            }
        }
    }

    /**
     * 将 8 位无符号 PCM 波形（0..255，中心 128）转为带迟滞锁相触发的 [-1, 1] 波形窗口。
     */
    fun computeWaveformSamples(rawWave: ByteArray, sampleCount: Int = 96): List<Float> {
        if (sampleCount <= 0) return emptyList()
        if (rawWave.isEmpty()) return List(sampleCount) { 0f }

        val signed = FloatArray(rawWave.size) { idx ->
            ((rawWave[idx].toInt() and 0xFF) - 128) / 128f
        }

        // 带迟滞门限的上升沿零交叉触发：先低于 -0.04 再穿过 +0.01，避免微弱底噪导致触发点乱跳
        val maxSearch = (signed.size / 2).coerceAtLeast(1)
        var armed = false
        var triggerIdx = 0
        for (i in 0 until maxSearch) {
            val v = signed[i]
            if (v <= -0.04f) {
                armed = true
            } else if (armed && i > 0 && signed[i - 1] <= 0.01f && v > 0.01f) {
                triggerIdx = i
                break
            }
        }

        // 截取适中窗口长度（最多 512 采样点）展示 2~4 个完整周期，兼顾高频细腻度与防锯齿
        val remaining = (signed.size - triggerIdx).coerceAtLeast(1)
        val windowLen = remaining.coerceAtMost(384)
        val lastIdx = signed.lastIndex
        val out = ArrayList<Float>(sampleCount)
        for (i in 0 until sampleCount) {
            val pos = triggerIdx + (i.toFloat() / sampleCount) * windowLen
            val i0 = pos.toInt().coerceIn(0, lastIdx)
            val i1 = (i0 + 1).coerceAtMost(lastIdx)
            val frac = (pos - i0).coerceIn(0f, 1f)
            val interp = signed[i0] * (1f - frac) + signed[i1] * frac
            out.add(interp.coerceIn(-1f, 1f))
        }
        return out
    }

    /**
     * 计算当前波形帧的 RMS 能量（0..1）、瞬时峰值（0..1）与 dBFS 电平（-60..0 dB）。
     */
    fun computeAudioLevels(rawWave: ByteArray): Triple<Float, Float, Float> {
        if (rawWave.isEmpty()) return Triple(0f, 0f, -60f)
        var sumSq = 0.0
        var peak = 0f
        for (b in rawWave) {
            val v = abs(((b.toInt() and 0xFF) - 128) / 128f)
            sumSq += v * v
            if (v > peak) peak = v
        }
        val rms = sqrt(sumSq / rawWave.size).toFloat().coerceIn(0f, 1f)
        val peakClamped = peak.coerceIn(0f, 1f)
        val dbfs = if (peakClamped < 0.001f) {
            -60f
        } else {
            (20f * log10(peakClamped)).coerceIn(-60f, 0f)
        }
        return Triple(rms, peakClamped, dbfs)
    }

    /**
     * 按模块自定义频段范围、增益倍率并重采样为目标柱数。
     */
    fun extractModuleBars(
        bars48: List<Float>,
        targetCount: Int,
        minFreqHz: Int = 50,
        maxFreqHz: Int = 18000,
        gainMultiplier: Float = 1.0f,
        actualMinFreqHz: Double = BASE_MIN_FREQ_HZ,
        actualMaxFreqHz: Double = BASE_MAX_FREQ_HZ
    ): List<Float> {
        if (targetCount <= 0) return emptyList()
        if (bars48.isEmpty()) return List(targetCount) { 0f }

        val baseMin = actualMinFreqHz.coerceIn(BASE_MIN_FREQ_HZ, BASE_MAX_FREQ_HZ * 0.25)
        val baseMax = actualMaxFreqHz.coerceIn(baseMin * 2.0, BASE_MAX_FREQ_HZ)
        val minF = minFreqHz.toDouble().coerceIn(baseMin, baseMax - 100.0)
        val maxF = maxFreqHz.toDouble().coerceIn(minF + 100.0, baseMax)
        val totalSpan = kotlin.math.ln(baseMax / baseMin)
        val startFrac = (kotlin.math.ln(minF / baseMin) / totalSpan).coerceIn(0.0, 0.95)
        val endFrac = (kotlin.math.ln(maxF / baseMin) / totalSpan).coerceIn(startFrac + 0.04, 1.0)

        val startIdx = (startFrac * (bars48.size - 1)).toInt().coerceIn(0, bars48.lastIndex)
        val endIdx = (endFrac * (bars48.size - 1)).toInt().coerceIn(startIdx, bars48.lastIndex)
        val sliced = bars48.subList(startIdx, endIdx + 1)

        val resampled = if (sliced.size == targetCount) {
            sliced
        } else if (sliced.size < targetCount) {
            // 窄频段放大显示时使用线性插值保证丝滑过渡
            List(targetCount) { idx ->
                val pos = (idx.toFloat() / (targetCount - 1).coerceAtLeast(1)) * (sliced.size - 1)
                val i0 = pos.toInt().coerceIn(0, sliced.lastIndex)
                val i1 = (i0 + 1).coerceAtMost(sliced.lastIndex)
                val frac = pos - i0
                sliced[i0] * (1f - frac) + sliced[i1] * frac
            }
        } else {
            resampleBars(sliced, targetCount)
        }

        val gain = gainMultiplier.coerceIn(0.3f, 2.5f)
        return if (gain == 1.0f) resampled else resampled.map { (it * gain).coerceIn(0f, 1f) }
    }

    /**
     * 计算当前频谱数组中的最强能量频率（Hz）与最接近的十二平均律音名（如 C3 / A4）。
     */
    fun detectPeakFrequencyAndNote(
        bars: FloatArray,
        minFreqHz: Int = 20,
        maxFreqHz: Int = 20000
    ): Pair<Int, String> {
        if (bars.isEmpty()) return 0 to "--"
        var maxIdx = 0
        var maxVal = -1f
        for (i in bars.indices) {
            if (bars[i] > maxVal) {
                maxVal = bars[i]
                maxIdx = i
            }
        }
        if (maxVal < 0.04f) return 0 to "--"
        val minF = minFreqHz.toDouble().coerceIn(20.0, 19900.0)
        val maxF = maxFreqHz.toDouble().coerceIn(minF + 100.0, 20000.0)
        val frac = maxIdx.toDouble() / (bars.size - 1).coerceAtLeast(1)
        val peakHz = (minF * (maxF / minF).pow(frac)).toInt().coerceIn(20, 20000)
        val midi = kotlin.math.round(69.0 + 12.0 * (kotlin.math.ln(peakHz / 440.0) / kotlin.math.ln(2.0))).toInt()
        val noteNames = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        val noteName = noteNames[((midi % 12) + 12) % 12] + ((midi / 12) - 1)
        return peakHz to noteName
    }

    /**
     * 统计低/中/高三频能量占比（0..1）及动态余量 Crest Factor（dB）。
     */
    fun computeBandEnergyAndCrest(
        bars: FloatArray,
        rmsLevel: Float,
        peakLevel: Float
    ): Triple<Float, Float, Float> {
        if (bars.isEmpty()) return Triple(0f, 0f, 0f)
        val n = bars.size
        val lowEnd = (n * 0.34).toInt().coerceAtLeast(1)
        val midEnd = (n * 0.72).toInt().coerceAtLeast(lowEnd + 1)
        var lowSum = 0f
        var midSum = 0f
        var highSum = 0f
        for (i in 0 until lowEnd) lowSum += bars[i]
        for (i in lowEnd until midEnd) midSum += bars[i]
        for (i in midEnd until n) highSum += bars[i]
        val lowAvg = (lowSum / lowEnd).coerceIn(0f, 1f)
        val midAvg = (midSum / (midEnd - lowEnd).coerceAtLeast(1)).coerceIn(0f, 1f)
        val highAvg = (highSum / (n - midEnd).coerceAtLeast(1)).coerceIn(0f, 1f)
        return Triple(lowAvg, midAvg, highAvg)
    }

    /**
     * 将 48 段细粒度频谱重采样为指定柱数（16/24/32/48），使用均值保持平滑。
     */
    fun resampleBars(bars: List<Float>, targetCount: Int): List<Float> {
        if (targetCount <= 0) return emptyList()
        if (bars.isEmpty()) return List(targetCount) { 0f }
        if (bars.size == targetCount) return bars
        return List(targetCount) { idx ->
            val start = (idx * bars.size) / targetCount
            val end = (((idx + 1) * bars.size) / targetCount)
                .coerceAtLeast(start + 1)
                .coerceAtMost(bars.size)
            var sum = 0f
            for (k in start until end) {
                sum += bars[k]
            }
            (sum / (end - start)).coerceIn(0f, 1f)
        }
    }

    /**
     * 生成流畅的演示音频帧，便于用户在未放歌或未授权麦克风时预览并自由编排布局。
     */
    fun generateDemoFrame(timeSec: Float, waveformCount: Int = 96): AudioVisualFrame {
        val bars128 = List(SPECTRUM_BINS) { idx ->
            val norm = idx / (SPECTRUM_BINS - 1).toFloat()
            val bass = (1f - norm) * (0.42f + 0.30f * sin(timeSec * 3.6f + norm * 6.5f))
            val mid = (0.28f + 0.22f * sin(timeSec * 5.2f - norm * 11.2f)) * (1f - abs(norm - 0.45f))
            val harmonic = 0.14f * (0.5f + 0.5f * sin(norm * 28f - timeSec * 4.2f))
            val high = 0.10f + 0.08f * sin(timeSec * 7.4f + norm * 18f)
            (bass * 0.62f + mid * 0.52f + harmonic + high).coerceIn(0.03f, 0.94f)
        }
        val bars48 = resampleBars(bars128, 48)
        val wave = List(waveformCount.coerceAtLeast(16)) { idx ->
            val t = idx / waveformCount.toFloat() * 6.283f * 2.5f
            (0.50f * sin(t + timeSec * 4.5f) + 0.26f * sin(t * 2.0f - timeSec * 6f) +
                0.14f * sin(t * 3.5f + timeSec * 9f)).coerceIn(-0.92f, 0.92f)
        }
        val rms = (0.40f + 0.20f * sin(timeSec * 3.1f)).coerceIn(0.15f, 0.82f)
        val peak = (rms + 0.16f).coerceIn(0.25f, 0.94f)
        val dbfs = (20f * log10(peak)).coerceIn(-60f, 0f)
        return AudioVisualFrame(
            fftBars48 = bars48,
            waveform = wave,
            rmsLevel = rms,
            peakLevel = peak,
            peakDbfs = dbfs,
            isSilent = false,
            fftBars128 = bars128,
            activeSampleRateHz = 48_000,
            activeCaptureSize = 2048
        )
    }

    fun buildFrame(
        fftBytes: ByteArray,
        waveBytes: ByteArray,
        sampleRateHz: Int = DEFAULT_MIXER_SAMPLE_RATE_HZ
    ): AudioVisualFrame {
        val bars128 = computeSpectrumBars(fftBytes, SPECTRUM_BINS, sampleRateHz)
        val bars48 = resampleBars(bars128, 48)
        val wave = computeWaveformSamples(waveBytes, 192)
        val (rms, peak, dbfs) = computeAudioLevels(waveBytes)
        val isSilent = peak < 0.012f && bars128.all { it < 0.02f }
        val activeCap = fftBytes.size.coerceAtLeast(waveBytes.size)
        val (actMinF, actMaxF) = if (fftBytes.size >= 4) {
            computeSpectrumFreqBounds(fftBytes.size, sampleRateHz)
        } else {
            BASE_MIN_FREQ_HZ to BASE_MAX_FREQ_HZ
        }
        return AudioVisualFrame(
            fftBars48 = bars48,
            waveform = wave,
            rmsLevel = rms,
            peakLevel = peak,
            peakDbfs = dbfs,
            isSilent = isSilent,
            fftBars128 = bars128,
            activeSampleRateHz = sampleRateHz,
            activeCaptureSize = activeCap,
            actualMinFreqHz = actMinF,
            actualMaxFreqHz = actMaxF
        )
    }

    fun captureSingleFrame(context: Context): AudioVisualFrame? {
        if (!PermissionHelper.hasRecordAudioPermission(context)) return null
        var visualizer: Visualizer? = null
        return try {
            visualizer = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val targetSize = range[1].coerceAtMost(4096).coerceAtLeast(range[0])
            visualizer.captureSize = targetSize
            visualizer.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            val srHz = (visualizer.samplingRate / 1000).takeIf { it in 8_000..384_000 }
                ?: DEFAULT_MIXER_SAMPLE_RATE_HZ
            if (visualizer.setEnabled(true) != Visualizer.SUCCESS) {
                return null
            }
            val fft = ByteArray(targetSize)
            val wave = ByteArray(targetSize)
            val fftOk = visualizer.getFft(fft) == Visualizer.SUCCESS
            val waveOk = visualizer.getWaveForm(wave) == Visualizer.SUCCESS
            if (fftOk || waveOk) {
                buildFrame(
                    if (fftOk) fft else ByteArray(0),
                    if (waveOk) wave else ByteArray(0),
                    sampleRateHz = srHz
                )
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { visualizer?.enabled = false }
            runCatching { visualizer?.release() }
        }
    }
}

/**
 * 供应用内可视化工作台与后台小组件共享的线程安全 Visualizer(0) 会话中心，
 * 确保任意时刻底层仅创建一个全局 session 0 Visualizer 句柄。
 */
object SharedVisualizerHub {
    private val lock = Any()
    private val activeOwners = HashSet<String>()
    private var session: LiveVisualizerSession? = null
    private var lastFrame: AudioVisualFrame? = null
    private var lastFrameAtMs: Long = 0L
    private var requestedCaptureSize: Int = 0
    private var sampleRateOverrideHz: Int = 0

    fun configure(captureSize: Int, sampleRateOverrideHz: Int) = synchronized(lock) {
        val changed = this.requestedCaptureSize != captureSize ||
            this.sampleRateOverrideHz != sampleRateOverrideHz
        this.requestedCaptureSize = captureSize
        this.sampleRateOverrideHz = sampleRateOverrideHz
        if (changed) {
            lastFrame = null
            lastFrameAtMs = 0L
            session?.configure(captureSize, sampleRateOverrideHz)
        }
    }

    fun getHardwareInfo(): VisualizerHardwareInfo = synchronized(lock) {
        session?.getHardwareInfo() ?: VisualizerHardwareInfo()
    }

    fun acquire(context: Context, owner: String): Boolean = synchronized(lock) {
        val hasPerm = PermissionHelper.hasRecordAudioPermission(context)
        val s = session ?: LiveVisualizerSession().also {
            it.configure(requestedCaptureSize, sampleRateOverrideHz)
            session = it
        }
        val started = s.start(hasPerm)
        if (started) {
            activeOwners.add(owner)
        } else {
            activeOwners.remove(owner)
            if (activeOwners.isEmpty()) {
                session = null
            }
        }
        started
    }

    fun readFrame(context: Context, owner: String, maxAgeMs: Long = 8L): AudioVisualFrame? =
        synchronized(lock) {
            val hasPerm = PermissionHelper.hasRecordAudioPermission(context)
            val s = session ?: LiveVisualizerSession().also {
                it.configure(requestedCaptureSize, sampleRateOverrideHz)
                session = it
            }
            if (!s.start(hasPerm)) {
                activeOwners.remove(owner)
                if (activeOwners.isEmpty()) {
                    session = null
                }
                return null
            }
            activeOwners.add(owner)
            val now = SystemClock.elapsedRealtime()
            val cached = lastFrame
            if (cached != null && now - lastFrameAtMs <= maxAgeMs) {
                return cached
            }
            return s.readFrame()?.also { fresh ->
                lastFrame = fresh
                lastFrameAtMs = now
            }
        }

    fun release(owner: String) = synchronized(lock) {
        activeOwners.remove(owner)
        if (activeOwners.isEmpty()) {
            session?.stop()
            session = null
            lastFrame = null
            lastFrameAtMs = 0L
        }
    }
}

/**
 * 供应用内高频可视化工作台与小组件使用的可释放、线程安全 Visualizer 会话封装（不持有 Context）。
 */
class LiveVisualizerSession {
    private val lock = Any()
    private var visualizer: Visualizer? = null
    private var fftBuffer = ByteArray(1024)
    private var waveBuffer = ByteArray(1024)
    private var sampleRateHz: Int = 48_000
    private var sampleRateOverrideHz: Int = 0
    private var requestedCaptureSize: Int = 0
    private var hardwareInfo = VisualizerHardwareInfo()
    private var readCounter: Int = 0

    fun configure(captureSize: Int, sampleRateOverrideHz: Int) = synchronized(lock) {
        val sizeChanged = this.requestedCaptureSize != captureSize
        this.requestedCaptureSize = captureSize
        this.sampleRateOverrideHz = sampleRateOverrideHz
        if (sizeChanged && visualizer != null) {
            stop()
        }
    }

    fun getHardwareInfo(): VisualizerHardwareInfo = synchronized(lock) { hardwareInfo }

    fun start(hasRecordAudioPermission: Boolean): Boolean = synchronized(lock) {
        if (!hasRecordAudioPermission) return false
        if (visualizer != null) return true
        return runCatching {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val minSize = range[0].coerceAtLeast(128)
            val maxSize = range[1].coerceAtLeast(minSize)
            val desired = if (requestedCaptureSize > 0) {
                requestedCaptureSize.coerceIn(minSize, maxSize)
            } else {
                maxSize.coerceAtMost(4096)
            }
            v.captureSize = desired
            v.scalingMode = Visualizer.SCALING_MODE_NORMALIZED
            val measuredSr = (v.samplingRate / 1000).takeIf { it in 8_000..384_000 } ?: 48_000
            sampleRateHz = if (sampleRateOverrideHz > 0) sampleRateOverrideHz else measuredSr
            val maxCapHz = runCatching { (Visualizer.getMaxCaptureRate() / 1000).coerceAtLeast(20) }.getOrDefault(20)
            if (v.setEnabled(true) != Visualizer.SUCCESS) {
                runCatching { v.release() }
                return false
            }
            val actualSize = v.captureSize
            hardwareInfo = VisualizerHardwareInfo(
                captureSize = actualSize,
                minCaptureSize = minSize,
                maxCaptureSize = maxSize,
                mixerSampleRateHz = measuredSr,
                maxCaptureRateHz = maxCapHz
            )
            fftBuffer = ByteArray(actualSize)
            waveBuffer = ByteArray(actualSize)
            readCounter = 0
            visualizer = v
            true
        }.getOrElse {
            stop()
            false
        }
    }

    fun readFrame(): AudioVisualFrame? = synchronized(lock) {
        val v = visualizer ?: return null
        return runCatching {
            if (sampleRateOverrideHz > 0) {
                sampleRateHz = sampleRateOverrideHz
            } else if (readCounter % 24 == 0) {
                val freshSr = v.samplingRate / 1000
                if (freshSr in 8_000..384_000) {
                    sampleRateHz = freshSr
                }
            }
            readCounter++
            val fftOk = v.getFft(fftBuffer) == Visualizer.SUCCESS
            val waveOk = v.getWaveForm(waveBuffer) == Visualizer.SUCCESS
            if (fftOk || waveOk) {
                AudioSpectrumMonitor.buildFrame(
                    if (fftOk) fftBuffer else ByteArray(0),
                    if (waveOk) waveBuffer else ByteArray(0),
                    sampleRateHz = sampleRateHz
                )
            } else null
        }.getOrNull()
    }

    fun readBars(barCount: Int = 24): List<Float>? =
        readFrame()?.let { AudioSpectrumMonitor.resampleBars(it.fftBars48, barCount) }

    fun stop() = synchronized(lock) {
        runCatching { visualizer?.enabled = false }
        runCatching { visualizer?.release() }
        visualizer = null
        readCounter = 0
    }
}

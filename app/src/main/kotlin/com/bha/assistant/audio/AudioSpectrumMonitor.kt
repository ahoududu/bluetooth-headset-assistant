package com.bha.assistant.audio

import android.content.Context
import android.media.audiofx.Visualizer
import com.bha.assistant.util.PermissionHelper
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow

/**
 * 基于 Android Visualizer (session 0 全局混音) 的安全频谱采样与 FFT 频段归一化工具。
 */
object AudioSpectrumMonitor {

    fun computeSpectrumBars(fftBytes: ByteArray, barCount: Int): List<Float> {
        if (barCount <= 0) return emptyList()
        if (fftBytes.size < 4) return List(barCount) { 0f }

        val binCount = fftBytes.size / 2
        if (binCount <= 1) return List(barCount) { 0f }

        val magnitudes = FloatArray(binCount)
        magnitudes[0] = kotlin.math.abs(fftBytes[0].toInt()).toFloat()
        for (k in 1 until binCount) {
            val re = fftBytes[2 * k].toDouble()
            val im = fftBytes[2 * k + 1].toDouble()
            magnitudes[k] = hypot(re, im).toFloat()
        }

        val maxUsableBin = (binCount - 1).coerceAtLeast(1)
        val result = ArrayList<Float>(barCount)

        for (i in 0 until barCount) {
            // 对数频段映射，让低频鼓点与中高频人声/泛音分布更均衡
            val startFrac = i.toDouble() / barCount
            val endFrac = (i + 1).toDouble() / barCount
            val startBin = (1 + ((maxUsableBin - 1) * startFrac.pow(1.6))).toInt()
                .coerceIn(1, maxUsableBin)
            val endBin = (1 + ((maxUsableBin - 1) * endFrac.pow(1.6))).toInt()
                .coerceIn(startBin, maxUsableBin)

            var peak = 0f
            for (b in startBin..endBin) {
                if (magnitudes[b] > peak) peak = magnitudes[b]
            }

            // 对数压缩归一化至 0..1
            val normalized = (ln(1.0 + peak.toDouble()) / ln(1.0 + 110.0))
                .toFloat()
                .coerceIn(0f, 1f)
            result.add(normalized)
        }
        return result
    }

    /**
     * 抓取单帧频谱（用于桌面小组件按低频周期刷新，用完即释放，避免常驻占用硬件会话）。
     */
    fun captureSingleFrameBars(context: Context, barCount: Int = 16): List<Float>? {
        if (!PermissionHelper.hasRecordAudioPermission(context)) return null
        var visualizer: Visualizer? = null
        return try {
            visualizer = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val targetSize = range[1].coerceAtMost(256).coerceAtLeast(range[0])
            visualizer.captureSize = targetSize
            visualizer.enabled = true
            val fft = ByteArray(targetSize)
            val status = visualizer.getFft(fft)
            if (status == Visualizer.SUCCESS) {
                computeSpectrumBars(fft, barCount)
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
 * 供应用内首页 60fps Canvas 使用的可释放 Visualizer 会话封装。
 */
class LiveVisualizerSession(
    private val context: Context,
    private val barCount: Int = 24
) {
    private var visualizer: Visualizer? = null
    private var buffer = ByteArray(256)

    fun start(): Boolean {
        if (!PermissionHelper.hasRecordAudioPermission(context)) return false
        if (visualizer != null) return true
        return runCatching {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            val size = range[1].coerceAtMost(256).coerceAtLeast(range[0])
            v.captureSize = size
            v.enabled = true
            buffer = ByteArray(size)
            visualizer = v
            true
        }.getOrElse {
            stop()
            false
        }
    }

    fun readBars(): List<Float>? {
        val v = visualizer ?: return null
        return runCatching {
            if (v.getFft(buffer) == Visualizer.SUCCESS) {
                AudioSpectrumMonitor.computeSpectrumBars(buffer, barCount)
            } else null
        }.getOrNull()
    }

    fun stop() {
        runCatching { visualizer?.enabled = false }
        runCatching { visualizer?.release() }
        visualizer = null
    }
}

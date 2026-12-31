package com.bha.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

data class HarmonicAnalysisResult(
    val fundamentalHz: Double,
    val fundamentalDbFs: Float,
    val thdPercent: Float,
    val thdDb: Float,
    val harmonic2DbBelow: Float,
    val harmonic3DbBelow: Float,
    val sinadDb: Float,
    val gradeLabel: String
)

data class CrosstalkAnalysisResult(
    val targetChannelDbFs: Float,
    val leakageChannelDbFs: Float,
    val separationDb: Float,
    val gradeLabel: String
)

/**
 * 耳机声学闭环客观分析引擎：
 * - 基于 Hann 窗 + 精密 Goertzel 正交投影提取 1kHz 基波与 2~5 次谐波能量，计算 THD(%) / THD(dB) / SINAD；
 * - 支持双声道串扰（Crosstalk / 声道分离度）两步闭环实测与纯正弦自检。
 */
object AcousticLoopbackAnalyzer {

    /**
     * 对一段单声道 PCM 样本（[-1, 1]）运行谐波失真与信纳比分析。
     */
    fun analyzeThdAndHarmonics(
        samples: FloatArray,
        sampleRateHz: Int = 48_000,
        fundamentalHz: Double = 1000.0
    ): HarmonicAnalysisResult {
        if (samples.size < 256 || sampleRateHz <= 0) {
            return HarmonicAnalysisResult(fundamentalHz, -90f, 0f, -90f, -90f, -90f, 0f, "样本不足")
        }
        val n = samples.size
        val windowed = FloatArray(n)
        var totalEnergy = 0.0
        for (i in 0 until n) {
            val w = 0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))
            val v = samples[i].toDouble() * w
            windowed[i] = v.toFloat()
            totalEnergy += v * v
        }

        val p1 = goertzelPower(windowed, sampleRateHz, fundamentalHz)
        val p2 = if (fundamentalHz * 2.0 < sampleRateHz * 0.48) goertzelPower(windowed, sampleRateHz, fundamentalHz * 2.0) else 0.0
        val p3 = if (fundamentalHz * 3.0 < sampleRateHz * 0.48) goertzelPower(windowed, sampleRateHz, fundamentalHz * 3.0) else 0.0
        val p4 = if (fundamentalHz * 4.0 < sampleRateHz * 0.48) goertzelPower(windowed, sampleRateHz, fundamentalHz * 4.0) else 0.0
        val p5 = if (fundamentalHz * 5.0 < sampleRateHz * 0.48) goertzelPower(windowed, sampleRateHz, fundamentalHz * 5.0) else 0.0

        val safeP1 = p1.coerceAtLeast(1e-12)
        val harmSum = (p2 + p3 + p4 + p5).coerceAtLeast(1e-14)
        val thdRatio = sqrt(harmSum / safeP1)
        val thdPercent = (thdRatio * 100.0).toFloat().coerceIn(0.001f, 100f)
        val thdDb = (20.0 * log10(thdRatio.coerceAtLeast(1e-6))).toFloat()
        val h2Rel = (10.0 * log10((p2.coerceAtLeast(1e-14)) / safeP1)).toFloat()
        val h3Rel = (10.0 * log10((p3.coerceAtLeast(1e-14)) / safeP1)).toFloat()

        // Goertzel 与 RMS 窗口关系修正后估算绝对幅值
        val rmsF1 = sqrt(2.0 * safeP1) / (n * 0.5)
        val fundDbFs = (20.0 * log10(rmsF1.coerceAtLeast(1e-5))).toFloat().coerceIn(-96f, 0f)

        // Hann 窗等效噪声带宽 ENBW = 1.5：单音基波总加窗能量 = 3.0 * |X(f1)|^2 / N
        val signalPowerParseval = (3.0 * safeP1 / n.toDouble()).coerceAtMost(totalEnergy)
        val noisePlusDist = (totalEnergy - signalPowerParseval).coerceAtLeast(1e-12)
        val sinadDb = (10.0 * log10((signalPowerParseval / noisePlusDist).coerceAtLeast(1e-5))).toFloat().coerceIn(-20f, 96f)

        val grade = when {
            thdPercent < 0.15f && sinadDb >= 42f -> "Hi-Fi 极佳 (<0.15%)"
            thdPercent < 0.6f -> "优秀 (<0.6%)"
            thdPercent < 2.0f -> "良好 (正常蓝牙水平)"
            else -> "失真或环境噪音偏高"
        }

        return HarmonicAnalysisResult(
            fundamentalHz = fundamentalHz,
            fundamentalDbFs = fundDbFs,
            thdPercent = thdPercent,
            thdDb = thdDb,
            harmonic2DbBelow = h2Rel,
            harmonic3DbBelow = h3Rel,
            sinadDb = sinadDb,
            gradeLabel = grade
        )
    }

    /**
     * 计算主目标声道激励 vs 对侧泄漏声道的声道分离度（Crosstalk / Separation dB）。
     */
    fun analyzeCrosstalkDb(
        targetSamples: FloatArray,
        leakageSamples: FloatArray,
        sampleRateHz: Int = 48_000,
        toneHz: Double = 1000.0
    ): CrosstalkAnalysisResult {
        val targetWin = applyHannWindow(targetSamples)
        val leakWin = applyHannWindow(leakageSamples)
        val pTarget = goertzelPower(targetWin, sampleRateHz, toneHz).coerceAtLeast(1e-12)
        val pLeak = goertzelPower(leakWin, sampleRateHz, toneHz).coerceAtLeast(1e-14)
        val normTarget = sqrt(2.0 * pTarget) / (targetWin.size.coerceAtLeast(1) * 0.5)
        val normLeak = sqrt(2.0 * pLeak) / (leakWin.size.coerceAtLeast(1) * 0.5)
        val targetDb = (20.0 * log10(normTarget.coerceAtLeast(1e-6))).toFloat().coerceIn(-96f, 0f)
        val leakDb = (20.0 * log10(normLeak.coerceAtLeast(1e-6))).toFloat().coerceIn(-96f, 0f)
        val sep = (targetDb - leakDb).coerceIn(0f, 96f)
        val grade = when {
            sep >= 48f -> "参考级分离度 (>=48dB)"
            sep >= 34f -> "优秀 (>=34dB)"
            sep >= 22f -> "常规分离 (需留意蓝牙模拟单端串扰)"
            else -> "分离度较低（或未隔离左右耳单元）"
        }
        return CrosstalkAnalysisResult(
            targetChannelDbFs = targetDb,
            leakageChannelDbFs = leakDb,
            separationDb = sep,
            gradeLabel = grade
        )
    }

    private fun applyHannWindow(samples: FloatArray): FloatArray {
        if (samples.size < 2) return samples
        val n = samples.size
        return FloatArray(n) { i ->
            val w = 0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))
            (samples[i].toDouble() * w).toFloat()
        }
    }

    internal fun goertzelPower(samples: FloatArray, sampleRateHz: Int, targetHz: Double): Double {
        if (samples.isEmpty() || sampleRateHz <= 0) return 0.0
        val omega = 2.0 * PI * targetHz / sampleRateHz
        val coeff = 2.0 * cos(omega)
        var sPrev = 0.0
        var sPrev2 = 0.0
        for (x in samples) {
            val s = x.toDouble() + coeff * sPrev - sPrev2
            sPrev2 = sPrev
            sPrev = s
        }
        val real = sPrev - sPrev2 * cos(omega)
        val imag = sPrev2 * sin(omega)
        return (real * real + imag * imag).coerceAtLeast(0.0)
    }

    @SuppressLint("MissingPermission")
    suspend fun recordMonoWindow(
        durationMs: Int = 900,
        sampleRateHz: Int = 48_000
    ): Result<FloatArray> = withContext(Dispatchers.IO) {
        runCatching {
            val totalSamples = (sampleRateHz * durationMs / 1000).coerceIn(4096, 96_000)
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.UNPROCESSED,
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            ).let { r ->
                if (r.state == AudioRecord.STATE_INITIALIZED) r
                else {
                    r.release()
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRateHz,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }
            }
            require(recorder.state == AudioRecord.STATE_INITIALIZED) { "麦克风初始化失败" }
            val out = FloatArray(totalSamples)
            val buf = ShortArray(2048)
            var offset = 0
            try {
                recorder.startRecording()
                while (offset < totalSamples) {
                    val read = recorder.read(buf, 0, minOf(buf.size, totalSamples - offset))
                    if (read <= 0) break
                    for (i in 0 until read) {
                        out[offset + i] = buf[i] / 32768f
                    }
                    offset += read
                }
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
            }
            if (offset < 1024) error("未采集到足够录音样本")
            out.copyOf(offset)
        }
    }

    fun formatThdSummary(res: HarmonicAnalysisResult): String = String.format(
        Locale.ROOT,
        "%.0fHz 基波 %.1fdBFS · THD %.3f%% (%.1fdB) · H2 %.1fdB / H3 %.1fdB · SINAD %.1fdB [%s]",
        res.fundamentalHz,
        res.fundamentalDbFs,
        res.thdPercent,
        res.thdDb,
        res.harmonic2DbBelow,
        res.harmonic3DbBelow,
        res.sinadDb,
        res.gradeLabel
    )
}

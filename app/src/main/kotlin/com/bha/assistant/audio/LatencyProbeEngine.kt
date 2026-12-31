package com.bha.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

@Serializable
data class CodecLatencyBenchmark(
    val codecName: String,
    val detailLabel: String,
    val latencyMs: Int,
    val jitterMs: Int,
    val hitCount: Int,
    val testedAtMs: Long
)

data class LatencyProbeResult(
    val rawRoundTripMs: Int,
    val effectiveLatencyMs: Int,
    val jitterMs: Int,
    val validHits: Int,
    val totalPulses: Int,
    val confidenceLabel: String
)

/**
 * 蓝牙端到端真实声学延迟麦克风实测引擎：
 * - 通过 AudioTrack(USAGE_MEDIA) 播放 4 次清脆短促的 2400Hz Hann 窗声学脉冲；
 * - 同步开启手机麦克风 AudioRecord(MIC) 录制回环声音，使用能量包络突变算法精确测算往返毫秒级延迟；
 * - 减去可选本地参考基准（有线/外放基础通路延迟），得到不同蓝牙编码（SBC/AAC/aptX/LDAC/LC3）真实对比结果。
 */
object LatencyProbeEngine {

    private const val SAMPLE_RATE_HZ = 48_000
    private const val PULSE_COUNT = 4
    private const val PULSE_INTERVAL_MS = 680L

    @SuppressLint("MissingPermission")
    suspend fun measureRoundTripLatency(
        baselineOffsetMs: Int = 0,
        onStepProgress: (String) -> Unit
    ): Result<LatencyProbeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val recBufSize = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(SAMPLE_RATE_HZ / 2)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recBufSize
            )
            require(recorder.state == AudioRecord.STATE_INITIALIZED) { "无法初始化麦克风录音通道，请检查录音权限" }

            val trackBufSize = AudioTrack.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(8192)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE_HZ)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(trackBufSize)
                .build()

            require(track.state == AudioTrack.STATE_INITIALIZED) { "无法初始化测试音频播放通道" }

            val totalDurationMs = (PULSE_COUNT * PULSE_INTERVAL_MS + 900L).toInt()
            val expectedSamples = (SAMPLE_RATE_HZ * totalDurationMs / 1000L).toInt()
            val recorded = ShortArray(expectedSamples)
            val emitTimesMs = LongArray(PULSE_COUNT)
            var recordStartNs = 0L
            var captured = 0

            try {
                onStepProgress("正在校准环境底噪并准备测试脉冲…")
                recorder.startRecording()
                recordStartNs = System.nanoTime()
                track.play()

                // 提前 350ms 录底噪门限
                val leadFrames = (SAMPLE_RATE_HZ * 0.35f).toInt()
                captured += readIntoBuffer(recorder, recorded, captured, leadFrames)

                val chirp = buildChirpBurst(SAMPLE_RATE_HZ, durationMs = 16)
                val silenceTrail = ShortArray((SAMPLE_RATE_HZ * 0.08f).toInt())

                for (p in 0 until PULSE_COUNT) {
                    onStepProgress("正在发送第 ${p + 1}/$PULSE_COUNT 声声学脉冲（请将耳机靠近麦克风）…")
                    emitTimesMs[p] = (System.nanoTime() - recordStartNs) / 1_000_000L
                    track.write(chirp, 0, chirp.size, AudioTrack.WRITE_BLOCKING)
                    track.write(silenceTrail, 0, silenceTrail.size, AudioTrack.WRITE_BLOCKING)

                    val stepReadTarget = minOf(
                        expectedSamples - captured,
                        (SAMPLE_RATE_HZ * (PULSE_INTERVAL_MS / 1000f)).toInt()
                    )
                    if (stepReadTarget > 0) {
                        captured += readIntoBuffer(recorder, recorded, captured, stepReadTarget)
                    }
                    delay(40L)
                }

                // 补录末尾回响等待最后一个高延迟脉冲落地
                val tailTarget = (expectedSamples - captured).coerceAtLeast(0)
                if (tailTarget > 0) {
                    captured += readIntoBuffer(recorder, recorded, captured, tailTarget)
                }
            } finally {
                runCatching { track.pause() }
                runCatching { track.flush() }
                runCatching { track.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            analyzeRecordedPulses(
                monoSamples = recorded.copyOfRange(0, captured),
                sampleRateHz = SAMPLE_RATE_HZ,
                emitTimesMs = emitTimesMs,
                baselineOffsetMs = baselineOffsetMs
            )
        }
    }

    private fun readIntoBuffer(
        recorder: AudioRecord,
        dest: ShortArray,
        offset: Int,
        framesToRead: Int
    ): Int {
        var total = 0
        while (total < framesToRead && offset + total < dest.size) {
            val want = minOf(1024, framesToRead - total, dest.size - (offset + total))
            val n = recorder.read(dest, offset + total, want)
            if (n <= 0) break
            total += n
        }
        return total
    }

    internal fun buildChirpBurst(sampleRateHz: Int, durationMs: Int = 16): ShortArray {
        val count = ((sampleRateHz * durationMs) / 1000).coerceAtLeast(64)
        val out = ShortArray(count)
        for (i in 0 until count) {
            val u = i.toDouble() / (count - 1).coerceAtLeast(1)
            val env = 0.5 * (1.0 - cos(2.0 * PI * u))
            val freq = 2000.0 + 1400.0 * u
            val phase = 2.0 * PI * (2000.0 * u + 700.0 * u * u) * (durationMs / 1000.0)
            val sample = sin(phase) * env * 0.72
            out[i] = (sample.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
        }
        return out
    }

    /**
     * 纯 Kotlin 脉冲延迟提取器：对比前 300ms 环境底噪均值，寻找每个 emitTimeMs 后 18ms..620ms 窗口内首次显著声学前沿。
     */
    internal fun analyzeRecordedPulses(
        monoSamples: ShortArray,
        sampleRateHz: Int,
        emitTimesMs: LongArray,
        baselineOffsetMs: Int = 0
    ): LatencyProbeResult {
        require(monoSamples.size > sampleRateHz / 4) { "录音样本不足，未能完成延迟分析" }
        val winFrames = (sampleRateHz / 250).coerceAtLeast(32) // 4ms 滑动步长
        val noiseEnd = minOf(monoSamples.size, (sampleRateHz * 0.28f).toInt())
        var noiseSum = 0.0
        for (i in 0 until noiseEnd) {
            noiseSum += abs(monoSamples[i].toInt())
        }
        val noiseFloor = (noiseSum / noiseEnd.coerceAtLeast(1)).coerceAtLeast(35.0)
        val peakThreshold = max(noiseFloor * 4.5, 420.0)

        val latencies = mutableListOf<Int>()
        for (emitMs in emitTimesMs) {
            val searchStart = (((emitMs + 18L) * sampleRateHz) / 1000L).toInt().coerceIn(0, monoSamples.size - 1)
            val searchEnd = (((emitMs + 620L) * sampleRateHz) / 1000L).toInt().coerceIn(searchStart, monoSamples.size)
            if (searchEnd - searchStart < winFrames) continue

            // 计算窗口峰值，并定位上升沿超过峰值的 35%（且大于门限）的最早时刻
            var localMaxEnv = 0.0
            var idx = searchStart
            while (idx + winFrames <= searchEnd) {
                var sum = 0.0
                for (k in 0 until winFrames) sum += abs(monoSamples[idx + k].toInt())
                val env = sum / winFrames
                if (env > localMaxEnv) localMaxEnv = env
                idx += winFrames / 2
            }
            if (localMaxEnv < peakThreshold) continue

            val triggerEnv = max(peakThreshold, localMaxEnv * 0.35)
            var foundIdx = -1
            idx = searchStart
            while (idx + winFrames <= searchEnd) {
                var sum = 0.0
                for (k in 0 until winFrames) sum += abs(monoSamples[idx + k].toInt())
                val env = sum / winFrames
                if (env >= triggerEnv) {
                    foundIdx = idx
                    break
                }
                idx += winFrames / 2
            }
            if (foundIdx >= 0) {
                val detectMs = (foundIdx * 1000.0 / sampleRateHz)
                val diffMs = (detectMs - emitMs).toInt().coerceIn(15, 650)
                latencies += diffMs
            }
        }

        require(latencies.isNotEmpty()) {
            "未拾取到清晰脉冲回音：请确认耳机正在发声、靠近手机麦克风并适当提高音量后重试"
        }

        val sorted = latencies.sorted()
        val medianRaw = sorted[sorted.size / 2]
        val jitter = if (sorted.size >= 2) (sorted.last() - sorted.first()) / 2 else 0
        val effective = (medianRaw - baselineOffsetMs).coerceAtLeast(5)
        val confidence = when {
            sorted.size >= 3 && jitter <= 20 -> "高置信度 (${sorted.size}/${emitTimesMs.size} 次命中)"
            sorted.size >= 2 -> "中等置信度 (${sorted.size}/${emitTimesMs.size} 次命中)"
            else -> "单次命中，建议再测一次确认"
        }

        return LatencyProbeResult(
            rawRoundTripMs = medianRaw,
            effectiveLatencyMs = effective,
            jitterMs = jitter,
            validHits = sorted.size,
            totalPulses = emitTimesMs.size,
            confidenceLabel = confidence
        )
    }
}

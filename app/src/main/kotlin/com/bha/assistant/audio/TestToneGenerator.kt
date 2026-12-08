package com.bha.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.random.Random

enum class TestSignalType(val label: String, val subtitle: String) {
    SINE_1KHZ("1 kHz 纯正弦波", "纯单音信号，适合验证失真与频谱主峰"),
    SINE_440HZ("440 Hz 标准音", "中频参考基准音"),
    LOG_SWEEP("对数扫频 (20Hz–20kHz)", "自动全频段扫频，配合工作台观察频响曲线"),
    PINK_NOISE("粉红噪声", "等每倍频程能量噪声，适合试听 EQ 与整体频响"),
    CHANNEL_LEFT("仅左声道 (L)", "右声道完全静音，检查左耳单元与声道分离度"),
    CHANNEL_RIGHT("仅右声道 (R)", "左声道完全静音，检查右耳单元与声道分离度"),
    OUT_OF_PHASE("左右反相测试", "左正右反相位信号，检查耳机极性与声场发散度")
}

data class TestToneState(
    val isPlaying: Boolean = false,
    val signalType: TestSignalType = TestSignalType.SINE_1KHZ,
    val sampleRateHz: Int = 96_000,
    val bitDepth: Int = 24,
    val gain: Float = 0.28f
)

/**
 * 内置高解析音频信号发生器与视听延迟脉冲播放器（无需切换外部音乐 App）。
 */
class TestToneGenerator {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private var beepJob: Job? = null
    private val sessionCounter = AtomicLong(0L)

    private val _state = MutableStateFlow(TestToneState())
    val state: StateFlow<TestToneState> = _state.asStateFlow()

    fun start(
        signalType: TestSignalType,
        sampleRateHz: Int,
        bitDepth: Int,
        gain: Float
    ) {
        val mySession = sessionCounter.incrementAndGet()
        val prevJob = playJob
        val safeRate = sampleRateHz.coerceIn(44_100, 192_000)
        val safeBits = if (bitDepth == 16) 16 else 24
        val safeGain = gain.coerceIn(0.03f, 0.75f)
        _state.value = TestToneState(
            isPlaying = true,
            signalType = signalType,
            sampleRateHz = safeRate,
            bitDepth = safeBits,
            gain = safeGain
        )

        playJob = scope.launch {
            prevJob?.cancelAndJoin()
            if (!isActive || sessionCounter.get() != mySession) return@launch
            runStreamingTrack(mySession, signalType, safeRate, safeBits)
        }
    }

    fun updateGain(newGain: Float) {
        _state.value = _state.value.copy(gain = newGain.coerceIn(0.03f, 0.75f))
    }

    fun stop() {
        sessionCounter.incrementAndGet()
        playJob?.cancel()
        playJob = null
        _state.value = _state.value.copy(isPlaying = false)
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.runStreamingTrack(
        sessionId: Long,
        signalType: TestSignalType,
        sampleRateHz: Int,
        bitDepth: Int
    ) {
        val requestedEncoding = if (bitDepth == 16) {
            AudioFormat.ENCODING_PCM_16BIT
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioFormat.ENCODING_PCM_24BIT_PACKED
        } else {
            AudioFormat.ENCODING_PCM_FLOAT
        }

        val track = runCatching {
            val bufBytes = computeAlignedBufferBytes(sampleRateHz, requestedEncoding)
            buildAudioTrack(sampleRateHz, requestedEncoding, bufBytes)
        }.getOrNull() ?: runCatching {
            val fallbackBufBytes = computeAlignedBufferBytes(sampleRateHz, AudioFormat.ENCODING_PCM_16BIT)
            buildAudioTrack(sampleRateHz, AudioFormat.ENCODING_PCM_16BIT, fallbackBufBytes)
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track?.release() }
            if (sessionCounter.get() == sessionId) {
                _state.value = _state.value.copy(isPlaying = false)
            }
            return
        }
        val actualEncoding = track.audioFormat

        val framesPerChunk = (sampleRateHz / 25).coerceIn(1024, 8192)
        val synthState = SynthesisState()
        val shortBuf = ShortArray(framesPerChunk * 2)
        val floatBuf = FloatArray(framesPerChunk * 2)
        val byte24Buf = ByteArray(framesPerChunk * 6)

        try {
            track.play()
            while (isActive && sessionCounter.get() == sessionId) {
                val curGain = _state.value.gain.coerceIn(0.03f, 0.75f)
                val stereo = generateStereoSamples(
                    type = signalType,
                    sampleRateHz = sampleRateHz,
                    frameCount = framesPerChunk,
                    gain = curGain,
                    state = synthState
                )
                val written = when (actualEncoding) {
                    AudioFormat.ENCODING_PCM_16BIT -> {
                        for (i in stereo.indices) {
                            shortBuf[i] = (stereo[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                        }
                        track.write(shortBuf, 0, shortBuf.size, AudioTrack.WRITE_BLOCKING)
                    }
                    AudioFormat.ENCODING_PCM_FLOAT -> {
                        System.arraycopy(stereo, 0, floatBuf, 0, stereo.size)
                        track.write(floatBuf, 0, floatBuf.size, AudioTrack.WRITE_BLOCKING)
                    }
                    else -> {
                        // ENCODING_PCM_24BIT_PACKED (小端 3 字节有符号整型)
                        var bi = 0
                        for (sample in stereo) {
                            val v = (sample.coerceIn(-1f, 1f) * 8_388_607f).toInt()
                            byte24Buf[bi++] = (v and 0xFF).toByte()
                            byte24Buf[bi++] = ((v ushr 8) and 0xFF).toByte()
                            byte24Buf[bi++] = ((v ushr 16) and 0xFF).toByte()
                        }
                        track.write(byte24Buf, 0, byte24Buf.size, AudioTrack.WRITE_BLOCKING)
                    }
                }
                if (written < 0) break
            }
        } catch (_: Throwable) {
            // 退出播放或释放时忽略中断
        } finally {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
            if (sessionCounter.get() == sessionId) {
                _state.value = _state.value.copy(isPlaying = false)
            }
        }
    }

    private fun computeAlignedBufferBytes(sampleRateHz: Int, encoding: Int): Int {
        val sysMin = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_STEREO,
            encoding
        )
        return alignStereoBufferBytes(encoding, sysMin)
    }

    private fun buildAudioTrack(sampleRateHz: Int, encoding: Int, bufferBytes: Int): AudioTrack {
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferBytes)
            .build()
    }

    /**
     * 播放短促清脆的 1200Hz 校准脉冲音（用于视听同步延迟校准测试）。
     */
    fun playCalibrationBeep() {
        val prevBeep = beepJob
        beepJob = scope.launch {
            prevBeep?.cancelAndJoin()
            val sr = 48_000
            val frames = (sr * 0.032).toInt()
            val samples = ShortArray(frames)
            for (i in 0 until frames) {
                val t = i.toDouble() / sr
                val env = (1.0 - cos(2.0 * PI * i / frames)) * 0.5 * exp(-t * 35.0)
                val tone = sin(2.0 * PI * 1200.0 * t)
                samples[i] = (tone * env * 0.55 * 32767.0).toInt().toShort()
            }
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples.size * 2)
                    .build()
                track.write(samples, 0, samples.size)
                track.play()
                kotlinx.coroutines.delay(65L)
            } catch (_: Throwable) {
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }
    }

    class SynthesisState {
        var phaseRad: Double = 0.0
        var sweepElapsedSec: Double = 0.0
        var b0 = 0.0
        var b1 = 0.0
        var b2 = 0.0
        var b3 = 0.0
        var b4 = 0.0
        var b5 = 0.0
        var b6 = 0.0
        val random = Random(42)
    }

    companion object {
        fun alignStereoBufferBytes(encoding: Int, systemMinBytes: Int): Int {
            val frameBytes = when (encoding) {
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> 6
                AudioFormat.ENCODING_PCM_FLOAT -> 8
                else -> 4
            }
            val baseMin = (if (systemMinBytes > 0) systemMinBytes else 4096)
                .coerceAtLeast(frameBytes * 1024)
            val target = baseMin * 2
            val rem = target % frameBytes
            return if (rem == 0) target else target + (frameBytes - rem)
        }

        /**
         * 纯 DSP 立体声交织样本生成函数（便于单元测试检验频率、单声道隔离与反相）。
         */
        fun generateStereoSamples(
            type: TestSignalType,
            sampleRateHz: Int,
            frameCount: Int,
            gain: Float = 0.3f,
            state: SynthesisState = SynthesisState()
        ): FloatArray {
            val out = FloatArray(frameCount * 2)
            val dt = 1.0 / sampleRateHz.coerceAtLeast(8000)
            val twoPi = 2.0 * PI

            for (i in 0 until frameCount) {
                var left = 0.0
                var right = 0.0

                when (type) {
                    TestSignalType.SINE_1KHZ -> {
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * 1000.0 * dt) % twoPi
                        left = v
                        right = v
                    }
                    TestSignalType.SINE_440HZ -> {
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * 440.0 * dt) % twoPi
                        left = v
                        right = v
                    }
                    TestSignalType.LOG_SWEEP -> {
                        val periodSec = 6.0
                        val tNorm = (state.sweepElapsedSec % periodSec) / periodSec
                        val freq = 20.0 * kotlin.math.exp(ln(1000.0) * tNorm) // 20 Hz -> 20 kHz
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * freq * dt) % twoPi
                        state.sweepElapsedSec += dt
                        left = v
                        right = v
                    }
                    TestSignalType.PINK_NOISE -> {
                        // Paul Kellet 粉红噪声滤波器
                        val white = state.random.nextDouble() * 2.0 - 1.0
                        state.b0 = 0.99886 * state.b0 + white * 0.0555179
                        state.b1 = 0.99332 * state.b1 + white * 0.0750759
                        state.b2 = 0.96900 * state.b2 + white * 0.1538520
                        state.b3 = 0.86650 * state.b3 + white * 0.3104856
                        state.b4 = 0.55000 * state.b4 + white * 0.5329522
                        state.b5 = -0.7616 * state.b5 - white * 0.0168980
                        val pink = (state.b0 + state.b1 + state.b2 + state.b3 + state.b4 + state.b5 + state.b6 + white * 0.5362) * 0.11
                        state.b6 = white * 0.115926
                        val v = (pink * gain).coerceIn(-1.0, 1.0)
                        left = v
                        right = v
                    }
                    TestSignalType.CHANNEL_LEFT -> {
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * 660.0 * dt) % twoPi
                        left = v
                        right = 0.0
                    }
                    TestSignalType.CHANNEL_RIGHT -> {
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * 880.0 * dt) % twoPi
                        left = 0.0
                        right = v
                    }
                    TestSignalType.OUT_OF_PHASE -> {
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * 440.0 * dt) % twoPi
                        left = v
                        right = -v
                    }
                }

                out[i * 2] = left.toFloat().coerceIn(-1f, 1f)
                out[i * 2 + 1] = right.toFloat().coerceIn(-1f, 1f)
            }
            return out
        }
    }
}

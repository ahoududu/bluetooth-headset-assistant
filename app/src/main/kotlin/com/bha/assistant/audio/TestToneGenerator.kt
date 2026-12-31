package com.bha.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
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

enum class TestSignalType(val label: String, val subtitle: String, val isSpatialTest: Boolean = false) {
    SINE_1KHZ("1 kHz 纯正弦波", "纯单音信号，适合验证失真与频谱主峰"),
    SINE_440HZ("440 Hz 标准音", "中频参考基准音"),
    LOG_SWEEP("对数扫频 (20Hz–20kHz)", "自动全频段扫频，配合工作台观察频响曲线"),
    PINK_NOISE("粉红噪声", "等每倍频程能量噪声，适合试听 EQ 与整体频响"),
    CHANNEL_LEFT("仅左声道 (L)", "右声道完全静音，检查左耳单元与声道分离度"),
    CHANNEL_RIGHT("仅右声道 (R)", "左声道完全静音，检查右耳单元与声道分离度"),
    OUT_OF_PHASE("左右反相测试", "左正右反相位信号，检查耳机极性与声场发散度"),
    SPATIAL_360_ORBIT("360° 空间环绕旋转", "优先开启 5.1 硬件 Spatializer 环绕流（未开启时自动双耳模拟环绕）", true),
    SPATIAL_51_CHANNELS("5.1 多声道逐点位", "依次激活 FL 左前 → C 中置 → FR 右前 → RR 右环绕 → RL 左环绕", true),
    HEAD_TRACKING_ANCHOR("头部追踪锚点音", "锁定正前方 5.1 中置脉动声源，转头验证头部追踪是否锁稳前方声场", true)
}

data class TestToneState(
    val isPlaying: Boolean = false,
    val signalType: TestSignalType = TestSignalType.SINE_1KHZ,
    val sampleRateHz: Int = 96_000,
    val bitDepth: Int = 24,
    val gain: Float = 0.28f,
    val spatialHardwareActive: Boolean = false,
    val spatialAzimuthDeg: Float = 0f,
    val spatialActiveLabel: String = ""
)

/**
 * 内置高解析音频信号发生器、5.1 空间音频/头部追踪测试音源与视听延迟脉冲播放器（无需切换外部音乐 App）。
 */
class TestToneGenerator(private val context: Context? = null) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private var beepJob: Job? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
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
        runCatching { activeTrack?.pause() }
        val safeRate = sampleRateHz.coerceIn(44_100, 192_000)
        val safeBits = if (bitDepth == 16) 16 else 24
        val safeGain = gain.coerceIn(0.03f, 0.75f)
        _state.value = TestToneState(
            isPlaying = true,
            signalType = signalType,
            sampleRateHz = safeRate,
            bitDepth = safeBits,
            gain = safeGain,
            spatialHardwareActive = false,
            spatialAzimuthDeg = 0f,
            spatialActiveLabel = if (signalType.isSpatialTest) "准备空间音频通道…" else ""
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
        runCatching { activeTrack?.pause() }
        playJob?.cancel()
        _state.value = _state.value.copy(
            isPlaying = false,
            spatialHardwareActive = false,
            spatialActiveLabel = ""
        )
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.runStreamingTrack(
        sessionId: Long,
        signalType: TestSignalType,
        sampleRateHz: Int,
        bitDepth: Int
    ) {
        if (signalType.isSpatialTest && tryRunHardware51SpatialTrack(sessionId, signalType)) {
            return
        }

        val requestedEncoding = if (bitDepth == 16) {
            AudioFormat.ENCODING_PCM_16BIT
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioFormat.ENCODING_PCM_24BIT_PACKED
        } else {
            AudioFormat.ENCODING_PCM_FLOAT
        }

        val primaryRaw = runCatching {
            val bufBytes = computeAlignedBufferBytes(sampleRateHz, requestedEncoding)
            buildAudioTrack(sampleRateHz, requestedEncoding, bufBytes)
        }.getOrNull()
        val primaryTrack = if (primaryRaw != null && primaryRaw.state == AudioTrack.STATE_INITIALIZED) {
            primaryRaw
        } else {
            runCatching { primaryRaw?.release() }
            null
        }

        val track = primaryTrack ?: runCatching {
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
        activeTrack = track
        val actualEncoding = track.audioFormat

        val framesPerChunk = (sampleRateHz / 25).coerceIn(1024, 8192)
        val synthState = SynthesisState()
        val shortBuf = ShortArray(framesPerChunk * 2)
        val floatBuf = FloatArray(framesPerChunk * 2)
        val byte24Buf = ByteArray(framesPerChunk * 6)

        if (signalType.isSpatialTest && sessionCounter.get() == sessionId) {
            _state.value = _state.value.copy(spatialHardwareActive = false)
        }

        activeTrack = track
        if (!isActive || sessionCounter.get() != sessionId) {
            if (activeTrack === track) activeTrack = null
            runCatching { track.release() }
            return
        }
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
                if (signalType.isSpatialTest && sessionCounter.get() == sessionId) {
                    val (deg, lbl) = resolveSpatialStatusLabel(signalType, synthState.sweepElapsedSec)
                    _state.value = _state.value.copy(
                        spatialAzimuthDeg = deg,
                        spatialActiveLabel = if (lbl.isNotEmpty()) "$lbl（双耳模拟）" else "双耳模拟环绕"
                    )
                }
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
            if (activeTrack === track) activeTrack = null
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
            if (sessionCounter.get() == sessionId) {
                _state.value = _state.value.copy(isPlaying = false, spatialHardwareActive = false)
            }
        }
    }

    /**
     * 当系统 Android 13+ Spatializer 已开启且支持 5.1 电影环绕流时，创建真实 6 声道 AudioTrack 激活硬件空间音频与头部追踪。
     */
    private fun kotlinx.coroutines.CoroutineScope.tryRunHardware51SpatialTrack(
        sessionId: Long,
        signalType: TestSignalType
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val am = context?.getSystemService(AudioManager::class.java) ?: return false
        val sp = runCatching { am.spatializer }.getOrNull() ?: return false
        if (!sp.isAvailable || !sp.isEnabled) return false

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        val sr = 48_000
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sr)
            .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
            .build()
        if (!runCatching { sp.canBeSpatialized(attrs, fmt) }.getOrDefault(false)) return false

        val sysMin = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_5POINT1, AudioFormat.ENCODING_PCM_16BIT)
        val bufBytes = ((if (sysMin > 0) sysMin else 12 * 1024) * 2).let { b ->
            val rem = b % 12
            if (rem == 0) b else b + (12 - rem)
        }
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufBytes)
                .build()
        }.getOrNull() ?: return false

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return false
        }

        val framesPerChunk = 1920 // 40ms @ 48kHz
        val shortBuf = ShortArray(framesPerChunk * 6)
        val synthState = SynthesisState()
        if (sessionCounter.get() == sessionId) {
            _state.value = _state.value.copy(spatialHardwareActive = true)
        }

        activeTrack = track
        if (!isActive || sessionCounter.get() != sessionId) {
            if (activeTrack === track) activeTrack = null
            runCatching { track.release() }
            return true
        }
        try {
            track.play()
            while (isActive && sessionCounter.get() == sessionId) {
                val curGain = _state.value.gain.coerceIn(0.03f, 0.75f)
                val samples51 = generate51SpatialSamples(
                    type = signalType,
                    sampleRateHz = sr,
                    frameCount = framesPerChunk,
                    gain = curGain,
                    state = synthState
                )
                for (i in samples51.indices) {
                    shortBuf[i] = (samples51[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                val (deg, lbl) = resolveSpatialStatusLabel(signalType, synthState.sweepElapsedSec)
                if (sessionCounter.get() == sessionId) {
                    _state.value = _state.value.copy(
                        spatialHardwareActive = true,
                        spatialAzimuthDeg = deg,
                        spatialActiveLabel = "$lbl（5.1 硬件空间链）"
                    )
                }
                val written = track.write(shortBuf, 0, shortBuf.size, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
            }
        } catch (_: Throwable) {
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
            if (sessionCounter.get() == sessionId) {
                _state.value = _state.value.copy(isPlaying = false, spatialHardwareActive = false)
            }
        }
        return true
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

    /**
     * 播放单耳测听基准纯音（用于左右耳偏音/等响度听感校准，约 1.2 秒淡入淡出）。
     */
    fun playEarCalibrationTone(freqHz: Int, leftChannel: Boolean, gain: Float = 0.24f) {
        val prevBeep = beepJob
        beepJob = scope.launch {
            prevBeep?.cancelAndJoin()
            val sr = 48_000
            val durSec = 1.25
            val frames = (sr * durSec).toInt()
            val samples = ShortArray(frames * 2)
            val safeFreq = freqHz.coerceIn(80, 16_000).toDouble()
            val safeGain = gain.coerceIn(0.03f, 0.65f).toDouble()
            for (i in 0 until frames) {
                val t = i.toDouble() / sr
                val fadeIn = (i.toDouble() / (sr * 0.04)).coerceIn(0.0, 1.0)
                val fadeOut = ((frames - i).toDouble() / (sr * 0.08)).coerceIn(0.0, 1.0)
                val v = (sin(2.0 * PI * safeFreq * t) * safeGain * fadeIn * fadeOut * 32767.0).toInt().toShort()
                samples[i * 2] = if (leftChannel) v else 0
                samples[i * 2 + 1] = if (leftChannel) 0 else v
            }
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples.size * 2)
                    .build()
                track.write(samples, 0, samples.size)
                track.play()
                kotlinx.coroutines.delay(1300L)
            } catch (_: Throwable) {
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }
    }

    /**
     * 播放高穿透渐变耳机找回提示音（2.4kHz~3.6kHz 间歇脉冲，前 0.5 秒轻柔渐强防损伤耳机单元）。
     */
    fun playHeadsetFinderTone(repeats: Int = 5) {
        val prevBeep = beepJob
        beepJob = scope.launch {
            prevBeep?.cancelAndJoin()
            val sr = 48_000
            val pulseMs = 360
            val gapMs = 240
            val totalFrames = (sr * ((pulseMs + gapMs) * repeats) / 1000).coerceAtLeast(sr)
            val samples = ShortArray(totalFrames)
            val pulseFrames = (sr * pulseMs) / 1000
            val cycleFrames = (sr * (pulseMs + gapMs)) / 1000

            for (i in 0 until totalFrames) {
                val cycleIdx = i / cycleFrames
                val inCycle = i % cycleFrames
                if (inCycle < pulseFrames) {
                    val u = inCycle.toDouble() / pulseFrames
                    val freq = 2400.0 + 1100.0 * u
                    val softRamp = ((i.toDouble()) / (sr * 0.45)).coerceIn(0.15, 1.0)
                    val pulseEnv = sin(PI * u)
                    val phase = 2.0 * PI * freq * (inCycle.toDouble() / sr)
                    val v = sin(phase) * pulseEnv * softRamp * 0.62 * (0.75 + 0.05 * cycleIdx.coerceAtMost(4))
                    samples[i] = (v.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                }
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
                val playMs = ((pulseMs + gapMs) * repeats + 150).toLong()
                kotlinx.coroutines.delay(playMs)
            } catch (_: Throwable) {
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }
    }

    fun stopFinderOrCalibrationTone() {
        beepJob?.cancel()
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
                    TestSignalType.SPATIAL_360_ORBIT -> {
                        val tSec = state.sweepElapsedSec
                        val angleRad = (tSec / 5.0) * twoPi // 5 秒顺时针旋转一圈
                        val pan = sin(angleRad) // -1(左) .. +1(右)
                        val rearAtten = if (cos(angleRad) < 0.0) 0.72 else 1.0
                        val pulse = 0.55 + 0.45 * sin(twoPi * 2.5 * tSec)
                        val tone = (0.65 * sin(state.phaseRad) + 0.35 * sin(state.phaseRad * 1.5)) * gain * pulse * rearAtten
                        state.phaseRad = (state.phaseRad + twoPi * 523.25 * dt) % twoPi
                        state.sweepElapsedSec += dt
                        left = tone * kotlin.math.sqrt(((1.0 - pan) * 0.5).coerceIn(0.02, 1.0))
                        right = tone * kotlin.math.sqrt(((1.0 + pan) * 0.5).coerceIn(0.02, 1.0))
                    }
                    TestSignalType.SPATIAL_51_CHANNELS -> {
                        val slot = ((state.sweepElapsedSec / 1.2).toInt()) % 5 // 0:FL, 1:C, 2:FR, 3:RR, 4:RL
                        val localT = state.sweepElapsedSec % 1.2
                        val env = sin((localT / 1.2) * PI).coerceIn(0.0, 1.0)
                        val freq = when (slot) { 1 -> 659.25; 3, 4 -> 392.0; else -> 523.25 }
                        val sig = sin(state.phaseRad) * gain * env
                        state.phaseRad = (state.phaseRad + twoPi * freq * dt) % twoPi
                        state.sweepElapsedSec += dt
                        when (slot) {
                            0 -> { left = sig; right = sig * 0.18 }
                            1 -> { left = sig * 0.707; right = sig * 0.707 }
                            2 -> { left = sig * 0.18; right = sig }
                            3 -> { left = sig * 0.12; right = -sig * 0.78 }
                            else -> { left = -sig * 0.78; right = sig * 0.12 }
                        }
                    }
                    TestSignalType.HEAD_TRACKING_ANCHOR -> {
                        // 固定正前方中央清晰脉动锚点声（587Hz + 1174Hz 泛音每 0.8s 敲击）
                        val localT = state.sweepElapsedSec % 0.8
                        val env = exp(-localT * 6.5)
                        val sig = (0.70 * sin(state.phaseRad) + 0.30 * sin(state.phaseRad * 2.0)) * gain * env
                        state.phaseRad = (state.phaseRad + twoPi * 587.33 * dt) % twoPi
                        state.sweepElapsedSec += dt
                        left = sig * 0.707
                        right = sig * 0.707
                    }
                }

                out[i * 2] = left.toFloat().coerceIn(-1f, 1f)
                out[i * 2 + 1] = right.toFloat().coerceIn(-1f, 1f)
            }
            return out
        }

        fun resolveSpatialStatusLabel(type: TestSignalType, elapsedSec: Double): Pair<Float, String> = when (type) {
            TestSignalType.SPATIAL_360_ORBIT -> {
                val deg = (((elapsedSec / 5.0) * 360.0) % 360.0).toFloat()
                val dir = when {
                    deg < 35f || deg >= 325f -> "正前方 0°"
                    deg < 125f -> "右侧环绕 ${deg.toInt()}°"
                    deg < 235f -> "后方声场 ${deg.toInt()}°"
                    else -> "左侧环绕 ${deg.toInt()}°"
                }
                deg to dir
            }
            TestSignalType.SPATIAL_51_CHANNELS -> {
                val slot = ((elapsedSec / 1.2).toInt()) % 5
                when (slot) {
                    0 -> 330f to "FL 左前 (-30°)"
                    1 -> 0f to "FC 中置 (0°)"
                    2 -> 30f to "FR 右前 (+30°)"
                    3 -> 125f to "RR 右环绕 (+125°)"
                    else -> 235f to "RL 左环绕 (-125°)"
                }
            }
            TestSignalType.HEAD_TRACKING_ANCHOR -> 0f to "FC 前方中置锚点 (0°)"
            else -> 0f to ""
        }

        /**
         * 生成真实 5.1（FL, FR, FC, LFE, BL, BR）6 声道交织空间音频测试样本，
         * 用于在 Android 13+ 上直接唤醒系统 Spatializer 与头部追踪链路。
         */
        fun generate51SpatialSamples(
            type: TestSignalType,
            sampleRateHz: Int,
            frameCount: Int,
            gain: Float = 0.3f,
            state: SynthesisState = SynthesisState()
        ): FloatArray {
            val out = FloatArray(frameCount * 6)
            val dt = 1.0 / sampleRateHz.coerceAtLeast(8000)
            val twoPi = 2.0 * PI

            for (i in 0 until frameCount) {
                var fl = 0.0
                var fr = 0.0
                var fc = 0.0
                var lfe = 0.0
                var bl = 0.0
                var br = 0.0

                when (type) {
                    TestSignalType.SPATIAL_360_ORBIT -> {
                        val tSec = state.sweepElapsedSec
                        val deg = ((tSec / 5.0) * 360.0) % 360.0
                        val pulse = 0.55 + 0.45 * sin(twoPi * 2.5 * tSec)
                        val sig = (0.65 * sin(state.phaseRad) + 0.35 * sin(state.phaseRad * 1.5)) * gain * pulse
                        state.phaseRad = (state.phaseRad + twoPi * 523.25 * dt) % twoPi
                        state.sweepElapsedSec += dt

                        // 5 声道 VBAP 环形平滑分配：0°(FC), 45°(FR), 135°(BR), 225°(BL), 315°(FL)
                        val anchors = doubleArrayOf(0.0, 45.0, 135.0, 225.0, 315.0)
                        val weights = DoubleArray(5) { idx ->
                            var diff = kotlin.math.abs(deg - anchors[idx])
                            if (diff > 180.0) diff = 360.0 - diff
                            (1.0 - diff / 95.0).coerceAtLeast(0.0)
                        }
                        val normSum = weights.sum().coerceAtLeast(1e-4)
                        fc = sig * (weights[0] / normSum)
                        fr = sig * (weights[1] / normSum)
                        br = sig * (weights[2] / normSum)
                        bl = sig * (weights[3] / normSum)
                        fl = sig * (weights[4] / normSum)
                        lfe = sig * 0.08
                    }
                    TestSignalType.SPATIAL_51_CHANNELS -> {
                        val slot = ((state.sweepElapsedSec / 1.2).toInt()) % 5
                        val localT = state.sweepElapsedSec % 1.2
                        val env = sin((localT / 1.2) * PI).coerceIn(0.0, 1.0)
                        val freq = when (slot) { 1 -> 659.25; 3, 4 -> 392.0; else -> 523.25 }
                        val sig = sin(state.phaseRad) * gain * env
                        state.phaseRad = (state.phaseRad + twoPi * freq * dt) % twoPi
                        state.sweepElapsedSec += dt
                        when (slot) {
                            0 -> fl = sig
                            1 -> fc = sig
                            2 -> fr = sig
                            3 -> br = sig
                            else -> bl = sig
                        }
                    }
                    TestSignalType.HEAD_TRACKING_ANCHOR -> {
                        val localT = state.sweepElapsedSec % 0.8
                        val env = exp(-localT * 6.5)
                        val sig = (0.70 * sin(state.phaseRad) + 0.30 * sin(state.phaseRad * 2.0)) * gain * env
                        state.phaseRad = (state.phaseRad + twoPi * 587.33 * dt) % twoPi
                        state.sweepElapsedSec += dt
                        fc = sig
                    }
                    else -> {
                        val v = sin(state.phaseRad) * gain
                        state.phaseRad = (state.phaseRad + twoPi * 440.0 * dt) % twoPi
                        state.sweepElapsedSec += dt
                        fl = v
                        fr = v
                    }
                }

                val base = i * 6
                out[base] = fl.toFloat().coerceIn(-1f, 1f)
                out[base + 1] = fr.toFloat().coerceIn(-1f, 1f)
                out[base + 2] = fc.toFloat().coerceIn(-1f, 1f)
                out[base + 3] = lfe.toFloat().coerceIn(-1f, 1f)
                out[base + 4] = bl.toFloat().coerceIn(-1f, 1f)
                out[base + 5] = br.toFloat().coerceIn(-1f, 1f)
            }
            return out
        }
    }
}

package com.bha.assistant.sync

import android.graphics.Bitmap
import com.bha.assistant.audio.AudioCaptureSource
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.audio.BeatOnsetOutput
import com.bha.assistant.service.AlbumColorPalette
import com.bha.assistant.service.NowPlayingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface

@Serializable
data class LanStreamPacketDto(
    val magic: String = "BHAF1",
    val seq: Long = 0L,
    val senderName: String = "",
    val sampleRateHz: Int = 48_000,
    val rms: Float = 0f,
    val peak: Float = 0f,
    val peakDbfs: Float = -60f,
    val beatPulse: Float = 0f,
    val bassPunch: Float = 0f,
    val beatCount: Long = 0L,
    val bars48Hex: String = "",
    val title: String = "",
    val artist: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val paletteLowArgb: Int = 0,
    val paletteMidArgb: Int = 0,
    val paletteHighArgb: Int = 0
)

data class ReceivedLanAudioFrame(
    val senderName: String,
    val frame: AudioVisualFrame,
    val beatPulse: Float,
    val bassPunch: Float,
    val beatCount: Long,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val positionMs: Long,
    val albumPalette: AlbumColorPalette?,
    val receivedElapsedMs: Long
)

/**
 * 局域网实时频谱与动态色盘无线镜像引擎（基于轻量化 UDP 帧广播/单播）：
 * - 手机端佩戴蓝牙耳机听歌时，将实时 48 段对数频谱 + 鼓点节拍 + 歌名封面色调按 ~35Hz 投送到平板/电视盒子；
 * - 平板或盒子端开启接收后，即可在无本地音频播放的情况下与手机音乐完全同步舞动。
 */
object LanAudioStreamEngine {

    const val STREAM_PORT = 49189

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val streamDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + streamDispatcher)

    private var sendSocket: DatagramSocket? = null
    private var receiveSocket: DatagramSocket? = null
    private var receiveJob: Job? = null
    private var seqCounter = 0L
    private var lastSendMs = 0L
    private var lastRxSender = ""
    private var lastRxSeq = -1L

    private val _isReceiving = MutableStateFlow(false)
    val isReceiving: StateFlow<Boolean> = _isReceiving.asStateFlow()

    private val _latestReceived = MutableStateFlow<ReceivedLanAudioFrame?>(null)
    val latestReceived: StateFlow<ReceivedLanAudioFrame?> = _latestReceived.asStateFlow()

    @Volatile
    private var explicitTargetHosts: List<String> = emptyList()

    fun setTargetHosts(hosts: List<String>) {
        explicitTargetHosts = hosts.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    }

    internal fun encodeBars48ToHex(bars: List<Float>): String {
        val resampled = if (bars.size == 48) bars else AudioSpectrumMonitor.resampleBars(bars, 48)
        val sb = StringBuilder(96)
        for (v in resampled) {
            val q = (v.coerceIn(0f, 1.25f) / 1.25f * 255f).toInt().coerceIn(0, 255)
            sb.append(HEX_CHARS[(q ushr 4) and 0xF]).append(HEX_CHARS[q and 0xF])
        }
        return sb.toString()
    }

    internal fun decodeBars48FromHex(hex: String): List<Float> {
        if (hex.length < 96) return List(48) { 0.02f }
        return List(48) { idx ->
            val hi = hex[idx * 2].digitToIntOrNull(16) ?: 0
            val lo = hex[idx * 2 + 1].digitToIntOrNull(16) ?: 0
            (((hi shl 4) or lo) / 255f * 1.25f).coerceIn(0f, 1.25f)
        }
    }

    private const val HEX_CHARS = "0123456789ABCDEF"

    fun publishFrame(
        senderName: String,
        frame: AudioVisualFrame,
        beat: BeatOnsetOutput,
        nowPlaying: NowPlayingState,
        targetHostsOverride: List<String> = explicitTargetHosts
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        val palette = nowPlaying.albumPalette
        scope.launch {
            if (now - lastSendMs < 24L) return@launch
            lastSendMs = now
            val dto = LanStreamPacketDto(
                seq = ++seqCounter,
                senderName = senderName,
                sampleRateHz = frame.activeSampleRateHz,
                rms = frame.rmsLevel,
                peak = frame.peakLevel,
                peakDbfs = frame.peakDbfs,
                beatPulse = beat.beatPulse,
                bassPunch = beat.bassPunch,
                beatCount = beat.beatCount,
                bars48Hex = encodeBars48ToHex(frame.fftBars48),
                title = nowPlaying.title,
                artist = nowPlaying.artist,
                durationMs = nowPlaying.durationMs,
                positionMs = nowPlaying.estimatedPositionMs(now),
                paletteLowArgb = palette?.lowArgb ?: 0,
                paletteMidArgb = palette?.midArgb ?: 0,
                paletteHighArgb = palette?.highArgb ?: 0
            )
            runCatching {
                val payload = json.encodeToString(dto).toByteArray(Charsets.UTF_8)
                val sock = sendSocket?.takeIf { !it.isClosed }
                    ?: DatagramSocket().apply { broadcast = true }.also { sendSocket = it }
                val targets = if (targetHostsOverride.isNotEmpty()) {
                    targetHostsOverride.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
                } else {
                    resolveBroadcastAddresses()
                }
                for (addr in targets) {
                    val pkt = DatagramPacket(payload, payload.size, addr, STREAM_PORT)
                    runCatching { sock.send(pkt) }
                }
            }
        }
    }

    fun startReceiving() {
        scope.launch {
            if (receiveJob?.isActive == true) return@launch
            receiveJob?.join()
            _isReceiving.value = true
            lastRxSender = ""
            lastRxSeq = -1L
            receiveJob = scope.launch {
                var sock: DatagramSocket? = null
                try {
                    sock = DatagramSocket(STREAM_PORT).apply {
                        reuseAddress = true
                        soTimeout = 1500
                    }
                    receiveSocket = sock
                    val buf = ByteArray(4096)
                    while (isActive) {
                        val pkt = DatagramPacket(buf, buf.size)
                        val gotPacket = try {
                            sock.receive(pkt)
                            true
                        } catch (_: java.net.SocketTimeoutException) {
                            false
                        }
                        if (!gotPacket) continue
                        val raw = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val dto = runCatching { json.decodeFromString<LanStreamPacketDto>(raw) }.getOrNull() ?: continue
                        if (dto.magic != "BHAF1") continue

                        val senderKey = "${pkt.address?.hostAddress.orEmpty()}|${dto.senderName}"
                        if (senderKey == lastRxSender && dto.seq <= lastRxSeq && (lastRxSeq - dto.seq) < 50L) {
                            continue
                        }
                        lastRxSender = senderKey
                        lastRxSeq = dto.seq

                        val bars48 = decodeBars48FromHex(dto.bars48Hex)
                        val bars128 = AudioSpectrumMonitor.resampleBars(bars48, AudioSpectrumMonitor.SPECTRUM_BINS)
                        val wave = List(192) { idx ->
                            val band = bars48[(idx * 48) / 192]
                            val phase = idx * 0.25f + dto.seq * 0.45f
                            (kotlin.math.sin(phase.toDouble()).toFloat() * (0.15f + band * 0.72f)).coerceIn(-1f, 1f)
                        }
                        val pal = if (dto.paletteLowArgb != 0 && dto.paletteMidArgb != 0) {
                            AlbumColorPalette(
                                backgroundArgb = 0xFF0A101B.toInt(),
                                gridArgb = 0xFF1D2C45.toInt(),
                                lowArgb = dto.paletteLowArgb,
                                midArgb = dto.paletteMidArgb,
                                highArgb = if (dto.paletteHighArgb != 0) dto.paletteHighArgb else dto.paletteMidArgb,
                                peakCapArgb = 0xFFF8FAFC.toInt(),
                                traceArgb = dto.paletteMidArgb
                            )
                        } else null

                        _latestReceived.value = ReceivedLanAudioFrame(
                            senderName = dto.senderName.ifBlank { pkt.address?.hostAddress ?: "局域网设备" },
                            frame = AudioVisualFrame(
                                fftBars48 = bars48,
                                waveform = wave,
                                rmsLevel = dto.rms.coerceIn(0f, 1f),
                                peakLevel = dto.peak.coerceIn(0f, 1.25f),
                                peakDbfs = dto.peakDbfs,
                                isSilent = dto.rms < 0.012f && bars48.max() < 0.04f,
                                fftBars128 = bars128,
                                activeSampleRateHz = dto.sampleRateHz.coerceIn(16_000, 384_000),
                                captureSource = AudioCaptureSource.LAN_MIRROR
                            ),
                            beatPulse = dto.beatPulse.coerceIn(0f, 1f),
                            bassPunch = dto.bassPunch.coerceIn(0f, 1.25f),
                            beatCount = dto.beatCount,
                            title = dto.title,
                            artist = dto.artist,
                            durationMs = dto.durationMs,
                            positionMs = dto.positionMs,
                            albumPalette = pal,
                            receivedElapsedMs = android.os.SystemClock.elapsedRealtime()
                        )
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { sock?.close() }
                    if (receiveSocket === sock) {
                        receiveSocket = null
                        _isReceiving.value = false
                    }
                }
            }
        }
    }

    fun stopReceiving() {
        receiveJob?.cancel()
        runCatching { receiveSocket?.close() }
        scope.launch {
            receiveJob = null
            receiveSocket = null
            _isReceiving.value = false
            _latestReceived.value = null
        }
    }

    fun stopSending() {
        scope.launch {
            runCatching { sendSocket?.close() }
            sendSocket = null
        }
    }

    private fun resolveBroadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    ia.broadcast?.let { out.add(it) }
                }
            }
        }
        if (out.isEmpty()) {
            runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { out.add(it) }
        }
        return out.toList()
    }
}

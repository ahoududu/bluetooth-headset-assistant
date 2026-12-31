package com.bha.assistant.service

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.provider.Settings
import android.service.dreams.DreamService
import android.view.Choreographer
import android.view.View
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.PlaybackCaptureEngine
import com.bha.assistant.audio.SharedVisualizerHub
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
import com.bha.assistant.sync.LanAudioStreamEngine
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.WidgetVisualizerRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Android 系统级音乐屏保（DreamService）：
 * - 平板或盒子插上充电器/进入系统屏保后自动启动全屏沉浸画面（支持轻触退出）；
 * - 优先使用当前活跃特效与配色，叠加每 24 秒微移防烧屏的大号数字时钟、日期、动态 LRC 歌词与实时蓝牙编码。
 */
class VisualizerDreamService : DreamService() {

    companion object {
        fun openSystemDreamSettings(context: Context) {
            val intent = Intent(Settings.ACTION_DREAM_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    private var dreamScope: CoroutineScope? = null
    private var dreamView: DreamStageView? = null
    private var lyricsJob: Job? = null
    private var cachedLrcTitle: String = ""
    @Volatile
    private var cachedLrcLines: List<LrcLine> = emptyList()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false

        val stage = DreamStageView(this)
        dreamView = stage
        setContentView(stage)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        dreamScope = scope

        val app = applicationContext as? BluetoothHeadsetAssistantApp
        val ws = app?.settingsRepository?.visualizerConfig?.value
        val capSize = ws?.visualizerCaptureSize ?: 0
        val srOverride = ws?.visualizerSampleRateOverrideHz ?: 0
        SharedVisualizerHub.configure(capSize, srOverride)

        val hasRecPerm = PermissionHelper.hasRecordAudioPermission(this)
        if (hasRecPerm || PlaybackCaptureEngine.state.value.isActive) {
            SharedVisualizerHub.acquire(this, "dream")
        }

        lyricsJob = scope.launch {
            while (isActive) {
                val lan = LanAudioStreamEngine.latestReceived.value
                    ?.takeIf { (android.os.SystemClock.elapsedRealtime() - it.receivedElapsedMs) <= 2000L }
                val np = MediaSessionRepository.state.value
                val qTitle = lan?.title?.takeIf { it.isNotBlank() } ?: np.title
                val qArtist = if (lan?.title?.isNotBlank() == true) lan.artist else np.artist
                val qAlbum = if (lan?.title?.isNotBlank() == true) "" else np.album
                val qDur = if (lan?.title?.isNotBlank() == true) lan.durationMs else np.durationMs

                if (qTitle.isNotBlank() && qTitle != cachedLrcTitle) {
                    cachedLrcTitle = qTitle
                    cachedLrcLines = LyricsEngine.fetchSyncedLyrics(
                        title = qTitle,
                        artist = qArtist,
                        album = qAlbum,
                        durationMs = qDur
                    )
                } else if (qTitle.isBlank()) {
                    cachedLrcTitle = ""
                    cachedLrcLines = emptyList()
                }
                delay(500L)
            }
        }
        dreamView?.startLoop()
    }

    override fun onDreamingStopped() {
        dreamView?.stopLoop()
        lyricsJob?.cancel()
        lyricsJob = null
        dreamScope?.cancel()
        dreamScope = null
        SharedVisualizerHub.release("dream")
        super.onDreamingStopped()
    }

    private inner class DreamStageView(context: Context) : View(context), Choreographer.FrameCallback {
        private var running = false
        private val smoothBars = FloatArray(48) { 0.04f }
        private val caps = FloatArray(48) { 0.05f }
        private val specHistory = ArrayDeque<List<Float>>()
        private val envHistory = ArrayDeque<Float>()
        private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        private val dateFormat = SimpleDateFormat("MM月dd日 EEEE", Locale.CHINA)
        private var demoPhase = 0f
        private var lastFrameNs = 0L

        private val bgPaint = Paint().apply { color = Color.parseColor("#04060A") }
        private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#AA090D16") }
        private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
        }
        private val lyricCurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            isFakeBoldText = true
        }
        private val lyricNextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
        }
        private val codecPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7DD3FC")
            typeface = Typeface.MONOSPACE
        }

        fun startLoop() {
            if (running) return
            running = true
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }

        fun stopLoop() {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (lastFrameNs == 0L || (frameTimeNanos - lastFrameNs) >= 16_000_000L) {
                lastFrameNs = frameTimeNanos
                invalidate()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val ws = app?.settingsRepository?.visualizerConfig?.value
            val snap = app?.bluetoothRepository?.snapshot?.value ?: com.bha.assistant.data.model.BluetoothAudioSnapshot()
            val mod = ws?.modules?.firstOrNull()

            val lanRecv = LanAudioStreamEngine.latestReceived.value
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            val freshLan = lanRecv?.takeIf { (nowElapsed - it.receivedElapsedMs) <= 1500L }
            val lanFresh = freshLan != null
            val hwFrame = freshLan?.frame ?: SharedVisualizerHub.readFrame(context, "dream", maxAgeMs = 16L)
            val liveFrame = hwFrame?.takeUnless { it.isSilent }
            val frame = liveFrame ?: run {
                demoPhase += 0.025f
                AudioSpectrumMonitor.generateDemoFrame(demoPhase, waveformCount = 96)
            }

            val bars48 = AudioSpectrumMonitor.resampleBars(frame.fftBars128, 48)
            for (i in 0 until 48) {
                val target = bars48[i]
                val a = if (target > smoothBars[i]) 0.42f else 0.16f
                smoothBars[i] = smoothBars[i] * (1f - a) + target * a
                caps[i] = maxOf(smoothBars[i], (caps[i] - 0.006f).coerceAtLeast(0f))
            }
            val barList = smoothBars.toList()
            specHistory.addLast(barList)
            if (specHistory.size > 120) specHistory.removeFirst()
            envHistory.addLast(frame.peakLevel)
            if (envHistory.size > 90) envHistory.removeFirst()

            val renderType = mod?.type ?: VisualizerWidgetType.MUSIC_FOUNTAIN
            val palette = mod?.palette ?: VisualizerPalette.AURORA_ICE
            val instCfg = WidgetVisualizerInstanceConfig(
                style = ws?.desktopWidgetStyle ?: com.bha.assistant.data.model.WidgetVisualizerStyle.MUSIC_FOUNTAIN,
                palette = palette,
                minimalMode = true,
                opacityPercent = 100,
                barCount = mod?.barCount?.coerceIn(16, 96) ?: 48,
                gainMultiplier = mod?.gainMultiplier ?: 1.0f
            )

            val renderW = (w / 2).coerceIn(320, 640)
            val renderH = (h / 2).coerceIn(180, 380)
            val bmp = WidgetVisualizerRenderer.render(
                type = renderType,
                palette = palette,
                bars24 = barList,
                peakCaps24 = caps.toList(),
                waveform = frame.waveform,
                spectrogramHistory = specHistory.toList(),
                envelopeHistory = envHistory.toList(),
                rmsLevel = frame.rmsLevel,
                peakLevel = frame.peakLevel,
                peakDbfs = frame.peakDbfs,
                snapshot = snap,
                isLive = liveFrame != null || lanFresh,
                widthPx = renderW,
                heightPx = renderH,
                bgOpacityPercent = 100,
                instanceConfig = instCfg
            )
            canvas.drawBitmap(bmp, null, android.graphics.Rect(0, 0, w, h), null)
            bmp.recycle()

            // OLED 防烧屏像素微移：每 24 秒偏移一次
            val nowMs = System.currentTimeMillis()
            val phase = ((nowMs / 24_000L) % 8L).toInt()
            val shiftX = ((phase % 4) - 1.5f) * 6f
            val shiftY = ((phase / 4) - 0.5f) * 8f

            val baseScale = (minOf(w, h) / 720f).coerceIn(0.65f, 1.55f)
            clockPaint.textSize = 44f * baseScale
            subPaint.textSize = 16f * baseScale
            codecPaint.textSize = 14f * baseScale
            lyricCurPaint.textSize = 22f * baseScale
            lyricNextPaint.textSize = 15f * baseScale

            // 右下角时钟卡片
            val timeStr = timeFormat.format(Date(nowMs))
            val dateStr = dateFormat.format(Date(nowMs))
            val pad = 24f * baseScale
            val clockW = clockPaint.measureText(timeStr) + 36f * baseScale
            val clockH = 88f * baseScale
            val rightX = w - pad + shiftX
            val bottomY = h - pad + shiftY
            canvas.drawRoundRect(
                rightX - clockW,
                bottomY - clockH,
                rightX,
                bottomY,
                18f * baseScale,
                18f * baseScale,
                cardPaint
            )
            clockPaint.textAlign = Paint.Align.RIGHT
            subPaint.textAlign = Paint.Align.RIGHT
            codecPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(timeStr, rightX - 18f * baseScale, bottomY - 38f * baseScale, clockPaint)
            canvas.drawText(dateStr, rightX - 18f * baseScale, bottomY - 14f * baseScale, subPaint)
            snap.activeCodec?.let { c ->
                val txt = "${c.codecName} · ${com.bha.assistant.bluetooth.CodecTranslator.sampleRateShortName(c.sampleRate)}"
                canvas.drawText(txt, rightX - 18f * baseScale, bottomY - clockH + 18f * baseScale, codecPaint)
            }

            // 左下角歌名与动态歌词
            val np = MediaSessionRepository.state.value
            val curTitle = lanRecv?.title?.takeIf { lanFresh && it.isNotBlank() } ?: np.title
            val curArtist = lanRecv?.artist?.takeIf { lanFresh } ?: np.artist
            if (curTitle.isNotBlank()) {
                val leftX = pad + shiftX
                val lrc = cachedLrcLines
                val mediaPosMs = if (lanFresh && freshLan?.title?.isNotBlank() == true) {
                    freshLan.positionMs + (nowElapsed - freshLan.receivedElapsedMs).coerceAtLeast(0L)
                } else {
                    np.estimatedPositionMs()
                }
                val lrcIdx = if (lrc.isNotEmpty()) {
                    LyricsEngine.findActiveLineIndex(lrc, mediaPosMs)
                } else -1
                if (lrcIdx in lrc.indices) {
                    val line1 = lrc[lrcIdx].text
                    val line2 = lrc.getOrNull(lrcIdx + 1)?.text.orEmpty()
                    canvas.drawText(line1, leftX, bottomY - 60f * baseScale, lyricCurPaint)
                    if (line2.isNotBlank()) {
                        canvas.drawText(line2, leftX, bottomY - 38f * baseScale, lyricNextPaint)
                    }
                }
                val titleLabel = if (curArtist.isNotBlank()) "♪ $curTitle · $curArtist" else "♪ $curTitle"
                canvas.drawText(titleLabel, leftX, bottomY - 12f * baseScale, subPaint)
            }
        }
    }
}

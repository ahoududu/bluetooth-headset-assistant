package com.bha.assistant.service

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.PlaybackCaptureEngine
import com.bha.assistant.audio.SharedVisualizerHub
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
import com.bha.assistant.sync.LanAudioStreamEngine
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.WidgetVisualizerRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Android 系统级音乐动态壁纸（WallpaperService）：
 * - 让手机与平板主桌面背景直接化为 60 FPS 实时音频可视化舞台（跟随 `wallpaperStyle` / `wallpaperPalette` 与专辑封面取色）；
 * - 可见且有音频活跃时以高刷动态渲染，桌面息屏或静音时自动停帧仅保留极简暗底以省电。
 */
class VisualizerWallpaperService : WallpaperService() {

    companion object {
        fun openLiveWallpaperPicker(context: Context): Boolean {
            val component = ComponentName(context, VisualizerWallpaperService::class.java)
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, component)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return true
            val fallback = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching { context.startActivity(fallback) }.isSuccess
        }
    }

    override fun onCreateEngine(): Engine = VisualizerWallpaperEngine()

    inner class VisualizerWallpaperEngine : Engine() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val mainHandler = Handler(Looper.getMainLooper())
        private val smoothBars = FloatArray(48) { 0.04f }
        private val caps = FloatArray(48) { 0.05f }
        private val specHistory = ArrayDeque<List<Float>>()
        private val envHistory = ArrayDeque<Float>()
        private val dimPaint = Paint()
        private var visible = false
        private var acquired = false
        private var surfaceW = 0
        private var surfaceH = 0
        private var idleBreathPhase = 0f

        private val drawRunnable = object : Runnable {
            override fun run() {
                if (!visible) return
                val delayMs = drawNextFrame()
                mainHandler.postDelayed(this, delayMs)
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            if (visible) {
                val hasPerm = PermissionHelper.hasRecordAudioPermission(this@VisualizerWallpaperService)
                if ((hasPerm || PlaybackCaptureEngine.state.value.isActive) && !acquired) {
                    val app = applicationContext as? BluetoothHeadsetAssistantApp
                    val ws = app?.settingsRepository?.visualizerConfig?.value
                    SharedVisualizerHub.configure(
                        ws?.visualizerCaptureSize ?: 0,
                        ws?.visualizerSampleRateOverrideHz ?: 0
                    )
                    SharedVisualizerHub.acquire(this@VisualizerWallpaperService, "wallpaper")
                    acquired = true
                }
                mainHandler.removeCallbacks(drawRunnable)
                mainHandler.post(drawRunnable)
            } else {
                mainHandler.removeCallbacks(drawRunnable)
                SharedVisualizerHub.release("wallpaper")
                acquired = false
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceW = width
            surfaceH = height
            if (visible) {
                drawNextFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            mainHandler.removeCallbacks(drawRunnable)
            SharedVisualizerHub.release("wallpaper")
            acquired = false
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            visible = false
            mainHandler.removeCallbacks(drawRunnable)
            SharedVisualizerHub.release("wallpaper")
            acquired = false
            scope.cancel()
            super.onDestroy()
        }

        private fun drawNextFrame(): Long {
            val holder = surfaceHolder
            if (surfaceW <= 0 || surfaceH <= 0) return 100L
            val app = applicationContext as? BluetoothHeadsetAssistantApp
            val ws = app?.settingsRepository?.visualizerConfig?.value
            val snap = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
            val nowPlaying = MediaSessionRepository.state.value

            val lanRecv = LanAudioStreamEngine.latestReceived.value
            val nowElapsed = SystemClock.elapsedRealtime()
            val freshLan = lanRecv?.takeIf { (nowElapsed - it.receivedElapsedMs) <= 1500L }
            val hwFrame = freshLan?.frame ?: SharedVisualizerHub.readFrame(this@VisualizerWallpaperService, "wallpaper", maxAgeMs = 16L)
            val liveFrame = hwFrame?.takeUnless { it.isSilent }
            val isLive = liveFrame != null
            val frame = liveFrame ?: run {
                idleBreathPhase += 0.015f
                AudioSpectrumMonitor.generateDemoFrame(idleBreathPhase, waveformCount = 96).let { f ->
                    // 静音待机大幅压暗能量，避免桌面图标下杂乱闪烁
                    f.copy(
                        fftBars128 = f.fftBars128.map { it * 0.28f },
                        waveform = f.waveform.map { it * 0.28f },
                        rmsLevel = f.rmsLevel * 0.28f,
                        peakLevel = f.peakLevel * 0.28f,
                        isSilent = true
                    )
                }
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

            val renderStyle = ws?.wallpaperStyle ?: com.bha.assistant.data.model.WidgetVisualizerStyle.MUSIC_FOUNTAIN
            val palette = ws?.wallpaperPalette ?: VisualizerPalette.RAINBOW_PRISM
            val dimPercent = (ws?.wallpaperDimPercent ?: 78).coerceIn(15, 100)
            val instCfg = WidgetVisualizerInstanceConfig(
                style = renderStyle,
                palette = palette,
                minimalMode = true,
                opacityPercent = 100,
                barCount = 56,
                gainMultiplier = if (isLive) 1.15f else 0.7f,
                glowIntensity = 0.75f,
                showNowPlayingOverlay = false
            )

            val aspect = (surfaceW.toFloat() / surfaceH.toFloat()).coerceIn(0.4f, 2.5f)
            val renderW = if (aspect >= 1f) 640 else 440
            val renderH = (renderW / aspect).toInt().coerceIn(240, 880)

            val bmp = WidgetVisualizerRenderer.render(
                type = renderStyle.toWidgetType(),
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
                isLive = isLive,
                widthPx = renderW,
                heightPx = renderH,
                bgOpacityPercent = 100,
                instanceConfig = instCfg,
                nowPlaying = nowPlaying
            )

            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(bmp, null, Rect(0, 0, surfaceW, surfaceH), null)
                    // 桌面壁纸护眼压暗蒙层（保护桌面文字与图标可读性）
                    val maskAlpha = ((100 - dimPercent) * 2.1f).toInt().coerceIn(0, 210)
                    if (maskAlpha > 0) {
                        dimPaint.color = Color.argb(maskAlpha, 4, 6, 12)
                        canvas.drawRect(0f, 0f, surfaceW.toFloat(), surfaceH.toFloat(), dimPaint)
                    }
                }
            } finally {
                if (canvas != null) {
                    runCatching { holder.unlockCanvasAndPost(canvas) }
                }
                bmp.recycle()
            }

            return if (isLive) {
                ws?.effectiveStudioIntervalMs()?.coerceIn(16L, 33L) ?: 16L
            } else {
                250L
            }
        }
    }
}

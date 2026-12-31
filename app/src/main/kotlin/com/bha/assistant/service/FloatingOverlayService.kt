package com.bha.assistant.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.PlaybackCaptureEngine
import com.bha.assistant.audio.SharedVisualizerHub
import com.bha.assistant.sync.LanAudioStreamEngine
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 全局悬浮迷你歌词 + 实时频谱胶囊服务（需用户授予悬浮窗权限）：
 * - 切到任何其他 App 时在屏幕角落显示可自由拖动的精巧频谱条 + 歌名/当前句 LRC 歌词；
 * - 以后台合规前台服务模式运行，避免被后台限制拦截并保证状态与 Tile/Settings 同步。
 */
class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_CLOSE = "com.bha.assistant.ACTION_CLOSE_FLOATING_OVERLAY"
        private const val CHANNEL_ID = "floating_overlay_spectrum"
        private const val NOTIFICATION_ID = 2042

        fun canDrawOverlays(context: Context): Boolean =
            Settings.canDrawOverlays(context)

        fun openOverlaySettings(context: Context) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }

        fun start(context: Context): Boolean {
            if (!canDrawOverlays(context)) return false
            val intent = Intent(context, FloatingOverlayService::class.java)
            return runCatching {
                context.startForegroundService(intent)
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FloatingOverlayService::class.java)) }
        }
    }

    private var windowManager: WindowManager? = null
    private var overlayView: FloatingMiniSpectrumView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var serviceScope: CoroutineScope? = null
    private var lyricsJob: Job? = null
    private var cachedTitle = ""
    @Volatile
    private var cachedLyrics: List<LrcLine> = emptyList()

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val fgsStarted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }
            true
        }.getOrDefault(false)
        if (!fgsStarted || !canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WindowManager::class.java)
        val density = resources.displayMetrics.density
        val widthPx = (268 * density).toInt()
        val heightPx = (56 * density).toInt()

        val typeFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (24 * density).toInt()
            y = (120 * density).toInt()
        }
        layoutParams = params

        val view = FloatingMiniSpectrumView(this)
        overlayView = view

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = lp.x
                    initialY = lp.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(dx) > 6 || kotlin.math.abs(dy) > 6) {
                        moved = true
                    }
                    lp.x = initialX + dx
                    lp.y = initialY + dy
                    runCatching { windowManager?.updateViewLayout(view, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        // 点击右侧关闭区则使用 Application 作用域异步写回开关后再停服，防止被 onDestroy 取消
                        if (event.x >= view.width * 0.85f) {
                            val app = applicationContext as? BluetoothHeadsetAssistantApp
                            if (app != null) {
                                app.appScope.launch(Dispatchers.IO) {
                                    app.settingsRepository.updateGlobalSettings {
                                        it.copy(floatingOverlayEnabled = false)
                                    }
                                    kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                                        stopSelf()
                                    }
                                }
                            } else {
                                stopSelf()
                            }
                        } else {
                            // 其余区域点击打开主界面频谱工作台
                            runCatching {
                                startActivity(
                                    Intent(this, com.bha.assistant.MainActivity::class.java)
                                        .setAction("com.bha.assistant.SHORTCUT_VISUALIZER")
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                )
                            }
                        }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching { windowManager?.addView(view, params) }
            .onFailure {
                stopSelf()
                return
            }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope
        if (PermissionHelper.hasRecordAudioPermission(this) || PlaybackCaptureEngine.state.value.isActive) {
            SharedVisualizerHub.acquire(this, "floating_overlay")
        }
        lyricsJob = scope.launch {
            while (isActive) {
                val np = MediaSessionRepository.state.value
                if (np.isActive && np.title.isNotBlank() && np.title != cachedTitle) {
                    cachedTitle = np.title
                    cachedLyrics = LyricsEngine.fetchSyncedLyrics(
                        title = np.title,
                        artist = np.artist,
                        album = np.album,
                        durationMs = np.durationMs
                    )
                } else if (!np.isActive) {
                    cachedTitle = ""
                    cachedLyrics = emptyList()
                }
                delay(700L)
            }
        }
        view.startLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        overlayView?.stopLoop()
        overlayView?.let { v -> runCatching { windowManager?.removeView(v) } }
        overlayView = null
        lyricsJob?.cancel()
        lyricsJob = null
        serviceScope?.cancel()
        serviceScope = null
        SharedVisualizerHub.release("floating_overlay")
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "悬浮歌词频谱胶囊",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this,
            241,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val closePi = PendingIntent.getService(
            this,
            242,
            Intent(this, FloatingOverlayService::class.java).setAction(ACTION_CLOSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("悬浮歌词频谱胶囊运行中")
            .setContentText("点击关闭胶囊或回到工作台")
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "关闭胶囊", closePi).build())
            .build()
    }

    private inner class FloatingMiniSpectrumView(context: Context) : View(context), Choreographer.FrameCallback {
        private var running = false
        private val bars16 = FloatArray(16) { 0.08f }
        private var demoT = 0f
        private var lastNs = 0L

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDE0B111C.toInt() }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x5538BDF8
            strokeWidth = 2f
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF38BDF8.toInt() }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            isFakeBoldText = true
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCBD5E1.toInt() }
        private val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            textAlign = Paint.Align.CENTER
        }

        fun startLoop() {
            if (running) return
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        }

        fun stopLoop() {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (lastNs == 0L || (frameTimeNanos - lastNs) >= 33_000_000L) {
                lastNs = frameTimeNanos
                invalidate()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val density = resources.displayMetrics.density
            val rad = 16f * density

            canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, rad, rad, bgPaint)
            canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, rad, rad, borderPaint)

            val lanRecv = LanAudioStreamEngine.latestReceived.value
            val nowElapsed = SystemClock.elapsedRealtime()
            val freshLan = lanRecv?.takeIf { (nowElapsed - it.receivedElapsedMs) <= 1500L }
            val frame = freshLan?.frame ?: SharedVisualizerHub.readFrame(context, "floating_overlay", maxAgeMs = 45L)
            val resampled = if (frame != null && !frame.isSilent) {
                AudioSpectrumMonitor.resampleBars(frame.fftBars48, 16)
            } else {
                demoT += 0.08f
                List(16) { idx ->
                    (0.16f + 0.28f * kotlin.math.abs(kotlin.math.sin((demoT + idx * 0.4f).toDouble())).toFloat())
                }
            }
            for (i in 0 until 16) {
                val target = resampled[i].coerceIn(0.05f, 1f)
                bars16[i] = bars16[i] * 0.58f + target * 0.42f
            }

            // 左侧 16 根迷你频谱条
            val pad = 10f * density
            val specW = 72f * density
            val stepW = specW / 16f
            val maxBarH = h - pad * 1.4f
            val baseY = h - pad * 0.7f
            val palTrace = MediaSessionRepository.state.value.albumPalette?.traceArgb ?: 0xFF38BDF8.toInt()
            barPaint.color = palTrace
            for (i in 0 until 16) {
                val bx = pad + i * stepW
                val bh = (bars16[i] * maxBarH).coerceAtLeast(3f * density)
                canvas.drawRoundRect(
                    bx,
                    baseY - bh,
                    bx + (stepW * 0.68f).coerceAtLeast(2f),
                    baseY,
                    2f * density,
                    2f * density,
                    barPaint
                )
            }

            // 中间歌词或歌名
            val textX = pad + specW + 8f * density
            val textMaxW = (w * 0.84f - textX).coerceAtLeast(40f)
            val np = MediaSessionRepository.state.value
            val lrc = cachedLyrics
            val lrcLine = if (lrc.isNotEmpty()) {
                val idx = LyricsEngine.findActiveLineIndex(lrc, np.estimatedPositionMs())
                lrc.getOrNull(idx)?.text
            } else null

            val line1 = lrcLine ?: np.title.ifBlank { "蓝牙耳机助手 · 悬浮监听" }
            val line2 = if (lrcLine != null) np.title else np.artist.ifBlank { "拖动移动 · 点 × 关闭" }

            titlePaint.textSize = 12.5f * density
            subPaint.textSize = 10.5f * density
            val clipped1 = android.text.TextUtils.ellipsize(
                line1, android.text.TextPaint(titlePaint), textMaxW, android.text.TextUtils.TruncateAt.END
            ).toString()
            val clipped2 = android.text.TextUtils.ellipsize(
                line2, android.text.TextPaint(subPaint), textMaxW, android.text.TextUtils.TruncateAt.END
            ).toString()

            canvas.drawText(clipped1, textX, h * 0.45f, titlePaint)
            canvas.drawText(clipped2, textX, h * 0.78f, subPaint)

            // 右侧关闭符号
            closePaint.textSize = 15f * density
            canvas.drawText("×", w * 0.92f, h * 0.62f, closePaint)
        }
    }
}

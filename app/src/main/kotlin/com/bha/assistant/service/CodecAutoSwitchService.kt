package com.bha.assistant.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.audio.SharedVisualizerHub
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.util.AppUsageMonitor
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.AudioVisualizerWidgetProvider
import com.bha.assistant.widget.CompositeHubWidgetProvider
import com.bha.assistant.widget.HeadsetStatusWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * connectedDevice 类型前台服务：
 * 1. 保活蓝牙连接广播监听与 A2DP ProfileProxy，实现耳机连接后自动更改编码参数；
 * 2. 在系统通知栏实时展示已连接耳机名称、电量、生效编码与比特率/采样率参数。
 */
class CodecAutoSwitchService : LifecycleService() {

    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var lastLiveFrame: AudioVisualFrame? = null

    @Volatile
    private var startupAborted = false

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannels()

        val app = application as BluetoothHeadsetAssistantApp
        val repo = app.bluetoothRepository

        try {
            startForeground(NOTIFICATION_ID, buildStatusNotification(repo.snapshot.value))
        } catch (e: Exception) {
            startupAborted = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                showRecoveryAlertNotification(this)
            }
            stopSelf()
            return
        }

        if (!PermissionHelper.hasBluetoothPermission(this)) {
            startupAborted = true
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        repo.initializeIfPermitted()

        val powerManager = getSystemService(PowerManager::class.java)
        val audioManager = getSystemService(AudioManager::class.java)

        lifecycleScope.launch {
            repo.snapshot.collect { snap ->
                notificationManager.notify(NOTIFICATION_ID, buildStatusNotification(snap))
                withContext(Dispatchers.IO) {
                    HeadsetStatusWidgetProvider.updateAll(this@CodecAutoSwitchService, snap)
                    CompositeHubWidgetProvider.updateAll(this@CodecAutoSwitchService, snapshot = snap)
                    if (AudioVisualizerWidgetProvider.hasWidgets(this@CodecAutoSwitchService)) {
                        val isPlayingLive = snap.hasRecordAudioPermission &&
                            audioManager?.isMusicActive == true &&
                            powerManager?.isInteractive != false
                        AudioVisualizerWidgetProvider.updateAll(
                            context = this@CodecAutoSwitchService,
                            snapshot = snap,
                            frame = null,
                            forceFull = true,
                            preserveLiveOnNull = isPlayingLive
                        )
                    }
                }
            }
        }

        lifecycleScope.launch {
            repo.autoSwitchApplied.collect { (deviceName, codecName) ->
                if (app.settingsRepository.globalSettings.value.showSwitchNotification) {
                    Toast.makeText(
                        this@CodecAutoSwitchService,
                        "$deviceName 已自动切换为 $codecName",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        // 低频状态轮询协程（1.5s）：音源采样率探测、前台应用识别与 60s 兜底电量刷新
        lifecycleScope.launch {
            var tick = 0
            while (isActive) {
                val settings = app.settingsRepository.globalSettings.value
                val isScreenOn = powerManager?.isInteractive != false
                val hasVizWidgets = AudioVisualizerWidgetProvider.hasWidgets(this@CodecAutoSwitchService)

                if (settings.adaptiveSamplingEnabled || (isScreenOn && hasVizWidgets)) {
                    repo.probeSourceSampleRateAndAdaptIfEnabled()
                }
                if (tick % 4 == 0) {
                    repo.evaluateSmartContextScenes(settings)
                    repo.recordPeriodicListeningMetrics(
                        isMusicActive = audioManager?.isMusicActive == true,
                        elapsedSec = 6.0f
                    )
                }

                if (isScreenOn &&
                    settings.appAutoSwitchEnabled &&
                    app.settingsRepository.appProfiles.value.isNotEmpty()
                ) {
                    val fgPkg = withContext(Dispatchers.IO) {
                        AppUsageMonitor.queryForegroundPackage(this@CodecAutoSwitchService)
                    }
                    if (!fgPkg.isNullOrBlank()) {
                        repo.onForegroundAppChanged(fgPkg)
                    }
                }

                if (tick % 40 == 0 && repo.snapshot.value.connectionState == ConnectionState.CONNECTED) {
                    repo.refreshCodecStatus()
                }
                tick++
                delay(1500L)
            }
        }

        // 高频桌面频谱渲染协程：复用 SharedVisualizerHub 单例会话，在亮屏且音乐播放时局部更新小组件
        // 若全局 session 0 持续静音且已获 DUMP 权限，自动探测并直连活跃音轨 sessionId（兼容外放 SPATIALIZER/DEEP_BUFFER）
        lifecycleScope.launch(Dispatchers.IO) {
            var wasStreaming = false
            var liveTick = 0
            var silentMs = 0L
            var lastSessionProbeAtMs = 0L
            val sessionCooldowns = HashMap<Int, Long>()
            try {
                while (isActive) {
                    val isScreenOn = powerManager?.isInteractive != false
                    val hasVizWidgets = AudioVisualizerWidgetProvider.hasWidgets(this@CodecAutoSwitchService)
                    val hasRecordPerm = PermissionHelper.hasRecordAudioPermission(this@CodecAutoSwitchService)
                    val isPlaying = audioManager?.isMusicActive == true

                    if (isScreenOn && hasVizWidgets && hasRecordPerm && isPlaying) {
                        val loopStartMs = android.os.SystemClock.elapsedRealtime()
                        val wsCfg = app.settingsRepository.visualizerConfig.value
                        SharedVisualizerHub.configure(
                            captureSize = wsCfg.visualizerCaptureSize,
                            sampleRateOverrideHz = wsCfg.visualizerSampleRateOverrideHz
                        )
                        val interval = wsCfg.effectiveWidgetIntervalMs()
                        val frame = SharedVisualizerHub.readFrame(
                            context = this@CodecAutoSwitchService,
                            owner = "widget_service",
                            maxAgeMs = (interval / 2L).coerceIn(2L, 16L)
                        )
                        if (frame != null) {
                            lastLiveFrame = frame
                            wasStreaming = true
                            val curSid = SharedVisualizerHub.getActiveSessionId()
                            if (frame.isSilent && !com.bha.assistant.audio.PlaybackCaptureEngine.isActive()) {
                                silentMs = (silentMs + interval).coerceAtMost(30_000L)
                                if (com.bha.assistant.bluetooth.AudioFlingerProbe.hasDumpPermission(this@CodecAutoSwitchService) &&
                                    silentMs >= (if (curSid > 0) 1500L else 800L) &&
                                    loopStartMs - lastSessionProbeAtMs >= 3000L
                                ) {
                                    lastSessionProbeAtMs = loopStartMs
                                    if (curSid > 0) sessionCooldowns[curSid] = loopStartMs + 15_000L
                                    val candidate = com.bha.assistant.bluetooth.AudioFlingerProbe
                                        .queryActiveAudibleSessions(this@CodecAutoSwitchService)
                                        .firstOrNull { s -> loopStartMs >= (sessionCooldowns[s.sessionId] ?: 0L) }
                                    if (candidate != null) {
                                        val ok = SharedVisualizerHub.trySwitchToSession(
                                            this@CodecAutoSwitchService,
                                            "widget_service",
                                            candidate.sessionId
                                        )
                                        if (ok) {
                                            silentMs = 0L
                                        } else {
                                            sessionCooldowns[candidate.sessionId] = loopStartMs + 15_000L
                                        }
                                    } else if (curSid > 0) {
                                        SharedVisualizerHub.switchToGlobalMix(this@CodecAutoSwitchService, "widget_service")
                                    }
                                }
                            } else {
                                silentMs = 0L
                            }
                            val fullStride = (2000L / interval).toInt().coerceIn(20, 120)
                            val forceFull = (liveTick % fullStride == 0)
                            liveTick++
                            AudioVisualizerWidgetProvider.updateAll(
                                context = this@CodecAutoSwitchService,
                                snapshot = repo.snapshot.value,
                                frame = frame,
                                forceFull = forceFull
                            )
                            val elapsed = android.os.SystemClock.elapsedRealtime() - loopStartMs
                            delay((interval - elapsed).coerceAtLeast(4L))
                        } else {
                            // 硬件 Visualizer(0) 创建/采集失败时主动退避 250ms，避免 120Hz 空转高频重绑
                            delay(250L)
                        }
                    } else {
                        silentMs = 0L
                        if (wasStreaming) {
                            wasStreaming = false
                            liveTick = 0
                            lastLiveFrame = null
                            SharedVisualizerHub.release("widget_service")
                            if (hasVizWidgets) {
                                AudioVisualizerWidgetProvider.updateAll(
                                    context = this@CodecAutoSwitchService,
                                    snapshot = repo.snapshot.value,
                                    frame = null,
                                    forceFull = true
                                )
                            }
                        } else {
                            SharedVisualizerHub.release("widget_service")
                        }
                        delay(if (isScreenOn && hasVizWidgets) 320L else 1200L)
                    }
                }
            } finally {
                SharedVisualizerHub.release("widget_service")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (startupAborted) {
            stopSelf()
            return START_NOT_STICKY
        }
        val app = application as BluetoothHeadsetAssistantApp
        if (intent == null) {
            lifecycleScope.launch {
                val settings = app.settingsRepository.getSettingsSnapshot()
                if (!settings.backgroundServiceEnabled) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            return START_STICKY
        }
        when (intent.action) {
            ACTION_STOP_SERVICE -> {
                lifecycleScope.launch {
                    app.settingsRepository.updateGlobalSettings { it.copy(backgroundServiceEnabled = false) }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_APPLY_RULE_NOW -> {
                lifecycleScope.launch {
                    val applied = app.bluetoothRepository.executeSavedRuleNow()
                    if (!applied) {
                        Toast.makeText(
                            this@CodecAutoSwitchService,
                            "当前设备未配置或未启用自动切换规则",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            ACTION_WIDGET_REFRESH -> {
                app.bluetoothRepository.refreshCodecStatus(notifyMessage = "已刷新编码状态")
                app.bluetoothRepository.probeSourceSampleRateAndAdaptIfEnabled()
            }
            ACTION_WIDGET_PRESET_HIRES -> {
                app.bluetoothRepository.applyQuickPreset(CodecQuickPreset.HI_RES)
            }
            ACTION_WIDGET_PRESET_LOW_LATENCY -> {
                app.bluetoothRepository.applyQuickPreset(CodecQuickPreset.LOW_LATENCY)
            }
            ACTION_WIDGET_SAFE_FALLBACK -> {
                app.bluetoothRepository.applyQuickPreset(CodecQuickPreset.SAFE_FALLBACK)
            }
            ACTION_WIDGET_CYCLE_VIZ_STYLE -> {
                val widgetId = intent.getIntExtra(
                    android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID,
                    android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
                )
                lifecycleScope.launch {
                    val styles = WidgetVisualizerStyle.entries
                    val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                        if (widgetId != android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
                            val base = cur.visualizerInstanceOrDefault(widgetId)
                            val nextIdx = (styles.indexOf(base.style) + 1) % styles.size
                            cur.copy(widgetVisualizerInstances = cur.widgetVisualizerInstances + (widgetId.toString() to base.copy(style = styles[nextIdx])))
                        } else {
                            val nextIdx = (styles.indexOf(cur.desktopWidgetStyle) + 1) % styles.size
                            cur.copy(desktopWidgetStyle = styles[nextIdx])
                        }
                    }
                    if (widgetId != android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
                        AudioVisualizerWidgetProvider.extendPureHudIfExpanded(this@CodecAutoSwitchService, widgetId)
                        AudioVisualizerWidgetProvider.refreshSingleWidget(this@CodecAutoSwitchService, widgetId, updatedCfg)
                    } else {
                        AudioVisualizerWidgetProvider.updateAll(
                            context = this@CodecAutoSwitchService,
                            snapshot = app.bluetoothRepository.snapshot.value,
                            frame = lastLiveFrame,
                            forceFull = true,
                            wsConfigOverride = updatedCfg
                        )
                    }
                }
            }
            ACTION_WIDGET_CYCLE_VIZ_PALETTE -> {
                val widgetId = intent.getIntExtra(
                    android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID,
                    android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
                )
                lifecycleScope.launch {
                    val palettes = VisualizerPalette.entries
                    val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                        if (widgetId != android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
                            val base = cur.visualizerInstanceOrDefault(widgetId)
                            val nextIdx = (palettes.indexOf(base.palette) + 1) % palettes.size
                            cur.copy(widgetVisualizerInstances = cur.widgetVisualizerInstances + (widgetId.toString() to base.copy(palette = palettes[nextIdx])))
                        } else {
                            val nextIdx = (palettes.indexOf(cur.desktopWidgetPalette) + 1) % palettes.size
                            cur.copy(desktopWidgetPalette = palettes[nextIdx])
                        }
                    }
                    if (widgetId != android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) {
                        AudioVisualizerWidgetProvider.extendPureHudIfExpanded(this@CodecAutoSwitchService, widgetId)
                        AudioVisualizerWidgetProvider.refreshSingleWidget(this@CodecAutoSwitchService, widgetId, updatedCfg)
                    } else {
                        AudioVisualizerWidgetProvider.updateAll(
                            context = this@CodecAutoSwitchService,
                            snapshot = app.bluetoothRepository.snapshot.value,
                            frame = lastLiveFrame,
                            forceFull = true,
                            wsConfigOverride = updatedCfg
                        )
                    }
                }
            }
            ACTION_WIDGET_CYCLE_REFRESH_MODE -> {
                lifecycleScope.launch {
                    val modes = WidgetRefreshMode.entries.sortedBy { it.hz }
                    val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                        val nextIdx = (modes.indexOfFirst { it == cur.desktopRefreshMode } + 1) % modes.size
                        val nextMode = modes[nextIdx]
                        cur.copy(
                            desktopRefreshMode = nextMode,
                            widgetCustomRefreshHz = nextMode.hz
                        )
                    }
                    Toast.makeText(
                        this@CodecAutoSwitchService,
                        "桌面频谱刷新率：${updatedCfg.desktopRefreshMode.label}",
                        Toast.LENGTH_SHORT
                    ).show()
                    AudioVisualizerWidgetProvider.updateAll(
                        context = this@CodecAutoSwitchService,
                        snapshot = app.bluetoothRepository.snapshot.value,
                        frame = lastLiveFrame,
                        forceFull = true,
                        wsConfigOverride = updatedCfg
                    )
                }
            }
            ACTION_WIDGET_VOL_DOWN, ACTION_WIDGET_VOL_UP -> {
                val am = getSystemService(AudioManager::class.java)
                val maxVol = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                val cur = am?.let { (it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / maxVol } ?: 50
                val delta = if (intent.action == ACTION_WIDGET_VOL_DOWN) -8 else 8
                app.bluetoothRepository.setMediaVolumePercent((cur + delta).coerceIn(0, 100))
            }
        }
        return START_STICKY
    }

    private fun ensureChannels() {
        val statusChannel = NotificationChannel(
            CHANNEL_ID_STATUS,
            getString(R.string.service_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        val alertChannel = NotificationChannel(
            CHANNEL_ID_ALERT,
            getString(R.string.service_alert_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        notificationManager.createNotificationChannel(statusChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    private fun buildStatusNotification(snapshot: BluetoothAudioSnapshot): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, CodecAutoSwitchService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID_STATUS)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止服务", stopIntent)

        when (snapshot.connectionState) {
            ConnectionState.CONNECTED -> {
                val dev = snapshot.device
                val batteryText = if (dev != null && dev.batteryLevel in 0..100) {
                    " • ${dev.batteryLevel}%"
                } else ""
                builder.setContentTitle("${dev?.name ?: "蓝牙耳机"}$batteryText")

                val codec = snapshot.activeCodec
                if (codec != null) {
                    val sr = CodecTranslator.sampleRateShortName(codec.sampleRate)
                    val bps = CodecTranslator.bitsPerSampleName(codec.bitsPerSample)
                    val ch = CodecTranslator.channelModeName(codec.channelMode)
                    val q = codec.qualityLabel?.let { " • $it" }.orEmpty()
                    builder.setContentText("${codec.codecName} • $sr • $bps • $ch$q")
                } else {
                    builder.setContentText("已连接，正在读取编解码器参数…")
                }

                val applyIntent = PendingIntent.getService(
                    this,
                    102,
                    Intent(this, CodecAutoSwitchService::class.java).setAction(ACTION_APPLY_RULE_NOW),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, "立即应用规则", applyIntent)
            }
            ConnectionState.PERMISSION_REQUIRED -> {
                builder.setContentTitle("需要蓝牙权限")
                builder.setContentText("点击打开应用授予附近设备连接权限")
            }
            ConnectionState.BLUETOOTH_OFF -> {
                builder.setContentTitle("蓝牙已关闭")
                builder.setContentText("等待开启蓝牙后自动接管设备编码")
            }
            ConnectionState.NO_DEVICE_CONNECTED -> {
                builder.setContentTitle("等待蓝牙耳机连接")
                builder.setContentText("耳机连接后将自动按规则切换编码参数")
            }
            ConnectionState.CONNECTING -> {
                builder.setContentTitle("正在初始化 A2DP 服务…")
                builder.setContentText("蓝牙耳机助手自动切换守护中")
            }
            ConnectionState.UNSUPPORTED -> {
                builder.setContentTitle("当前设备不支持接口读取")
                builder.setContentText("系统限制了编解码器状态接口")
            }
        }

        return builder.build()
    }

    companion object {
        const val CHANNEL_ID_STATUS = "codec_service_status"
        const val CHANNEL_ID_ALERT = "codec_service_alert"
        const val NOTIFICATION_ID = 1001
        const val ALERT_NOTIFICATION_ID = 1002
        const val ACTION_STOP_SERVICE = "com.bha.assistant.ACTION_STOP_SERVICE"
        const val ACTION_APPLY_RULE_NOW = "com.bha.assistant.ACTION_APPLY_RULE_NOW"
        const val ACTION_WIDGET_REFRESH = "com.bha.assistant.ACTION_WIDGET_REFRESH"
        const val ACTION_WIDGET_PRESET_HIRES = "com.bha.assistant.ACTION_WIDGET_PRESET_HIRES"
        const val ACTION_WIDGET_PRESET_LOW_LATENCY = "com.bha.assistant.ACTION_WIDGET_PRESET_LOW_LATENCY"
        const val ACTION_WIDGET_SAFE_FALLBACK = "com.bha.assistant.ACTION_WIDGET_SAFE_FALLBACK"
        const val ACTION_WIDGET_CYCLE_VIZ_STYLE = "com.bha.assistant.ACTION_WIDGET_CYCLE_VIZ_STYLE"
        const val ACTION_WIDGET_CYCLE_VIZ_PALETTE = "com.bha.assistant.ACTION_WIDGET_CYCLE_VIZ_PALETTE"
        const val ACTION_WIDGET_CYCLE_REFRESH_MODE = "com.bha.assistant.ACTION_WIDGET_CYCLE_REFRESH_MODE"
        const val ACTION_WIDGET_TOGGLE_PURE_HUD = "com.bha.assistant.ACTION_WIDGET_TOGGLE_PURE_HUD"
        const val ACTION_WIDGET_COLLAPSE_PURE_HUD = "com.bha.assistant.ACTION_WIDGET_COLLAPSE_PURE_HUD"
        const val ACTION_WIDGET_VOL_DOWN = "com.bha.assistant.ACTION_WIDGET_VOL_DOWN"
        const val ACTION_WIDGET_VOL_UP = "com.bha.assistant.ACTION_WIDGET_VOL_UP"
        const val ACTION_WIDGET_TOGGLE_EQ = "com.bha.assistant.ACTION_WIDGET_TOGGLE_EQ"
        const val ACTION_WIDGET_CYCLE_EQ_PRESET = "com.bha.assistant.ACTION_WIDGET_CYCLE_EQ_PRESET"
        const val ACTION_WIDGET_TOGGLE_AB_BYPASS = "com.bha.assistant.ACTION_WIDGET_TOGGLE_AB_BYPASS"
        const val ACTION_WIDGET_TOGGLE_BASS_BOOST = "com.bha.assistant.ACTION_WIDGET_TOGGLE_BASS_BOOST"
        const val ACTION_WIDGET_TOGGLE_ADAPTIVE_SAMPLING = "com.bha.assistant.ACTION_WIDGET_TOGGLE_ADAPTIVE_SAMPLING"
        const val ACTION_WIDGET_TOGGLE_EAR_PROTECTION = "com.bha.assistant.ACTION_WIDGET_TOGGLE_EAR_PROTECTION"
        const val ACTION_WIDGET_RESET_AUDIO_ROUTING = "com.bha.assistant.ACTION_WIDGET_RESET_AUDIO_ROUTING"
        const val ACTION_WIDGET_TOGGLE_PEQ = "com.bha.assistant.ACTION_WIDGET_TOGGLE_PEQ"
        const val ACTION_WIDGET_OPEN_CLOCK_SCREENSAVER = "com.bha.assistant.ACTION_WIDGET_OPEN_CLOCK_SCREENSAVER"
        const val ACTION_WIDGET_OPEN_LAN_REMOTE = "com.bha.assistant.ACTION_WIDGET_OPEN_LAN_REMOTE"

        fun start(context: Context) {
            if (!PermissionHelper.hasBluetoothPermission(context)) {
                showRecoveryAlertNotification(context)
                return
            }
            val intent = Intent(context, CodecAutoSwitchService::class.java)
            try {
                context.startForegroundService(intent)
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    showRecoveryAlertNotification(context)
                }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CodecAutoSwitchService::class.java))
        }

        @android.annotation.SuppressLint("MissingPermission")
        fun showRecoveryAlertNotification(context: Context) {
            if (!PermissionHelper.hasNotificationPermission(context)) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID_ALERT,
                    context.getString(R.string.service_alert_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            val pi = PendingIntent.getActivity(
                context,
                103,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID_ALERT)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("需要启动蓝牙耳机助手服务")
                .setContentText("系统限制后台启动前台服务，点击进入应用即可恢复自动切换")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(ALERT_NOTIFICATION_ID, notification)
        }
    }
}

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
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.util.AppUsageMonitor
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.AudioVisualizerWidgetProvider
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

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannels()

        val app = application as BluetoothHeadsetAssistantApp
        val repo = app.bluetoothRepository

        try {
            startForeground(NOTIFICATION_ID, buildStatusNotification(repo.snapshot.value))
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                showRecoveryAlertNotification(this)
            }
            stopSelf()
            return
        }

        if (PermissionHelper.hasBluetoothPermission(this)) {
            repo.initializeIfPermitted()
        }

        lifecycleScope.launch {
            repo.snapshot.collect { snap ->
                notificationManager.notify(NOTIFICATION_ID, buildStatusNotification(snap))
                HeadsetStatusWidgetProvider.updateAll(this@CodecAutoSwitchService, snap)
                if (!AudioVisualizerWidgetProvider.hasWidgets(this@CodecAutoSwitchService) ||
                    !snap.hasRecordAudioPermission ||
                    snap.sourceSampleRateHz == null
                ) {
                    AudioVisualizerWidgetProvider.updateAll(this@CodecAutoSwitchService, snap, null)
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

        val powerManager = getSystemService(PowerManager::class.java)
        val audioManager = getSystemService(AudioManager::class.java)

        // 每 60 秒兜底刷新电量与状态；亮屏期间按需探测音源采样率、前台应用规则及桌面频谱小组件
        lifecycleScope.launch {
            var tick = 0
            while (isActive) {
                val settings = app.settingsRepository.globalSettings.value
                val isScreenOn = powerManager?.isInteractive != false

                if (settings.adaptiveSamplingEnabled || AudioVisualizerWidgetProvider.hasWidgets(this@CodecAutoSwitchService)) {
                    repo.probeSourceSampleRateAndAdaptIfEnabled()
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

                if (isScreenOn &&
                    AudioVisualizerWidgetProvider.hasWidgets(this@CodecAutoSwitchService) &&
                    PermissionHelper.hasRecordAudioPermission(this@CodecAutoSwitchService) &&
                    audioManager?.isMusicActive == true
                ) {
                    val frame = withContext(Dispatchers.IO) {
                        AudioSpectrumMonitor.captureSingleFrame(this@CodecAutoSwitchService)
                    }
                    AudioVisualizerWidgetProvider.updateAll(
                        this@CodecAutoSwitchService,
                        repo.snapshot.value,
                        frame
                    )
                }

                if (tick % 40 == 0 && repo.snapshot.value.connectionState == ConnectionState.CONNECTED) {
                    repo.refreshCodecStatus()
                }
                tick++
                delay(1500L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val app = application as BluetoothHeadsetAssistantApp
        when (intent?.action) {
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
                lifecycleScope.launch {
                    val styles = WidgetVisualizerStyle.entries
                    app.settingsRepository.updateVisualizerConfig { cur ->
                        val nextIdx = (styles.indexOf(cur.desktopWidgetStyle) + 1) % styles.size
                        cur.copy(desktopWidgetStyle = styles[nextIdx])
                    }
                    AudioVisualizerWidgetProvider.updateAll(
                        this@CodecAutoSwitchService,
                        app.bluetoothRepository.snapshot.value,
                        null
                    )
                }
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

        fun start(context: Context) {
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

        fun showRecoveryAlertNotification(context: Context) {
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

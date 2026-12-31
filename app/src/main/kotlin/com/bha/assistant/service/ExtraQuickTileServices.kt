package com.bha.assistant.service

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.CompositeHubWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 系统下拉控制中心快捷磁贴 2：悬浮歌词频谱胶囊开关。
 */
class FloatingOverlayTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = application as BluetoothHeadsetAssistantApp
        collectJob?.cancel()
        collectJob = scope.launch {
            app.settingsRepository.globalSettings.collect { settings ->
                syncTile(settings.floatingOverlayEnabled)
            }
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        collectJob?.cancel()
        collectJob = null
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (!FloatingOverlayService.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = android.app.PendingIntent.getActivity(
                    this,
                    312,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }

        val app = application as BluetoothHeadsetAssistantApp
        scope.launch {
            val curEnabled = app.settingsRepository.getSettingsSnapshot().floatingOverlayEnabled
            val wantEnable = !curEnabled
            val finalState = if (wantEnable) {
                val started = FloatingOverlayService.start(this@FloatingOverlayTileService)
                started
            } else {
                FloatingOverlayService.stop(this@FloatingOverlayTileService)
                false
            }
            app.settingsRepository.updateGlobalSettings { cur ->
                cur.copy(floatingOverlayEnabled = finalState)
            }
            syncTile(finalState)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun syncTile(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (!FloatingOverlayService.canDrawOverlays(this)) {
            Tile.STATE_INACTIVE
        } else if (active) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        tile.label = "悬浮歌词频谱"
        tile.subtitle = when {
            !FloatingOverlayService.canDrawOverlays(this) -> "点按授权悬浮窗"
            active -> "桌面胶囊开启中"
            else -> "点击开启"
        }
        tile.updateTile()
    }
}

/**
 * 系统下拉控制中心快捷磁贴 3：A/B 原声盲听与 PEQ 旁路对比开关。
 */
class AbBypassQuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = application as BluetoothHeadsetAssistantApp
        collectJob?.cancel()
        collectJob = scope.launch {
            app.settingsRepository.audioFxSettings.collect { fx ->
                syncTile(fx.abBypassPreview, app.audioFxManager.activeEngineName.value)
            }
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        collectJob?.cancel()
        collectJob = null
    }

    override fun onClick() {
        super.onClick()
        val app = application as BluetoothHeadsetAssistantApp
        scope.launch {
            val updatedFx = app.settingsRepository.updateAudioFxSettings { cur ->
                cur.copy(abBypassPreview = !cur.abBypassPreview)
            }
            withContext(Dispatchers.IO) {
                app.audioFxManager.applySettings(updatedFx)
            }
            app.bluetoothRepository.syncAudioFxAndSpatializerState()
            CompositeHubWidgetProvider.updateAll(
                context = this@AbBypassQuickTileService,
                snapshot = app.bluetoothRepository.snapshot.value,
                audioFxOverride = updatedFx
            )
            syncTile(updatedFx.abBypassPreview, app.audioFxManager.activeEngineName.value)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun syncTile(bypassActive: Boolean, engineName: String) {
        val tile = qsTile ?: return
        tile.state = if (bypassActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (bypassActive) "A/B 原声直通" else "A/B 调音生效"
        tile.subtitle = if (bypassActive) "已旁路 EQ/PEQ" else engineName.take(18)
        tile.updateTile()
    }
}

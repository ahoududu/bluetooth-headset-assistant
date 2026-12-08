package com.bha.assistant.service

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 系统下拉控制中心快捷开关磁贴：
 * 展示当前蓝牙编码与采样率，点击优先应用当前设备保存的自动规则（无规则时在 Hi-Res 与安全 48kHz 间切换）。
 */
class CodecQuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var snapshotListenJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val app = application as BluetoothHeadsetAssistantApp
        val repo = app.bluetoothRepository
        if (PermissionHelper.hasBluetoothPermission(this)) {
            repo.initializeIfPermitted()
        }
        snapshotListenJob?.cancel()
        snapshotListenJob = scope.launch {
            repo.snapshot.collect { snap ->
                syncTileState(snap)
            }
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        snapshotListenJob?.cancel()
        snapshotListenJob = null
    }

    override fun onClick() {
        super.onClick()
        val app = application as BluetoothHeadsetAssistantApp
        val repo = app.bluetoothRepository

        if (!PermissionHelper.hasBluetoothPermission(this)) {
            openMainActivity()
            return
        }

        val snap = repo.snapshot.value
        if (snap.connectionState != ConnectionState.CONNECTED) {
            repo.initializeIfPermitted()
            openMainActivity()
            return
        }

        scope.launch {
            val appliedRule = repo.executeSavedRuleNow()
            if (!appliedRule) {
                val activeSr = snap.activeCodec?.sampleRate ?: 0
                val isAlreadyHiRes = CodecTranslator.isHiResSampleRate(activeSr)
                repo.applyQuickPreset(
                    if (isAlreadyHiRes) CodecQuickPreset.SAFE_FALLBACK else CodecQuickPreset.HI_RES
                )
            }
            delay(260L)
            syncTileState(repo.snapshot.value)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun syncTileState(snap: BluetoothAudioSnapshot) {
        val tile = qsTile ?: return
        val active = snap.activeCodec

        when {
            !PermissionHelper.hasBluetoothPermission(this) -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "蓝牙编码助手"
                tile.subtitle = "点击授予蓝牙权限"
            }
            snap.connectionState == ConnectionState.CONNECTED && active != null -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = active.codecName
                tile.subtitle = CodecTranslator.sampleRateShortName(active.sampleRate)
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "蓝牙编码助手"
                tile.subtitle = "未连接音频设备"
            }
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = android.app.PendingIntent.getActivity(
                this,
                301,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

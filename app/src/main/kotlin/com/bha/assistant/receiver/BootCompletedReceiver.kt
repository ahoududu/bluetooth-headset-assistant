package com.bha.assistant.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 设备重启或应用覆盖安装后自动恢复蓝牙编码后台守护服务。
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(4_000L) {
                    val settings = app.settingsRepository.getSettingsSnapshot()
                    if (settings.backgroundServiceEnabled && PermissionHelper.hasBluetoothPermission(context)) {
                        CodecAutoSwitchService.start(context)
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
            } finally {
                pendingResult.finish()
            }
        }
    }
}

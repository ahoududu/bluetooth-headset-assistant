package com.bha.assistant.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.CompositeHubWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 供 Tasker / MacroDroid / 小米自动连招等外部自动化工具触发的广播接收器（受全局开关保护）。
 */
class ExternalCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val app = context.applicationContext as? BluetoothHeadsetAssistantApp ?: return
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeout(5_000L) {
                    val settings = app.settingsRepository.getSettingsSnapshot()
                    if (!settings.externalControlEnabled) {
                        app.bluetoothRepository.recordExternalEvent("外部广播已拦截（开关未开启）：${action.substringAfterLast('.')}")
                        return@withTimeout
                    }

                    when (action) {
                        ACTION_APPLY_PRESET -> {
                            if (!PermissionHelper.hasBluetoothPermission(context)) return@withTimeout
                            val preset = parsePreset(intent.getStringExtra(EXTRA_PRESET)) ?: return@withTimeout
                            app.bluetoothRepository.awaitReadyForCommand(timeoutMs = 1800L)
                            val applied = app.bluetoothRepository.applyQuickPreset(preset, triggerSource = "外部广播")
                            if (applied) delay(320L)
                        }
                        ACTION_APPLY_DEVICE_RULE -> {
                            if (!PermissionHelper.hasBluetoothPermission(context)) return@withTimeout
                            app.bluetoothRepository.awaitReadyForCommand(timeoutMs = 1800L)
                            val targetMac = intent.getStringExtra(EXTRA_MAC)
                            if (!targetMac.isNullOrBlank()) {
                                val currentMac = app.bluetoothRepository.getActiveDevice()?.address
                                if (!currentMac.equals(targetMac, ignoreCase = true)) {
                                    app.bluetoothRepository.selectActiveDevice(targetMac)
                                    delay(150L)
                                }
                                val resolvedMac = app.bluetoothRepository.getActiveDevice()?.address
                                if (!resolvedMac.equals(targetMac, ignoreCase = true)) {
                                    app.bluetoothRepository.recordExternalEvent("外部广播跳过：指定耳机 ($targetMac) 未连接")
                                    return@withTimeout
                                }
                            }
                            val applied = app.bluetoothRepository.executeSavedRuleNow()
                            if (applied) {
                                val activeMac = app.bluetoothRepository.getActiveDevice()?.address
                                val rule = activeMac?.let { app.settingsRepository.findRuleByMac(it) }
                                delay(if (rule?.twoStepSwitch == true && !settings.backgroundServiceEnabled) 2500L else 320L)
                            }
                        }
                        ACTION_SET_EQ_PRESET -> {
                            val eqPreset = parseEqPreset(intent.getStringExtra(EXTRA_EQ_PRESET)) ?: return@withTimeout
                            val updatedFx = app.settingsRepository.updateAudioFxSettings { cur ->
                                cur.copy(
                                    eqEnabled = true,
                                    eqPreset = eqPreset,
                                    customBandsDb = if (eqPreset == EqPreset.CUSTOM) cur.customBandsDb else eqPreset.bandsDb,
                                    customBands10Db = if (eqPreset == EqPreset.CUSTOM) cur.customBands10Db else eqPreset.bands10Db,
                                    abBypassPreview = false,
                                    activeSavedProfileId = null
                                )
                            }
                            withContext(Dispatchers.IO) {
                                app.audioFxManager.applySettings(updatedFx)
                            }
                            app.bluetoothRepository.syncAudioFxAndSpatializerState()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                audioFxOverride = updatedFx
                            )
                            app.bluetoothRepository.recordExternalEvent("外部广播已应用 EQ：${eqPreset.label}")
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                app.bluetoothRepository.recordExternalEvent("外部广播执行失败: ${t.localizedMessage ?: "未知错误"}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_APPLY_PRESET = "com.bha.assistant.action.APPLY_PRESET"
        const val ACTION_APPLY_DEVICE_RULE = "com.bha.assistant.action.APPLY_DEVICE_RULE"
        const val ACTION_SET_EQ_PRESET = "com.bha.assistant.action.SET_EQ_PRESET"

        const val EXTRA_PRESET = "preset"
        const val EXTRA_MAC = "mac"
        const val EXTRA_EQ_PRESET = "eq_preset"

        private val SUPPORTED_ACTIONS = setOf(
            ACTION_APPLY_PRESET,
            ACTION_APPLY_DEVICE_RULE,
            ACTION_SET_EQ_PRESET
        )

        fun parsePreset(raw: String?): CodecQuickPreset? {
            val norm = raw?.trim()?.uppercase() ?: return null
            return CodecQuickPreset.entries.firstOrNull { it.name == norm }
        }

        fun parseEqPreset(raw: String?): EqPreset? {
            val norm = raw?.trim()?.uppercase() ?: return null
            return EqPreset.entries.firstOrNull { it.name == norm }
        }
    }
}

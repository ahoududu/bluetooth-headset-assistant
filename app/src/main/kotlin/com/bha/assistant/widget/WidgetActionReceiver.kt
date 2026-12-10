package com.bha.assistant.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.widget.Toast
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 响应桌面小组件按钮点击的安全广播接收器：
 * 1) 样式、配色、刷新率与音量调节等轻量操作直接异步完成，避免无蓝牙权限或关闭后台服务时触发 FGS 限制异常；
 * 2) 仅在具备权限且后台开关开启时确保守护服务运行。
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp ?: return
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeout(5_000L) {
                    when (action) {
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_PURE_HUD -> {
                            AudioVisualizerWidgetProvider.togglePureHud(context, widgetId)
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_COLLAPSE_PURE_HUD -> {
                            AudioVisualizerWidgetProvider.collapsePureHud(context, widgetId)
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_STYLE -> {
                            val styles = WidgetVisualizerStyle.entries
                            val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                val nextIdx = (styles.indexOf(cur.desktopWidgetStyle) + 1) % styles.size
                                cur.copy(desktopWidgetStyle = styles[nextIdx])
                            }
                            AudioVisualizerWidgetProvider.extendPureHudIfExpanded(context, widgetId)
                            AudioVisualizerWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                                forceFull = true,
                                wsConfigOverride = updatedCfg
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_PALETTE -> {
                            val palettes = VisualizerPalette.entries
                            val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                val nextIdx = (palettes.indexOf(cur.desktopWidgetPalette) + 1) % palettes.size
                                cur.copy(desktopWidgetPalette = palettes[nextIdx])
                            }
                            AudioVisualizerWidgetProvider.extendPureHudIfExpanded(context, widgetId)
                            AudioVisualizerWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                                forceFull = true,
                                wsConfigOverride = updatedCfg
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_CYCLE_REFRESH_MODE -> {
                            val modes = WidgetRefreshMode.entries.sortedBy { it.hz }
                            val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                val curIdx = modes.indexOfFirst { it == cur.desktopRefreshMode }
                                val nextMode = modes[(curIdx + 1) % modes.size]
                                cur.copy(
                                    desktopRefreshMode = nextMode,
                                    widgetCustomRefreshHz = nextMode.hz
                                )
                            }
                            Toast.makeText(
                                context,
                                "桌面频谱刷新率：${updatedCfg.desktopRefreshMode.label}",
                                Toast.LENGTH_SHORT
                            ).show()
                            AudioVisualizerWidgetProvider.extendPureHudIfExpanded(context, widgetId)
                            AudioVisualizerWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                                forceFull = true,
                                wsConfigOverride = updatedCfg
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_VOL_DOWN -> {
                            adjustStreamVolumeStep(context, app, stepPercentDelta = -8)
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_VOL_UP -> {
                            adjustStreamVolumeStep(context, app, stepPercentDelta = +8)
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_REFRESH,
                        CodecAutoSwitchService.ACTION_WIDGET_PRESET_HIRES,
                        CodecAutoSwitchService.ACTION_WIDGET_PRESET_LOW_LATENCY,
                        CodecAutoSwitchService.ACTION_WIDGET_SAFE_FALLBACK,
                        CodecAutoSwitchService.ACTION_APPLY_RULE_NOW -> {
                            if (!PermissionHelper.hasBluetoothPermission(context)) {
                                Toast.makeText(context, "请先授予蓝牙连接权限", Toast.LENGTH_SHORT).show()
                                runCatching {
                                    context.startActivity(
                                        Intent(context, MainActivity::class.java)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                                return@withTimeout
                            }
                            app.bluetoothRepository.awaitReadyForCommand(timeoutMs = 1500L)
                            when (action) {
                                CodecAutoSwitchService.ACTION_WIDGET_REFRESH -> {
                                    app.bluetoothRepository.refreshCodecStatus(notifyMessage = "已刷新编码状态")
                                    app.bluetoothRepository.probeSourceSampleRateAndAdaptIfEnabled()
                                }
                                CodecAutoSwitchService.ACTION_WIDGET_PRESET_HIRES -> {
                                    app.bluetoothRepository.applyQuickPreset(CodecQuickPreset.HI_RES)
                                }
                                CodecAutoSwitchService.ACTION_WIDGET_PRESET_LOW_LATENCY -> {
                                    app.bluetoothRepository.applyQuickPreset(CodecQuickPreset.LOW_LATENCY)
                                }
                                CodecAutoSwitchService.ACTION_WIDGET_SAFE_FALLBACK -> {
                                    app.bluetoothRepository.applyQuickPreset(CodecQuickPreset.SAFE_FALLBACK)
                                }
                                CodecAutoSwitchService.ACTION_APPLY_RULE_NOW -> {
                                    val applied = app.bluetoothRepository.executeSavedRuleNow()
                                    if (!applied) {
                                        Toast.makeText(
                                            context,
                                            "当前设备未配置或未启用自动切换规则",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                            if (app.settingsRepository.getSettingsSnapshot().backgroundServiceEnabled) {
                                CodecAutoSwitchService.start(context)
                            }
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun adjustStreamVolumeStep(
        context: Context,
        app: BluetoothHeadsetAssistantApp,
        stepPercentDelta: Int
    ) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curPercent = (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / maxVol
        val nextPercent = (curPercent + stepPercentDelta).coerceIn(0, 100)
        app.bluetoothRepository.setMediaVolumePercent(nextPercent)
        HeadsetStatusWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
    }
}

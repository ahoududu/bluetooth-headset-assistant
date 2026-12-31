package com.bha.assistant.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.widget.Toast
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.bluetooth.AudioFlingerProbe
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.data.model.EqPreset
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
                            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                var nextStyle = WidgetVisualizerStyle.SPECTRUM_PEAK
                                var nextIdx = 0
                                val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                    val baseInst = cur.visualizerInstanceOrDefault(widgetId)
                                    nextIdx = (styles.indexOf(baseInst.style) + 1) % styles.size
                                    nextStyle = styles[nextIdx]
                                    val nextInst = baseInst.copy(style = nextStyle)
                                    cur.copy(
                                        widgetVisualizerInstances = cur.widgetVisualizerInstances + (widgetId.toString() to nextInst)
                                    )
                                }
                                Toast.makeText(
                                    context,
                                    "样式 (${nextIdx + 1}/${styles.size})：${nextStyle.label}",
                                    Toast.LENGTH_SHORT
                                ).show()
                                AudioVisualizerWidgetProvider.extendPureHudIfExpanded(context, widgetId)
                                AudioVisualizerWidgetProvider.refreshSingleWidget(context, widgetId, updatedCfg)
                            } else {
                                val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                    val nextIdx = (styles.indexOf(cur.desktopWidgetStyle) + 1) % styles.size
                                    cur.copy(desktopWidgetStyle = styles[nextIdx])
                                }
                                AudioVisualizerWidgetProvider.updateAll(
                                    context = context,
                                    snapshot = app.bluetoothRepository.snapshot.value,
                                    frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                                    forceFull = true,
                                    wsConfigOverride = updatedCfg
                                )
                            }
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_CYCLE_VIZ_PALETTE -> {
                            val palettes = VisualizerPalette.entries
                            if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                var nextPal = VisualizerPalette.CYBER_CYAN
                                val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                    val baseInst = cur.visualizerInstanceOrDefault(widgetId)
                                    val nextIdx = (palettes.indexOf(baseInst.palette) + 1) % palettes.size
                                    nextPal = palettes[nextIdx]
                                    val nextInst = baseInst.copy(palette = nextPal)
                                    cur.copy(
                                        widgetVisualizerInstances = cur.widgetVisualizerInstances + (widgetId.toString() to nextInst)
                                    )
                                }
                                Toast.makeText(context, "配色：${nextPal.label}", Toast.LENGTH_SHORT).show()
                                AudioVisualizerWidgetProvider.extendPureHudIfExpanded(context, widgetId)
                                AudioVisualizerWidgetProvider.refreshSingleWidget(context, widgetId, updatedCfg)
                            } else {
                                val updatedCfg = app.settingsRepository.updateVisualizerConfig { cur ->
                                    val nextIdx = (palettes.indexOf(cur.desktopWidgetPalette) + 1) % palettes.size
                                    cur.copy(desktopWidgetPalette = palettes[nextIdx])
                                }
                                AudioVisualizerWidgetProvider.updateAll(
                                    context = context,
                                    snapshot = app.bluetoothRepository.snapshot.value,
                                    frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                                    forceFull = true,
                                    wsConfigOverride = updatedCfg
                                )
                            }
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
                            CompositeHubWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_VOL_UP -> {
                            adjustStreamVolumeStep(context, app, stepPercentDelta = +8)
                            CompositeHubWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_EQ -> {
                            val updated = app.settingsRepository.updateAudioFxSettings { cur ->
                                cur.copy(eqEnabled = !cur.eqEnabled, abBypassPreview = false)
                            }
                            app.audioFxManager.applySettings(updated)
                            app.bluetoothRepository.syncAudioFxAndSpatializerState()
                            Toast.makeText(
                                context,
                                if (updated.eqEnabled) "EQ 音效已开启 (${updated.eqPreset.label})" else "EQ 音效已关闭",
                                Toast.LENGTH_SHORT
                            ).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                audioFxOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_PEQ -> {
                            val recommended = com.bha.assistant.audio.PeqEngine
                                .findRecommendedPresetForDevice(app.bluetoothRepository.snapshot.value.device?.name)
                                ?: com.bha.assistant.audio.PeqEngine.BUILT_IN_HEADSET_PRESETS.first()
                            val updated = app.settingsRepository.updateAudioFxSettings { cur ->
                                val nextOn = !cur.peqEnabled
                                cur.copy(
                                    peqEnabled = nextOn,
                                    activePeqProfileId = cur.activePeqProfileId ?: recommended.id,
                                    abBypassPreview = false
                                )
                            }
                            app.audioFxManager.applySettings(updated)
                            app.bluetoothRepository.syncAudioFxAndSpatializerState()
                            Toast.makeText(
                                context,
                                if (updated.peqEnabled) "PEQ 曲线已开启" else "PEQ 曲线已关闭",
                                Toast.LENGTH_SHORT
                            ).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                audioFxOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_OPEN_CLOCK_SCREENSAVER -> {
                            runCatching {
                                context.startActivity(
                                    Intent(context, MainActivity::class.java)
                                        .setAction("com.bha.assistant.SHORTCUT_CLOCK_SCREENSAVER")
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                )
                            }
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_OPEN_LAN_REMOTE -> {
                            runCatching {
                                context.startActivity(
                                    Intent(context, MainActivity::class.java)
                                        .setAction("com.bha.assistant.SHORTCUT_LAN_REMOTE")
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                )
                            }
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_CYCLE_EQ_PRESET -> {
                            val presets = EqPreset.entries.filter { it != EqPreset.CUSTOM }
                            val updated = app.settingsRepository.updateAudioFxSettings { cur ->
                                val curIdx = presets.indexOf(cur.eqPreset)
                                val nextPreset = presets[(curIdx + 1) % presets.size]
                                cur.copy(
                                    eqEnabled = true,
                                    eqPreset = nextPreset,
                                    customBandsDb = nextPreset.bandsDb,
                                    customBands10Db = nextPreset.bands10Db,
                                    abBypassPreview = false,
                                    activeSavedProfileId = null
                                )
                            }
                            app.audioFxManager.applySettings(updated)
                            app.bluetoothRepository.syncAudioFxAndSpatializerState()
                            Toast.makeText(context, "EQ 预设：${updated.eqPreset.label}", Toast.LENGTH_SHORT).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                audioFxOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_AB_BYPASS -> {
                            val updated = app.settingsRepository.updateAudioFxSettings { cur ->
                                cur.copy(abBypassPreview = !cur.abBypassPreview)
                            }
                            app.audioFxManager.applySettings(updated)
                            app.bluetoothRepository.syncAudioFxAndSpatializerState()
                            Toast.makeText(
                                context,
                                if (updated.abBypassPreview) "已切换：A/B 原声直通对比" else "已恢复：AudioFX 调音处理",
                                Toast.LENGTH_SHORT
                            ).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                audioFxOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_BASS_BOOST -> {
                            val updated = app.settingsRepository.updateAudioFxSettings { cur ->
                                cur.copy(bassBoostEnabled = !cur.bassBoostEnabled, abBypassPreview = false)
                            }
                            app.audioFxManager.applySettings(updated)
                            app.bluetoothRepository.syncAudioFxAndSpatializerState()
                            Toast.makeText(
                                context,
                                if (updated.bassBoostEnabled) "重低音增强已开启" else "重低音增强已关闭",
                                Toast.LENGTH_SHORT
                            ).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                audioFxOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_ADAPTIVE_SAMPLING -> {
                            val updated = app.settingsRepository.updateGlobalSettings { cur ->
                                cur.copy(adaptiveSamplingEnabled = !cur.adaptiveSamplingEnabled)
                            }
                            val hasDump = AudioFlingerProbe.hasDumpPermission(context)
                            if (updated.adaptiveSamplingEnabled && hasDump) {
                                app.bluetoothRepository.probeSourceSampleRateAndAdaptIfEnabled()
                            }
                            val msg = when {
                                updated.adaptiveSamplingEnabled && !hasDump ->
                                    "已开启自适应，但本机未授 DUMP 权限（请在设置按指引 ADB 授权）"
                                updated.adaptiveSamplingEnabled -> "自适应音源采样率已开启"
                                else -> "自适应音源采样率已关闭"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                globalSettingsOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_EAR_PROTECTION -> {
                            val updated = app.settingsRepository.updateGlobalSettings { cur ->
                                cur.copy(earProtectionEnabled = !cur.earProtectionEnabled)
                            }
                            Toast.makeText(
                                context,
                                if (updated.earProtectionEnabled) "防炸耳保护已开启 (上限 ${updated.earProtectionMaxVolumePercent}%)" else "防炸耳保护已关闭",
                                Toast.LENGTH_SHORT
                            ).show()
                            CompositeHubWidgetProvider.updateAll(
                                context = context,
                                snapshot = app.bluetoothRepository.snapshot.value,
                                globalSettingsOverride = updated
                            )
                        }
                        CodecAutoSwitchService.ACTION_WIDGET_RESET_AUDIO_ROUTING -> {
                            if (!PermissionHelper.hasBluetoothPermission(context)) {
                                Toast.makeText(context, "请先授予蓝牙连接权限", Toast.LENGTH_SHORT).show()
                                return@withTimeout
                            }
                            app.bluetoothRepository.awaitReadyForCommand(timeoutMs = 1500L)
                            app.bluetoothRepository.resetAudioRoutingSafely()
                            kotlinx.coroutines.delay(450L)
                            HeadsetStatusWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
                            CompositeHubWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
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
                            kotlinx.coroutines.delay(250L)
                            HeadsetStatusWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
                            CompositeHubWidgetProvider.updateAll(context, app.bluetoothRepository.snapshot.value)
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

package com.bha.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.ui.theme.MonoMetricStyle
import com.bha.assistant.ui.theme.StatusConnectedAccent
import com.bha.assistant.ui.theme.StatusWarningAccent
import com.bha.assistant.util.PermissionHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: GlobalSettings,
    snapshot: BluetoothAudioSnapshot,
    associatedMacs: Set<String>,
    visualizerConfig: VisualizerWorkspaceConfig = VisualizerWorkspaceConfig(),
    resumeTick: Int = 0,
    onSetBackgroundService: (Boolean) -> Unit,
    onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
    onUpdateVisualizerRefresh: (WidgetRefreshMode?, StudioFpsMode?, Boolean?, Int?) -> Unit = { _, _, _, _ -> },
    onRequestNotificationPermission: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onResetAudioRoutingSafely: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val adbDumpCommand = "adb shell pm grant ${context.packageName} android.permission.DUMP"
    val hasNotificationPerm = remember(resumeTick) { PermissionHelper.hasNotificationPermission(context) }
    val hasBluetoothPerm = remember(resumeTick) { PermissionHelper.hasBluetoothPermission(context) }
    val hasRecordPerm = remember(resumeTick) { PermissionHelper.hasRecordAudioPermission(context) }
    val hasUsagePerm = remember(resumeTick) { PermissionHelper.hasUsageStatsPermission(context) }
    val auditTimeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    var isDraggingEarCap by remember { mutableStateOf(false) }
    var draftEarCap by remember { mutableFloatStateOf(settings.earProtectionMaxVolumePercent.toFloat()) }
    LaunchedEffect(settings.earProtectionMaxVolumePercent, isDraggingEarCap) {
        if (!isDraggingEarCap) {
            draftEarCap = settings.earProtectionMaxVolumePercent.toFloat()
        }
    }

    var isDraggingWidgetOpacity by remember { mutableStateOf(false) }
    var draftWidgetOpacity by remember { mutableFloatStateOf(visualizerConfig.desktopWidgetOpacityPercent.toFloat()) }
    LaunchedEffect(visualizerConfig.desktopWidgetOpacityPercent, isDraggingWidgetOpacity) {
        if (!isDraggingWidgetOpacity) {
            draftWidgetOpacity = visualizerConfig.desktopWidgetOpacityPercent.toFloat()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("后台自动化与服务", style = MaterialTheme.typography.titleMedium)

                SettingSwitchRow(
                    title = "后台常驻守护服务",
                    subtitle = "维持 connectedDevice 前台服务，确保耳机连接后即时触发编码切换并在通知栏展示状态",
                    checked = settings.backgroundServiceEnabled,
                    onCheckedChange = onSetBackgroundService
                )

                HorizontalDivider()

                SettingSwitchRow(
                    title = "耳机连接自动切换编码",
                    subtitle = "耳机 A2DP 连接稳定后，自动匹配并下发该设备绑定的规则",
                    checked = settings.autoSwitchEnabled,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(autoSwitchEnabled = v) } }
                )

                HorizontalDivider()

                SettingSwitchRow(
                    title = "按前台应用自动切换 (UsageStats)",
                    subtitle = "亮屏且已连接耳机时，切换至已配置应用自动应用对应编码预设",
                    checked = settings.appAutoSwitchEnabled,
                    helpTopic = CodecHelpTopics.appAutoSwitch,
                    onCheckedChange = { v ->
                        if (v && !settings.backgroundServiceEnabled) {
                            onShowMessage("提示：建议同时开启上方「后台常驻守护服务」以确保切应用实时生效")
                        }
                        onUpdateSettings { it.copy(appAutoSwitchEnabled = v) }
                    }
                )

                if (!hasUsagePerm) {
                    OutlinedButton(onClick = onOpenUsageAccessSettings) {
                        Text("前往授予使用情况访问权限")
                    }
                }

                HorizontalDivider()

                SettingSwitchRow(
                    title = "切换结果通知 / Toast 提示",
                    subtitle = "编码切换或自动切换完成后展示反馈消息",
                    checked = settings.showSwitchNotification,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showSwitchNotification = v) } }
                )

                if (!hasNotificationPerm) {
                    OutlinedButton(onClick = onRequestNotificationPermission) {
                        Text("授予通知权限 (Android 13+ 建议开启)")
                    }
                }
            }
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("兼容性与策略开关", style = MaterialTheme.typography.titleMedium)

                SettingSwitchRow(
                    title = "Alternative Method (非零参数回填)",
                    subtitle = "当仅调整单一参数时，自动以当前生效配置填充未指定的选项字段，避免部分 ROM 忽略值为 0 的默认字段",
                    checked = settings.useAlternativeMethod,
                    helpTopic = CodecHelpTopics.alternativeMethod,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(useAlternativeMethod = v) } }
                )

                HorizontalDivider()

                SettingSwitchRow(
                    title = "防止重复下发相同配置",
                    subtitle = "当前生效配置与目标完全一致时跳过下发，避免音频短暂断流",
                    checked = settings.preventDuplicateApply,
                    helpTopic = CodecHelpTopics.preventDuplicate,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(preventDuplicateApply = v) } }
                )

                HorizontalDivider()

                SettingSwitchRow(
                    title = "自适应音源采样率 (需 DUMP 权限)",
                    subtitle = "每 1.5 秒以有声播放音轨（S=A 且非 -inf）中的最高采样率对齐蓝牙输出以防 SRC；注意会覆盖手动或自动规则锁定的 192 kHz，如需固定采样率请关闭",
                    checked = settings.adaptiveSamplingEnabled,
                    helpTopic = CodecHelpTopics.sourceTrackAndSrc,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(adaptiveSamplingEnabled = v) } }
                )

                HorizontalDivider()

                SettingSwitchRow(
                    title = "连接防炸耳保护",
                    subtitle = "耳机连接瞬间若媒体音量高于安全阈值，将在 0.5 秒内平稳压低至安全上限",
                    checked = settings.earProtectionEnabled,
                    helpTopic = CodecHelpTopics.earProtection,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(earProtectionEnabled = v) } }
                )
                if (settings.earProtectionEnabled) {
                    Text(
                        text = "安全音量上限：${draftEarCap.roundToInt()}%",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Slider(
                        value = draftEarCap,
                        onValueChange = { v ->
                            isDraggingEarCap = true
                            draftEarCap = v
                        },
                        onValueChangeFinished = {
                            isDraggingEarCap = false
                            val committed = draftEarCap.roundToInt()
                            onUpdateSettings { it.copy(earProtectionMaxVolumePercent = committed) }
                        },
                        valueRange = 20f..90f
                    )
                }

                HorizontalDivider()

                SettingSwitchRow(
                    title = "允许外部自动化广播 (Tasker / MacroDroid)",
                    subtitle = "开启后可通过外部自动化广播切换编码预设、触发规则或切换 EQ 曲线",
                    checked = settings.externalControlEnabled,
                    helpTopic = CodecHelpTopics.externalAutomation,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(externalControlEnabled = v) } }
                )
                if (settings.externalControlEnabled) {
                    val sampleCmd = "adb shell am broadcast -a com.bha.assistant.action.APPLY_PRESET -n com.bha.assistant/.receiver.ExternalCommandReceiver --es preset HI_RES"
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(sampleCmd, style = MonoMetricStyle)
                            OutlinedButton(
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText("ext_cmd", sampleCmd))
                                    onShowMessage("已复制外部控制测试命令")
                                }
                            ) {
                                Text("复制广播命令示例")
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = if (snapshot.hasDumpPermission) {
                                    "DUMP 权限状态：已授权（可直接读取多音源采样率）"
                                } else {
                                    "DUMP 权限状态：未授权（可在电脑通过 ADB 执行以下命令开启音源探测）"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            HelpInfoButton(topic = CodecHelpTopics.dumpPermission)
                        }
                        Text(
                            text = adbDumpCommand,
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Button(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("adb_dump", adbDumpCommand))
                                onShowMessage("已复制 ADB 授权命令到剪贴板")
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("复制 ADB 命令")
                        }
                    }
                }
            }
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Widgets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "桌面小组件、频谱与快捷磁贴",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    HelpInfoButton(topic = CodecHelpTopics.visualizerPermission)
                }
                Text(
                    text = "桌面小组件已全面支持多种尺寸预设（2×1 / 4×1 / 2×2 / 4×2 / 4×3 及自由拖拽缩放）：包含 4 种尺寸的「耳机状态」、4 种尺寸的「全能频谱」以及全部 10 款独立频谱/电平/声场小组件；控制中心也可添加「蓝牙编码助手」快捷磁贴。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "实时频谱权限 (RECORD_AUDIO)：${if (hasRecordPerm) "已授权" else "未授权（当前显示静态波形）"}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (!hasRecordPerm) {
                        OutlinedButton(onClick = onRequestRecordAudioPermission) {
                            Text("授予频谱权限")
                        }
                    }
                }

                HorizontalDivider()

                Text("桌面频谱小组件刷新率（仅亮屏放歌时生效）", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    WidgetRefreshMode.entries.forEach { mode ->
                        FilterChip(
                            selected = visualizerConfig.desktopRefreshMode == mode,
                            onClick = { onUpdateVisualizerRefresh(mode, null, null, null) },
                            label = { Text(mode.label) }
                        )
                    }
                }

                SettingSwitchRow(
                    title = "桌面频谱小组件简洁模式",
                    subtitle = "开启后默认隐藏头尾文字与按钮、画布铺满全框；单击画布可临时浮层展开表头与控制按钮（10秒无操作或点空白自动收起）",
                    checked = visualizerConfig.desktopWidgetMinimalMode,
                    onCheckedChange = { enabled -> onUpdateVisualizerRefresh(null, null, enabled, null) }
                )

                Text(
                    text = "桌面小组件背景不透明度：${draftWidgetOpacity.roundToInt()}%",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = draftWidgetOpacity,
                    onValueChange = { v ->
                        isDraggingWidgetOpacity = true
                        draftWidgetOpacity = v
                    },
                    onValueChangeFinished = {
                        isDraggingWidgetOpacity = false
                        val committed = draftWidgetOpacity.roundToInt().coerceIn(0, 100)
                        onUpdateVisualizerRefresh(null, null, null, committed)
                    },
                    valueRange = 0f..100f,
                    steps = 19
                )

                Text("频谱工作台画面帧率（支持高刷插值平滑）", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StudioFpsMode.entries.forEach { fps ->
                        FilterChip(
                            selected = visualizerConfig.studioFpsMode == fps,
                            onClick = { onUpdateVisualizerRefresh(null, fps, null, null) },
                            label = { Text(fps.shortLabel) }
                        )
                    }
                }
                Text(
                    text = "注：工作台支持 20–240 FPS 与最高 4096 点 FFT；桌面小组件也已开放 60/90/120Hz 高刷选项（默认 20Hz，>30Hz 时自动启用帧间时间插值并适度压缩位图尺寸以减少跨进程 Binder 开销，桌面本身支持高刷时可在组件上直接循环切换）。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("蓝牙全链路诊断与审计日志", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(onClick = onResetAudioRoutingSafely) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("异常无声重置", maxLines = 1, softWrap = false)
                    }
                }
                Text(
                    text = "系统版本：Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                        "蓝牙连接权限：${if (hasBluetoothPerm) "已授权" else "未授权"}  •  " +
                        "通知权限：${if (hasNotificationPerm) "已授权" else "未授权"}\n" +
                        "频谱录音权限：${if (hasRecordPerm) "已授权" else "未授权"}  •  " +
                        "使用访问权限：${if (hasUsagePerm) "已授权" else "未授权"}\n" +
                        "HFP 通话链路：${snapshot.hfpState.label}${snapshot.hfpDeviceName?.let { " ($it)" }.orEmpty()}\n" +
                        "LE Audio / LC3：${snapshot.leAudioState.label}${snapshot.leAudioDeviceName?.let { " ($it)" }.orEmpty()}\n" +
                        "AVRCP 音量步进：${snapshot.avrcpAbsoluteVolumeHint}\n" +
                        "AudioFX 引擎：${snapshot.audioFxEngineName}  •  空间音频：${snapshot.spatializerStatus.immersiveLevelLabel}\n" +
                        "已伴侣设备关联 (CDM) MAC 数量：${associatedMacs.size}",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (associatedMacs.isNotEmpty()) {
                    Text(
                        text = associatedMacs.joinToString("\n"),
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                snapshot.lastError?.let { err ->
                    Text(
                        text = "最近状态提示：$err",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (snapshot.negotiationAuditLogs.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("编码协商审计日志（请求 vs 200ms 回读）", style = MaterialTheme.typography.titleSmall)
                    snapshot.negotiationAuditLogs.take(8).forEach { log ->
                        Surface(
                            color = if (log.isDowngradedOrFallback) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "${auditTimeFormat.format(Date(log.timestampMs))} [${log.triggerSource}] • ${log.note}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (log.isDowngradedOrFallback) StatusWarningAccent else StatusConnectedAccent
                                )
                                Text(
                                    text = "请求: ${log.requestedSummary}",
                                    style = MonoMetricStyle
                                )
                                Text(
                                    text = "实际: ${log.actualSummary}",
                                    style = MonoMetricStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (snapshot.connectionHistory.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text("最近连接与链路事件", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = snapshot.connectionHistory.take(8).joinToString("\n"),
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    helpTopic: HelpTopic? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge)
                if (helpTopic != null) {
                    HelpInfoButton(topic = helpTopic)
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

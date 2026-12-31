package com.bha.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bha.assistant.BuildConfig
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.sync.LanCommandResult
import com.bha.assistant.sync.LanPeerInfo
import com.bha.assistant.sync.LanSyncAndRemoteManager
import com.bha.assistant.ui.theme.MonoMetricStyle
import com.bha.assistant.ui.theme.StatusConnectedAccent
import com.bha.assistant.ui.theme.StatusWarningAccent
import com.bha.assistant.util.ApkDownloadOutcome
import com.bha.assistant.util.AppReleaseInfo
import com.bha.assistant.util.AppUpdateHelper
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.util.QrCodeGenerator
import kotlinx.coroutines.launch
import java.io.File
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
    lanServerRunning: Boolean = false,
    lanLocalEndpoint: String? = null,
    discoveredLanPeers: List<LanPeerInfo> = emptyList(),
    isLanDiscovering: Boolean = false,
    onStartLanDiscovery: () -> Unit = {},
    onPushToLanPeer: suspend (String, Int) -> Result<String> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    onPullFromLanPeer: suspend (String, Int) -> Result<String> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    onSendRemoteCommand: suspend (String, Int, String, String) -> Result<LanCommandResult> = { _, _, _, _ -> Result.failure(UnsupportedOperationException()) },
    onUploadWebDav: suspend (GlobalSettings) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    onDownloadWebDav: suspend (GlobalSettings) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    onSetBackgroundService: (Boolean) -> Unit,
    onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
    onUpdateVisualizerRefresh: (WidgetRefreshMode?, StudioFpsMode?, Boolean?, Int?) -> Unit = { _, _, _, _ -> },
    onUpdateWallpaperConfig: (com.bha.assistant.data.model.WidgetVisualizerStyle?, com.bha.assistant.data.model.VisualizerPalette?, Int?) -> Unit = { _, _, _ -> },
    onResetHearingDoseToday: () -> Unit = {},
    onRequestNotificationPermission: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onResetAudioRoutingSafely: () -> Unit,
    onRefreshDumpState: () -> Unit = {},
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
    var pendingEarCapCommit by remember { mutableStateOf(false) }
    var draftEarCap by remember { mutableFloatStateOf(settings.earProtectionMaxVolumePercent.toFloat()) }
    LaunchedEffect(pendingEarCapCommit) {
        if (pendingEarCapCommit) {
            kotlinx.coroutines.delay(250L)
            pendingEarCapCommit = false
        }
    }
    LaunchedEffect(settings.earProtectionMaxVolumePercent) { pendingEarCapCommit = false }
    LaunchedEffect(settings.earProtectionMaxVolumePercent, isDraggingEarCap, pendingEarCapCommit) {
        if (!isDraggingEarCap && !pendingEarCapCommit) {
            draftEarCap = settings.earProtectionMaxVolumePercent.toFloat()
        }
    }

    var isDraggingWidgetOpacity by remember { mutableStateOf(false) }
    var pendingOpacityCommit by remember { mutableStateOf(false) }
    var draftWidgetOpacity by remember { mutableFloatStateOf(visualizerConfig.desktopWidgetOpacityPercent.toFloat()) }
    var showDumpGuideDialog by remember { mutableStateOf(false) }
    LaunchedEffect(pendingOpacityCommit) {
        if (pendingOpacityCommit) {
            kotlinx.coroutines.delay(250L)
            pendingOpacityCommit = false
        }
    }
    LaunchedEffect(visualizerConfig.desktopWidgetOpacityPercent) { pendingOpacityCommit = false }
    LaunchedEffect(visualizerConfig.desktopWidgetOpacityPercent, isDraggingWidgetOpacity, pendingOpacityCommit) {
        if (!isDraggingWidgetOpacity && !pendingOpacityCommit) {
            draftWidgetOpacity = visualizerConfig.desktopWidgetOpacityPercent.toFloat()
        }
    }

    if (showDumpGuideDialog) {
        DumpPermissionGuideDialog(
            hasDumpPermission = snapshot.hasDumpPermission,
            onRefreshProbe = onRefreshDumpState,
            onShowMessage = onShowMessage,
            onDismiss = { showDumpGuideDialog = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppAutoUpdateCard(
            autoCheckUpdates = settings.autoCheckUpdates,
            resumeTick = resumeTick,
            onToggleAutoCheck = { enabled ->
                onUpdateSettings { it.copy(autoCheckUpdates = enabled) }
            },
            onShowMessage = onShowMessage
        )

        UiScaleAndDensityCard(
            uiScale = settings.uiScale,
            onUpdateUiScale = { nextScale ->
                val clamped = GlobalSettings.normalizeUiScale(nextScale)
                onUpdateSettings { it.copy(uiScale = clamped) }
            }
        )

        MultiDeviceSyncAndRemoteCard(
            settings = settings,
            lanServerRunning = lanServerRunning,
            lanLocalEndpoint = lanLocalEndpoint,
            discoveredLanPeers = discoveredLanPeers,
            isLanDiscovering = isLanDiscovering,
            onUpdateSettings = onUpdateSettings,
            onStartLanDiscovery = onStartLanDiscovery,
            onPushToLanPeer = onPushToLanPeer,
            onPullFromLanPeer = onPullFromLanPeer,
            onSendRemoteCommand = onSendRemoteCommand,
            onUploadWebDav = onUploadWebDav,
            onDownloadWebDav = onDownloadWebDav,
            onShowMessage = onShowMessage
        )

        LiveWallpaperAndQuickTilesCard(
            visualizerConfig = visualizerConfig,
            onUpdateWallpaperConfig = onUpdateWallpaperConfig,
            onShowMessage = onShowMessage
        )

        HearingDoseAndDeviceArchiveCard(
            settings = settings,
            snapshot = snapshot,
            onUpdateSettings = onUpdateSettings,
            onResetDoseToday = onResetHearingDoseToday
        )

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
                    onCheckedChange = { v ->
                        onUpdateSettings { it.copy(adaptiveSamplingEnabled = v) }
                        if (v && !snapshot.hasDumpPermission) {
                            showDumpGuideDialog = true
                            onShowMessage("当前设备尚未授予 DUMP 权限，请按指引执行 ADB 授权命令")
                        }
                    }
                )
                if (!snapshot.hasDumpPermission) {
                    Surface(
                        color = if (settings.adaptiveSamplingEnabled) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = if (settings.adaptiveSamplingEnabled) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        StatusWarningAccent
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (settings.adaptiveSamplingEnabled) {
                                        "已开启自适应开关，但检测到本机尚未授予 DUMP 权限（当前无法读取各应用音源采样率，功能暂不生效）"
                                    } else {
                                        "本机尚未授予 DUMP 权限，开启后需先通过电脑 ADB / Shizuku 授权一次"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (settings.adaptiveSamplingEnabled) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(onClick = { showDumpGuideDialog = true }) {
                                    Text("查看开启指引")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        cm?.setPrimaryClip(ClipData.newPlainText("adb_dump", adbDumpCommand))
                                        onShowMessage("已复制 ADB 授权命令到剪贴板")
                                    }
                                ) {
                                    Text("复制 ADB 命令")
                                }
                                TextButton(onClick = {
                                    onRefreshDumpState()
                                    onShowMessage("正在重新检测 DUMP 权限…")
                                }) {
                                    Text("重新检测")
                                }
                            }
                        }
                    }
                }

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
                            pendingEarCapCommit = true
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
                    text = "桌面小组件已精简整理为 5 个全尺寸自适应入口（2×1 / 4×1 / 2×2 / 4×2 / 4×3+ 自由拉伸）：包含「全能频谱」（支持添加多个并按实例独立配置 14 款样式、频段与参数）、「耳机状态」、「音频链路与音源看板」、「快捷开关控制台」以及可自由勾选组合的「信息与快切组合台」；控制中心也可添加「蓝牙编码助手」快捷磁贴。",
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
                        pendingOpacityCommit = true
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
                        val fpsHz = when (fps) {
                            StudioFpsMode.FPS_120 -> 120
                            StudioFpsMode.FPS_90 -> 90
                            StudioFpsMode.FPS_60 -> 60
                            StudioFpsMode.FPS_30 -> 30
                        }
                        FilterChip(
                            selected = visualizerConfig.studioFpsMode == fps &&
                                visualizerConfig.studioCustomFps == fpsHz,
                            onClick = { onUpdateVisualizerRefresh(null, fps, null, null) },
                            label = { Text(fps.shortLabel) }
                        )
                    }
                    if (visualizerConfig.studioCustomFps !in listOf(30, 60, 90, 120)) {
                        FilterChip(
                            selected = true,
                            onClick = {},
                            label = { Text("${visualizerConfig.studioCustomFps} FPS (自定义)") }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppAutoUpdateCard(
    autoCheckUpdates: Boolean,
    resumeTick: Int,
    onToggleAutoCheck: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var latestRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var needInstallPermission by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var isErrorMsg by remember { mutableStateOf(false) }

    LaunchedEffect(resumeTick, downloadedApk) {
        val pendingFile = downloadedApk
        if (needInstallPermission && pendingFile != null && pendingFile.exists() && AppUpdateHelper.canInstallPackages(context)) {
            needInstallPermission = false
            val launched = AppUpdateHelper.launchApkInstaller(context, pendingFile)
            statusMsg = if (launched) "已拉起系统安装器" else "无法打开安装器，请稍后重试"
            isErrorMsg = !launched
        }
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("应用版本与自动更新", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "当前版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) • ${if (BuildConfig.DEBUG) "Debug 签名通道" else "Release 通道"}",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SettingSwitchRow(
                title = "启动时自动检查 GitHub 新版本",
                subtitle = "开启后进入应用会静默对比 GitHub Releases，发现新版时弹窗提醒下载",
                checked = autoCheckUpdates,
                onCheckedChange = onToggleAutoCheck
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    enabled = !checking && !downloading,
                    onClick = {
                        checking = true
                        isErrorMsg = false
                        statusMsg = "正在查询 GitHub Releases..."
                        scope.launch {
                            AppUpdateHelper.checkLatestRelease()
                                .onSuccess { rel ->
                                    latestRelease = rel
                                    isErrorMsg = false
                                    statusMsg = if (rel.hasNewerVersion) {
                                        val mb = String.format(Locale.ROOT, "%.1f", rel.apkSizeBytes / (1024f * 1024f))
                                        "发现新版本 ${rel.tagName}（${rel.apkName} · $mb MB）"
                                    } else {
                                        "当前已是最新版本 (${rel.tagName})"
                                    }
                                }
                                .onFailure { err ->
                                    isErrorMsg = true
                                    statusMsg = "检查更新失败：${err.localizedMessage ?: "网络或 GitHub API 不可达"}"
                                }
                            checking = false
                        }
                    }
                ) {
                    Text(if (checking) "检查中..." else "检查 GitHub 新版本", maxLines = 1, softWrap = false)
                }

                val rel = latestRelease
                if (rel != null && rel.hasNewerVersion && !downloading) {
                    if (needInstallPermission && downloadedApk?.exists() == true) {
                        Button(
                            onClick = { AppUpdateHelper.openInstallPermissionSettings(context) }
                        ) {
                            Text("授予安装权限并继续", maxLines = 1, softWrap = false)
                        }
                    } else {
                        Button(
                            onClick = {
                                downloading = true
                                progress = 0f
                                isErrorMsg = false
                                needInstallPermission = false
                                statusMsg = "正在下载 ${rel.apkName}..."
                                scope.launch {
                                    AppUpdateHelper.downloadAndInstallApk(
                                        context = context,
                                        downloadUrl = rel.apkDownloadUrl,
                                        expectedSizeBytes = rel.apkSizeBytes,
                                        expectedSha256 = rel.expectedSha256,
                                        onStatus = { msg -> scope.launch { statusMsg = msg } }
                                    ) { p ->
                                        progress = p
                                    }.onSuccess { outcome ->
                                        when (outcome) {
                                            is ApkDownloadOutcome.ReadyToInstall -> {
                                                downloadedApk = outcome.file
                                                isErrorMsg = !outcome.launchedInstaller
                                                statusMsg = if (outcome.launchedInstaller) {
                                                    "下载完成，已拉起系统安装器（如签名渠道不同需先卸载旧版）"
                                                } else {
                                                    "下载完成，但未能拉起系统安装器"
                                                }
                                            }
                                            is ApkDownloadOutcome.PermissionRequired -> {
                                                downloadedApk = outcome.file
                                                needInstallPermission = true
                                                isErrorMsg = false
                                                statusMsg = "安装包已下载完成，请允许「安装未知应用」权限后自动继续安装"
                                                onShowMessage("请先允许本应用安装未知应用权限")
                                                AppUpdateHelper.openInstallPermissionSettings(context)
                                            }
                                            is ApkDownloadOutcome.SignatureMismatch -> {
                                                downloadedApk = outcome.file
                                                needInstallPermission = false
                                                isErrorMsg = true
                                                statusMsg = "签名证书不匹配（已装 ${outcome.installedDigestShort} / 新版 ${outcome.downloadedDigestShort}），无法直接覆盖安装，请先卸载旧版或使用同证书发布包"
                                                onShowMessage("签名证书不匹配，请先卸载旧版后再安装")
                                            }
                                            is ApkDownloadOutcome.ChecksumMismatch -> {
                                                needInstallPermission = false
                                                isErrorMsg = true
                                                statusMsg = "安装包 SHA-256 校验失败（期望 ${outcome.expectedShort} / 实际 ${outcome.actualShort}），已清理损坏文件，请重新下载"
                                                onShowMessage("安装包完整性校验失败，请重新下载")
                                            }
                                        }
                                    }.onFailure { err ->
                                        isErrorMsg = true
                                        val savedMb = AppUpdateHelper.getSavedResumeBytes(context, rel.apkDownloadUrl, rel.apkSizeBytes)
                                            .takeIf { it > 0L }
                                            ?.let { String.format(Locale.ROOT, "%.2f", it / (1024f * 1024f)) }
                                        val resumeHint = if (savedMb != null) "（已保存 $savedMb MB 断点，再次点击可继续）" else ""
                                        statusMsg = "下载/安装失败$resumeHint：${err.localizedMessage ?: "未知错误"}"
                                    }
                                    downloading = false
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("下载并安装 ${rel.tagName}", maxLines = 1, softWrap = false)
                        }
                    }

                    if (rel.htmlUrl.isNotBlank()) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(rel.htmlUrl)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            }
                        ) {
                            Text("在浏览器查看", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            if (downloading) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            statusMsg?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErrorMsg) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val notes = latestRelease?.takeIf { it.hasNewerVersion }?.releaseNotes?.trim().orEmpty()
            if (notes.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = notes.lineSequence().take(8).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp),
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun StartupUpdateDialog(
    release: AppReleaseInfo,
    resumeTick: Int,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var needPerm by remember { mutableStateOf(false) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(resumeTick, downloadedFile) {
        val f = downloadedFile
        if (needPerm && f != null && f.exists() && AppUpdateHelper.canInstallPackages(context)) {
            needPerm = false
            if (AppUpdateHelper.launchApkInstaller(context, f)) {
                onDismiss()
            } else {
                statusText = "未能拉起系统安装器"
            }
        }
    }

    val sizeMb = String.format(Locale.ROOT, "%.1f", release.apkSizeBytes / (1024f * 1024f))
    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        icon = { Icon(Icons.Rounded.SystemUpdate, contentDescription = null) },
        title = { Text("发现新版本 ${release.tagName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "当前版本 v${BuildConfig.VERSION_NAME}，GitHub 最新版本 ${release.tagName}（${release.apkName} · $sizeMb MB）。",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (release.releaseNotes.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = release.releaseNotes.trim().lineSequence().take(8).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (downloading) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                statusText?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            if (needPerm && downloadedFile?.exists() == true) {
                Button(onClick = { AppUpdateHelper.openInstallPermissionSettings(context) }) {
                    Text("去授权安装")
                }
            } else {
                Button(
                    enabled = !downloading,
                    onClick = {
                        downloading = true
                        progress = 0f
                        statusText = "正在下载安装包..."
                        scope.launch {
                            AppUpdateHelper.downloadAndInstallApk(
                                context = context,
                                downloadUrl = release.apkDownloadUrl,
                                expectedSizeBytes = release.apkSizeBytes,
                                expectedSha256 = release.expectedSha256,
                                onStatus = { msg -> scope.launch { statusText = msg } }
                            ) { p ->
                                progress = p
                            }.onSuccess { outcome ->
                                when (outcome) {
                                    is ApkDownloadOutcome.ReadyToInstall -> {
                                        downloadedFile = outcome.file
                                        if (outcome.launchedInstaller) {
                                            onDismiss()
                                        } else {
                                            statusText = "下载完成，但未能拉起安装器"
                                        }
                                    }
                                    is ApkDownloadOutcome.PermissionRequired -> {
                                        downloadedFile = outcome.file
                                        needPerm = true
                                        statusText = "已下载完成，请允许安装未知应用权限后继续"
                                        AppUpdateHelper.openInstallPermissionSettings(context)
                                    }
                                    is ApkDownloadOutcome.SignatureMismatch -> {
                                        downloadedFile = outcome.file
                                        needPerm = false
                                        statusText = "签名证书不匹配（已装 ${outcome.installedDigestShort} / 新版 ${outcome.downloadedDigestShort}），无法覆盖安装，请先卸载当前版本后重新安装"
                                    }
                                    is ApkDownloadOutcome.ChecksumMismatch -> {
                                        needPerm = false
                                        statusText = "安装包 SHA-256 校验未通过（期望 ${outcome.expectedShort} / 实际 ${outcome.actualShort}），请重试下载"
                                    }
                                }
                            }.onFailure { err ->
                                val savedMb = AppUpdateHelper.getSavedResumeBytes(context, release.apkDownloadUrl, release.apkSizeBytes)
                                    .takeIf { it > 0L }
                                    ?.let { String.format(Locale.ROOT, "%.2f", it / (1024f * 1024f)) }
                                val resumeHint = if (savedMb != null) "（已保存 $savedMb MB 断点，点击立即下载可继续）" else ""
                                statusText = "下载失败$resumeHint：${err.localizedMessage ?: "网络异常"}"
                            }
                            downloading = false
                        }
                    }
                ) {
                    Text(if (downloading) "下载中..." else "立即下载安装")
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    enabled = !downloading,
                    onClick = {
                        onDismiss()
                        onOpenSettings()
                    }
                ) {
                    Text("前往设置")
                }
                TextButton(enabled = !downloading, onClick = onDismiss) {
                    Text("稍后再说")
                }
            }
        }
    )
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

@Composable
internal fun DumpPermissionGuideDialog(
    hasDumpPermission: Boolean,
    onRefreshProbe: () -> Unit,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val adbCmd = "adb shell pm grant ${context.packageName} android.permission.DUMP"
    var rechecked by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = if (hasDumpPermission) StatusConnectedAccent else StatusWarningAccent
                )
                Text("如何开启 DUMP 音源探测权限")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (hasDumpPermission) {
                        "已检测到 DUMP 权限生效！自适应音源采样率与多音源/SRC 探测可正常工作。"
                    } else {
                        "Android 安全机制规定 android.permission.DUMP 不能由应用内弹窗授予（仅能通过电脑 ADB 或手机端 Shizuku 授予一次）。换新设备或重装应用后需重新授权。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasDumpPermission) StatusConnectedAccent else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!hasDumpPermission) {
                    Text(
                        text = "1. 手机打开「开发者选项 → USB 调试 / 无线调试」并连接电脑（或使用 Shizuku）；\n2. 在终端执行以下命令：\n3. 回到此弹窗点击「重新检测」。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = adbCmd,
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    if (rechecked) {
                        Text(
                            text = "检测结果：当前仍未检测到 DUMP 权限，请确认命令已在当前手机执行且无报错。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!hasDumpPermission) {
                Button(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("adb_dump", adbCmd))
                        onShowMessage("已复制 ADB DUMP 授权命令")
                    }
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("复制命令")
                }
            } else {
                Button(onClick = onDismiss) { Text("完成") }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        rechecked = true
                        onRefreshProbe()
                    }
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("重新检测")
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiDeviceSyncAndRemoteCard(
    settings: GlobalSettings,
    lanServerRunning: Boolean,
    lanLocalEndpoint: String?,
    discoveredLanPeers: List<LanPeerInfo>,
    isLanDiscovering: Boolean,
    onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
    onStartLanDiscovery: () -> Unit,
    onPushToLanPeer: suspend (String, Int) -> Result<String>,
    onPullFromLanPeer: suspend (String, Int) -> Result<String>,
    onSendRemoteCommand: suspend (String, Int, String, String) -> Result<LanCommandResult>,
    onUploadWebDav: suspend (GlobalSettings) -> Result<String>,
    onDownloadWebDav: suspend (GlobalSettings) -> Result<String>,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var manualEndpoint by remember { mutableStateOf("192.168.135.160:49188") }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    var remoteTarget by remember { mutableStateOf<LanPeerInfo?>(null) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showQrDialog by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val hasOverlayPerm = com.bha.assistant.service.FloatingOverlayService.canDrawOverlays(ctx)

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Devices, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("多端同步与手机遥控 (LAN / WebDAV)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "手机、两台平板与小米盒子间同步工作台排版/PEQ/规则，或远程遥控频谱与蓝牙编码",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            SettingSwitchRow(
                title = "开启本机局域网被发现与遥控接收",
                subtitle = if (lanServerRunning && !lanLocalEndpoint.isNullOrBlank()) {
                    "本机正在监听 $lanLocalEndpoint，可被同 Wi-Fi 设备发现同步与遥控"
                } else {
                    "在平板或盒子端开启后，手机可发现它并遥控切特效、切配色或同步配置"
                },
                checked = settings.lanRemoteEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(lanRemoteEnabled = enabled) }
                }
            )

            SettingSwitchRow(
                title = "手机实时向局域网投送频谱帧（音频镜像发射端）",
                subtitle = "手机戴耳机播歌时，通过 UDP 49189 实时推送 48 段频谱、鼓点与封面配色到同 Wi-Fi 平板/盒子",
                checked = settings.lanStreamSenderEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings {
                        it.copy(
                            lanStreamSenderEnabled = enabled,
                            lanStreamReceiverEnabled = if (enabled) false else it.lanStreamReceiverEnabled
                        )
                    }
                }
            )

            SettingSwitchRow(
                title = "平板/盒子接收局域网手机频谱镜像（同步显示端）",
                subtitle = "即使本机没有播放音乐，工作台画布也会实时跟随同 Wi-Fi 手机端的歌声舞动",
                checked = settings.lanStreamReceiverEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings {
                        it.copy(
                            lanStreamReceiverEnabled = enabled,
                            lanStreamSenderEnabled = if (enabled) false else it.lanStreamSenderEnabled
                        )
                    }
                }
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(onClick = {
                    onStartLanDiscovery()
                    syncStatus = "正在局域网 mDNS 扫描附近的蓝牙耳机助手设备…"
                }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (isLanDiscovering) "重新扫描设备" else "搜索同局域网设备")
                }

                OutlinedButton(onClick = { showWebDavDialog = true }) {
                    Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("WebDAV 云同步")
                }

                if (lanServerRunning && !lanLocalEndpoint.isNullOrBlank()) {
                    FilledTonalButton(onClick = { showQrDialog = true }) {
                        Text("扫码打开 Web 遥控台")
                    }
                }

                OutlinedButton(onClick = {
                    com.bha.assistant.service.VisualizerDreamService.openSystemDreamSettings(ctx)
                }) {
                    Text("设置系统充电屏保 (DreamService)")
                }
            }

            SettingSwitchRow(
                title = "全局悬浮迷你歌词与频谱胶囊",
                subtitle = if (hasOverlayPerm) {
                    "切到任意 App 时保留可拖动的 16 段迷你频谱 + 实时动态歌词浮窗"
                } else {
                    "尚未授予悬浮窗权限，开启后将跳转系统设置授权"
                },
                checked = settings.floatingOverlayEnabled && hasOverlayPerm,
                onCheckedChange = { enabled ->
                    if (enabled && !com.bha.assistant.service.FloatingOverlayService.canDrawOverlays(ctx)) {
                        com.bha.assistant.service.FloatingOverlayService.openOverlaySettings(ctx)
                        onUpdateSettings { it.copy(floatingOverlayEnabled = true) }
                    } else {
                        onUpdateSettings { it.copy(floatingOverlayEnabled = enabled) }
                    }
                }
            )

            if (discoveredLanPeers.isNotEmpty()) {
                HorizontalDivider()
                Text("发现的局域网设备（${discoveredLanPeers.size}）", style = MaterialTheme.typography.titleSmall)
                discoveredLanPeers.forEach { peer ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${peer.deviceName} (${peer.host}:${peer.port})",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = "版本 v${peer.appVersion} · ${peer.codecSummary} · 当前画面：${peer.activeEffectTitle}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilledTonalButton(onClick = { remoteTarget = peer }) {
                                    Icon(Icons.Rounded.SettingsRemote, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("遥控")
                                }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        onPushToLanPeer(peer.host, peer.port)
                                            .onSuccess { msg -> syncStatus = msg; onShowMessage(msg) }
                                            .onFailure { err -> syncStatus = "推送失败：${err.localizedMessage}" }
                                    }
                                }) { Text("推送配置给它") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        onPullFromLanPeer(peer.host, peer.port)
                                            .onSuccess { msg -> syncStatus = msg; onShowMessage(msg) }
                                            .onFailure { err -> syncStatus = "拉取失败：${err.localizedMessage}" }
                                    }
                                }) { Text("从它拉取") }
                            }
                        }
                    }
                }
            }

            // 手动 IP:端口 兜底（部分路由器禁止跨频段 mDNS 广播时可直接输入 IP:49188）
            OutlinedTextField(
                value = manualEndpoint,
                onValueChange = { manualEndpoint = it },
                label = { Text("手动指定对端 IP:端口（如 mDNS 受限）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                fun parseHostPort(): Pair<String, Int>? {
                    val clean = manualEndpoint.trim()
                    val host = clean.substringBefore(':').trim()
                    val port = clean.substringAfter(':', "${LanSyncAndRemoteManager.PREFERRED_PORT}").toIntOrNull()
                        ?: LanSyncAndRemoteManager.PREFERRED_PORT
                    return if (host.isNotBlank() && port in 1..65535) host to port else null
                }
                OutlinedButton(onClick = {
                    val hp = parseHostPort()
                    if (hp == null) {
                        syncStatus = "请输入有效 IP:端口"
                    } else {
                        remoteTarget = LanPeerInfo(
                            id = "${hp.first}:${hp.second}",
                            deviceName = hp.first,
                            host = hp.first,
                            port = hp.second
                        )
                    }
                }) {
                    Icon(Icons.Rounded.SettingsRemote, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("直连遥控")
                }
                OutlinedButton(onClick = {
                    val hp = parseHostPort() ?: return@OutlinedButton
                    scope.launch {
                        onPushToLanPeer(hp.first, hp.second)
                            .onSuccess { msg -> syncStatus = msg; onShowMessage(msg) }
                            .onFailure { err -> syncStatus = "直连推送失败：${err.localizedMessage}" }
                    }
                }) { Text("直连推送配置") }
                OutlinedButton(onClick = {
                    val hp = parseHostPort() ?: return@OutlinedButton
                    scope.launch {
                        onPullFromLanPeer(hp.first, hp.second)
                            .onSuccess { msg -> syncStatus = msg; onShowMessage(msg) }
                            .onFailure { err -> syncStatus = "直连拉取失败：${err.localizedMessage}" }
                    }
                }) { Text("直连拉取配置") }
            }

            syncStatus?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    remoteTarget?.let { target ->
        LanRemoteControlDialog(
            initialPeer = target,
            onSendCommand = onSendRemoteCommand,
            onDismiss = { remoteTarget = null }
        )
    }

    if (showQrDialog && !lanLocalEndpoint.isNullOrBlank()) {
        val webUrl = "http://$lanLocalEndpoint/"
        val qrBmp = remember(webUrl) { QrCodeGenerator.renderBitmap(webUrl, sizePx = 380) }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text("手机/电脑浏览器扫码遥控") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        bitmap = qrBmp.asImageBitmap(),
                        contentDescription = "Web Remote QR",
                        modifier = Modifier.size(210.dp)
                    )
                    Text(webUrl, style = MonoMetricStyle, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "同一 Wi-Fi 下任意手机或电脑浏览器打开该地址即可免安装遥控特效、切编码、调 EQ 与导入 AutoEQ。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val cm = ctx.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("bha_web_url", webUrl))
                        onShowMessage("已复制控制台地址：$webUrl")
                    }) { Text("复制地址") }
                    Button(onClick = { showQrDialog = false }) { Text("关闭") }
                }
            }
        )
    }

    if (showWebDavDialog) {
        var url by remember { mutableStateOf(settings.webDavUrl) }
        var path by remember { mutableStateOf(settings.webDavRemotePath) }
        var user by remember { mutableStateOf(settings.webDavUsername) }
        var pass by remember { mutableStateOf(settings.webDavPassword) }
        var davMsg by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!busy) showWebDavDialog = false },
            title = { Text("WebDAV 云端配置同步") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("WebDAV 服务器地址 (如 http://10.1.1.31:5005/dav)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = path,
                        onValueChange = { path = it },
                        label = { Text("备份文件路径") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text("用户名（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("密码（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    davMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            val nextCfg = settings.copy(
                                webDavUrl = url.trim(),
                                webDavRemotePath = path.trim(),
                                webDavUsername = user.trim(),
                                webDavPassword = pass
                            )
                            onUpdateSettings { nextCfg }
                            busy = true
                            scope.launch {
                                onDownloadWebDav(nextCfg)
                                    .onSuccess { msg -> davMsg = msg; syncStatus = msg; onShowMessage(msg) }
                                    .onFailure { err -> davMsg = "拉取失败：${err.localizedMessage}" }
                                busy = false
                            }
                        }
                    ) { Text("从云端拉取") }
                    Button(
                        enabled = !busy,
                        onClick = {
                            val nextCfg = settings.copy(
                                webDavUrl = url.trim(),
                                webDavRemotePath = path.trim(),
                                webDavUsername = user.trim(),
                                webDavPassword = pass
                            )
                            onUpdateSettings { nextCfg }
                            busy = true
                            scope.launch {
                                onUploadWebDav(nextCfg)
                                    .onSuccess { msg -> davMsg = msg; syncStatus = msg; onShowMessage(msg) }
                                    .onFailure { err -> davMsg = "上传失败：${err.localizedMessage}" }
                                busy = false
                            }
                        }
                    ) { Text("保存并上传") }
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showWebDavDialog = false }) { Text("关闭") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanRemoteControlDialog(
    initialPeer: LanPeerInfo,
    onSendCommand: suspend (String, Int, String, String) -> Result<LanCommandResult>,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var peerState by remember { mutableStateOf(initialPeer) }
    var feedback by remember { mutableStateOf<String?>(null) }

    fun send(action: String, arg: String = "") {
        scope.launch {
            onSendCommand(peerState.host, peerState.port, action, arg)
                .onSuccess { res ->
                    res.peer?.let { peerState = it }
                    feedback = res.message
                }
                .onFailure { err ->
                    feedback = "发送失败：${err.localizedMessage}"
                }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("局域网遥控 · ${peerState.deviceName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("目标地址：${peerState.host}:${peerState.port}", style = MonoMetricStyle)
                        Text(
                            "画面：${peerState.activeEffectTitle.ifBlank { "未知" }} · 编码：${peerState.codecSummary.ifBlank { "未知" }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                Text("大屏特效与摆台控制", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_PREV_EFFECT) }) { Text("上一特效") }
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_NEXT_EFFECT) }) { Text("下一特效") }
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_CYCLE_PALETTE) }) { Text("换配色") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_SOLO) }) { Text("单效独奏") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_CAROUSEL) }) { Text("幻灯轮播") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_FULLSCREEN) }) { Text("全屏/退出") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_CLOCK) }) { Text("时钟屏保") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_NOW_PLAYING) }) { Text("歌名浮层") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_MINIMAL) }) { Text("简洁模式") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_DEMO) }) { Text("演示信号") }
                }

                Text("播放器切歌与编码/调音遥控", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_MEDIA_PREV) }) { Text("⏮ 上一首") }
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_MEDIA_PLAY_PAUSE) }) { Text("⏯ 播/停") }
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_MEDIA_NEXT) }) { Text("⏭ 下一首") }
                    FilledTonalButton(onClick = { send(LanSyncAndRemoteManager.CMD_CODEC_HIRES) }) { Text("Hi-Res 音质") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_CODEC_LOW_LATENCY) }) { Text("游戏低延迟") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_CODEC_SAFE_48K) }) { Text("安全 48k") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_EQ) }) { Text("EQ 开关") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_TOGGLE_AB) }) { Text("A/B 盲听") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_VOL_DOWN) }) { Text("音量 -") }
                    OutlinedButton(onClick = { send(LanSyncAndRemoteManager.CMD_VOL_UP) }) { Text("音量 +") }
                }

                feedback?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("完成") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveWallpaperAndQuickTilesCard(
    visualizerConfig: VisualizerWorkspaceConfig,
    onUpdateWallpaperConfig: (com.bha.assistant.data.model.WidgetVisualizerStyle?, com.bha.assistant.data.model.VisualizerPalette?, Int?) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val ctx = LocalContext.current
    var isDraggingDim by remember { mutableStateOf(false) }
    var pendingDimCommit by remember { mutableStateOf(false) }
    var draftDim by remember { mutableFloatStateOf(visualizerConfig.wallpaperDimPercent.toFloat()) }
    LaunchedEffect(pendingDimCommit) {
        if (pendingDimCommit) {
            kotlinx.coroutines.delay(250L)
            pendingDimCommit = false
        }
    }
    LaunchedEffect(visualizerConfig.wallpaperDimPercent) { pendingDimCommit = false }
    LaunchedEffect(visualizerConfig.wallpaperDimPercent, isDraggingDim, pendingDimCommit) {
        if (!isDraggingDim && !pendingDimCommit) {
            draftDim = visualizerConfig.wallpaperDimPercent.toFloat()
        }
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("动态壁纸引擎 & 系统下拉快捷磁贴", style = MaterialTheme.typography.titleMedium)
            Text(
                "把 33 款音乐可视化特效直接设为手机/平板系统动态壁纸（播放即 60FPS 唤醒、息屏自动省电），还可在下拉通知栏添加「蓝牙编码」「悬浮歌词频谱」「A/B 原声盲听」3 个独立磁贴。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text("壁纸视觉特效", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    com.bha.assistant.data.model.WidgetVisualizerStyle.MUSIC_FOUNTAIN,
                    com.bha.assistant.data.model.WidgetVisualizerStyle.RAINBOW_FOUNTAIN,
                    com.bha.assistant.data.model.WidgetVisualizerStyle.AGSL_HOLOGRAPHIC_AURORA,
                    com.bha.assistant.data.model.WidgetVisualizerStyle.CHLADNI_RESONANCE,
                    com.bha.assistant.data.model.WidgetVisualizerStyle.SPHERE_LAT_LON_GLOBE,
                    com.bha.assistant.data.model.WidgetVisualizerStyle.INK_WASH_DIFFUSION,
                    com.bha.assistant.data.model.WidgetVisualizerStyle.HORIZON_REFLECTION
                ).forEach { style ->
                    FilterChip(
                        selected = visualizerConfig.wallpaperStyle == style,
                        onClick = { onUpdateWallpaperConfig(style, null, null) },
                        label = { Text(style.label) }
                    )
                }
            }

            Text("壁纸主色调（支持专辑封面取色）", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    com.bha.assistant.data.model.VisualizerPalette.RAINBOW_PRISM,
                    com.bha.assistant.data.model.VisualizerPalette.ALBUM_DYNAMIC,
                    com.bha.assistant.data.model.VisualizerPalette.CYBER_CYAN,
                    com.bha.assistant.data.model.VisualizerPalette.AURORA_ICE,
                    com.bha.assistant.data.model.VisualizerPalette.SUNSET_GOLD,
                    com.bha.assistant.data.model.VisualizerPalette.NEON_VIOLET
                ).forEach { pal ->
                    FilterChip(
                        selected = visualizerConfig.wallpaperPalette == pal,
                        onClick = { onUpdateWallpaperConfig(null, pal, null) },
                        label = { Text(pal.label) }
                    )
                }
            }

            Text("壁纸亮度 (${draftDim.roundToInt()}%，适度压暗以防遮挡桌面图标文字)", style = MonoMetricStyle)
            androidx.compose.material3.Slider(
                value = draftDim,
                onValueChange = {
                    isDraggingDim = true
                    draftDim = it
                },
                onValueChangeFinished = {
                    isDraggingDim = false
                    pendingDimCommit = true
                    onUpdateWallpaperConfig(null, null, draftDim.roundToInt())
                },
                valueRange = 20f..100f
            )

            Button(onClick = {
                val ok = com.bha.assistant.service.VisualizerWallpaperService.openLiveWallpaperPicker(ctx)
                if (!ok) onShowMessage("未能调起系统壁纸选择器，请在系统壁纸设置中选择「蓝牙耳机助手 · 实时频谱壁纸」")
            }) {
                Text("设为系统动态壁纸")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HearingDoseAndDeviceArchiveCard(
    settings: GlobalSettings,
    snapshot: BluetoothAudioSnapshot,
    onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
    onResetDoseToday: () -> Unit
) {
    val dose = settings.dailyHearingDose
    val pct = (dose?.cumulativeDosePercent ?: 0f).coerceIn(0f, 200f)
    val dateFormat = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("听力健康计量 (85dB Dose) & 30天耳机档案", style = MaterialTheme.typography.titleMedium)

            SettingSwitchRow(
                title = "高音量累计暴露提醒 (NIOSH 85dB 标准)",
                subtitle = "持续追踪今日高音量聆听累计数，接近 100% 时轻弹窗提示",
                checked = settings.soundDoseReminderEnabled,
                onCheckedChange = { enabled -> onUpdateSettings { it.copy(soundDoseReminderEnabled = enabled) } }
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val estDb = snapshot.device?.let {
                    com.bha.assistant.service.HearingDoseAndProfileTracker.estimateEarSplDb(it.mediaVolumePercent)
                }
                Text(
                    text = String.format(
                        Locale.ROOT,
                        "今日累计暴露：%.1f%%（安全 %.0fm · 偏高 %.0fm · 过高 %.0fm%s）",
                        pct,
                        dose?.safeMinutes ?: 0f,
                        dose?.elevatedMinutes ?: 0f,
                        dose?.highMinutes ?: 0f,
                        estDb?.let { String.format(Locale.ROOT, " · 当前估算 %.0fdB", it) }.orEmpty()
                    ),
                    style = MonoMetricStyle,
                    color = if (pct >= 85f) StatusWarningAccent else MaterialTheme.colorScheme.primary
                )
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = onResetDoseToday) {
                    Text("清零今日计量")
                }
            }

            if (settings.deviceQualityHistories.isNotEmpty()) {
                HorizontalDivider()
                Text("近 30 天分耳机连接质量档案", style = MaterialTheme.typography.titleSmall)
                settings.deviceQualityHistories.forEach { rec ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(rec.deviceName.ifBlank { rec.mac }, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    "${rec.totalConnectedMinutes} 分钟",
                                    style = MonoMetricStyle,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            val srLabel = com.bha.assistant.bluetooth.CodecTranslator.sampleRateShortName(rec.avgSampleRateHz)
                            val rssiText = if (rec.minRssiDbm != null) {
                                "最低 RSSI ${rec.minRssiDbm} dBm / 均值 ${rec.avgRssiDbm?.roundToInt() ?: rec.minRssiDbm} dBm"
                            } else "暂未记录 RSSI"
                            Text(
                                text = "最近编码 ${rec.lastCodecName} ($srLabel) · 降档 ${rec.downgradeCount} 次 · $rssiText · ${dateFormat.format(Date(rec.lastConnectedAtMs))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UiScaleAndDensityCard(
    uiScale: Float,
    onUpdateUiScale: (Float) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("界面缩放与信息密度（同款 FramePad 引擎）", style = MaterialTheme.typography.titleMedium)
            UiScaleControlContent(
                uiScale = uiScale,
                onUpdateUiScale = onUpdateUiScale
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UiScaleControlContent(
    uiScale: Float,
    onUpdateUiScale: (Float) -> Unit
) {
    val safeScale = GlobalSettings.normalizeUiScale(uiScale)
    var isDraggingScale by remember { mutableStateOf(false) }
    var scaleDraft by remember { mutableFloatStateOf(safeScale) }
    LaunchedEffect(safeScale) {
        if (!isDraggingScale) {
            scaleDraft = safeScale
        }
    }

    Text(
        text = "当前显示缩放：${(scaleDraft * 100).roundToInt()}%（55%–135%，调小比例可让小屏幕平板/手机同屏显示更多卡片与双栏排版）",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        listOf(
            0.58f to "58% 超密",
            0.68f to "68% 高密",
            0.78f to "78% 紧凑",
            0.88f to "88%",
            1.00f to "100% 标准",
            1.15f to "115%",
            1.28f to "128%"
        ).forEach { (preset, label) ->
            FilterChip(
                selected = kotlin.math.abs(scaleDraft - preset) < 0.025f,
                onClick = {
                    scaleDraft = preset
                    onUpdateUiScale(preset)
                },
                label = { Text(label, maxLines = 1, softWrap = false) }
            )
        }
    }
    androidx.compose.material3.Slider(
        value = scaleDraft,
        onValueChange = { raw ->
            isDraggingScale = true
            scaleDraft = GlobalSettings.normalizeUiScale((raw * 50f).roundToInt() / 50f)
        },
        onValueChangeFinished = {
            isDraggingScale = false
            onUpdateUiScale(scaleDraft)
        },
        valueRange = GlobalSettings.MIN_UI_SCALE..GlobalSettings.MAX_UI_SCALE
    )
}

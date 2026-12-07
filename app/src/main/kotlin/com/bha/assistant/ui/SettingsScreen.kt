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
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.ui.theme.MonoMetricStyle
import com.bha.assistant.util.PermissionHelper

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: GlobalSettings,
    snapshot: BluetoothAudioSnapshot,
    associatedMacs: Set<String>,
    onSetBackgroundService: (Boolean) -> Unit,
    onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val adbDumpCommand = "adb shell pm grant ${context.packageName} android.permission.DUMP"
    val hasNotificationPerm = PermissionHelper.hasNotificationPermission(context)
    val hasBluetoothPerm = PermissionHelper.hasBluetoothPermission(context)
    val hasRecordPerm = PermissionHelper.hasRecordAudioPermission(context)
    val hasUsagePerm = PermissionHelper.hasUsageStatsPermission(context)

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
                    onCheckedChange = { v -> onUpdateSettings { it.copy(appAutoSwitchEnabled = v) } }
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
                    subtitle = "以有声播放音轨（S=A 且非 -inf）中的最高采样率为准，自动对齐蓝牙输出采样率避免 SRC",
                    checked = settings.adaptiveSamplingEnabled,
                    helpTopic = CodecHelpTopics.sourceTrackAndSrc,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(adaptiveSamplingEnabled = v) } }
                )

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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Widgets,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("桌面小组件、频谱与快捷磁贴", style = MaterialTheme.typography.titleMedium)
                    HelpInfoButton(topic = CodecHelpTopics.visualizerPermission)
                }
                Text(
                    text = "可在系统桌面长按添加「蓝牙耳机状态与快切」和「蓝牙音频状态与频谱」两类小组件，也可在控制中心编辑添加「蓝牙编码助手」快捷磁贴。",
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
            }
        }

        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    Text("系统环境与诊断信息", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "系统版本：Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                        "蓝牙连接权限：${if (hasBluetoothPerm) "已授权" else "未授权"}\n" +
                        "通知权限：${if (hasNotificationPerm) "已授权" else "未授权"}\n" +
                        "实时频谱权限：${if (hasRecordPerm) "已授权" else "未授权"}\n" +
                        "使用情况访问权限：${if (hasUsagePerm) "已授权" else "未授权"}\n" +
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

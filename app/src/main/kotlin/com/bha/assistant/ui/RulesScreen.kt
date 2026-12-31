package com.bha.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.ui.theme.MonoMetricStyle
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RulesScreen(
    snapshot: BluetoothAudioSnapshot,
    rules: List<DeviceAutoRule>,
    appProfiles: List<AppCodecProfile>,
    settings: GlobalSettings,
    resumeTick: Int = 0,
    onEnableBackgroundService: () -> Unit,
    onEnableAppAutoSwitch: () -> Unit,
    onUpdateSettings: ((GlobalSettings) -> GlobalSettings) -> Unit = {},
    onOpenUsageAccessSettings: () -> Unit,
    onSaveRule: (DeviceAutoRule) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onDeleteRule: (String) -> Unit,
    onApplyRuleNow: (DeviceAutoRule) -> Unit,
    onSaveAppProfile: (AppCodecProfile) -> Unit,
    onToggleAppProfile: (String, Boolean) -> Unit,
    onDeleteAppProfile: (String) -> Unit,
    onExportRules: () -> Unit,
    onImportRulesFromFile: () -> Unit,
    onImportRulesFromText: (String) -> Unit,
    onExportRulesJsonText: suspend () -> String,
    onLoadLaunchableApps: suspend () -> List<Pair<String, String>>,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasUsagePerm = remember(resumeTick, snapshot.hasUsageStatsPermission) {
        PermissionHelper.hasUsageStatsPermission(context)
    }
    var editingRule by remember { mutableStateOf<DeviceAutoRule?>(null) }
    var editingAppProfile by remember { mutableStateOf<AppCodecProfile?>(null) }
    var showPasteImportDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!settings.backgroundServiceEnabled || !settings.autoSwitchEnabled) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("自动切换服务尚未完全启用", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "开启后台守护服务和连接自动切换开关后，蓝牙耳机连上即可自动恢复预设编码。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(onClick = onEnableBackgroundService) {
                        Text("一键开启后台自动切换")
                    }
                }
            }
        }

        // JSON 导入导出工具卡
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("规则备份与迁移 (JSON)", style = MaterialTheme.typography.titleMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = onExportRules) {
                        Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("导出到文件")
                    }
                    OutlinedButton(onClick = onImportRulesFromFile) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("从文件导入")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val text = onExportRulesJsonText()
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("bha_rules_json", text))
                                onShowMessage("已复制全部规则 JSON 到剪贴板")
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("复制 JSON")
                    }
                    TextButton(onClick = { showPasteImportDialog = true }) {
                        Text("粘贴 JSON 导入")
                    }
                }
            }
        }

        // 场景级智能联动规则（Wi-Fi 室内 Hi-Res / 户外稳连 + 深夜时段自动护耳与深夜 EQ）
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("场景级智能联动规则", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Wi-Fi 自动 Hi-Res / 离开 Wi-Fi 自动稳连", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "连接 Wi-Fi（居家/室内）切至 Hi-Res，切换至移动网络户外场景自动回落 LDAC 660k 稳连",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.wifiContextAutoSwitchEnabled,
                        onCheckedChange = { on -> onUpdateSettings { it.copy(wifiContextAutoSwitchEnabled = on) } }
                    )
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("深夜时段自动柔听保护 (23:00–07:00)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "夜间自动启用「深夜柔听 EQ + 夜间压限 MBC」并叠加防炸耳保护，天亮自动还原原设置",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.nightProfileEnabled,
                        onCheckedChange = { on -> onUpdateSettings { it.copy(nightProfileEnabled = on) } }
                    )
                }
            }
        }

        if (snapshot.connectionState == ConnectionState.CONNECTED && snapshot.device != null) {
            val active = snapshot.activeCodec
            val dev = snapshot.device
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                )
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.padding(end = 8.dp)) {
                        Text(
                            text = "已连接：${dev.name}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = active?.let {
                                "当前 ${it.codecName} • ${CodecTranslator.sampleRateShortName(it.sampleRate)}"
                            } ?: "准备添加或编辑自动切换规则",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            val existing = rules.firstOrNull {
                                it.mac.equals(dev.address, ignoreCase = true)
                            }
                            val activeName = active?.codecName ?: "SBC"
                            editingRule = existing ?: DeviceAutoRule(
                                mac = dev.address,
                                deviceName = dev.name,
                                enabled = true,
                                codecType = active?.codecType ?: 0,
                                codecName = activeName,
                                sampleRate = active?.sampleRate ?: 0,
                                bitsPerSample = active?.bitsPerSample ?: 0,
                                channelMode = active?.channelMode ?: 0,
                                codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                                    activeName,
                                    active?.codecSpecific1 ?: 0L
                                ),
                                codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                                    activeName,
                                    active?.codecSpecific2 ?: 0L
                                )
                            )
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("配置设备规则", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        Text("按耳机设备自动切换规则", style = MaterialTheme.typography.titleMedium)

        if (rules.isEmpty()) {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoMode,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("暂无耳机自动切换规则", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "连上任意蓝牙耳机后，可在「状态与切换」页面或上方点击按钮为该耳机绑定专属编码、采样率与 LDAC/LHDC 音质策略。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            rules.forEach { rule ->
                val isConnectedNow = snapshot.device?.address.equals(rule.mac, ignoreCase = true)
                RuleCard(
                    rule = rule,
                    isConnectedNow = isConnectedNow,
                    onToggle = { enabled -> onToggleRule(rule.mac, enabled) },
                    onEdit = { editingRule = rule },
                    onDelete = { onDeleteRule(rule.mac) },
                    onApplyNow = { onApplyRuleNow(rule) }
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

        // 按前台应用自动切换（UsageStats）
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text("按前台应用切换编码", style = MaterialTheme.typography.titleMedium)
                HelpInfoButton(topic = CodecHelpTopics.appAutoSwitch)
            }
            FilledTonalButton(
                onClick = {
                    val active = snapshot.activeCodec
                    val firstCap = snapshot.deviceSupportedCodecs.firstOrNull()
                    val defaultCodecType = active?.codecType ?: firstCap?.codecType ?: CodecConstants.SOURCE_CODEC_TYPE_LDAC
                    val defaultCodecName = active?.codecName ?: firstCap?.codecName ?: "LDAC"
                    val defaultRate = active?.sampleRate ?: firstCap?.sampleRates?.firstOrNull() ?: 0
                    val defaultBits = active?.bitsPerSample ?: firstCap?.bitsPerSample?.firstOrNull() ?: 0
                    val defaultCh = active?.channelMode ?: firstCap?.channelModes?.firstOrNull() ?: 0
                    editingAppProfile = AppCodecProfile(
                        packageName = "",
                        appName = "",
                        enabled = true,
                        codecType = defaultCodecType,
                        codecName = defaultCodecName,
                        sampleRate = defaultRate,
                        bitsPerSample = defaultBits,
                        channelMode = defaultCh,
                        codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                            defaultCodecName,
                            active?.codecSpecific1 ?: 0L
                        ),
                        codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                            defaultCodecName,
                            active?.codecSpecific2 ?: 0L
                        )
                    )
                }
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("添加应用规则", maxLines = 1, softWrap = false)
            }
        }

        if (!hasUsagePerm || !settings.appAutoSwitchEnabled) {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when {
                            !hasUsagePerm ->
                                "当前未授予「使用情况访问权限」，无法识别前台应用（例如音乐或游戏 App）。"
                            else ->
                                "按前台应用自动切换开关尚未打开，启用后将在切入目标 App 时自动切换预设编码。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!hasUsagePerm) {
                            Button(onClick = onOpenUsageAccessSettings) {
                                Text("前往授予使用权限")
                            }
                        }
                        if (!settings.appAutoSwitchEnabled) {
                            OutlinedButton(onClick = onEnableAppAutoSwitch) {
                                Text("开启按应用切换")
                            }
                        }
                    }
                }
            }
        }

        if (appProfiles.isEmpty()) {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "尚未配置按应用切换规则（例如：进入音乐播放器切高音质，进入游戏切低延迟）。",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            appProfiles.forEach { profile ->
                AppProfileCard(
                    profile = profile,
                    onToggle = { enabled -> onToggleAppProfile(profile.packageName, enabled) },
                    onEdit = { editingAppProfile = profile },
                    onDelete = { onDeleteAppProfile(profile.packageName) }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    editingRule?.let { targetRule ->
        EditAutoRuleDialog(
            rule = targetRule,
            snapshot = snapshot,
            adaptiveSamplingEnabled = settings.adaptiveSamplingEnabled,
            onDismiss = { editingRule = null },
            onSave = { updated ->
                onSaveRule(updated)
                editingRule = null
            }
        )
    }

    editingAppProfile?.let { targetProfile ->
        EditAppProfileDialog(
            profile = targetProfile,
            snapshot = snapshot,
            adaptiveSamplingEnabled = settings.adaptiveSamplingEnabled,
            onLoadLaunchableApps = onLoadLaunchableApps,
            onDismiss = { editingAppProfile = null },
            onSave = { updated ->
                onSaveAppProfile(updated)
                editingAppProfile = null
            }
        )
    }

    if (showPasteImportDialog) {
        PasteImportJsonDialog(
            onDismiss = { showPasteImportDialog = false },
            onImport = { jsonText ->
                onImportRulesFromText(jsonText)
                showPasteImportDialog = false
            }
        )
    }
}

@Composable
private fun RuleCard(
    rule: DeviceAutoRule,
    isConnectedNow: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onApplyNow: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isConnectedNow) "${rule.deviceName} (已连接)" else rule.deviceName,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = rule.mac,
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }

            HorizontalDivider()

            val qualityPart = when {
                CodecTranslator.isLdac(rule.codecName) && rule.codecSpecific1 != 0L ->
                    " • ${CodecTranslator.ldacQualityName(rule.codecSpecific1)}"
                CodecTranslator.isLhdc(rule.codecName) && rule.codecSpecific1 != 0L ->
                    " • ${CodecTranslator.lhdcQualityName(rule.codecSpecific1)}"
                else -> ""
            }
            val latencyPart = if (CodecTranslator.isLhdc(rule.codecName) && rule.codecSpecific2 != 0L) {
                " • ${CodecTranslator.lhdcLatencyName(rule.codecSpecific2)}"
            } else ""

            Text(
                text = "${rule.codecName} • ${CodecTranslator.sampleRateShortName(rule.sampleRate)} • " +
                    "${CodecTranslator.bitsPerSampleName(rule.bitsPerSample)} • " +
                    "${CodecTranslator.channelModeName(rule.channelMode)}$qualityPart$latencyPart",
                style = MaterialTheme.typography.bodyMedium
            )

            val extras = buildList {
                add(String.format(Locale.ROOT, "延迟 %.1fs", rule.executionDelayMs / 1000f))
                rule.targetVolumePercent?.let { add("音量 $it%") }
                if (rule.twoStepSwitch) add("两步切换")
                rule.eqPreset?.let { add("EQ: ${it.label}") }
                if (!rule.peqProfileId.isNullOrBlank()) add("绑定PEQ")
                if (rule.crossfeedEnabled == true) add("音箱声场")
                if (rule.loudnessEnabled == true) add("响度增强")
                if (rule.autoStartFloatingOverlay != null) {
                    add(if (rule.autoStartFloatingOverlay) "开悬浮歌词" else "关悬浮歌词")
                }
                rule.targetVisualizerPresetKey?.let { key ->
                    val name = com.bha.assistant.data.model.VisualizerPresets.specByKey(key)?.name ?: key
                    add("工作台: $name")
                }
            }.joinToString("  |  ")
            Text(
                text = extras,
                style = MonoMetricStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isConnectedNow) {
                    OutlinedButton(onClick = onApplyNow) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("立即执行")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                IconButton(onClick = onEdit) {
                    Icon(imageVector = Icons.Rounded.Edit, contentDescription = "编辑")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun AppProfileCard(
    profile: AppCodecProfile,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(profile.appName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        profile.packageName,
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = profile.enabled, onCheckedChange = onToggle)
            }
            Text(
                text = "${profile.codecName} • ${CodecTranslator.sampleRateShortName(profile.sampleRate)} • " +
                    CodecTranslator.bitsPerSampleName(profile.bitsPerSample),
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = "编辑")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditAutoRuleDialog(
    rule: DeviceAutoRule,
    snapshot: BluetoothAudioSnapshot,
    adaptiveSamplingEnabled: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (DeviceAutoRule) -> Unit
) {
    val isSameConnectedDevice = snapshot.device?.address.equals(rule.mac, ignoreCase = true)
    val fallbackCodecs = listOf(
        CodecConstants.SOURCE_CODEC_TYPE_SBC to "SBC",
        CodecConstants.SOURCE_CODEC_TYPE_AAC to "AAC",
        CodecConstants.SOURCE_CODEC_TYPE_APTX to "aptX",
        CodecConstants.SOURCE_CODEC_TYPE_APTX_HD to "aptX HD",
        CodecConstants.SOURCE_CODEC_TYPE_LDAC to "LDAC",
        CodecConstants.SOURCE_CODEC_TYPE_LC3 to "LC3"
    )
    val availableCodecs = if (isSameConnectedDevice && snapshot.deviceSupportedCodecs.isNotEmpty()) {
        snapshot.deviceSupportedCodecs.map { it.codecType to it.codecName }.let { base ->
            if (base.any { it.first == rule.codecType }) base
            else base + (rule.codecType to rule.codecName)
        }
    } else {
        fallbackCodecs.let { base ->
            if (base.any { it.first == rule.codecType }) base
            else base + (rule.codecType to rule.codecName)
        }
    }

    var selectedCodecType by remember { mutableIntStateOf(rule.codecType) }
    var selectedCodecName by remember { mutableStateOf(rule.codecName) }
    var selectedSampleRate by remember { mutableIntStateOf(rule.sampleRate) }
    var selectedBits by remember { mutableIntStateOf(rule.bitsPerSample) }
    var selectedChannel by remember { mutableIntStateOf(rule.channelMode) }
    var selectedSpecific1 by remember { mutableLongStateOf(rule.codecSpecific1) }
    var selectedSpecific2 by remember { mutableLongStateOf(rule.codecSpecific2) }
    var delayMs by remember { mutableLongStateOf(rule.executionDelayMs) }
    var controlVolume by remember { mutableStateOf(rule.targetVolumePercent != null) }
    var volumePercent by remember { mutableFloatStateOf((rule.targetVolumePercent ?: 60).toFloat()) }
    var twoStep by remember { mutableStateOf(rule.twoStepSwitch) }
    var selectedEqPreset by remember { mutableStateOf(rule.eqPreset) }
    var loudnessMode by remember { mutableStateOf(rule.loudnessEnabled) }
    var crossfeedMode by remember { mutableStateOf(rule.crossfeedEnabled) }
    var overlayMode by remember { mutableStateOf(rule.autoStartFloatingOverlay) }
    var selectedPresetKey by remember { mutableStateOf(rule.targetVisualizerPresetKey) }

    val cap = if (isSameConnectedDevice) {
        snapshot.deviceSupportedCodecs.firstOrNull { it.codecType == selectedCodecType }
    } else null

    val sampleRates = listOf(0) + (cap?.sampleRates ?: CodecConstants.ALL_SAMPLE_RATES)
    val bitDepths = listOf(0) + (cap?.bitsPerSample ?: CodecConstants.ALL_BITS_PER_SAMPLE)
    val channels = listOf(0) + (cap?.channelModes ?: CodecConstants.ALL_CHANNEL_MODES)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑规则 • ${rule.deviceName}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("目标编解码器", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableCodecs.forEach { (type, name) ->
                        FilterChip(
                            selected = selectedCodecType == type,
                            onClick = {
                                selectedCodecType = type
                                selectedCodecName = name
                                selectedSpecific1 = 0L
                                selectedSpecific2 = 0L
                                val nextCap = if (isSameConnectedDevice) {
                                    snapshot.deviceSupportedCodecs.firstOrNull { it.codecType == type }
                                } else null
                                if (nextCap != null) {
                                    if (selectedSampleRate != 0 && !nextCap.sampleRates.contains(selectedSampleRate)) {
                                        selectedSampleRate = 0
                                    }
                                    if (selectedBits != 0 && !nextCap.bitsPerSample.contains(selectedBits)) {
                                        selectedBits = 0
                                    }
                                    if (selectedChannel != 0 && !nextCap.channelModes.contains(selectedChannel)) {
                                        selectedChannel = 0
                                    }
                                }
                            },
                            label = { Text(name) }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("采样率", style = MaterialTheme.typography.labelMedium)
                    HelpInfoButton(topic = CodecHelpTopics.sampleRate)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sampleRates.forEach { sr ->
                        FilterChip(
                            selected = selectedSampleRate == sr,
                            onClick = { selectedSampleRate = sr },
                            label = { Text(if (sr == 0) "默认" else CodecTranslator.sampleRateShortName(sr)) }
                        )
                    }
                }
                AdaptiveSamplingPriorityHint(adaptiveSamplingEnabled = adaptiveSamplingEnabled)

                Text("采样精度", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    bitDepths.forEach { b ->
                        FilterChip(
                            selected = selectedBits == b,
                            onClick = { selectedBits = b },
                            label = { Text(if (b == 0) "默认" else CodecTranslator.bitsPerSampleName(b)) }
                        )
                    }
                }

                Text("声道模式", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    channels.forEach { ch ->
                        FilterChip(
                            selected = selectedChannel == ch,
                            onClick = { selectedChannel = ch },
                            label = { Text(if (ch == 0) "默认" else CodecTranslator.channelModeName(ch)) }
                        )
                    }
                }

                if (CodecTranslator.isLdac(selectedCodecName)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LDAC 比特率档位", style = MaterialTheme.typography.labelMedium)
                        HelpInfoButton(topic = CodecHelpTopics.ldacQuality)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(0L) + CodecConstants.LDAC_QUALITY_OPTIONS).forEach { q ->
                            FilterChip(
                                selected = selectedSpecific1 == q,
                                onClick = { selectedSpecific1 = q },
                                label = { Text(CodecTranslator.ldacQualityName(q)) }
                            )
                        }
                    }
                } else if (CodecTranslator.isLhdc(selectedCodecName)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LHDC 质量档位", style = MaterialTheme.typography.labelMedium)
                        HelpInfoButton(topic = CodecHelpTopics.lhdcQuality)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(0L) + CodecConstants.LHDC_QUALITY_OPTIONS).forEach { q ->
                            FilterChip(
                                selected = CodecTranslator.matchesLhdcOption(selectedSpecific1, q),
                                onClick = { selectedSpecific1 = q },
                                label = { Text(CodecTranslator.lhdcQualityChipLabel(q)) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LHDC 延迟模式", style = MaterialTheme.typography.labelMedium)
                        HelpInfoButton(topic = CodecHelpTopics.lhdcLatency)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(0L) + CodecConstants.LHDC_LATENCY_OPTIONS).forEach { lat ->
                            FilterChip(
                                selected = CodecTranslator.matchesLhdcLatencyOption(selectedSpecific2, lat),
                                onClick = { selectedSpecific2 = lat },
                                label = { Text(CodecTranslator.lhdcLatencyName(lat)) }
                            )
                        }
                    }
                }

                Text("连接后执行延迟", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1000L, 2000L, 3000L, 5000L, 8000L, 12000L).forEach { ms ->
                        FilterChip(
                            selected = delayMs == ms,
                            onClick = { delayMs = ms },
                            label = { Text(String.format(Locale.ROOT, "%.0fs", ms / 1000f)) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "连接后设定媒体音量",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(checked = controlVolume, onCheckedChange = { controlVolume = it })
                }
                if (controlVolume) {
                    Slider(
                        value = volumePercent,
                        onValueChange = { volumePercent = it },
                        valueRange = 0f..100f
                    )
                    Text("音量：${volumePercent.roundToInt()}%", style = MonoMetricStyle)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("两步切换 (防回退)", style = MaterialTheme.typography.bodyMedium)
                        HelpInfoButton(topic = CodecHelpTopics.twoStepSwitch)
                    }
                    Switch(checked = twoStep, onCheckedChange = { twoStep = it })
                }

                Text("联动默认 EQ 预设", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedEqPreset == null,
                        onClick = { selectedEqPreset = null },
                        label = { Text("保持全局 EQ") }
                    )
                    EqPreset.entries.filter { it != EqPreset.CUSTOM }.forEach { preset ->
                        FilterChip(
                            selected = selectedEqPreset == preset,
                            onClick = { selectedEqPreset = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Text("连接时响度增强策略", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "保持全局", true to "强制开启", false to "强制关闭").forEach { (state, label) ->
                        FilterChip(
                            selected = loudnessMode == state,
                            onClick = { loudnessMode = state },
                            label = { Text(label) }
                        )
                    }
                }

                Text("Headphone Crossfeed（自然音箱声场）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "保持全局", true to "连接即开", false to "强制关闭").forEach { (state, label) ->
                        FilterChip(
                            selected = crossfeedMode == state,
                            onClick = { crossfeedMode = state },
                            label = { Text(label) }
                        )
                    }
                }

                Text("联动悬浮歌词频谱胶囊", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "不改动", true to "连上开启", false to "连上关闭").forEach { (state, label) ->
                        FilterChip(
                            selected = overlayMode == state,
                            onClick = { overlayMode = state },
                            label = { Text(label) }
                        )
                    }
                }

                Text("联动工作台频谱预置", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedPresetKey == null,
                        onClick = { selectedPresetKey = null },
                        label = { Text("保持当前工作台") }
                    )
                    com.bha.assistant.data.model.VisualizerPresets.ALL_PRESETS.take(8).forEach { spec ->
                        FilterChip(
                            selected = selectedPresetKey == spec.key,
                            onClick = { selectedPresetKey = spec.key },
                            label = { Text(spec.name) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        rule.copy(
                            codecType = selectedCodecType,
                            codecName = selectedCodecName,
                            sampleRate = selectedSampleRate,
                            bitsPerSample = selectedBits,
                            channelMode = selectedChannel,
                            codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                                selectedCodecName,
                                selectedSpecific1
                            ),
                            codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                                selectedCodecName,
                                selectedSpecific2
                            ),
                            executionDelayMs = delayMs,
                            targetVolumePercent = if (controlVolume) volumePercent.roundToInt() else null,
                            twoStepSwitch = twoStep,
                            eqPreset = selectedEqPreset,
                            loudnessEnabled = loudnessMode,
                            crossfeedEnabled = crossfeedMode,
                            autoStartFloatingOverlay = overlayMode,
                            targetVisualizerPresetKey = selectedPresetKey
                        )
                    )
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditAppProfileDialog(
    profile: AppCodecProfile,
    snapshot: BluetoothAudioSnapshot,
    adaptiveSamplingEnabled: Boolean = false,
    onLoadLaunchableApps: suspend () -> List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (AppCodecProfile) -> Unit
) {
    var packageName by remember { mutableStateOf(profile.packageName) }
    var appName by remember { mutableStateOf(profile.appName) }
    var launchableApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var appSearch by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        launchableApps = onLoadLaunchableApps()
    }

    val isNewProfile = profile.packageName.isBlank()
    val codecs = if (snapshot.deviceSupportedCodecs.isNotEmpty()) {
        snapshot.deviceSupportedCodecs.map { it.codecType to it.codecName }.let { base ->
            if (isNewProfile || base.any { it.first == profile.codecType }) base
            else base + (profile.codecType to profile.codecName)
        }
    } else {
        listOf(
            CodecConstants.SOURCE_CODEC_TYPE_LDAC to "LDAC",
            CodecConstants.SOURCE_CODEC_TYPE_AAC to "AAC",
            CodecConstants.SOURCE_CODEC_TYPE_SBC to "SBC",
            CodecConstants.SOURCE_CODEC_TYPE_APTX to "aptX",
            CodecConstants.SOURCE_CODEC_TYPE_APTX_HD to "aptX HD",
            CodecConstants.SOURCE_CODEC_TYPE_LC3 to "LC3"
        ).let { base ->
            if (isNewProfile || base.any { it.first == profile.codecType }) base
            else base + (profile.codecType to profile.codecName)
        }
    }

    var selectedCodecType by remember { mutableIntStateOf(profile.codecType) }
    var selectedCodecName by remember { mutableStateOf(profile.codecName) }
    var selectedSampleRate by remember { mutableIntStateOf(profile.sampleRate) }
    var selectedBits by remember { mutableIntStateOf(profile.bitsPerSample) }
    var selectedChannel by remember { mutableIntStateOf(profile.channelMode) }
    var selectedSpecific1 by remember { mutableLongStateOf(profile.codecSpecific1) }
    var selectedSpecific2 by remember { mutableLongStateOf(profile.codecSpecific2) }

    val cap = snapshot.deviceSupportedCodecs.firstOrNull { it.codecType == selectedCodecType }
    val sampleRates = listOf(0) + (cap?.sampleRates ?: CodecConstants.ALL_SAMPLE_RATES)
    val bitDepths = listOf(0) + (cap?.bitsPerSample ?: CodecConstants.ALL_BITS_PER_SAMPLE)
    val channels = listOf(0) + (cap?.channelModes ?: CodecConstants.ALL_CHANNEL_MODES)

    val filteredApps = remember(launchableApps, appSearch) {
        val q = appSearch.trim().lowercase()
        if (q.isEmpty()) launchableApps.take(12)
        else launchableApps.filter {
            it.second.lowercase().contains(q) || it.first.lowercase().contains(q)
        }.take(12)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNewProfile) "新建应用编码规则" else "编辑应用规则") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isNewProfile) {
                    OutlinedTextField(
                        value = appSearch,
                        onValueChange = { appSearch = it },
                        label = { Text("搜索已安装应用名称或包名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (filteredApps.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            filteredApps.forEach { (pkg, label) ->
                                FilterChip(
                                    selected = packageName == pkg,
                                    onClick = {
                                        packageName = pkg
                                        appName = label
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = packageName,
                    onValueChange = { if (isNewProfile) packageName = it },
                    enabled = isNewProfile,
                    label = { Text("应用包名 (packageName)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text("显示名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("编解码器", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    codecs.forEach { (type, name) ->
                        FilterChip(
                            selected = selectedCodecType == type,
                            onClick = {
                                selectedCodecType = type
                                selectedCodecName = name
                                selectedSpecific1 = 0L
                                selectedSpecific2 = 0L
                                val nextCap = snapshot.deviceSupportedCodecs.firstOrNull { it.codecType == type }
                                if (nextCap != null) {
                                    if (selectedSampleRate != 0 && !nextCap.sampleRates.contains(selectedSampleRate)) {
                                        selectedSampleRate = 0
                                    }
                                    if (selectedBits != 0 && !nextCap.bitsPerSample.contains(selectedBits)) {
                                        selectedBits = 0
                                    }
                                    if (selectedChannel != 0 && !nextCap.channelModes.contains(selectedChannel)) {
                                        selectedChannel = 0
                                    }
                                }
                            },
                            label = { Text(name) }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("采样率", style = MaterialTheme.typography.labelMedium)
                    HelpInfoButton(topic = CodecHelpTopics.sampleRate)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sampleRates.forEach { sr ->
                        FilterChip(
                            selected = selectedSampleRate == sr,
                            onClick = { selectedSampleRate = sr },
                            label = { Text(if (sr == 0) "默认" else CodecTranslator.sampleRateShortName(sr)) }
                        )
                    }
                }
                AdaptiveSamplingPriorityHint(adaptiveSamplingEnabled = adaptiveSamplingEnabled)

                Text("采样精度", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    bitDepths.forEach { b ->
                        FilterChip(
                            selected = selectedBits == b,
                            onClick = { selectedBits = b },
                            label = { Text(if (b == 0) "默认" else CodecTranslator.bitsPerSampleName(b)) }
                        )
                    }
                }

                Text("声道模式", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    channels.forEach { ch ->
                        FilterChip(
                            selected = selectedChannel == ch,
                            onClick = { selectedChannel = ch },
                            label = { Text(if (ch == 0) "默认" else CodecTranslator.channelModeName(ch)) }
                        )
                    }
                }

                if (CodecTranslator.isLhdc(selectedCodecName)) {
                    Text("LHDC 质量档位", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(0L) + CodecConstants.LHDC_QUALITY_OPTIONS).forEach { q ->
                            FilterChip(
                                selected = CodecTranslator.matchesLhdcOption(selectedSpecific1, q),
                                onClick = { selectedSpecific1 = q },
                                label = { Text(CodecTranslator.lhdcQualityChipLabel(q)) }
                            )
                        }
                    }
                    Text("LHDC 延迟模式", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(0L) + CodecConstants.LHDC_LATENCY_OPTIONS).forEach { lat ->
                            FilterChip(
                                selected = CodecTranslator.matchesLhdcLatencyOption(selectedSpecific2, lat),
                                onClick = { selectedSpecific2 = lat },
                                label = { Text(CodecTranslator.lhdcLatencyName(lat)) }
                            )
                        }
                    }
                } else if (CodecTranslator.isLdac(selectedCodecName)) {
                    Text("LDAC 档位", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf(0L) + CodecConstants.LDAC_QUALITY_OPTIONS).forEach { q ->
                            FilterChip(
                                selected = selectedSpecific1 == q,
                                onClick = { selectedSpecific1 = q },
                                label = { Text(CodecTranslator.ldacQualityName(q)) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = packageName.isNotBlank(),
                onClick = {
                    val finalPkg = packageName.trim()
                    val finalName = appName.trim().ifBlank { finalPkg }
                    onSave(
                        profile.copy(
                            packageName = finalPkg,
                            appName = finalName,
                            codecType = selectedCodecType,
                            codecName = selectedCodecName,
                            sampleRate = selectedSampleRate,
                            bitsPerSample = selectedBits,
                            channelMode = selectedChannel,
                            codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                                selectedCodecName,
                                selectedSpecific1
                            ),
                            codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                                selectedCodecName,
                                selectedSpecific2
                            )
                        )
                    )
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun PasteImportJsonDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit
) {
    var jsonText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("粘贴规则 JSON 导入") },
        text = {
            OutlinedTextField(
                value = jsonText,
                onValueChange = { jsonText = it },
                label = { Text("粘贴 RulesBackupPayload 或规则数组 JSON") },
                minLines = 5,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                enabled = jsonText.isNotBlank(),
                onClick = { onImport(jsonText) }
            ) {
                Text("导入合并")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

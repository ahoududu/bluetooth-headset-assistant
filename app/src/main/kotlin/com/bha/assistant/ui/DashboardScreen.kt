package com.bha.assistant.ui

import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bha.assistant.bluetooth.AuditItemStatus
import com.bha.assistant.bluetooth.BleRssiMonitor
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.bluetooth.LosslessAuditEngine
import com.bha.assistant.bluetooth.LosslessAuditReport
import com.bha.assistant.bluetooth.SrcMatchStatus
import com.bha.assistant.data.model.ActiveAudioTrack
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.CodecCapability
import com.bha.assistant.data.model.CodecError
import com.bha.assistant.data.model.CodecPresetRequest
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.HfpCallState
import com.bha.assistant.data.model.LastDisconnectRecord
import com.bha.assistant.data.model.LeAudioState
import com.bha.assistant.data.model.UsbDacInfo
import com.bha.assistant.ui.theme.MonoMetricStyle
import com.bha.assistant.ui.theme.StatusConnectedAccent
import com.bha.assistant.ui.theme.StatusWarningAccent
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    snapshot: BluetoothAudioSnapshot,
    draftConfig: CodecPresetRequest?,
    connectedDevices: List<Pair<String, String>>,
    existingRules: List<DeviceAutoRule>,
    audioFxSettings: AudioFxSettings = AudioFxSettings(),
    lastDisconnectRecord: LastDisconnectRecord? = null,
    onRequestPermissions: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onRefresh: () -> Unit,
    onSelectActiveDevice: (String) -> Unit,
    onRequestCdmAssociation: () -> Unit,
    onApplyQuickPreset: (CodecQuickPreset) -> Unit,
    onApplyStableBitrateFallback: () -> Unit = {},
    onPlayFinderTone: () -> Unit = {},
    onStopFinderTone: () -> Unit = {},
    onProbeRssi: () -> Unit = {},
    onOpenAudioLabTab: () -> Unit = {},
    onSelectCodec: (Int, Boolean) -> Unit,
    onUpdateSampleRate: (Int, Boolean) -> Unit,
    onUpdateBitsPerSample: (Int, Boolean) -> Unit,
    onUpdateChannelMode: (Int, Boolean) -> Unit,
    onUpdateCodecSpecific1: (Long, Boolean) -> Unit,
    onUpdateCodecSpecific2: (Long, Boolean) -> Unit,
    onApplyDraftBatch: () -> Unit,
    onResetDraft: () -> Unit,
    onSetMediaVolume: (Int) -> Unit,
    onSaveAutoRule: (delayMs: Long, targetVolume: Int?, twoStep: Boolean, eqPreset: EqPreset?, loudnessEnabled: Boolean?) -> Unit,
    onShowMessage: (String) -> Unit = {},
    adaptiveSamplingEnabled: Boolean = false,
    instantSwitch: Boolean? = null,
    onToggleInstantSwitch: ((Boolean) -> Unit)? = null
) {
    var localInstantSwitch by rememberSaveable { mutableStateOf(true) }
    val instantCodecSwitch = instantSwitch ?: localInstantSwitch
    val handleToggleInstantSwitch: (Boolean) -> Unit = { next ->
        localInstantSwitch = next
        if (onToggleInstantSwitch != null) {
            onToggleInstantSwitch(next)
        } else if (next) {
            onResetDraft()
        }
    }
    var showSaveRuleDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideLayout = maxWidth >= 840.dp && snapshot.connectionState == ConnectionState.CONNECTED

        if (isWideLayout) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ConnectedLeftStatusColumn(
                        snapshot = snapshot,
                        audioFxSettings = audioFxSettings,
                        lastDisconnectRecord = lastDisconnectRecord,
                        connectedDevices = connectedDevices,
                        existingRules = existingRules,
                        onSelectActiveDevice = onSelectActiveDevice,
                        onRequestCdmAssociation = onRequestCdmAssociation,
                        onSetMediaVolume = onSetMediaVolume,
                        onOpenSaveRuleDialog = { showSaveRuleDialog = true },
                        onApplyStableBitrateFallback = onApplyStableBitrateFallback,
                        onPlayFinderTone = onPlayFinderTone,
                        onStopFinderTone = onStopFinderTone,
                        onProbeRssi = onProbeRssi,
                        onOpenAudioLabTab = onOpenAudioLabTab,
                        onRefresh = onRefresh,
                        onShowMessage = onShowMessage,
                        includeCapabilities = true
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuickPresetsCard(
                        snapshot = snapshot,
                        onApplyQuickPreset = onApplyQuickPreset
                    )
                    CodecConfigurationCard(
                        snapshot = snapshot,
                        draftConfig = draftConfig,
                        adaptiveSamplingEnabled = adaptiveSamplingEnabled,
                        instantSwitch = instantCodecSwitch,
                        onToggleInstantSwitch = handleToggleInstantSwitch,
                        onSelectCodec = { type -> onSelectCodec(type, instantCodecSwitch) },
                        onUpdateSampleRate = { sr -> onUpdateSampleRate(sr, instantCodecSwitch) },
                        onUpdateBitsPerSample = { bps -> onUpdateBitsPerSample(bps, instantCodecSwitch) },
                        onUpdateChannelMode = { ch -> onUpdateChannelMode(ch, instantCodecSwitch) },
                        onUpdateCodecSpecific1 = { q -> onUpdateCodecSpecific1(q, instantCodecSwitch) },
                        onUpdateCodecSpecific2 = { lat -> onUpdateCodecSpecific2(lat, instantCodecSwitch) },
                        onApplyDraftBatch = onApplyDraftBatch,
                        onResetDraft = onResetDraft
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (snapshot.connectionState) {
                    ConnectionState.PERMISSION_REQUIRED -> {
                        if (connectedDevices.size > 1) {
                            MultiDeviceSelectorRow(
                                devices = connectedDevices,
                                selectedMac = snapshot.device?.address,
                                onSelect = onSelectActiveDevice
                            )
                        }
                        StatusActionCard(
                            icon = Icons.Rounded.WarningAmber,
                            title = "需要蓝牙连接权限",
                            description = "请授予「附近设备 / 蓝牙连接」权限，才能读取当前蓝牙耳机型号、电量与编解码器参数。",
                            actionLabel = "授予蓝牙权限",
                            isWarning = true,
                            onAction = onRequestPermissions
                        )
                    }
                    ConnectionState.BLUETOOTH_OFF -> {
                        StatusActionCard(
                            icon = Icons.Rounded.BluetoothDisabled,
                            title = "蓝牙未开启",
                            description = "请开启手机蓝牙并连接 A2DP 蓝牙耳机。",
                            actionLabel = "前往蓝牙设置",
                            isWarning = true,
                            onAction = onOpenBluetoothSettings
                        )
                    }
                    ConnectionState.CONNECTING -> {
                        StatusActionCard(
                            icon = Icons.Rounded.Bluetooth,
                            title = "正在连接蓝牙音频服务…",
                            description = "正在绑定系统 BluetoothA2dp 代理并读取已连接设备。",
                            actionLabel = "立即刷新",
                            isWarning = false,
                            onAction = onRefresh
                        )
                    }
                    ConnectionState.NO_DEVICE_CONNECTED -> {
                        snapshot.usbDacInfo?.let { dac ->
                            UsbDacHardwareCard(dac = dac, onOpenAudioLab = onOpenAudioLabTab)
                        }
                        if (lastDisconnectRecord != null) {
                            DisconnectMemoryAndFinderCard(
                                record = lastDisconnectRecord,
                                onPlayFinderTone = onPlayFinderTone,
                                onStopFinderTone = onStopFinderTone
                            )
                        }
                        StatusActionCard(
                            icon = Icons.Rounded.Headphones,
                            title = "当前没有已连接的蓝牙耳机",
                            description = "连接支持 A2DP 的蓝牙耳机或音箱后，这里将展示实时编码器、采样率与比特率详情。",
                            actionLabel = "打开系统蓝牙设置",
                            isWarning = false,
                            onAction = onOpenBluetoothSettings
                        )
                    }
                    ConnectionState.UNSUPPORTED -> {
                        StatusActionCard(
                            icon = Icons.Rounded.WarningAmber,
                            title = "当前系统限制了编码接口",
                            description = "该设备系统限制或不支持 BluetoothA2dp 编解码器反射接口，无法读写蓝牙编码器参数。",
                            actionLabel = "重试检测",
                            isWarning = true,
                            onAction = onRefresh
                        )
                    }
                    ConnectionState.CONNECTED -> {
                        ConnectedLeftStatusColumn(
                            snapshot = snapshot,
                            audioFxSettings = audioFxSettings,
                            lastDisconnectRecord = lastDisconnectRecord,
                            connectedDevices = connectedDevices,
                            existingRules = existingRules,
                            onSelectActiveDevice = onSelectActiveDevice,
                            onRequestCdmAssociation = onRequestCdmAssociation,
                            onSetMediaVolume = onSetMediaVolume,
                            onOpenSaveRuleDialog = { showSaveRuleDialog = true },
                            onApplyStableBitrateFallback = onApplyStableBitrateFallback,
                            onPlayFinderTone = onPlayFinderTone,
                            onStopFinderTone = onStopFinderTone,
                            onProbeRssi = onProbeRssi,
                            onOpenAudioLabTab = onOpenAudioLabTab,
                            onRefresh = onRefresh,
                            onShowMessage = onShowMessage,
                            includeCapabilities = false
                        )
                        QuickPresetsCard(
                            snapshot = snapshot,
                            onApplyQuickPreset = onApplyQuickPreset
                        )
                        CodecConfigurationCard(
                            snapshot = snapshot,
                            draftConfig = draftConfig,
                            adaptiveSamplingEnabled = adaptiveSamplingEnabled,
                            instantSwitch = instantCodecSwitch,
                            onToggleInstantSwitch = handleToggleInstantSwitch,
                            onSelectCodec = { type -> onSelectCodec(type, instantCodecSwitch) },
                            onUpdateSampleRate = { sr -> onUpdateSampleRate(sr, instantCodecSwitch) },
                            onUpdateBitsPerSample = { bps -> onUpdateBitsPerSample(bps, instantCodecSwitch) },
                            onUpdateChannelMode = { ch -> onUpdateChannelMode(ch, instantCodecSwitch) },
                            onUpdateCodecSpecific1 = { q -> onUpdateCodecSpecific1(q, instantCodecSwitch) },
                            onUpdateCodecSpecific2 = { lat -> onUpdateCodecSpecific2(lat, instantCodecSwitch) },
                            onApplyDraftBatch = onApplyDraftBatch,
                            onResetDraft = onResetDraft
                        )
                        SupportedCapabilitiesCard(snapshot = snapshot)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showSaveRuleDialog && snapshot.device != null) {
        val currentMac = snapshot.device.address
        val prevRule = existingRules.firstOrNull { it.mac.equals(currentMac, ignoreCase = true) }
        SaveCurrentAsRuleDialog(
            deviceName = snapshot.device.name,
            codecName = snapshot.deviceSupportedCodecs
                .firstOrNull { it.codecType == (draftConfig?.codecType ?: snapshot.activeCodec?.codecType) }
                ?.codecName
                ?: snapshot.activeCodec?.codecName
                ?: "当前编码",
            initialDelayMs = prevRule?.executionDelayMs ?: 3000L,
            initialVolumePercent = prevRule?.targetVolumePercent,
            initialTwoStep = prevRule?.twoStepSwitch ?: false,
            initialEqPreset = prevRule?.eqPreset,
            initialLoudnessEnabled = prevRule?.loudnessEnabled,
            onDismiss = { showSaveRuleDialog = false },
            onConfirm = { delayMs, vol, twoStep, eqPreset, loudness ->
                onSaveAutoRule(delayMs, vol, twoStep, eqPreset, loudness)
                showSaveRuleDialog = false
            }
        )
    }
}

@Composable
private fun ConnectedLeftStatusColumn(
    snapshot: BluetoothAudioSnapshot,
    audioFxSettings: AudioFxSettings,
    lastDisconnectRecord: LastDisconnectRecord?,
    connectedDevices: List<Pair<String, String>>,
    existingRules: List<DeviceAutoRule>,
    onSelectActiveDevice: (String) -> Unit,
    onRequestCdmAssociation: () -> Unit,
    onSetMediaVolume: (Int) -> Unit,
    onOpenSaveRuleDialog: () -> Unit,
    onApplyStableBitrateFallback: () -> Unit,
    onPlayFinderTone: () -> Unit,
    onStopFinderTone: () -> Unit,
    onProbeRssi: () -> Unit,
    onOpenAudioLabTab: () -> Unit,
    onRefresh: () -> Unit,
    onShowMessage: (String) -> Unit,
    includeCapabilities: Boolean
) {
    val device = snapshot.device
    if (connectedDevices.size > 1) {
        MultiDeviceSelectorRow(
            devices = connectedDevices,
            selectedMac = device?.address,
            onSelect = onSelectActiveDevice
        )
    }
    snapshot.usbDacInfo?.let { dac ->
        UsbDacHardwareCard(dac = dac, onOpenAudioLab = onOpenAudioLabTab)
    }
    val cdmRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    if (device != null && (
            (cdmRequired && !device.isCdmAssociated) ||
                snapshot.lastError == CodecError.NEED_BLUETOOTH_PRIVILEGED ||
                snapshot.lastError == CodecError.DEVICE_NOT_ASSOCIATED
            )
    ) {
        CdmAuthCard(onRequestCdmAssociation)
    }
    if (snapshot.isHighResSuspendedForCall || snapshot.hfpState == HfpCallState.AUDIO_ACTIVE) {
        HfpCallBanner(snapshot.hfpDeviceName)
    }
    if (snapshot.leAudioState == LeAudioState.CONNECTED) {
        LeAudioConnectedBanner(snapshot.leAudioDeviceName, snapshot.leAudioDetail)
    }
    DeviceAndCodecTelemetryCard(
        snapshot = snapshot,
        hasExistingRule = existingRules.any { it.mac.equals(device?.address, ignoreCase = true) },
        onSetMediaVolume = onSetMediaVolume,
        onOpenSaveRuleDialog = onOpenSaveRuleDialog,
        onRefresh = onRefresh,
        onShowMessage = onShowMessage
    )
    LinkStabilityAndLosslessAuditCard(
        snapshot = snapshot,
        audioFxSettings = audioFxSettings,
        lastDisconnectRecord = lastDisconnectRecord,
        onRefresh = onRefresh,
        onApplyStableFallback = onApplyStableBitrateFallback,
        onPlayFinderTone = onPlayFinderTone,
        onStopFinderTone = onStopFinderTone,
        onProbeRssi = onProbeRssi
    )
    if (includeCapabilities) {
        SupportedCapabilitiesCard(snapshot = snapshot)
    }
}

@Composable
private fun HfpCallBanner(deviceName: String?) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.78f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "HFP 通话/语音占线：高清编码暂挂",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${deviceName ?: "当前耳机"} 正在通过免提通话链路传输语音，挂断后应用将延迟 1.2s 自动重检并恢复高清编码。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

@Composable
private fun LeAudioConnectedBanner(
    deviceName: String?,
    detail: com.bha.assistant.data.model.LeAudioDetailInfo?
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "检测到 LE Audio / LC3 链路已连接",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "当前活跃 LE Audio 设备：${deviceName ?: "已连接"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            if (detail != null) {
                val specParts = buildList {
                    add(detail.codecName)
                    if (detail.sampleRateHz > 0) add("${detail.sampleRateHz / 1000f} kHz")
                    if (detail.bitsPerSample > 0) add("${detail.bitsPerSample} bit")
                    if (detail.frameDurationLabel.isNotBlank()) add("帧长 ${detail.frameDurationLabel}")
                    if (detail.bitrateKbps > 0) add("${detail.bitrateKbps} kbps")
                    if (detail.channelCount > 0) add("${detail.channelCount}ch")
                }.joinToString(" · ")
                Text(
                    text = specParts,
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsbDacHardwareCard(
    dac: UsbDacInfo,
    onOpenAudioLab: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "USB 有线小尾巴 DAC 已接入：${dac.productName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenAudioLab) { Text("调音 / PEQ") }
            }
            val rates = if (dac.sampleRatesHz.isNotEmpty()) {
                dac.sampleRatesHz.joinToString(" / ") { "${it / 1000f}k" }
            } else "自适应"
            val encs = if (dac.encodingLabels.isNotEmpty()) dac.encodingLabels.joinToString(" · ") else "PCM"
            Text(
                text = "支持采样率：$rates Hz  •  编码格式：$encs",
                style = MonoMetricStyle,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisconnectMemoryAndFinderCard(
    record: LastDisconnectRecord,
    onPlayFinderTone: () -> Unit,
    onStopFinderTone: () -> Unit
) {
    val timeText = remember(record.timestampMs) {
        java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(record.timestampMs))
    }
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("上次蓝牙断开记忆 & 找耳机", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${record.deviceName} (${record.mac.ifBlank { "未知 MAC" }}) • $timeText • ${record.note}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onPlayFinderTone) { Text("播放高穿透找耳机音") }
                OutlinedButton(onClick = onStopFinderTone) { Text("停止") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkStabilityAndLosslessAuditCard(
    snapshot: BluetoothAudioSnapshot,
    audioFxSettings: AudioFxSettings,
    lastDisconnectRecord: LastDisconnectRecord?,
    onRefresh: () -> Unit,
    onApplyStableFallback: () -> Unit,
    onPlayFinderTone: () -> Unit,
    onStopFinderTone: () -> Unit,
    onProbeRssi: () -> Unit
) {
    var auditReport by remember { mutableStateOf<LosslessAuditReport?>(null) }
    val stats = snapshot.stabilityStats
    val activeCodec = snapshot.activeCodec
    val isLdacOrLhdc = activeCodec != null &&
        (CodecTranslator.isLdac(activeCodec.codecName) || CodecTranslator.isLhdc(activeCodec.codecName))

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("链路稳定性 & 无损 SRC 一键体检", style = MaterialTheme.typography.titleSmall)
                if (isLdacOrLhdc && stats.unexpectedDowngradeCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "降档 ${stats.unexpectedDowngradeCount} 次",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (isLdacOrLhdc) {
                val mins = if (stats.sessionStartMs > 0L) {
                    ((System.currentTimeMillis() - stats.sessionStartMs) / 60_000L).coerceAtLeast(0L)
                } else 0L
                Text(
                    text = "本次连接 ${mins} 分钟 · 编码切换 ${stats.switchCount} 次 · 异常降档 ${stats.unexpectedDowngradeCount} 次" +
                        (stats.lastDowngradeNote?.let { "\n最近降档：$it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = "一次性核验 AudioFlinger 音轨、蓝牙 SRC、Spatializer、AudioFX 介入与播放器无损设置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            lastDisconnectRecord?.let { rec ->
                val tStr = remember(rec.timestampMs) {
                    java.text.SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(java.util.Date(rec.timestampMs))
                }
                Text(
                    text = "上次断连记忆：${rec.deviceName} · $tStr · ${rec.note}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            snapshot.auracastStatus?.let { aura ->
                Text(
                    text = "Auracast 广播：${aura.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (aura.isHardwareSupported) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            snapshot.currentRssiDbm?.let { rssi ->
                val histStr = if (snapshot.rssiHistoryDbm.size > 1) {
                    "  • 趋势：" + snapshot.rssiHistoryDbm.takeLast(6).joinToString("→")
                } else ""
                Text(
                    text = "蓝牙信号强度：${BleRssiMonitor.classifySignalDbm(rssi)}$histStr",
                    style = MonoMetricStyle,
                    color = if (rssi <= -80) StatusWarningAccent else MaterialTheme.colorScheme.primary
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(onClick = {
                    onRefresh()
                    auditReport = LosslessAuditEngine.audit(snapshot, audioFxSettings)
                }) {
                    Text("开始全链路无损体检")
                }
                OutlinedButton(onClick = onProbeRssi) {
                    Text("测信号 RSSI")
                }
                if (isLdacOrLhdc && (stats.shouldSuggestStableFallback || stats.unexpectedDowngradeCount > 0)) {
                    OutlinedButton(onClick = onApplyStableFallback) {
                        Text("切至稳连 660k/均衡档")
                    }
                }
                OutlinedButton(onClick = onPlayFinderTone) {
                    Text("耳机找回提示音")
                }
                OutlinedButton(onClick = onStopFinderTone) {
                    Text("停音")
                }
            }
        }
    }

    auditReport?.let { report ->
        AlertDialog(
            onDismissRequest = { auditReport = null },
            title = { Text("全链路无损体检报告") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = if (report.scorePercent >= 85) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = report.headline,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    report.checks.forEach { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "[${item.status.label}] ${item.title}",
                                style = MaterialTheme.typography.labelLarge,
                                color = when (item.status) {
                                    AuditItemStatus.PASS -> StatusConnectedAccent
                                    AuditItemStatus.WARN -> StatusWarningAccent
                                    AuditItemStatus.INFO -> MaterialTheme.colorScheme.primary
                                }
                            )
                            Text(item.summary, style = MaterialTheme.typography.bodySmall)
                            Text(
                                item.suggestion,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider()
                    }
                    Text("播放器设置建议", style = MaterialTheme.typography.titleSmall)
                    Text(report.playerAdvice, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = { auditReport = null }) { Text("知道了") }
            }
        )
    }
}

@Composable
private fun CdmAuthCard(onRequestCdmAssociation: () -> Unit) {
    StatusActionCard(
        icon = Icons.Rounded.Link,
        title = "建议完成伴侣设备授权（Android 13/14+ 必选）",
        description = "高版本 Android 要求应用通过 CompanionDeviceManager 与目标耳机关联，才能免 Root 读取/修改蓝牙编解码器。",
        actionLabel = "关联此蓝牙设备",
        isWarning = true,
        helpTopic = CodecHelpTopics.cdmAuth,
        onAction = onRequestCdmAssociation
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MultiDeviceSelectorRow(
    devices: List<Pair<String, String>>,
    selectedMac: String?,
    onSelect: (String) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "已连接多台音频设备（点击切换控制对象）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                devices.forEach { (name, mac) ->
                    FilterChip(
                        selected = mac.equals(selectedMac, ignoreCase = true),
                        onClick = { onSelect(mac) },
                        label = { Text(name) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    actionLabel: String,
    isWarning: Boolean,
    helpTopic: HelpTopic? = null,
    onAction: () -> Unit
) {
    val containerColor = if (isWarning) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isWarning) StatusWarningAccent else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (helpTopic != null) {
                    HelpInfoButton(topic = helpTopic)
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceAndCodecTelemetryCard(
    snapshot: BluetoothAudioSnapshot,
    hasExistingRule: Boolean,
    onSetMediaVolume: (Int) -> Unit,
    onOpenSaveRuleDialog: () -> Unit,
    onRefresh: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val device = snapshot.device ?: return
    val codec = snapshot.activeCodec
    var isDraggingVol by remember { mutableStateOf(false) }
    var sliderVol by remember { mutableFloatStateOf(device.mediaVolumePercent.toFloat()) }
    androidx.compose.runtime.LaunchedEffect(device.mediaVolumePercent, isDraggingVol) {
        if (!isDraggingVol) {
            sliderVol = device.mediaVolumePercent.toFloat()
        }
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = StatusConnectedAccent
                        )
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (codec != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = codec.codecName,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold,
                                softWrap = false,
                                maxLines = 1
                            )
                        }
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = device.address,
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = false
                    )
                    val cdmNeeded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    val cdmBadgeText = when {
                        device.isCdmAssociated -> "已伴侣授权"
                        cdmNeeded -> "未伴侣授权"
                        else -> "免伴侣授权"
                    }
                    Surface(
                        color = when {
                            device.isCdmAssociated -> MaterialTheme.colorScheme.tertiaryContainer
                            cdmNeeded -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = cdmBadgeText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            softWrap = false,
                            maxLines = 1,
                            color = when {
                                device.isCdmAssociated -> MaterialTheme.colorScheme.onTertiaryContainer
                                cdmNeeded -> MaterialTheme.colorScheme.onErrorContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    HelpInfoButton(topic = CodecHelpTopics.cdmAuth)
                }
            }

            if (codec != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (codec.isMeasuredBitrate) "比特率 / 音质档位" else "参考比特率",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    softWrap = false
                                )
                            }
                            Text(
                                text = codec.bitrateLabel ?: "自动协商",
                                style = MonoMetricStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!codec.latencyLabel.isNullOrBlank()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                itemVerticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "LHDC 延迟模式",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    softWrap = false
                                )
                                Text(
                                    text = codec.latencyLabel,
                                    style = MonoMetricStyle,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }

                // 2x2 编码核心参数格（等高对齐）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricBox(
                        label = "输出采样率",
                        value = CodecTranslator.sampleRateName(codec.sampleRate),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    MetricBox(
                        label = "采样精度 (位深)",
                        value = CodecTranslator.bitsPerSampleName(codec.bitsPerSample),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricBox(
                        label = "声道模式",
                        value = CodecTranslator.channelModeName(codec.channelMode),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    MetricBox(
                        label = "主音源采样率",
                        value = when {
                            !snapshot.hasDumpPermission -> "需 ADB DUMP"
                            snapshot.sourceSampleRateHz != null -> "${snapshot.sourceSampleRateHz} Hz"
                            snapshot.sourceTracks.isNotEmpty() -> "仅暂停/静音流"
                            else -> "无活跃音频流"
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }

                // 多音源探测 + SRC 重采样对比面板
                SourceTracksAndSrcPanel(
                    snapshot = snapshot,
                    outputSampleRateMask = codec.sampleRate,
                    onRefresh = onRefresh,
                    onShowMessage = onShowMessage
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if ((android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !device.isCdmAssociated) ||
                            snapshot.lastError == CodecError.NEED_BLUETOOTH_PRIVILEGED
                        ) {
                            "尚未获得伴侣设备读码授权：请点击上方「关联此蓝牙设备」并允许访问后读取实时编码、采样率与比特率。"
                        } else {
                            "正在同步蓝牙协议栈编码详情，可点击右上角刷新按钮重试。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = if (device.batteryLevel in 0..100) {
                            "耳机电量 ${device.batteryLevel}%"
                        } else {
                            "耳机电量 N/A"
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "媒体音量 ${sliderVol.roundToInt()}%",
                        style = MonoMetricStyle
                    )
                }
            }

            if (device.triBattery.hasTriDetail) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    device.triBattery.leftPercent?.let { lv ->
                        AssistChip(onClick = {}, label = { Text("左耳 $lv%") })
                    }
                    device.triBattery.rightPercent?.let { rv ->
                        AssistChip(onClick = {}, label = { Text("右耳 $rv%") })
                    }
                    device.triBattery.casePercent?.let { cv ->
                        AssistChip(onClick = {}, label = { Text("充电仓 $cv%") })
                    }
                }
            }

            Slider(
                value = sliderVol,
                onValueChange = {
                    isDraggingVol = true
                    sliderVol = it
                },
                onValueChangeFinished = {
                    isDraggingVol = false
                    onSetMediaVolume(sliderVol.roundToInt())
                },
                valueRange = 0f..100f
            )

            FilledTonalButton(
                onClick = onOpenSaveRuleDialog,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoMode,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (hasExistingRule) "更新此耳机的连接自动切换规则" else "设为连接后自动切换规则")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceTracksAndSrcPanel(
    snapshot: BluetoothAudioSnapshot,
    outputSampleRateMask: Int,
    onRefresh: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val srcAnalysis = CodecTranslator.analyzeSrcMatch(
        sourceSampleRateHz = snapshot.sourceSampleRateHz,
        outputSampleRateMask = outputSampleRateMask
    )

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "多音源与 SRC 检测",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = false
                    )
                    HelpInfoButton(topic = CodecHelpTopics.sourceTrackAndSrc)
                }

                val badgeBg = when (srcAnalysis.status) {
                    SrcMatchStatus.MATCHED -> MaterialTheme.colorScheme.tertiaryContainer
                    SrcMatchStatus.RESAMPLED_UP,
                    SrcMatchStatus.RESAMPLED_DOWN -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f)
                    SrcMatchStatus.NO_ACTIVE_SOURCE -> MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val badgeFg = when (srcAnalysis.status) {
                    SrcMatchStatus.MATCHED -> MaterialTheme.colorScheme.onTertiaryContainer
                    SrcMatchStatus.RESAMPLED_UP,
                    SrcMatchStatus.RESAMPLED_DOWN -> MaterialTheme.colorScheme.onErrorContainer
                    SrcMatchStatus.NO_ACTIVE_SOURCE -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(color = badgeBg, shape = RoundedCornerShape(999.dp)) {
                    Text(
                        text = if (snapshot.hasDumpPermission) srcAnalysis.label else "未授 DUMP 权限",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (snapshot.hasDumpPermission && snapshot.sourceTracks.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    snapshot.sourceTracks.forEach { track ->
                        SourceTrackChip(track = track)
                    }
                }
            } else if (snapshot.hasDumpPermission) {
                Text(
                    text = "当前蓝牙输出线程无活跃音轨（播放音乐或视频后将列出全部音源与采样率）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                var showDumpGuide by remember { mutableStateOf(false) }
                if (showDumpGuide) {
                    DumpPermissionGuideDialog(
                        hasDumpPermission = snapshot.hasDumpPermission,
                        onRefreshProbe = onRefresh,
                        onShowMessage = onShowMessage,
                        onDismiss = { showDumpGuide = false }
                    )
                }
                Text(
                    text = "检测到本机尚未授予 android.permission.DUMP（Android 限制应用无法自带弹窗授权，覆盖/重装也需重新在当前设备授予一次）",
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusWarningAccent
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(onClick = { showDumpGuide = true }) {
                        Text("查看开启指引 / 复制 ADB 命令")
                    }
                    TextButton(onClick = onRefresh) {
                        Text("重新检测")
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceTrackChip(track: ActiveAudioTrack) {
    val isLiveAudible = track.isPlaying && track.isAudible
    val container = if (isLiveAudible) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (isLiveAudible) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val appDisplay = track.appName
        ?: track.packageName
        ?: track.uid?.let { "UID $it" }
        ?: "音频轨道"
    val stateLabel = if (isLiveAudible) "播放有声" else "暂停/静音"

    Surface(color = container, shape = RoundedCornerShape(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = if (isLiveAudible) Icons.Rounded.MusicNote else Icons.Rounded.PauseCircleOutline,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = contentColor
            )
            Text(
                text = "$appDisplay • ${track.sampleRateHz} Hz • $stateLabel",
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickPresetsCard(
    snapshot: BluetoothAudioSnapshot,
    onApplyQuickPreset: (CodecQuickPreset) -> Unit
) {
    val matchedPreset = remember(snapshot.deviceSupportedCodecs, snapshot.activeCodec) {
        CodecTranslator.resolveMatchedPreset(
            deviceCodecs = snapshot.deviceSupportedCodecs,
            activeCodec = snapshot.activeCodec
        )
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "场景预设与安全恢复",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CodecQuickPreset.entries.forEach { preset ->
                    val isMatched = matchedPreset == preset
                    FilterChip(
                        selected = isMatched,
                        onClick = { onApplyQuickPreset(preset) },
                        label = { Text(preset.label) },
                        leadingIcon = when {
                            isMatched -> {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            preset == CodecQuickPreset.SAFE_FALLBACK -> {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.RestartAlt,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            else -> null
                        }
                    )
                }
            }
            Text(
                text = when {
                    matchedPreset != null -> "当前命中：${matchedPreset.label}（${matchedPreset.subtitle}）"
                    snapshot.activeCodec != null -> "当前为自定义参数组合（未匹配快捷预设；若遇异常无声可点「安全默认 48kHz」）"
                    else -> "连接设备后点击预设可一键切换对应编码组合"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (matchedPreset != null) StatusConnectedAccent else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MonoMetricStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodecConfigurationCard(
    snapshot: BluetoothAudioSnapshot,
    draftConfig: CodecPresetRequest?,
    adaptiveSamplingEnabled: Boolean = false,
    instantSwitch: Boolean,
    onToggleInstantSwitch: (Boolean) -> Unit,
    onSelectCodec: (Int) -> Unit,
    onUpdateSampleRate: (Int) -> Unit,
    onUpdateBitsPerSample: (Int) -> Unit,
    onUpdateChannelMode: (Int) -> Unit,
    onUpdateCodecSpecific1: (Long) -> Unit,
    onUpdateCodecSpecific2: (Long) -> Unit,
    onApplyDraftBatch: () -> Unit,
    onResetDraft: () -> Unit
) {
    val active = snapshot.activeCodec
    val selectedCodecType = draftConfig?.codecType ?: active?.codecType
    val selectedCapability: CodecCapability? = snapshot.deviceSupportedCodecs
        .firstOrNull { it.codecType == selectedCodecType }
    val selectedCodecName = selectedCapability?.codecName
        ?: active?.codecName
        ?: ""

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "切换编解码器与参数",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (instantSwitch) "单点即切" else "组合编辑",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = false
                    )
                    Switch(
                        checked = instantSwitch,
                        onCheckedChange = onToggleInstantSwitch
                    )
                }
            }

            // 1. 编解码器类型
            Text(
                text = "编解码器（高亮为当前已选）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (snapshot.deviceSupportedCodecs.isEmpty()) {
                Text(
                    text = if (snapshot.device?.isCdmAssociated == false || snapshot.lastError == CodecError.NEED_BLUETOOTH_PRIVILEGED) {
                        "完成上方「关联此蓝牙设备」授权后，即可读取当前耳机支持的全部编解码器并切换。"
                    } else {
                        "暂未获取到编解码器能力列表，请点击右上角刷新重试。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                snapshot.deviceSupportedCodecs.forEach { cap ->
                    val isCurrentActive = active?.codecType == cap.codecType
                    val isSelected = selectedCodecType == cap.codecType
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectCodec(cap.codecType) },
                        label = {
                            Text(
                                if (isCurrentActive) "${cap.codecName} (当前)" else cap.codecName
                            )
                        },
                        leadingIcon = if (isSelected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }

            if (selectedCapability != null && draftConfig != null) {
                HorizontalDivider()

                // 2. 采样率
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "采样率",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HelpInfoButton(topic = CodecHelpTopics.sampleRate)
                    if (!instantSwitch && active != null &&
                        (draftConfig.codecType != active.codecType || draftConfig.sampleRate != active.sampleRate)
                    ) {
                        Text(
                            text = "· 当前生效: ${CodecTranslator.sampleRateShortName(active.sampleRate)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val options = listOf(0) + selectedCapability.sampleRates
                    options.forEach { sr ->
                        FilterChip(
                            selected = draftConfig.sampleRate == sr,
                            onClick = { onUpdateSampleRate(sr) },
                            label = {
                                Text(
                                    if (sr == 0) "默认" else CodecTranslator.sampleRateShortName(sr)
                                )
                            }
                        )
                    }
                }
                AdaptiveSamplingPriorityHint(adaptiveSamplingEnabled = adaptiveSamplingEnabled)

                // 3. 位深
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "采样精度 (位深)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HelpInfoButton(topic = CodecHelpTopics.bitsAndChannel)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val options = listOf(0) + selectedCapability.bitsPerSample
                    options.forEach { bps ->
                        FilterChip(
                            selected = draftConfig.bitsPerSample == bps,
                            onClick = { onUpdateBitsPerSample(bps) },
                            label = { Text(if (bps == 0) "默认" else CodecTranslator.bitsPerSampleName(bps)) }
                        )
                    }
                }

                // 4. 声道
                Text(
                    text = "声道模式",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val options = listOf(0) + selectedCapability.channelModes
                    options.forEach { ch ->
                        FilterChip(
                            selected = draftConfig.channelMode == ch,
                            onClick = { onUpdateChannelMode(ch) },
                            label = { Text(if (ch == 0) "默认" else CodecTranslator.channelModeName(ch)) }
                        )
                    }
                }

                // 5. LDAC / LHDC 比特率与质量控制 + LHDC 延迟控制
                if (CodecTranslator.isLdac(selectedCodecName)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "LDAC 比特率 / 音质档位",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HelpInfoButton(topic = CodecHelpTopics.ldacQuality)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val options = listOf(0L) + CodecConstants.LDAC_QUALITY_OPTIONS
                        options.forEach { q ->
                            FilterChip(
                                selected = draftConfig.codecSpecific1 == q,
                                onClick = { onUpdateCodecSpecific1(q) },
                                label = { Text(CodecTranslator.ldacQualityName(q)) }
                            )
                        }
                    }
                } else if (CodecTranslator.isLhdc(selectedCodecName)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "LHDC 播放质量档位",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HelpInfoButton(topic = CodecHelpTopics.lhdcQuality)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val options = listOf(0L) + CodecConstants.LHDC_QUALITY_OPTIONS
                        options.forEach { q ->
                            FilterChip(
                                selected = CodecTranslator.matchesLhdcOption(draftConfig.codecSpecific1, q),
                                onClick = { onUpdateCodecSpecific1(q) },
                                label = { Text(CodecTranslator.lhdcQualityChipLabel(q)) }
                            )
                        }
                    }
                    Text(
                        text = "前 5 项对应小米等主流系统开发者选项标准档位；Option 6~10 仅兼容部分扩展 ROM",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "LHDC 延迟模式（若硬件/HAL支持）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HelpInfoButton(topic = CodecHelpTopics.lhdcLatency)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val latOptions = listOf(0L) + CodecConstants.LHDC_LATENCY_OPTIONS
                        latOptions.forEach { lat ->
                            FilterChip(
                                selected = CodecTranslator.matchesLhdcLatencyOption(
                                    draftConfig.codecSpecific2,
                                    lat
                                ),
                                onClick = { onUpdateCodecSpecific2(lat) },
                                label = { Text(CodecTranslator.lhdcLatencyName(lat)) }
                            )
                        }
                    }
                }

                if (!instantSwitch) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onResetDraft,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("重置")
                        }
                        Button(
                            onClick = onApplyDraftBatch,
                            modifier = Modifier.weight(2f)
                        ) {
                            Text("一次性应用以上参数")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SupportedCapabilitiesCard(snapshot: BluetoothAudioSnapshot) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "能力支持清单",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "当前耳机支持编解码器",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (snapshot.deviceSupportedCodecs.isEmpty()) {
                    Text(
                        text = "需先完成伴侣设备授权后读取耳机支持清单",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    snapshot.deviceSupportedCodecs.forEach { cap ->
                        AssistChip(onClick = {}, label = { Text(cap.codecName) })
                    }
                }
            }
            Text(
                text = "手机本机支持编解码器",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                snapshot.phoneSupportedCodecNames.forEach { name ->
                    AssistChip(onClick = {}, label = { Text(name) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveCurrentAsRuleDialog(
    deviceName: String,
    codecName: String,
    initialDelayMs: Long,
    initialVolumePercent: Int?,
    initialTwoStep: Boolean,
    initialEqPreset: EqPreset?,
    initialLoudnessEnabled: Boolean?,
    onDismiss: () -> Unit,
    onConfirm: (delayMs: Long, targetVolume: Int?, twoStep: Boolean, eqPreset: EqPreset?, loudnessEnabled: Boolean?) -> Unit
) {
    var selectedDelayMs by remember { mutableLongStateOf(initialDelayMs) }
    var controlVolume by remember { mutableStateOf(initialVolumePercent != null) }
    var volumeSlider by remember { mutableFloatStateOf((initialVolumePercent ?: 60).toFloat()) }
    var twoStepSwitch by remember { mutableStateOf(initialTwoStep) }
    var selectedEqPreset by remember { mutableStateOf(initialEqPreset) }
    var loudnessMode by remember { mutableStateOf(initialLoudnessEnabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存自动切换规则") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "当「$deviceName」连接时，将自动应用当前选中的「$codecName」及参数组合。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "连接后延迟执行时间",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1000L, 2000L, 3000L, 5000L, 8000L, 12000L).forEach { ms ->
                        FilterChip(
                            selected = selectedDelayMs == ms,
                            onClick = { selectedDelayMs = ms },
                            label = { Text(String.format(Locale.ROOT, "%.0fs", ms / 1000f)) }
                        )
                    }
                }
                Text(
                    text = "联动 EQ 预设（可选）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "连接后自动调整媒体音量",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(checked = controlVolume, onCheckedChange = { controlVolume = it })
                }
                if (controlVolume) {
                    Text("目标音量：${volumeSlider.roundToInt()}%", style = MonoMetricStyle)
                    Slider(
                        value = volumeSlider,
                        onValueChange = { volumeSlider = it },
                        valueRange = 0f..100f
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("两步切换 (2-Step)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "2 秒后补发一次，防 LDAC/LHDC 质量被握手覆盖",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HelpInfoButton(topic = CodecHelpTopics.twoStepSwitch)
                    }
                    Switch(checked = twoStepSwitch, onCheckedChange = { twoStepSwitch = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        selectedDelayMs,
                        if (controlVolume) volumeSlider.roundToInt() else null,
                        twoStepSwitch,
                        selectedEqPreset,
                        loudnessMode
                    )
                }
            ) {
                Text("保存规则")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

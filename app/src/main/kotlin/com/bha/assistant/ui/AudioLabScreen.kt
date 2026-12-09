package com.bha.assistant.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SpatialAudio
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bha.assistant.audio.AudioFxManager
import com.bha.assistant.audio.TestSignalType
import com.bha.assistant.audio.TestToneState
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.ui.theme.MonoMetricStyle
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AudioLabScreen(
    snapshot: BluetoothAudioSnapshot,
    audioFxSettings: AudioFxSettings,
    audioFxError: String?,
    testToneState: TestToneState,
    onPreviewAudioFx: (AudioFxSettings) -> Unit = {},
    onUpdateAudioFx: ((AudioFxSettings) -> AudioFxSettings) -> Unit,
    onStartTestTone: (TestSignalType, Int, Int, Float) -> Unit,
    onUpdateTestToneGain: (Float) -> Unit,
    onStopTestTone: () -> Unit,
    onPlayCalibrationBeep: () -> Unit,
    onRefreshProbe: () -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 840.dp

        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AudioFxAndSpatializerCard(
                        snapshot = snapshot,
                        settings = audioFxSettings,
                        fxError = audioFxError,
                        onPreviewAudioFx = onPreviewAudioFx,
                        onUpdateAudioFx = onUpdateAudioFx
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
                    TestToneGeneratorCard(
                        snapshot = snapshot,
                        toneState = testToneState,
                        onStartTestTone = onStartTestTone,
                        onUpdateTestToneGain = onUpdateTestToneGain,
                        onStopTestTone = onStopTestTone,
                        onRefreshProbe = onRefreshProbe
                    )
                    AvSyncCalibrationCard(onPlayCalibrationBeep = onPlayCalibrationBeep)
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
                AudioFxAndSpatializerCard(
                    snapshot = snapshot,
                    settings = audioFxSettings,
                    fxError = audioFxError,
                    onPreviewAudioFx = onPreviewAudioFx,
                    onUpdateAudioFx = onUpdateAudioFx
                )
                TestToneGeneratorCard(
                    snapshot = snapshot,
                    toneState = testToneState,
                    onStartTestTone = onStartTestTone,
                    onUpdateTestToneGain = onUpdateTestToneGain,
                    onStopTestTone = onStopTestTone,
                    onRefreshProbe = onRefreshProbe
                )
                AvSyncCalibrationCard(onPlayCalibrationBeep = onPlayCalibrationBeep)
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioFxAndSpatializerCard(
    snapshot: BluetoothAudioSnapshot,
    settings: AudioFxSettings,
    fxError: String?,
    onPreviewAudioFx: (AudioFxSettings) -> Unit,
    onUpdateAudioFx: ((AudioFxSettings) -> AudioFxSettings) -> Unit
) {
    val activeBands = AudioFxManager.resolveBandsForPreset(settings.eqPreset, settings.customBandsDb)
    val freqLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
    var draggingBandIdx by remember { mutableIntStateOf(-1) }
    val draftBands = remember { mutableStateListOf(0f, 0f, 0f, 0f, 0f) }
    LaunchedEffect(activeBands, draggingBandIdx) {
        if (draggingBandIdx == -1) {
            for (i in 0 until 5) {
                draftBands[i] = activeBands.getOrElse(i) { 0f }
            }
        }
    }
    var isDraggingLoudness by remember { mutableStateOf(false) }
    var draftLoudnessMb by remember { mutableFloatStateOf(settings.loudnessGainMb.toFloat()) }
    LaunchedEffect(settings.loudnessGainMb, isDraggingLoudness) {
        if (!isDraggingLoudness) {
            draftLoudnessMb = settings.loudnessGainMb.toFloat()
        }
    }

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
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Equalizer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "AudioFX 多段均衡与音效",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    HelpInfoButton(topic = CodecHelpTopics.eqAndSpatializer)
                }
                Switch(
                    checked = settings.eqEnabled,
                    onCheckedChange = { enabled -> onUpdateAudioFx { it.copy(eqEnabled = enabled) } }
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FlowRow(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "当前生效引擎",
                        style = MaterialTheme.typography.labelMedium,
                        softWrap = false
                    )
                    Text(
                        text = snapshot.audioFxEngineName,
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (!fxError.isNullOrBlank()) {
                Text(
                    text = fxError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Text("EQ 风格预设", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EqPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.eqPreset == preset,
                        onClick = {
                            onUpdateAudioFx { cur ->
                                cur.copy(
                                    eqEnabled = true,
                                    eqPreset = preset,
                                    customBandsDb = if (preset == EqPreset.CUSTOM) cur.customBandsDb else preset.bandsDb
                                )
                            }
                        },
                        label = { Text(preset.label) }
                    )
                }
            }

            freqLabels.forEachIndexed { idx, label ->
                val db = draftBands[idx]
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = String.format(Locale.ROOT, "%+.1f dB", db),
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = db,
                        onValueChange = { newVal ->
                            draggingBandIdx = idx
                            val snapped = (newVal * 2f).roundToInt() / 2f
                            draftBands[idx] = snapped.coerceIn(-12f, 12f)
                            onPreviewAudioFx(
                                settings.copy(
                                    eqEnabled = true,
                                    eqPreset = EqPreset.CUSTOM,
                                    customBandsDb = draftBands.toList()
                                )
                            )
                        },
                        onValueChangeFinished = {
                            draggingBandIdx = -1
                            val committed = draftBands.toList()
                            onUpdateAudioFx { cur ->
                                cur.copy(
                                    eqEnabled = true,
                                    eqPreset = EqPreset.CUSTOM,
                                    customBandsDb = committed
                                )
                            }
                        },
                        valueRange = -12f..12f
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("响度增强 (LoudnessEnhancer)", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = String.format(Locale.ROOT, "增益补偿：+%.1f dB", draftLoudnessMb / 100f),
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.loudnessEnabled,
                    onCheckedChange = { enabled -> onUpdateAudioFx { it.copy(loudnessEnabled = enabled) } }
                )
            }
            if (settings.loudnessEnabled) {
                Slider(
                    value = draftLoudnessMb,
                    onValueChange = { v ->
                        isDraggingLoudness = true
                        draftLoudnessMb = v
                        onPreviewAudioFx(settings.copy(loudnessGainMb = v.roundToInt()))
                    },
                    onValueChangeFinished = {
                        isDraggingLoudness = false
                        val finalMb = draftLoudnessMb.roundToInt()
                        onUpdateAudioFx { it.copy(loudnessGainMb = finalMb) }
                    },
                    valueRange = 0f..1500f
                )
            }

            HorizontalDivider()

            val sp = snapshot.spatializerStatus
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SpatialAudio,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Text("系统空间音频状态 (Spatializer)", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                text = "支持等级：${sp.immersiveLevelLabel}\n" +
                    "当前可用：${if (sp.isAvailable) "是" else "否"}  •  已启用：${if (sp.isEnabled) "是" else "否"}\n" +
                    "头部追踪可用：${if (sp.isHeadTrackerAvailable) "支持" else "不支持/未连接"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestToneGeneratorCard(
    snapshot: BluetoothAudioSnapshot,
    toneState: TestToneState,
    onStartTestTone: (TestSignalType, Int, Int, Float) -> Unit,
    onUpdateTestToneGain: (Float) -> Unit,
    onStopTestTone: () -> Unit,
    onRefreshProbe: () -> Unit
) {
    var selectedType by remember { mutableStateOf(toneState.signalType) }
    var selectedRate by remember { mutableIntStateOf(toneState.sampleRateHz) }
    var selectedBits by remember { mutableIntStateOf(toneState.bitDepth) }
    var selectedGain by remember { mutableFloatStateOf(toneState.gain) }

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
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text("内置高解析测试音源发生器", style = MaterialTheme.typography.titleMedium)
                HelpInfoButton(topic = CodecHelpTopics.testToneAndAvSync)
            }

            Text("采样率与位深", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(44100, 48000, 96000, 192000).forEach { sr ->
                    FilterChip(
                        selected = selectedRate == sr,
                        onClick = {
                            selectedRate = sr
                            if (toneState.isPlaying) {
                                onStartTestTone(selectedType, selectedRate, selectedBits, selectedGain)
                            }
                        },
                        label = { Text("${sr / 1000f}".replace(".0", "") + "kHz") }
                    )
                }
                listOf(16, 24).forEach { b ->
                    FilterChip(
                        selected = selectedBits == b,
                        onClick = {
                            selectedBits = b
                            if (toneState.isPlaying) {
                                onStartTestTone(selectedType, selectedRate, selectedBits, selectedGain)
                            }
                        },
                        label = { Text("${b}bit") }
                    )
                }
            }

            Text("测试信号与声道", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TestSignalType.entries.forEach { sig ->
                    FilterChip(
                        selected = selectedType == sig,
                        onClick = {
                            selectedType = sig
                            if (toneState.isPlaying) {
                                onStartTestTone(selectedType, selectedRate, selectedBits, selectedGain)
                            }
                        },
                        label = { Text(sig.label) }
                    )
                }
            }
            Text(
                text = selectedType.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = "输出电平：${(selectedGain * 100).roundToInt()}%（安全上限 75%）",
                style = MonoMetricStyle
            )
            Slider(
                value = selectedGain,
                onValueChange = {
                    selectedGain = it
                    onUpdateTestToneGain(it)
                },
                valueRange = 0.05f..0.75f
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!toneState.isPlaying) {
                    Button(
                        onClick = {
                            onStartTestTone(selectedType, selectedRate, selectedBits, selectedGain)
                        }
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("播放测试音", maxLines = 1, softWrap = false)
                    }
                } else {
                    Button(
                        onClick = onStopTestTone,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("停止测试音", maxLines = 1, softWrap = false)
                    }
                }
                OutlinedButton(onClick = onRefreshProbe) {
                    Text("探测 AudioFlinger", maxLines = 1, softWrap = false)
                }
            }

            snapshot.activeCodec?.let { codec ->
                val srcInfo = CodecTranslator.analyzeSrcMatch(snapshot.sourceSampleRateHz, codec.sampleRate)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "实时链路回环：${if (snapshot.hasDumpPermission) srcInfo.label else "需 DUMP 权限读取"}",
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "当前蓝牙输出：${codec.codecName} • ${CodecTranslator.sampleRateName(codec.sampleRate)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AvSyncCalibrationCard(
    onPlayCalibrationBeep: () -> Unit
) {
    var running by remember { mutableStateOf(false) }
    var audioLatencyOffsetMs by remember { mutableFloatStateOf(160f) }
    var phaseProgress by remember { mutableFloatStateOf(0f) }
    var flashAlpha by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        onDispose { running = false }
    }

    LaunchedEffect(running) {
        if (!running) {
            phaseProgress = 0f
            flashAlpha = 0f
            return@LaunchedEffect
        }
        val periodNs = 1_000_000_000L
        var beepPlayedCycle = -1L
        val startNs = withFrameNanos { it }

        while (isActive) {
            withFrameNanos { frameTimeNs ->
                val elapsedNs = (frameTimeNs - startNs).coerceAtLeast(0L)
                val cycle = elapsedNs / periodNs
                val inCycleNs = elapsedNs % periodNs
                val inCycleMs = inCycleNs / 1_000_000f

                if (beepPlayedCycle != cycle) {
                    beepPlayedCycle = cycle
                    onPlayCalibrationBeep()
                }

                // 在周期起始基准偏移 audioLatencyOffsetMs 时触发中心高亮闪光
                val distFromFlashMs = kotlin.math.abs(inCycleMs - audioLatencyOffsetMs)
                flashAlpha = (1f - (distFromFlashMs / 85f)).coerceIn(0f, 1f)
                phaseProgress = (inCycleMs / 1000f).coerceIn(0f, 1f)
            }
        }
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("视听同步延迟校准仪", style = MaterialTheme.typography.titleMedium)
                }
                FilledTonalButton(onClick = { running = !running }) {
                    Text(if (running) "停止节拍" else "开始校准", maxLines = 1, softWrap = false)
                }
            }

            Text(
                text = "拖动下方延迟补偿滑块，让“视觉闪光与中心游标”与耳机中听到的“滴”声完全同步：",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                color = Color(0xFF0E1720),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    val trackY = size.height * 0.65f
                    drawLine(
                        color = Color(0xFF283847),
                        start = Offset(0f, trackY),
                        end = Offset(size.width, trackY),
                        strokeWidth = 4.dp.toPx()
                    )
                    val targetX = (audioLatencyOffsetMs / 450f).coerceIn(0f, 1f) * size.width
                    drawLine(
                        color = Color(0xFF38BDF8),
                        start = Offset(targetX, 4.dp.toPx()),
                        end = Offset(targetX, size.height),
                        strokeWidth = 2.dp.toPx()
                    )

                    val cursorX = ((phaseProgress * 1000f) / 450f).coerceIn(0f, 1f) * size.width
                    if (running && phaseProgress * 1000f <= 450f) {
                        drawCircle(
                            color = Color(0xFF2DD4BF),
                            radius = 7.dp.toPx(),
                            center = Offset(cursorX, trackY)
                        )
                    }

                    // 校准闪光指示灯
                    drawRoundRect(
                        color = Color(0xFF22C55E).copy(alpha = 0.15f + flashAlpha * 0.85f),
                        topLeft = Offset(size.width / 2f - 48.dp.toPx(), 0f),
                        size = Size(96.dp.toPx(), 24.dp.toPx()),
                        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "实测延迟补偿：${audioLatencyOffsetMs.roundToInt()} ms",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        audioLatencyOffsetMs <= 90f -> "极低延迟 (游戏/电竞级)"
                        audioLatencyOffsetMs <= 180f -> "标准延迟 (日常影音)"
                        else -> "高缓冲延迟 (偏音质/防抖动)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Slider(
                value = audioLatencyOffsetMs,
                onValueChange = { audioLatencyOffsetMs = (it / 5f).roundToInt() * 5f },
                valueRange = 0f..400f
            )
        }
    }
}

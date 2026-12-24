package com.bha.assistant.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SpatialAudio
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bha.assistant.audio.AudioFxManager
import com.bha.assistant.audio.SpatializerDiagnosticReport
import com.bha.assistant.audio.TestSignalType
import com.bha.assistant.audio.TestToneState
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.DynamicContourMode
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.SavedEqProfile
import com.bha.assistant.ui.theme.MonoMetricStyle
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun AudioLabScreen(
    snapshot: BluetoothAudioSnapshot,
    audioFxSettings: AudioFxSettings,
    audioFxError: String?,
    testToneState: TestToneState,
    spatializerDiagnostics: SpatializerDiagnosticReport = SpatializerDiagnosticReport(),
    onPreviewAudioFx: (AudioFxSettings) -> Unit = {},
    onUpdateAudioFx: ((AudioFxSettings) -> AudioFxSettings) -> Unit,
    onStartTestTone: (TestSignalType, Int, Int, Float) -> Unit,
    onUpdateTestToneGain: (Float) -> Unit,
    onStopTestTone: () -> Unit,
    onPlayCalibrationBeep: () -> Unit,
    onRefreshProbe: () -> Unit,
    onRefreshSpatializer: () -> Unit = {},
    onOpenBluetoothSettings: () -> Unit = {}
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
                    SpatialAudioAndHeadTrackingCard(
                        diagnostics = spatializerDiagnostics,
                        toneState = testToneState,
                        onStartTestTone = onStartTestTone,
                        onStopTestTone = onStopTestTone,
                        onRefreshSpatializer = onRefreshSpatializer,
                        onOpenBluetoothSettings = onOpenBluetoothSettings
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
                SpatialAudioAndHeadTrackingCard(
                    diagnostics = spatializerDiagnostics,
                    toneState = testToneState,
                    onStartTestTone = onStartTestTone,
                    onStopTestTone = onStopTestTone,
                    onRefreshSpatializer = onRefreshSpatializer,
                    onOpenBluetoothSettings = onOpenBluetoothSettings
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
    val activeBands10 = AudioFxManager.resolveBands10ForSettings(settings)
    val freqLabels10 = listOf(
        "31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz",
        "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz"
    )
    val shortFreqLabels10 = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val latestSettings by rememberUpdatedState(settings)
    var draggingBandIdx by remember { mutableIntStateOf(-1) }
    var pendingEqCommit by remember { mutableStateOf(false) }
    val draftBands10 = remember { mutableStateListOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f) }
    LaunchedEffect(pendingEqCommit) {
        if (pendingEqCommit) {
            kotlinx.coroutines.delay(250L)
            pendingEqCommit = false
        }
    }
    LaunchedEffect(activeBands10) {
        pendingEqCommit = false
    }
    LaunchedEffect(activeBands10, draggingBandIdx, pendingEqCommit) {
        if (draggingBandIdx == -1 && !pendingEqCommit) {
            for (i in 0 until 10) {
                draftBands10[i] = activeBands10.getOrElse(i) { 0f }
            }
        }
    }

    var isDraggingPreAmp by remember { mutableStateOf(false) }
    var pendingPreAmpCommit by remember { mutableStateOf(false) }
    var draftPreAmpDb by remember { mutableFloatStateOf(settings.preAmpDb) }
    LaunchedEffect(pendingPreAmpCommit) {
        if (pendingPreAmpCommit) {
            kotlinx.coroutines.delay(250L)
            pendingPreAmpCommit = false
        }
    }
    LaunchedEffect(settings.preAmpDb) { pendingPreAmpCommit = false }
    LaunchedEffect(settings.preAmpDb, isDraggingPreAmp, pendingPreAmpCommit) {
        if (!isDraggingPreAmp && !pendingPreAmpCommit) draftPreAmpDb = settings.preAmpDb
    }

    var isDraggingBalance by remember { mutableStateOf(false) }
    var pendingBalanceCommit by remember { mutableStateOf(false) }
    var draftBalanceDb by remember { mutableFloatStateOf(settings.channelBalanceDb) }
    LaunchedEffect(pendingBalanceCommit) {
        if (pendingBalanceCommit) {
            kotlinx.coroutines.delay(250L)
            pendingBalanceCommit = false
        }
    }
    LaunchedEffect(settings.channelBalanceDb) { pendingBalanceCommit = false }
    LaunchedEffect(settings.channelBalanceDb, isDraggingBalance, pendingBalanceCommit) {
        if (!isDraggingBalance && !pendingBalanceCommit) draftBalanceDb = settings.channelBalanceDb
    }

    var isDraggingBassBoost by remember { mutableStateOf(false) }
    var pendingBassCommit by remember { mutableStateOf(false) }
    var draftBassStrength by remember { mutableFloatStateOf(settings.bassBoostStrength.toFloat()) }
    LaunchedEffect(pendingBassCommit) {
        if (pendingBassCommit) {
            kotlinx.coroutines.delay(250L)
            pendingBassCommit = false
        }
    }
    LaunchedEffect(settings.bassBoostStrength) { pendingBassCommit = false }
    LaunchedEffect(settings.bassBoostStrength, isDraggingBassBoost, pendingBassCommit) {
        if (!isDraggingBassBoost && !pendingBassCommit) draftBassStrength = settings.bassBoostStrength.toFloat()
    }

    var isDraggingLoudness by remember { mutableStateOf(false) }
    var pendingLoudnessCommit by remember { mutableStateOf(false) }
    var draftLoudnessMb by remember { mutableFloatStateOf(settings.loudnessGainMb.toFloat()) }
    LaunchedEffect(pendingLoudnessCommit) {
        if (pendingLoudnessCommit) {
            kotlinx.coroutines.delay(250L)
            pendingLoudnessCommit = false
        }
    }
    LaunchedEffect(settings.loudnessGainMb) { pendingLoudnessCommit = false }
    LaunchedEffect(settings.loudnessGainMb, isDraggingLoudness, pendingLoudnessCommit) {
        if (!isDraggingLoudness && !pendingLoudnessCommit) draftLoudnessMb = settings.loudnessGainMb.toFloat()
    }

    var showSaveProfileDialog by remember { mutableStateOf(false) }

    fun toFiveBandFallback(bands10: List<Float>): List<Float> = listOf(
        (bands10[0] + bands10[1]) * 0.5f,
        (bands10[2] + bands10[3]) * 0.5f,
        (bands10[4] + bands10[5]) * 0.5f,
        (bands10[6] + bands10[7]) * 0.5f,
        (bands10[8] + bands10[9]) * 0.5f
    )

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
                        text = "AudioFX 专业调音台 (10段)",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    HelpInfoButton(topic = CodecHelpTopics.eqAndSpatializer)
                }
                Switch(
                    checked = settings.eqEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateAudioFx { it.copy(eqEnabled = enabled, abBypassPreview = false) }
                    }
                )
            }

            // A/B 盲听对比 + 归零 + 保存自定义方案
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = settings.abBypassPreview,
                    onClick = {
                        onUpdateAudioFx { it.copy(abBypassPreview = !it.abBypassPreview) }
                    },
                    leadingIcon = {
                        Icon(Icons.AutoMirrored.Rounded.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = {
                        Text(
                            if (settings.abBypassPreview) "A/B 原声对比中 (点此恢复)" else "A/B 原声对比",
                            softWrap = false
                        )
                    }
                )
                OutlinedButton(
                    onClick = {
                        onUpdateAudioFx { cur ->
                            cur.copy(
                                eqEnabled = true,
                                eqPreset = EqPreset.FLAT,
                                customBandsDb = EqPreset.FLAT.bandsDb,
                                customBands10Db = EqPreset.FLAT.bands10Db,
                                preAmpDb = 0f,
                                channelBalanceDb = 0f,
                                abBypassPreview = false,
                                activeSavedProfileId = null
                            )
                        }
                    }
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("归零平直", softWrap = false)
                }
                FilledTonalButton(onClick = { showSaveProfileDialog = true }) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("存为我的方案", softWrap = false)
                }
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
                        color = if (settings.abBypassPreview) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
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

            // 实时频响曲线画布
            EqResponseCurveCanvas(
                bands10Db = draftBands10,
                preAmpDb = draftPreAmpDb,
                activeBandIdx = draggingBandIdx,
                isActive = settings.eqEnabled && !settings.abBypassPreview
            )

            Text("内置调音风格预设 (12套)", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EqPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.eqPreset == preset && settings.activeSavedProfileId == null,
                        onClick = {
                            onUpdateAudioFx { cur ->
                                cur.copy(
                                    eqEnabled = true,
                                    eqPreset = preset,
                                    customBandsDb = if (preset == EqPreset.CUSTOM) cur.customBandsDb else preset.bandsDb,
                                    customBands10Db = if (preset == EqPreset.CUSTOM) {
                                        AudioFxManager.resolveBands10ForSettings(cur)
                                    } else {
                                        preset.bands10Db
                                    },
                                    abBypassPreview = false,
                                    activeSavedProfileId = null
                                )
                            }
                        },
                        label = { Text(preset.label) }
                    )
                }
            }

            if (settings.savedProfiles.isNotEmpty()) {
                Text("我的专属调音方案", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    settings.savedProfiles.forEach { profile ->
                        FilterChip(
                            selected = settings.activeSavedProfileId == profile.id,
                            onClick = {
                                onUpdateAudioFx { cur ->
                                    cur.copy(
                                        eqEnabled = true,
                                        eqPreset = EqPreset.CUSTOM,
                                        customBands10Db = profile.bands10Db,
                                        customBandsDb = toFiveBandFallback(profile.bands10Db),
                                        preAmpDb = profile.preAmpDb,
                                        channelBalanceDb = profile.channelBalanceDb,
                                        bassBoostEnabled = profile.bassBoostEnabled,
                                        bassBoostStrength = profile.bassBoostStrength,
                                        loudnessEnabled = profile.loudnessEnabled,
                                        loudnessGainMb = profile.loudnessGainMb,
                                        dynamicMode = profile.dynamicMode,
                                        limiterEnabled = profile.limiterEnabled,
                                        abBypassPreview = false,
                                        activeSavedProfileId = profile.id
                                    )
                                }
                            },
                            label = { Text(profile.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        onUpdateAudioFx { cur ->
                                            cur.copy(
                                                savedProfiles = cur.savedProfiles.filterNot { it.id == profile.id },
                                                activeSavedProfileId = if (cur.activeSavedProfileId == profile.id) null else cur.activeSavedProfileId
                                            )
                                        }
                                    },
                                    modifier = Modifier.size(18.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "删除方案",
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        )
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("10 段图形均衡器 (31 Hz – 16 kHz)", style = MaterialTheme.typography.labelMedium)
                Text(
                    text = if (draggingBandIdx in 0 until 10) {
                        String.format(
                            Locale.ROOT,
                            "%s · %+.1f dB",
                            freqLabels10[draggingBandIdx],
                            draftBands10[draggingBandIdx]
                        )
                    } else {
                        "上下拖动 / 双击归零"
                    },
                    style = MonoMetricStyle.copy(fontSize = 11.sp),
                    color = if (draggingBandIdx in 0 until 10) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            // 单行横排十段垂直推子控制台：对齐硬件 / Foobar 均衡器手感，兼顾窄屏全览与空间紧凑度
            Surface(
                color = Color(0xFF0D151B),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (bandIdx in 0 until 10) {
                        val db = draftBands10[bandIdx]
                        val isActiveBand = draggingBandIdx == bandIdx
                        val dbLabel = when {
                            abs(db) < 0.05f -> "0"
                            abs(db - db.roundToInt()) < 0.05f -> String.format(Locale.ROOT, "%+d", db.roundToInt())
                            else -> String.format(Locale.ROOT, "%+.1f", db)
                        }
                        val labelColor = when {
                            isActiveBand -> Color(0xFF38BDF8)
                            db > 0.05f -> Color(0xFF5EEAD4)
                            db < -0.05f -> Color(0xFFFBBF24)
                            else -> Color(0xFF7D93A3)
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = dbLabel,
                                color = labelColor,
                                fontSize = 9.sp,
                                lineHeight = 11.sp,
                                fontWeight = if (isActiveBand || abs(db) >= 0.1f) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                            VerticalEqFader(
                                dbValue = db,
                                isDragging = isActiveBand,
                                onLiveChange = { snappedDb ->
                                    draggingBandIdx = bandIdx
                                    draftBands10[bandIdx] = snappedDb
                                    val preview10 = draftBands10.toList()
                                    onPreviewAudioFx(
                                        latestSettings.copy(
                                            eqEnabled = true,
                                            eqPreset = EqPreset.CUSTOM,
                                            customBands10Db = preview10,
                                            customBandsDb = toFiveBandFallback(preview10),
                                            abBypassPreview = false,
                                            activeSavedProfileId = null
                                        )
                                    )
                                },
                                onCommit = { finalDbOrNull ->
                                    if (finalDbOrNull != null) {
                                        draftBands10[bandIdx] = finalDbOrNull
                                    }
                                    if (draggingBandIdx == bandIdx) {
                                        draggingBandIdx = -1
                                    }
                                    pendingEqCommit = true
                                    val committed10 = draftBands10.toList()
                                    val committed5 = toFiveBandFallback(committed10)
                                    onUpdateAudioFx { cur ->
                                        cur.copy(
                                            eqEnabled = true,
                                            eqPreset = EqPreset.CUSTOM,
                                            customBands10Db = committed10,
                                            customBandsDb = committed5,
                                            abBypassPreview = false,
                                            activeSavedProfileId = null
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(166.dp)
                            )
                            Text(
                                text = shortFreqLabels10[bandIdx],
                                color = if (isActiveBand) Color(0xFFE0F2FE) else Color(0xFF94A3B8),
                                fontSize = 9.5.sp,
                                lineHeight = 11.sp,
                                fontWeight = if (isActiveBand) FontWeight.Bold else FontWeight.Normal,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            Text("声场平衡、前级动态与硬件增强", style = MaterialTheme.typography.titleSmall)

            // 前级增益 Pre-Amp + 防削波限幅器
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("前级增益 (Pre-Amp)", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = String.format(Locale.ROOT, "%+.1f dB", draftPreAmpDb),
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = draftPreAmpDb,
                onValueChange = { v ->
                    isDraggingPreAmp = true
                    draftPreAmpDb = (v * 2f).roundToInt() / 2f
                    onPreviewAudioFx(settings.copy(preAmpDb = draftPreAmpDb, abBypassPreview = false))
                },
                onValueChangeFinished = {
                    isDraggingPreAmp = false
                    pendingPreAmpCommit = true
                    val committed = draftPreAmpDb
                    onUpdateAudioFx { it.copy(preAmpDb = committed, abBypassPreview = false, activeSavedProfileId = null) }
                },
                valueRange = -12f..6f
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("防削波硬件限幅器 (Limiter)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "在低频大幅增益时压制 -0.8 dBFS 以上峰值，消除数字削波破音",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.limiterEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateAudioFx { it.copy(limiterEnabled = enabled, abBypassPreview = false, activeSavedProfileId = null) }
                    }
                )
            }

            // 左右声道平衡
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text("左右声道平衡 (L/R Balance)", style = MaterialTheme.typography.bodyMedium)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = when {
                            abs(draftBalanceDb) < 0.1f -> "居中平衡"
                            draftBalanceDb < 0f -> String.format(Locale.ROOT, "偏左 %.1f dB", -draftBalanceDb)
                            else -> String.format(Locale.ROOT, "偏右 %.1f dB", draftBalanceDb)
                        },
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (abs(draftBalanceDb) >= 0.1f) {
                        FilterChip(
                            selected = false,
                            onClick = {
                                draftBalanceDb = 0f
                                onUpdateAudioFx {
                                    it.copy(
                                        channelBalanceDb = 0f,
                                        abBypassPreview = false,
                                        activeSavedProfileId = null
                                    )
                                }
                            },
                            label = { Text("居中") }
                        )
                    }
                }
            }
            Slider(
                value = draftBalanceDb,
                onValueChange = { v ->
                    isDraggingBalance = true
                    draftBalanceDb = (v * 2f).roundToInt() / 2f
                    onPreviewAudioFx(settings.copy(channelBalanceDb = draftBalanceDb, abBypassPreview = false))
                },
                onValueChangeFinished = {
                    isDraggingBalance = false
                    pendingBalanceCommit = true
                    val committed = draftBalanceDb
                    onUpdateAudioFx { it.copy(channelBalanceDb = committed, abBypassPreview = false, activeSavedProfileId = null) }
                },
                valueRange = -6f..6f
            )

            // 3段多段动态压缩 MBC
            Text("多段动态压缩增强 (3-Band MBC)", style = MaterialTheme.typography.bodyMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                DynamicContourMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.dynamicMode == mode,
                        onClick = {
                            onUpdateAudioFx { it.copy(dynamicMode = mode, abBypassPreview = false, activeSavedProfileId = null) }
                        },
                        label = { Text(mode.label) }
                    )
                }
            }
            Text(
                text = settings.dynamicMode.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // 硬件重低音增强 BassBoost
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("重低音增强 (BassBoost)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "低音强化：${draftBassStrength.roundToInt()} / 1000‰",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.bassBoostEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateAudioFx { it.copy(bassBoostEnabled = enabled, abBypassPreview = false, activeSavedProfileId = null) }
                    }
                )
            }
            if (settings.bassBoostEnabled) {
                Slider(
                    value = draftBassStrength,
                    onValueChange = { v ->
                        isDraggingBassBoost = true
                        draftBassStrength = v
                        onPreviewAudioFx(settings.copy(bassBoostStrength = v.roundToInt(), abBypassPreview = false))
                    },
                    onValueChangeFinished = {
                        isDraggingBassBoost = false
                        pendingBassCommit = true
                        val committed = draftBassStrength.roundToInt()
                        onUpdateAudioFx { it.copy(bassBoostStrength = committed, abBypassPreview = false, activeSavedProfileId = null) }
                    },
                    valueRange = 0f..1000f
                )
            }

            // 响度增强 LoudnessEnhancer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("响度增强 (LoudnessEnhancer)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = String.format(Locale.ROOT, "增益补偿：+%.1f dB", draftLoudnessMb / 100f),
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.loudnessEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateAudioFx { it.copy(loudnessEnabled = enabled, abBypassPreview = false, activeSavedProfileId = null) }
                    }
                )
            }
            if (settings.loudnessEnabled) {
                Slider(
                    value = draftLoudnessMb,
                    onValueChange = { v ->
                        isDraggingLoudness = true
                        draftLoudnessMb = v
                        onPreviewAudioFx(settings.copy(loudnessGainMb = v.roundToInt(), abBypassPreview = false))
                    },
                    onValueChangeFinished = {
                        isDraggingLoudness = false
                        pendingLoudnessCommit = true
                        val finalMb = draftLoudnessMb.roundToInt()
                        onUpdateAudioFx { it.copy(loudnessGainMb = finalMb, abBypassPreview = false, activeSavedProfileId = null) }
                    },
                    valueRange = 0f..1500f
                )
            }
        }
    }

    if (showSaveProfileDialog) {
        SaveEqProfileDialog(
            defaultName = if (settings.eqPreset != EqPreset.CUSTOM) {
                "${settings.eqPreset.label} 微调"
            } else {
                "我的调音 ${settings.savedProfiles.size + 1}"
            },
            onDismiss = { showSaveProfileDialog = false },
            onConfirm = { name ->
                val profileId = "eq_${System.currentTimeMillis()}"
                val snapshot10 = draftBands10.toList()
                val newProfile = SavedEqProfile(
                    id = profileId,
                    name = name,
                    bands10Db = snapshot10,
                    preAmpDb = draftPreAmpDb,
                    channelBalanceDb = draftBalanceDb,
                    bassBoostEnabled = settings.bassBoostEnabled,
                    bassBoostStrength = draftBassStrength.roundToInt(),
                    loudnessEnabled = settings.loudnessEnabled,
                    loudnessGainMb = draftLoudnessMb.roundToInt(),
                    dynamicMode = settings.dynamicMode,
                    limiterEnabled = settings.limiterEnabled
                )
                onUpdateAudioFx { cur ->
                    cur.copy(
                        savedProfiles = cur.savedProfiles + newProfile,
                        activeSavedProfileId = profileId
                    )
                }
                showSaveProfileDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpatialAudioAndHeadTrackingCard(
    diagnostics: SpatializerDiagnosticReport,
    toneState: TestToneState,
    onStartTestTone: (TestSignalType, Int, Int, Float) -> Unit,
    onStopTestTone: () -> Unit,
    onRefreshSpatializer: () -> Unit,
    onOpenBluetoothSettings: () -> Unit
) {
    val isSpatialPlaying = toneState.isPlaying && toneState.signalType.isSpatialTest
    val spatialTests = remember { TestSignalType.entries.filter { it.isSpatialTest } }
    var selectedSpatial by remember {
        mutableStateOf(
            if (toneState.signalType.isSpatialTest) toneState.signalType
            else TestSignalType.SPATIAL_360_ORBIT
        )
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SpatialAudio,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Text("空间音频与头部追踪测试", style = MaterialTheme.typography.titleMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = onRefreshSpatializer) {
                        Text("重检链路", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(onClick = onOpenBluetoothSettings) {
                        Text("蓝牙设置", maxLines = 1, softWrap = false)
                    }
                }
            }

            // 空间音频与头部追踪硬件能力矩阵
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SpatialDiagChip("等级: ${diagnostics.immersiveLevelLabel}", active = diagnostics.isSupported)
                SpatialDiagChip(
                    if (diagnostics.isEnabled) "空间音频: 已启用" else if (diagnostics.isAvailable) "空间音频: 可用但未开" else "空间音频: 不可用",
                    active = diagnostics.isEnabled
                )
                SpatialDiagChip(
                    if (diagnostics.isHeadTrackerAvailable) "头部追踪: 已就绪" else "头部追踪: 不支持/未连接",
                    active = diagnostics.isHeadTrackerAvailable
                )
                SpatialDiagChip("5.1 电影流", active = diagnostics.canSpatializeMovie51)
                SpatialDiagChip("5.1 音乐流", active = diagnostics.canSpatializeMusic51)
                SpatialDiagChip("7.1 环绕", active = diagnostics.canSpatializeMovie71)
            }
            if (diagnostics.supportedChannelMasks.isNotEmpty()) {
                Text(
                    text = "支持声道掩码：${diagnostics.supportedChannelMasks.joinToString(" · ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 360° 空间声场方位雷达图
            Surface(
                color = Color(0xFF0B1622),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isSpatialPlaying) toneState.spatialActiveLabel else "360° 空间声场定位雷达",
                            style = MonoMetricStyle,
                            color = if (isSpatialPlaying) Color(0xFF2DD4BF) else Color(0xFF7DD3FC),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                !isSpatialPlaying -> "待机"
                                toneState.spatialHardwareActive -> "5.1 硬件激活"
                                else -> "双耳模拟"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (toneState.spatialHardwareActive) Color(0xFF4ADE80) else Color(0xFFF59E0B)
                        )
                    }

                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val maxR = (minOf(size.width, size.height) * 0.44f).coerceAtLeast(16f)
                            val gridColor = Color(0xFF1E3A52)
                            drawCircle(gridColor, radius = maxR, center = Offset(cx, cy), style = Stroke(1.2.dp.toPx()))
                            drawCircle(gridColor.copy(alpha = 0.6f), radius = maxR * 0.55f, center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
                            drawLine(gridColor, Offset(cx - maxR, cy), Offset(cx + maxR, cy), strokeWidth = 1.dp.toPx())
                            drawLine(gridColor, Offset(cx, cy - maxR), Offset(cx, cy + maxR), strokeWidth = 1.dp.toPx())

                            // 5.1 虚拟扬声器方位点（FC 0°, FR +30°, RR +125°, RL -125°, FL -30°）
                            val speakers = listOf(0f, 30f, 125f, 235f, 330f)
                            speakers.forEach { spDeg ->
                                val rad = (spDeg - 90f) * (PI / 180.0)
                                val sx = cx + (maxR * 0.92f * cos(rad)).toFloat()
                                val sy = cy + (maxR * 0.92f * sin(rad)).toFloat()
                                drawCircle(
                                    color = Color(0xFF38BDF8).copy(alpha = 0.45f),
                                    radius = 3.5.dp.toPx(),
                                    center = Offset(sx, sy)
                                )
                            }

                            // 听音者头部中心标识
                            drawCircle(Color(0xFF94A3B8), radius = 5.dp.toPx(), center = Offset(cx, cy))

                            if (isSpatialPlaying) {
                                val targetRad = (toneState.spatialAzimuthDeg - 90f) * (PI / 180.0)
                                val tx = cx + (maxR * 0.84f * cos(targetRad)).toFloat()
                                val ty = cy + (maxR * 0.84f * sin(targetRad)).toFloat()
                                drawLine(
                                    color = Color(0xFF22D3EE).copy(alpha = 0.55f),
                                    start = Offset(cx, cy),
                                    end = Offset(tx, ty),
                                    strokeWidth = 2.5.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                                drawCircle(
                                    color = Color(0xFF22D3EE).copy(alpha = 0.30f),
                                    radius = 12.dp.toPx(),
                                    center = Offset(tx, ty)
                                )
                                drawCircle(
                                    color = Color(0xFF2DD4BF),
                                    radius = 6.dp.toPx(),
                                    center = Offset(tx, ty)
                                )
                            }
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                spatialTests.forEach { sig ->
                    FilterChip(
                        selected = selectedSpatial == sig,
                        onClick = {
                            selectedSpatial = sig
                            if (isSpatialPlaying) {
                                onStartTestTone(sig, 48_000, 16, toneState.gain)
                            }
                        },
                        label = { Text(sig.label) }
                    )
                }
            }
            Text(
                text = selectedSpatial.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isSpatialPlaying) {
                    Button(
                        onClick = { onStartTestTone(selectedSpatial, 48_000, 16, toneState.gain) }
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("开始空间音频/头部追踪测试", maxLines = 1, softWrap = false)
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
                        Text("停止空间测试", maxLines = 1, softWrap = false)
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "头部追踪实测步骤：\n" +
                        "1. 在系统「蓝牙详情」确认已打开耳机的「空间音频」和「头部追踪」开关；\n" +
                        "2. 点击「头部追踪固定锚点」并开始测试，观察上方芯片显示「5.1 硬件激活」与「头部追踪: 已就绪」；\n" +
                        "3. 保持手机正面朝向静止，缓慢向左/右转头 45°：若声音始终锁定在手机屏幕正前方不随头转动，说明头部追踪完全正常。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }
}

@Composable
private fun SpatialDiagChip(text: String, active: Boolean) {
    Surface(
        color = if (active) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun EqResponseCurveCanvas(
    bands10Db: List<Float>,
    preAmpDb: Float,
    activeBandIdx: Int,
    isActive: Boolean
) {
    val lineColor = if (isActive) Color(0xFF22D3EE) else Color(0xFF64748B)
    val fillBrush = remember(isActive) {
        Brush.verticalGradient(
            0f to lineColor.copy(alpha = if (isActive) 0.36f else 0.14f),
            0.5f to lineColor.copy(alpha = if (isActive) 0.12f else 0.04f),
            1f to lineColor.copy(alpha = if (isActive) 0.32f else 0.12f)
        )
    }

    Surface(
        color = Color(0xFF0B1622),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(142.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isActive) "频响曲线 (EQ + PreAmp)" else "BYPASS 原声直通中",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isActive) Color(0xFF7DD3FC) else Color(0xFFF59E0B)
                )
                Text(
                    text = String.format(Locale.ROOT, "Pre %+.1f dB | ±12 dB", preAmpDb),
                    style = MonoMetricStyle,
                    color = Color(0xFF94A3B8)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val midY = size.height / 2f
                val gridStroke = 1.dp.toPx()
                val gridColor = Color(0xFF1E3A52)
                drawLine(gridColor, Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), strokeWidth = gridStroke)
                drawLine(Color(0xFF335B7D), Offset(0f, midY), Offset(size.width, midY), strokeWidth = gridStroke * 1.4f)
                drawLine(gridColor, Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), strokeWidth = gridStroke)

                val count = 10
                val stepX = size.width / (count - 1)
                for (i in 0 until count) {
                    val gx = i * stepX
                    drawLine(gridColor.copy(alpha = 0.5f), Offset(gx, 0f), Offset(gx, size.height), strokeWidth = gridStroke)
                }

                fun dbToY(db: Float): Float {
                    val effective = (db + preAmpDb * 0.5f).coerceIn(-12f, 12f)
                    return midY - (effective / 12f) * (size.height * 0.44f)
                }

                val curvePath = Path()
                val areaPath = Path()
                val pts = List(count) { i ->
                    Offset(i * stepX, dbToY(bands10Db.getOrElse(i) { 0f }))
                }

                curvePath.moveTo(pts.first().x, pts.first().y)
                areaPath.moveTo(pts.first().x, midY)
                areaPath.lineTo(pts.first().x, pts.first().y)
                for (i in 1 until pts.size) {
                    val p0 = pts[i - 1]
                    val p1 = pts[i]
                    val cx = (p0.x + p1.x) * 0.5f
                    curvePath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    areaPath.cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
                areaPath.lineTo(pts.last().x, midY)
                areaPath.close()

                drawPath(areaPath, brush = fillBrush)
                drawPath(
                    curvePath,
                    color = lineColor,
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )

                val nodeR = 3.5.dp.toPx()
                val activeR = 5.5.dp.toPx()
                pts.forEachIndexed { idx, pt ->
                    val isDragging = idx == activeBandIdx
                    drawCircle(
                        color = if (isDragging) Color(0xFFFDE68A) else lineColor,
                        radius = if (isDragging) activeR else nodeR,
                        center = pt
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("31Hz", "125", "500", "2k", "8k", "16k").forEach { lbl ->
                    Text(lbl, style = MaterialTheme.typography.labelSmall, color = Color(0xFF94A3B8))
                }
            }
        }
    }
}

@Composable
private fun SaveEqProfileDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var profileName by remember { mutableStateOf(defaultName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存为我的调音方案") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("将保存当前 10 段 EQ、前级增益、左右声道平衡、动态压缩与低音/响度配置：", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = profileName,
                    onValueChange = { profileName = it },
                    label = { Text("方案名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(profileName.trim().ifBlank { defaultName }) }
            ) {
                Text("保存方案")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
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
    val isStereoTonePlaying = toneState.isPlaying && !toneState.signalType.isSpatialTest
    var selectedTypeName by rememberSaveable {
        mutableStateOf(
            if (toneState.signalType.isSpatialTest) TestSignalType.SINE_1KHZ.name else toneState.signalType.name
        )
    }
    val selectedType = runCatching { TestSignalType.valueOf(selectedTypeName) }
        .getOrDefault(TestSignalType.SINE_1KHZ)
    var selectedRate by rememberSaveable { mutableIntStateOf(toneState.sampleRateHz) }
    var selectedBits by rememberSaveable { mutableIntStateOf(toneState.bitDepth) }
    var selectedGain by rememberSaveable { mutableFloatStateOf(toneState.gain) }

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
                            if (isStereoTonePlaying) {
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
                            if (isStereoTonePlaying) {
                                onStartTestTone(selectedType, selectedRate, selectedBits, selectedGain)
                            }
                        },
                        label = { Text("${b}bit") }
                    )
                }
            }

            Text("测试信号与声道（立体声与基础测试）", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TestSignalType.entries.filterNot { it.isSpatialTest }.forEach { sig ->
                    FilterChip(
                        selected = selectedType == sig,
                        onClick = {
                            selectedTypeName = sig.name
                            if (isStereoTonePlaying) {
                                onStartTestTone(sig, selectedRate, selectedBits, selectedGain)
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
                    if (isStereoTonePlaying) {
                        onUpdateTestToneGain(it)
                    }
                },
                valueRange = 0.05f..0.75f
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isStereoTonePlaying) {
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

                // 在周期起始基准偏移 audioLatencyOffsetMs 时触发中心高亮闪光（处理 0/1000ms 边界回环）
                val rawDistMs = kotlin.math.abs(inCycleMs - audioLatencyOffsetMs)
                val distFromFlashMs = minOf(rawDistMs, 1000f - rawDistMs)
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

@Composable
private fun VerticalEqFader(
    dbValue: Float,
    isDragging: Boolean,
    onLiveChange: (Float) -> Unit,
    onCommit: (Float?) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnLiveChange by rememberUpdatedState(onLiveChange)
    val latestOnCommit by rememberUpdatedState(onCommit)

    fun mapYToSnappedDb(yPx: Float, heightPx: Int, padPx: Float): Float {
        val usable = (heightPx - 2f * padPx).coerceAtLeast(1f)
        val norm = ((yPx - padPx) / usable).coerceIn(0f, 1f)
        val raw = 12f - norm * 24f
        val snapped = (raw * 2f).roundToInt() / 2f
        return snapped.coerceIn(-12f, 12f)
    }

    val lastTapAtMs = remember { longArrayOf(0L) }

    Box(
        modifier = modifier
            .pointerInput(Unit) {
                val padPx = 10.dp.toPx()
                detectTapGestures(
                    onTap = { offset ->
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastTapAtMs[0] <= 280L) {
                            lastTapAtMs[0] = 0L
                            latestOnCommit(0f)
                        } else {
                            lastTapAtMs[0] = now
                            latestOnCommit(mapYToSnappedDb(offset.y, size.height, padPx))
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                val padPx = 10.dp.toPx()
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        latestOnLiveChange(mapYToSnappedDb(offset.y, size.height, padPx))
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        latestOnLiveChange(mapYToSnappedDb(change.position.y, size.height, padPx))
                    },
                    onDragEnd = { latestOnCommit(null) },
                    onDragCancel = { latestOnCommit(null) }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padPx = 10.dp.toPx()
            val usableH = (size.height - 2f * padPx).coerceAtLeast(1f)
            val centerX = size.width / 2f
            val centerY = padPx + usableH * 0.5f

            // +12 / +6 / 0 / -6 / -12 dB 横向刻度参考线
            val tickFractions = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
            for (frac in tickFractions) {
                val y = padPx + usableH * frac
                val isZero = frac == 0.5f
                drawLine(
                    color = if (isZero) Color(0xFF475569) else Color(0xFF1E293B),
                    start = Offset(2.dp.toPx(), y),
                    end = Offset(size.width - 2.dp.toPx(), y),
                    strokeWidth = if (isZero) 1.4.dp.toPx() else 0.8.dp.toPx()
                )
            }

            // 推子轨道底槽
            val railW = 4.dp.toPx()
            drawRoundRect(
                color = Color(0xFF1E2C38),
                topLeft = Offset(centerX - railW / 2f, padPx),
                size = Size(railW, usableH),
                cornerRadius = CornerRadius(railW / 2f, railW / 2f)
            )

            val clampedDb = dbValue.coerceIn(-12f, 12f)
            val thumbFrac = (12f - clampedDb) / 24f
            val thumbY = padPx + thumbFrac * usableH

            // 从 0 dB 中线向当前推子位置填充高亮能量柱
            if (abs(clampedDb) >= 0.1f) {
                val topY = minOf(centerY, thumbY)
                val barH = abs(thumbY - centerY).coerceAtLeast(2.dp.toPx())
                val fillW = 5.dp.toPx()
                val fillColor = if (clampedDb > 0f) Color(0xFF38BDF8) else Color(0xFFF59E0B)
                drawRoundRect(
                    color = fillColor.copy(alpha = if (isDragging) 0.95f else 0.82f),
                    topLeft = Offset(centerX - fillW / 2f, topY),
                    size = Size(fillW, barH),
                    cornerRadius = CornerRadius(fillW / 2f, fillW / 2f)
                )
            }

            // 硬件风推子帽
            val capW = (size.width * 0.70f).coerceIn(14.dp.toPx(), 24.dp.toPx())
            val capH = 10.dp.toPx()
            if (isDragging) {
                drawRoundRect(
                    color = Color(0xFF38BDF8).copy(alpha = 0.28f),
                    topLeft = Offset(centerX - capW / 2f - 2.dp.toPx(), thumbY - capH / 2f - 2.dp.toPx()),
                    size = Size(capW + 4.dp.toPx(), capH + 4.dp.toPx()),
                    cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx())
                )
            }
            val capColor = when {
                isDragging -> Color(0xFFE0F2FE)
                clampedDb > 0.05f -> Color(0xFFBAE6FD)
                clampedDb < -0.05f -> Color(0xFFFDE68A)
                else -> Color(0xFFCBD5E1)
            }
            drawRoundRect(
                color = capColor,
                topLeft = Offset(centerX - capW / 2f, thumbY - capH / 2f),
                size = Size(capW, capH),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
            drawLine(
                color = Color(0xFF0F172A),
                start = Offset(centerX - capW * 0.30f, thumbY),
                end = Offset(centerX + capW * 0.30f, thumbY),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

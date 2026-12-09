package com.bha.assistant.ui

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.AudioVisualFrame
import com.bha.assistant.audio.SharedVisualizerHub
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.FrequencyBandRange
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.VisualizerCardTheme
import com.bha.assistant.data.model.VisualizerLayoutOps
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerRenderStyle
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.ui.theme.MonoMetricStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun VisualizerStudioScreen(
    snapshot: BluetoothAudioSnapshot,
    workspaceConfig: VisualizerWorkspaceConfig,
    isFullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onSetGridColumns: (Int) -> Unit,
    onApplyPreset: (Int) -> Unit,
    onAddModule: (VisualizerWidgetType) -> Unit,
    onDuplicateModule: (String) -> Unit,
    onRemoveModule: (String) -> Unit,
    onMoveModule: (String, Int) -> Unit,
    onUpdateModule: (String, (VisualizerModuleConfig) -> VisualizerModuleConfig) -> Unit,
    onUpdateDesktopWidgetStyle: (WidgetVisualizerStyle, VisualizerPalette, WidgetRefreshMode, Boolean, Int) -> Unit,
    onCycleStudioFps: () -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current

    var editLayoutMode by remember { mutableStateOf(false) }
    var demoPreview by remember { mutableStateOf(false) }
    var showFullscreenHud by remember { mutableStateOf(true) }
    var showAddModuleSheet by remember { mutableStateOf(false) }
    var showDesktopSyncDialog by remember { mutableStateOf(false) }
    var editingModuleId by remember { mutableStateOf<String?>(null) }

    // 真沉浸式全屏控制：进入全屏隐藏系统状态栏与导航栏，退出时恢复
    DisposableEffect(isFullscreen) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (isFullscreen && controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (isFullscreen && controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val runtime = remember { StudioVisualizerRuntime() }
    val latestModules by rememberUpdatedState(workspaceConfig.modules)
    val silentBars48 = remember { List(48) { 0.02f } }
    val silentWave96 = remember { List(96) { 0f } }

    DisposableEffect(context) {
        onDispose { SharedVisualizerHub.release("studio") }
    }

    LaunchedEffect(lifecycleOwner, snapshot.hasRecordAudioPermission, demoPreview, workspaceConfig.studioFpsMode) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var t = 0f
            var frameCounter = 0
            var isLiveHardwareActive = if (snapshot.hasRecordAudioPermission && !demoPreview) {
                SharedVisualizerHub.acquire(context, "studio")
            } else {
                SharedVisualizerHub.release("studio")
                false
            }
            val silentFrame = AudioVisualFrame(
                fftBars48 = silentBars48,
                waveform = silentWave96,
                rmsLevel = 0f,
                peakLevel = 0f,
                peakDbfs = -60f,
                isSilent = true
            )

            try {
                while (isActive) {
                    val frameIntervalMs = workspaceConfig.studioFpsMode.intervalMs
                    val dtScale = (frameIntervalMs / 16f).coerceIn(0.4f, 2.5f)
                    if (!demoPreview && snapshot.hasRecordAudioPermission && !isLiveHardwareActive && frameCounter % 30 == 0) {
                        isLiveHardwareActive = SharedVisualizerHub.acquire(context, "studio")
                    }
                    val rawFrame = when {
                        demoPreview -> AudioSpectrumMonitor.generateDemoFrame(t)
                        isLiveHardwareActive -> SharedVisualizerHub.readFrame(
                            context = context,
                            owner = "studio",
                            maxAgeMs = (frameIntervalMs / 2L).coerceIn(4L, 12L)
                        ) ?: silentFrame
                        else -> silentFrame
                    }

                    AudioSpectrumMonitor.smoothSpectrumBarsInPlace(
                        previous = runtime.baseSmoothBars48,
                        target = rawFrame.fftBars48,
                        attackAlpha = AudioSpectrumMonitor.scaleAlphaForFps(
                            if (demoPreview) 0.7f else 0.36f,
                            frameIntervalMs
                        ),
                        decayAlpha = AudioSpectrumMonitor.scaleAlphaForFps(
                            if (demoPreview) 0.4f else 0.14f,
                            frameIntervalMs
                        )
                    )

                    val modules = latestModules
                    val activeIds = modules.map { it.id }.toSet()
                    runtime.retainActiveModuleIds(activeIds)

                    for (mod in modules) {
                        val arr = runtime.barsArrayFor(mod.id)
                        val capArr = runtime.capsArrayFor(mod.id)
                        val velArr = runtime.velocityArrayFor(mod.id)

                        val s = mod.smoothingFactor.coerceIn(0.1f, 0.92f)
                        val baseAttack = if (demoPreview) 0.72f else (1.0f - s * 0.72f).coerceIn(0.18f, 0.75f)
                        val baseDecay = if (demoPreview) 0.45f else (0.36f - s * 0.30f).coerceIn(0.05f, 0.38f)

                        AudioSpectrumMonitor.smoothSpectrumBarsInPlace(
                            previous = arr,
                            target = rawFrame.fftBars48,
                            attackAlpha = AudioSpectrumMonitor.scaleAlphaForFps(baseAttack, frameIntervalMs),
                            decayAlpha = AudioSpectrumMonitor.scaleAlphaForFps(baseDecay, frameIntervalMs)
                        )

                        val decayAccel = 0.0010f * mod.peakDecaySpeed.coerceIn(0.3f, 2.5f) * dtScale
                        val maxVel = 0.022f * mod.peakDecaySpeed.coerceIn(0.3f, 2.5f) * dtScale
                        for (i in 0 until 48) {
                            val v = arr[i]
                            if (v >= capArr[i]) {
                                capArr[i] = v
                                velArr[i] = 0f
                            } else {
                                velArr[i] = (velArr[i] + decayAccel).coerceAtMost(maxVel)
                                capArr[i] = (capArr[i] - velArr[i]).coerceAtLeast(v)
                            }
                        }
                    }

                    val waveAlpha = AudioSpectrumMonitor.scaleAlphaForFps(0.55f, frameIntervalMs)
                    val wLen = rawFrame.waveform.size.coerceAtMost(runtime.smoothedWave.size)
                    runtime.waveformLen = wLen
                    for (i in 0 until wLen) {
                        val w = rawFrame.waveform[i]
                        runtime.smoothedWave[i] = runtime.smoothedWave[i] * (1f - waveAlpha) + w * waveAlpha
                    }

                    val rmsAlpha = AudioSpectrumMonitor.scaleAlphaForFps(
                        if (rawFrame.rmsLevel > runtime.smoothedRms) 0.22f else 0.09f,
                        frameIntervalMs
                    )
                    runtime.smoothedRms = runtime.smoothedRms * (1f - rmsAlpha) + rawFrame.rmsLevel * rmsAlpha
                    runtime.peakLevel = rawFrame.peakLevel
                    runtime.peakDbfs = rawFrame.peakDbfs

                    val historyStride = (2.0f / dtScale).roundToInt().coerceAtLeast(1)
                    if (frameCounter % historyStride == 0) {
                        runtime.pushHistoryFrame(runtime.baseSmoothBars48, rawFrame.peakLevel)
                    }
                    val telemetryStride = (150L / frameIntervalMs).toInt().coerceAtLeast(1)
                    if (frameCounter % telemetryStride == 0) {
                        runtime.telemetryTick++
                    }

                    runtime.drawTick++
                    frameCounter++
                    t += frameIntervalMs / 1000f
                    delay(frameIntervalMs)
                }
            } finally {
                SharedVisualizerHub.release("studio")
            }
        }
    }

    val editingModule = editingModuleId?.let { targetId ->
        workspaceConfig.modules.firstOrNull { it.id == targetId }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactScreen = maxWidth < 720.dp
        val rows = remember(workspaceConfig.modules, workspaceConfig.gridColumns, isCompactScreen) {
            VisualizerLayoutOps.packIntoRows12(
                modules = workspaceConfig.modules,
                legacyGridColumns = workspaceConfig.gridColumns,
                isCompact = isCompactScreen
            )
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // 1. 固定悬浮工具栏：不随页面滚动消失，确保添加/编辑/全屏随时触手可及
            if (!isFullscreen) {
                PinnedStudioControlBar(
                    isCompactScreen = isCompactScreen,
                    hasRecordPerm = snapshot.hasRecordAudioPermission,
                    demoPreview = demoPreview,
                    editLayoutMode = editLayoutMode,
                    desktopStyle = workspaceConfig.desktopWidgetStyle,
                    desktopRefreshMode = workspaceConfig.desktopRefreshMode,
                    studioFpsMode = workspaceConfig.studioFpsMode,
                    onToggleDemo = { demoPreview = it },
                    onToggleEditMode = { editLayoutMode = !editLayoutMode },
                    onEnterFullscreen = {
                        showFullscreenHud = true
                        onToggleFullscreen(true)
                    },
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onApplyPreset = onApplyPreset,
                    onOpenAddModule = { showAddModuleSheet = true },
                    onOpenDesktopSync = { showDesktopSyncDialog = true },
                    onCycleStudioFps = onCycleStudioFps
                )
            }

            // 2. 可滚动 12 列自由拼装网格区
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .let { base ->
                        if (isFullscreen) {
                            base.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { showFullscreenHud = !showFullscreenHud }
                        } else base
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            horizontal = if (isFullscreen) 12.dp else 16.dp,
                            vertical = if (isFullscreen) 12.dp else 10.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isFullscreen) {
                        val hudPadDp = when {
                            !showFullscreenHud -> 4.dp
                            isCompactScreen -> 96.dp
                            else -> 58.dp
                        }
                        Spacer(modifier = Modifier.height(hudPadDp))
                    }

                    if (workspaceConfig.modules.isEmpty()) {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(40.dp))
                                Text("当前画布暂无可视化组件", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "可从 10 款 Foobar 风格音频可视化模块中自由添加与组合",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { showAddModuleSheet = true }) {
                                        Text("添加可视化组件")
                                    }
                                    OutlinedButton(onClick = { onApplyPreset(0) }) {
                                        Text("恢复默认四联")
                                    }
                                }
                            }
                        }
                    } else {
                        rows.forEach { rowModules ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowModules.forEach { mod ->
                                    val cols12 = if (isCompactScreen) 12 else mod.effectiveCols12(workspaceConfig.gridColumns)
                                    val modIndex = workspaceConfig.modules.indexOfFirst { it.id == mod.id }

                                    VisualizerModuleCard(
                                        config = mod,
                                        effectiveCols12 = cols12,
                                        isCompactScreen = isCompactScreen,
                                        runtime = runtime,
                                        snapshot = snapshot,
                                        editMode = editLayoutMode && !isFullscreen,
                                        canMoveUp = modIndex > 0,
                                        canMoveDown = modIndex in 0 until workspaceConfig.modules.lastIndex,
                                        onMoveUp = { onMoveModule(mod.id, -1) },
                                        onMoveDown = { onMoveModule(mod.id, 1) },
                                        onCycleWidthCols12 = {
                                            val steps = VisualizerLayoutOps.WIDTH_PRESETS_12.map { it.first }
                                            val curIdx = steps.indexOfFirst { it >= cols12 }.let { if (it < 0) 0 else it }
                                            val nextCols = steps[(curIdx + 1) % steps.size]
                                            onUpdateModule(mod.id) { it.copy(widthCols12 = nextCols) }
                                        },
                                        onDragResizeDeltaDp = { deltaDp ->
                                            onUpdateModule(mod.id) { cur ->
                                                cur.copy(heightDp = (cur.heightDp + deltaDp).roundToInt())
                                            }
                                        },
                                        onEditConfig = { editingModuleId = mod.id },
                                        onDuplicate = { onDuplicateModule(mod.id) },
                                        onDelete = { onRemoveModule(mod.id) },
                                        modifier = Modifier.weight(cols12.toFloat())
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }

                // 全屏沉浸悬浮控制条（点击屏幕任意处可显隐）
                if (isFullscreen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showFullscreenHud,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                                shape = RoundedCornerShape(if (isCompactScreen) 20.dp else 999.dp),
                                shadowElevation = 6.dp
                            ) {
                                FlowRow(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    itemVerticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.GraphicEq,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = snapshot.activeCodec?.let {
                                            "${it.codecName} • ${com.bha.assistant.bluetooth.CodecTranslator.sampleRateShortName(it.sampleRate)}"
                                        } ?: if (demoPreview) "演示信号全屏模式" else "全屏频谱欣赏",
                                        style = MonoMetricStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = { onApplyPreset(0) },
                                        label = { Text("经典") }
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = { onApplyPreset(1) },
                                        label = { Text("母带") }
                                    )
                                    FilterChip(
                                        selected = demoPreview,
                                        onClick = { demoPreview = !demoPreview },
                                        label = {
                                            Text(
                                                if (demoPreview) "演示中" else "演示",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                    FilledTonalButton(onClick = { onToggleFullscreen(false) }) {
                                        Icon(
                                            Icons.Rounded.FullscreenExit,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("退出全屏", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddModuleSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddModuleSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            AddVisualizerModuleSheetContent(
                onAdd = { type ->
                    onAddModule(type)
                    showAddModuleSheet = false
                }
            )
        }
    }

    if (showDesktopSyncDialog) {
        DesktopWidgetStyleDialog(
            currentStyle = workspaceConfig.desktopWidgetStyle,
            currentPalette = workspaceConfig.desktopWidgetPalette,
            currentRefreshMode = workspaceConfig.desktopRefreshMode,
            currentMinimalMode = workspaceConfig.desktopWidgetMinimalMode,
            currentOpacityPercent = workspaceConfig.desktopWidgetOpacityPercent,
            onDismiss = { showDesktopSyncDialog = false },
            onApply = { style, palette, refreshMode, minimalMode, opacityPercent ->
                onUpdateDesktopWidgetStyle(style, palette, refreshMode, minimalMode, opacityPercent)
                showDesktopSyncDialog = false
            }
        )
    }

    editingModule?.let { mod ->
        ModalBottomSheet(
            onDismissRequest = { editingModuleId = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            EditVisualizerModuleSheetContent(
                config = mod,
                legacyGridColumns = workspaceConfig.gridColumns,
                onLiveChange = { updated ->
                    onUpdateModule(mod.id) { updated }
                },
                onDuplicate = {
                    onDuplicateModule(mod.id)
                    editingModuleId = null
                },
                onDelete = {
                    onRemoveModule(mod.id)
                    editingModuleId = null
                },
                onClose = { editingModuleId = null }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PinnedStudioControlBar(
    isCompactScreen: Boolean,
    hasRecordPerm: Boolean,
    demoPreview: Boolean,
    editLayoutMode: Boolean,
    desktopStyle: WidgetVisualizerStyle,
    desktopRefreshMode: WidgetRefreshMode,
    studioFpsMode: StudioFpsMode,
    onToggleDemo: (Boolean) -> Unit,
    onToggleEditMode: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onApplyPreset: (Int) -> Unit,
    onOpenAddModule: () -> Unit,
    onOpenDesktopSync: () -> Unit,
    onCycleStudioFps: () -> Unit
) {
    var compactToolsExpanded by rememberSaveable { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isCompactScreen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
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
                            text = when {
                                demoPreview -> "演示·${studioFpsMode.shortLabel.substringBefore(' ')}"
                                hasRecordPerm -> studioFpsMode.shortLabel
                                else -> "未授录音"
                            },
                            style = MonoMetricStyle,
                            color = if (!hasRecordPerm && !demoPreview) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onOpenAddModule,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "添加组件",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        FilterChip(
                            selected = compactToolsExpanded,
                            onClick = { compactToolsExpanded = !compactToolsExpanded },
                            label = { Text("预设", maxLines = 1, softWrap = false) },
                            trailingIcon = {
                                Icon(
                                    imageVector = if (compactToolsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                        FilterChip(
                            selected = editLayoutMode,
                            onClick = onToggleEditMode,
                            label = {
                                Text(
                                    if (editLayoutMode) "完成" else "布局",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                        FilledTonalButton(
                            onClick = onEnterFullscreen,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("全屏", maxLines = 1, softWrap = false)
                        }
                    }
                }

                AnimatedVisibility(visible = compactToolsExpanded) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!hasRecordPerm) {
                            OutlinedButton(
                                onClick = onRequestRecordAudioPermission,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("授予频谱权限", maxLines = 1, softWrap = false)
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                compactToolsExpanded = false
                                onOpenAddModule()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("+ 添加组件(10款)", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onOpenDesktopSync,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("桌面 (${desktopRefreshMode.shortLabel})", maxLines = 1, softWrap = false)
                        }
                        FilterChip(
                            selected = studioFpsMode == StudioFpsMode.FPS_120 || studioFpsMode == StudioFpsMode.FPS_90,
                            onClick = onCycleStudioFps,
                            label = { Text("帧率: ${studioFpsMode.shortLabel}", softWrap = false) }
                        )
                        FilterChip(
                            selected = demoPreview,
                            onClick = { onToggleDemo(!demoPreview) },
                            label = { Text(if (demoPreview) "演示信号: 开" else "演示信号", softWrap = false) }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                onApplyPreset(0)
                                compactToolsExpanded = false
                            },
                            label = { Text("经典四联", softWrap = false) }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                onApplyPreset(1)
                                compactToolsExpanded = false
                            },
                            label = { Text("母带全景", softWrap = false) }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                onApplyPreset(2)
                                compactToolsExpanded = false
                            },
                            label = { Text("Hi-Res 实验室", softWrap = false) }
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                onApplyPreset(3)
                                compactToolsExpanded = false
                            },
                            label = { Text("极简声波", softWrap = false) }
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "Foobar 可视化工作台",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    demoPreview -> "演示信号预览中 • ${studioFpsMode.shortLabel}"
                                    hasRecordPerm -> "1024 点 dB 频谱 + 独立阻尼平滑 • ${studioFpsMode.shortLabel}"
                                    else -> "未授录音权限（点击右侧开启或开演示信号调试）"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!hasRecordPerm) {
                            OutlinedButton(onClick = onRequestRecordAudioPermission) {
                                Text("授权频谱")
                            }
                        }
                        FilterChip(
                            selected = editLayoutMode,
                            onClick = onToggleEditMode,
                            label = { Text(if (editLayoutMode) "完成布局" else "编辑布局") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                        FilledTonalButton(onClick = onEnterFullscreen) {
                            Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("全屏展示")
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalButton(onClick = onOpenAddModule) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("添加组件 (10款)")
                    }
                    OutlinedButton(onClick = onOpenDesktopSync) {
                        Icon(Icons.Rounded.Widgets, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("桌面: ${desktopStyle.label} (${desktopRefreshMode.label})")
                    }
                    FilterChip(
                        selected = studioFpsMode == StudioFpsMode.FPS_120 || studioFpsMode == StudioFpsMode.FPS_90,
                        onClick = onCycleStudioFps,
                        label = { Text("工作台: ${studioFpsMode.shortLabel}") }
                    )
                    FilterChip(selected = false, onClick = { onApplyPreset(0) }, label = { Text("Foobar 经典四联") })
                    FilterChip(selected = false, onClick = { onApplyPreset(1) }, label = { Text("母带全景(5组件)") })
                    FilterChip(selected = false, onClick = { onApplyPreset(2) }, label = { Text("Hi-Res 实验室") })
                    FilterChip(selected = false, onClick = { onApplyPreset(3) }, label = { Text("极简声波") })
                    FilterChip(
                        selected = demoPreview,
                        onClick = { onToggleDemo(!demoPreview) },
                        label = { Text(if (demoPreview) "演示信号: 开" else "演示信号") }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisualizerModuleCard(
    config: VisualizerModuleConfig,
    effectiveCols12: Int,
    isCompactScreen: Boolean,
    runtime: StudioVisualizerRuntime,
    snapshot: BluetoothAudioSnapshot,
    editMode: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onCycleWidthCols12: () -> Unit,
    onDragResizeDeltaDp: (Float) -> Unit,
    onEditConfig: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    var isDraggingHeight by remember(config.id) { mutableStateOf(false) }
    var liveHeightDp by remember(config.id) { mutableFloatStateOf(config.heightDp.toFloat()) }
    LaunchedEffect(config.heightDp, isDraggingHeight) {
        if (!isDraggingHeight) {
            liveHeightDp = config.heightDp.toFloat()
        }
    }
    val latestHeightDp by rememberUpdatedState(config.heightDp)
    val latestOnDragDelta by rememberUpdatedState(onDragResizeDeltaDp)
    val widthRatioLabel = VisualizerLayoutOps.WIDTH_PRESETS_12
        .firstOrNull { it.first == effectiveCols12 }?.second
        ?: "${effectiveCols12}/12"

    ElevatedCard(
        modifier = modifier.then(if (isDraggingHeight) Modifier else Modifier.animateContentSize()),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(
                        text = config.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isCompactScreen) {
                            "${config.palette.label} • ${liveHeightDp.roundToInt()}dp"
                        } else {
                            "${config.palette.label} • $widthRatioLabel • ${liveHeightDp.roundToInt()}dp"
                        },
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEditConfig, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = "调整组件参数",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "删除组件",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            if (editMode) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedButton(
                        onClick = onMoveUp,
                        enabled = canMoveUp
                    ) {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("前移")
                    }
                    OutlinedButton(
                        onClick = onMoveDown,
                        enabled = canMoveDown
                    ) {
                        Icon(Icons.Rounded.ArrowDownward, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("后移")
                    }
                    if (!isCompactScreen) {
                        FilledTonalButton(onClick = onCycleWidthCols12) {
                            Text("宽:$widthRatioLabel")
                        }
                    }
                    OutlinedButton(onClick = onDuplicate) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("复制")
                    }
                }
            }

            VisualizerModuleContent(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(liveHeightDp.roundToInt().dp),
                config = config,
                runtime = runtime,
                snapshot = snapshot
            )

            if (editMode) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .pointerInput(config.id) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    isDraggingHeight = true
                                },
                                onDragCancel = {
                                    isDraggingHeight = false
                                    liveHeightDp = latestHeightDp.toFloat()
                                },
                                onDragEnd = {
                                    isDraggingHeight = false
                                    latestOnDragDelta(liveHeightDp - latestHeightDp)
                                }
                            ) { _, dragAmount ->
                                val deltaDp = with(density) { dragAmount.toDp().value }
                                liveHeightDp = (liveHeightDp + deltaDp).coerceIn(
                                    VisualizerLayoutOps.MIN_HEIGHT_DP.toFloat(),
                                    VisualizerLayoutOps.MAX_HEIGHT_DP.toFloat()
                                )
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DragHandle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "上下拖拽调整高度 (${liveHeightDp.roundToInt()}dp)",
                                style = MaterialTheme.typography.labelSmall,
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
private fun AddVisualizerModuleSheetContent(
    onAdd: (VisualizerWidgetType) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("添加 Foobar 可视化模块 (共 ${VisualizerWidgetType.entries.size} 款)", style = MaterialTheme.typography.titleMedium)
        Text(
            "点击任意模块立即添加到当前工作台末尾，随后可在右上角或编辑模式中调整宽高与参数。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        VisualizerWidgetType.entries.forEach { type ->
            OutlinedCard(
                onClick = { onAdd(type) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(type.label, style = MaterialTheme.typography.titleSmall)
                    Text(
                        type.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditVisualizerModuleSheetContent(
    config: VisualizerModuleConfig,
    legacyGridColumns: Int,
    onLiveChange: (VisualizerModuleConfig) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit
) {
    var title by remember(config.id) { mutableStateOf(config.title) }
    var cols12 by remember(config.id) { mutableIntStateOf(config.effectiveCols12(legacyGridColumns)) }
    var heightDp by remember(config.id) { mutableFloatStateOf(config.heightDp.toFloat()) }
    var palette by remember(config.id) { mutableStateOf(config.palette) }
    var renderStyle by remember(config.id) { mutableStateOf(config.renderStyle) }
    var cardTheme by remember(config.id) { mutableStateOf(config.cardTheme) }
    var barCount by remember(config.id) { mutableIntStateOf(config.barCount) }
    var gain by remember(config.id) { mutableFloatStateOf(config.gainMultiplier) }
    var smoothing by remember(config.id) { mutableFloatStateOf(config.smoothingFactor) }
    var peakDecay by remember(config.id) { mutableFloatStateOf(config.peakDecaySpeed) }
    var minFreq by remember(config.id) { mutableIntStateOf(config.minFreqHz) }
    var maxFreq by remember(config.id) { mutableIntStateOf(config.maxFreqHz) }
    var lineWidth by remember(config.id) { mutableFloatStateOf(config.lineWidthDp) }
    var verticalWaterfall by remember(config.id) { mutableStateOf(config.verticalWaterfall) }
    var showGrid by remember(config.id) { mutableStateOf(config.showGrid) }
    var showPeakHold by remember(config.id) { mutableStateOf(config.showPeakHold) }
    var showLabels by remember(config.id) { mutableStateOf(config.showLabels) }

    fun pushUpdate() {
        onLiveChange(
            config.copy(
                title = title.ifBlank { config.type.label },
                widthCols12 = cols12,
                heightDp = heightDp.roundToInt(),
                palette = palette,
                renderStyle = renderStyle,
                cardTheme = cardTheme,
                barCount = barCount,
                gainMultiplier = gain,
                smoothingFactor = smoothing,
                peakDecaySpeed = peakDecay,
                minFreqHz = minFreq,
                maxFreqHz = maxFreq,
                lineWidthDp = lineWidth,
                verticalWaterfall = verticalWaterfall,
                showGrid = showGrid,
                showPeakHold = showPeakHold,
                showLabels = showLabels
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("实时参数调校 • ${config.type.label}", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClose) { Text("完成") }
        }

        OutlinedTextField(
            value = title,
            onValueChange = {
                title = it
                pushUpdate()
            },
            label = { Text("组件标题") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text("横向宽度占比 (12列弹性网格)", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VisualizerLayoutOps.WIDTH_PRESETS_12.forEach { (cols, label) ->
                FilterChip(
                    selected = cols12 == cols,
                    onClick = {
                        cols12 = cols
                        pushUpdate()
                    },
                    label = { Text(label) }
                )
            }
        }

        Text("组件高度：${heightDp.roundToInt()} dp", style = MonoMetricStyle)
        Slider(
            value = heightDp,
            onValueChange = { heightDp = it },
            onValueChangeFinished = { pushUpdate() },
            valueRange = VisualizerLayoutOps.MIN_HEIGHT_DP.toFloat()..VisualizerLayoutOps.MAX_HEIGHT_DP.toFloat()
        )

        Text("视觉配色与画布底色", style = MaterialTheme.typography.labelMedium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            VisualizerPalette.entries.forEach { p ->
                FilterChip(
                    selected = palette == p,
                    onClick = {
                        palette = p
                        pushUpdate()
                    },
                    label = { Text(p.label) }
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VisualizerCardTheme.entries.forEach { bg ->
                FilterChip(
                    selected = cardTheme == bg,
                    onClick = {
                        cardTheme = bg
                        pushUpdate()
                    },
                    label = { Text(bg.label) }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM ||
            config.type == VisualizerWidgetType.VU_METER ||
            config.type == VisualizerWidgetType.OSCILLOSCOPE
        ) {
            Text("显示风格", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val styles = when (config.type) {
                    VisualizerWidgetType.VU_METER -> listOf(
                        VisualizerRenderStyle.BARS_SOLID to "模拟指针+LED",
                        VisualizerRenderStyle.BARS_LED to "双路分段电平条"
                    )
                    VisualizerWidgetType.RADIAL_SPECTRUM -> listOf(
                        VisualizerRenderStyle.BARS_SOLID to "向外放射",
                        VisualizerRenderStyle.MIRROR_SYMMETRIC to "双向对称放射"
                    )
                    VisualizerWidgetType.OSCILLOSCOPE -> listOf(
                        VisualizerRenderStyle.CURVE_AREA to "波形+光晕填充",
                        VisualizerRenderStyle.BARS_LED to "纯示波器线条"
                    )
                    else -> VisualizerRenderStyle.entries.map { it to it.label }
                }
                styles.forEach { (st, lbl) ->
                    FilterChip(
                        selected = renderStyle == st,
                        onClick = {
                            renderStyle = st
                            pushUpdate()
                        },
                        label = { Text(lbl) }
                    )
                }
            }
        }

        if (config.type == VisualizerWidgetType.SPECTROGRAM) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "垂直瀑布下落（关闭则横向滚屏）",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = verticalWaterfall,
                    onCheckedChange = {
                        verticalWaterfall = it
                        pushUpdate()
                    }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.SPECTROGRAM ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM
        ) {
            Text("频段柱数 / 密度", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(16, 24, 32, 48).forEach { count ->
                    FilterChip(
                        selected = barCount == count,
                        onClick = {
                            barCount = count
                            pushUpdate()
                        },
                        label = { Text("${count}段") }
                    )
                }
            }

            Text("专注频段范围", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FrequencyBandRange.entries.forEach { band ->
                    FilterChip(
                        selected = minFreq == band.minHz && maxFreq == band.maxHz,
                        onClick = {
                            minFreq = band.minHz
                            maxFreq = band.maxHz
                            pushUpdate()
                        },
                        label = { Text(band.label) }
                    )
                }
            }
        }

        if (config.type != VisualizerWidgetType.AUDIO_TELEMETRY) {
            Text(
                text = String.format(Locale.ROOT, "信号增益灵敏度：%.2fx", gain),
                style = MonoMetricStyle
            )
            Slider(
                value = gain,
                onValueChange = { gain = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0.4f..2.2f
            )
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.MIRROR_WAVE_BARS ||
            config.type == VisualizerWidgetType.RADIAL_SPECTRUM
        ) {
            Text(
                text = String.format(Locale.ROOT, "时间阻尼平滑度：%.0f%%（越大越稳）", smoothing * 100f),
                style = MonoMetricStyle
            )
            Slider(
                value = smoothing,
                onValueChange = { smoothing = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 0.1f..0.92f
            )

            if (config.type == VisualizerWidgetType.SPECTRUM_PEAK) {
                Text(
                    text = String.format(Locale.ROOT, "峰值帽下落速度：%.2fx", peakDecay),
                    style = MonoMetricStyle
                )
                Slider(
                    value = peakDecay,
                    onValueChange = { peakDecay = it },
                    onValueChangeFinished = { pushUpdate() },
                    valueRange = 0.3f..2.2f
                )
            }
        }

        if (config.type == VisualizerWidgetType.OSCILLOSCOPE ||
            config.type == VisualizerWidgetType.LISSAJOUS_PHASE
        ) {
            Text(
                text = String.format(Locale.ROOT, "波形轨迹线宽：%.1f dp", lineWidth),
                style = MonoMetricStyle
            )
            Slider(
                value = lineWidth,
                onValueChange = { lineWidth = it },
                onValueChangeFinished = { pushUpdate() },
                valueRange = 1.0f..4.5f
            )
        }

        if (config.type != VisualizerWidgetType.VU_METER &&
            config.type != VisualizerWidgetType.AUDIO_TELEMETRY
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "显示辅助网格 / 参考线",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = showGrid,
                    onCheckedChange = {
                        showGrid = it
                        pushUpdate()
                    }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK ||
            config.type == VisualizerWidgetType.MUSICAL_SPECTRUM ||
            config.type == VisualizerWidgetType.LISSAJOUS_PHASE ||
            config.type == VisualizerWidgetType.WAVE_ENVELOPE
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "显示频率 / dBFS 标注",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = showLabels,
                    onCheckedChange = {
                        showLabels = it
                        pushUpdate()
                    }
                )
            }
        }

        if (config.type == VisualizerWidgetType.SPECTRUM_PEAK) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "显示峰值保持下落帽 (Peak Hold)",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = showPeakHold,
                    onCheckedChange = {
                        showPeakHold = it
                        pushUpdate()
                    }
                )
            }
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDuplicate,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("复制一份")
            }
            Button(
                onClick = onDelete,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("删除组件")
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopWidgetStyleDialog(
    currentStyle: WidgetVisualizerStyle,
    currentPalette: VisualizerPalette,
    currentRefreshMode: WidgetRefreshMode,
    currentMinimalMode: Boolean,
    currentOpacityPercent: Int,
    onDismiss: () -> Unit,
    onApply: (WidgetVisualizerStyle, VisualizerPalette, WidgetRefreshMode, Boolean, Int) -> Unit
) {
    var style by remember { mutableStateOf(currentStyle) }
    var palette by remember { mutableStateOf(currentPalette) }
    var refreshMode by remember { mutableStateOf(currentRefreshMode) }
    var minimalMode by remember { mutableStateOf(currentMinimalMode) }
    var opacityPercent by remember { mutableIntStateOf(currentOpacityPercent.coerceIn(0, 100)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同步系统桌面频谱小组件") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "选择「全能频谱」桌面小组件的默认样式、全套桌面小组件配色与实时刷新率（也可在桌面添加全部 10 款独立频谱组件并自由拖拽尺寸）：",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text("可视化样式（全能频谱小组件）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WidgetVisualizerStyle.entries.forEach { s ->
                        FilterChip(
                            selected = style == s,
                            onClick = { style = s },
                            label = { Text(s.label) }
                        )
                    }
                }
                Text("小组件配色", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VisualizerPalette.entries.forEach { p ->
                        FilterChip(
                            selected = palette == p,
                            onClick = { palette = p },
                            label = { Text(p.label) }
                        )
                    }
                }
                Text("桌面频谱刷新率（仅亮屏且放歌时生效）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WidgetRefreshMode.entries.forEach { mode ->
                        FilterChip(
                            selected = refreshMode == mode,
                            onClick = { refreshMode = mode },
                            label = { Text(mode.label) }
                        )
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "简洁模式（全画布纯净频谱）",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "隐藏小组件顶部标题、状态徽章与底部文字按钮，频谱画布铺满全框；单击画布可临时展开表头与控制按钮",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = minimalMode,
                        onCheckedChange = { minimalMode = it }
                    )
                }
                HorizontalDivider()
                Text(
                    text = "小组件背景不透明度：$opacityPercent%（0% 为纯透悬浮壁纸）",
                    style = MonoMetricStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Slider(
                    value = opacityPercent.toFloat(),
                    onValueChange = { opacityPercent = it.roundToInt().coerceIn(0, 100) },
                    valueRange = 0f..100f,
                    steps = 19
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        100 to "100% 实色",
                        75 to "75% 通透",
                        45 to "45% 半透",
                        0 to "0% 全透"
                    ).forEach { (presetVal, label) ->
                        FilterChip(
                            selected = opacityPercent == presetVal,
                            onClick = { opacityPercent = presetVal },
                            label = { Text(label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(style, palette, refreshMode, minimalMode, opacityPercent) }) { Text("同步到桌面") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

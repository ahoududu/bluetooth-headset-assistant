package com.bha.assistant.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.data.model.CompositeWidgetInstanceConfig
import com.bha.assistant.data.model.FrequencyBandRange
import com.bha.assistant.data.model.HubInfoModule
import com.bha.assistant.data.model.HubQuickAction
import com.bha.assistant.data.model.HubWidgetTemplate
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.ui.theme.BluetoothHeadsetAssistantTheme
import com.bha.assistant.ui.theme.MonoMetricStyle
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 桌面小组件独立配置页面：
 * - 针对「全能频谱」支持为每个桌面实例（appWidgetId）配置独立频谱风格、配色、频段、增益、柱数、圆角、柱距、辉光与透明度；
 * - 针对「链路看板 / 快捷控制台 / 组合台」支持自由勾选组合信息展示模块（0~4 块）与快捷开关动作（0~8 颗）。
 */
class WidgetConfigureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        enableEdgeToEdge()

        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val app = application as BluetoothHeadsetAssistantApp
        val providerClassName = AppWidgetManager.getInstance(this)
            .getAppWidgetInfo(appWidgetId)?.provider?.className.orEmpty()

        val hubTemplate = when (providerClassName) {
            AudioLinkInfoWidgetProvider::class.java.name -> HubWidgetTemplate.INFO_LINK
            QuickControlWidgetProvider::class.java.name -> HubWidgetTemplate.QUICK_CONTROLS
            CompositeDashboardWidgetProvider::class.java.name -> HubWidgetTemplate.COMPOSITE_HUB
            else -> null
        }

        setContent {
            BluetoothHeadsetAssistantTheme {
                val scope = rememberCoroutineScope()
                var loadedWsConfig by remember { mutableStateOf<VisualizerWorkspaceConfig?>(null) }
                LaunchedEffect(appWidgetId) {
                    // 等待 DataStore 完成冷启动磁盘加载，避免读取初始默认值覆盖既有实例配置
                    loadedWsConfig = app.settingsRepository.getVisualizerConfigSnapshot()
                }
                val wsConfig = loadedWsConfig
                if (wsConfig == null) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (hubTemplate != null) {
                    val initial = wsConfig.compositeInstanceOrDefault(appWidgetId, hubTemplate)
                    CompositeWidgetConfigScreen(
                        appWidgetId = appWidgetId,
                        defaultTemplate = hubTemplate,
                        initial = initial,
                        onCancel = { finish() },
                        onSave = { updated ->
                            scope.launch {
                                val nextWs = app.settingsRepository.updateVisualizerConfig { cur ->
                                    cur.copy(
                                        compositeWidgetInstances = cur.compositeWidgetInstances + (appWidgetId.toString() to updated.sanitized())
                                    )
                                }
                                CompositeHubWidgetProvider.updateSingleWidget(
                                    context = this@WidgetConfigureActivity,
                                    widgetId = appWidgetId,
                                    wsConfigOverride = nextWs
                                )
                                setResult(
                                    Activity.RESULT_OK,
                                    Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                                )
                                finish()
                            }
                        }
                    )
                } else {
                    val initial = wsConfig.visualizerInstanceOrDefault(appWidgetId)
                    VisualizerWidgetConfigScreen(
                        appWidgetId = appWidgetId,
                        initial = initial,
                        onCancel = { finish() },
                        onSave = { updated ->
                            scope.launch {
                                val nextWs = app.settingsRepository.updateVisualizerConfig { cur ->
                                    cur.copy(
                                        widgetVisualizerInstances = cur.widgetVisualizerInstances + (appWidgetId.toString() to updated.sanitized())
                                    )
                                }
                                AudioVisualizerWidgetProvider.refreshSingleWidget(
                                    context = this@WidgetConfigureActivity,
                                    widgetId = appWidgetId,
                                    wsConfigOverride = nextWs
                                )
                                setResult(
                                    Activity.RESULT_OK,
                                    Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                                )
                                finish()
                            }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun VisualizerWidgetConfigScreen(
    appWidgetId: Int,
    initial: WidgetVisualizerInstanceConfig,
    onCancel: () -> Unit,
    onSave: (WidgetVisualizerInstanceConfig) -> Unit
) {
    var style by remember(appWidgetId) { mutableStateOf(initial.style) }
    var palette by remember(appWidgetId) { mutableStateOf(initial.palette) }
    var minimalMode by remember(appWidgetId) { mutableStateOf(initial.minimalMode) }
    var opacity by remember(appWidgetId) { mutableFloatStateOf(initial.opacityPercent.toFloat()) }
    var gain by remember(appWidgetId) { mutableFloatStateOf(initial.gainMultiplier) }
    var minFreq by remember(appWidgetId) { mutableIntStateOf(initial.minFreqHz) }
    var maxFreq by remember(appWidgetId) { mutableIntStateOf(initial.maxFreqHz) }
    var barCount by remember(appWidgetId) { mutableFloatStateOf(initial.barCount.toFloat()) }
    var cornerRadius by remember(appWidgetId) { mutableFloatStateOf(initial.cornerRadiusDp) }
    var barGap by remember(appWidgetId) { mutableFloatStateOf(initial.barGapDp) }
    var glow by remember(appWidgetId) { mutableFloatStateOf(initial.glowIntensity) }
    var showGrid by remember(appWidgetId) { mutableStateOf(initial.showGrid) }
    var showPeakHold by remember(appWidgetId) { mutableStateOf(initial.showPeakHold) }
    var showNowPlayingOverlay by remember(appWidgetId) { mutableStateOf(initial.showNowPlayingOverlay) }

    fun currentConfig() = WidgetVisualizerInstanceConfig(
        style = style,
        palette = palette,
        minimalMode = minimalMode,
        opacityPercent = opacity.roundToInt(),
        gainMultiplier = gain,
        minFreqHz = minFreq,
        maxFreqHz = maxFreq,
        barCount = barCount.roundToInt(),
        cornerRadiusDp = cornerRadius,
        barGapDp = barGap,
        glowIntensity = glow,
        showGrid = showGrid,
        showPeakHold = showPeakHold,
        showNowPlayingOverlay = showNowPlayingOverlay
    ).sanitized()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("配置全能频谱小组件 (#$appWidgetId)") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Rounded.Close, contentDescription = "取消")
                    }
                },
                actions = {
                    TextButton(onClick = { onSave(currentConfig()) }) {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                        Text("应用")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "独立实例模式：您可以向桌面添加多个「全能频谱」小组件，分别设置不同风格、频段和造型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("频谱展示样式（${WidgetVisualizerStyle.entries.size} 款）", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WidgetVisualizerStyle.entries.forEach { item ->
                            FilterChip(
                                selected = style == item,
                                onClick = { style = item },
                                label = { Text(item.label) }
                            )
                        }
                    }

                    HorizontalDivider()
                    Text("配色方案（${VisualizerPalette.entries.size} 套）", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        VisualizerPalette.entries.forEach { pal ->
                            FilterChip(
                                selected = palette == pal,
                                onClick = { palette = pal },
                                label = { Text(pal.label) }
                            )
                        }
                    }
                }
            }

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("专注频段与采样细节", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FrequencyBandRange.entries.forEach { band ->
                            FilterChip(
                                selected = minFreq == band.minHz && maxFreq == band.maxHz,
                                onClick = {
                                    minFreq = band.minHz
                                    maxFreq = band.maxHz
                                },
                                label = { Text(band.label) }
                            )
                        }
                    }
                    Text("自定义频段下限：$minFreq Hz", style = MonoMetricStyle)
                    Slider(
                        value = minFreq.toFloat().coerceIn(20f, 4000f),
                        onValueChange = { minFreq = it.roundToInt().coerceIn(20, (maxFreq - 200).coerceAtLeast(20)) },
                        valueRange = 20f..4000f
                    )
                    Text("自定义频段上限：$maxFreq Hz", style = MonoMetricStyle)
                    Slider(
                        value = maxFreq.toFloat().coerceIn(300f, 20000f),
                        onValueChange = { maxFreq = it.roundToInt().coerceIn((minFreq + 200).coerceAtMost(20000), 20000) },
                        valueRange = 300f..20000f
                    )

                    Text("频段柱数 / 密度：${barCount.roundToInt()} 段", style = MonoMetricStyle)
                    Slider(
                        value = barCount,
                        onValueChange = { barCount = it.roundToInt().coerceIn(16, 96).toFloat() },
                        valueRange = 16f..96f
                    )
                    Text(String.format(Locale.ROOT, "灵敏度增益：%.2fx", gain), style = MonoMetricStyle)
                    Slider(value = gain, onValueChange = { gain = it }, valueRange = 0.4f..2.2f)

                    Text(String.format(Locale.ROOT, "柱体圆角：%.1f dp", cornerRadius), style = MonoMetricStyle)
                    Slider(value = cornerRadius, onValueChange = { cornerRadius = it }, valueRange = 0f..12f)

                    Text(String.format(Locale.ROOT, "频柱间距：%.1f dp", barGap), style = MonoMetricStyle)
                    Slider(value = barGap, onValueChange = { barGap = it }, valueRange = 0.5f..6f)

                    Text(String.format(Locale.ROOT, "辉光强度：%.0f%%", glow * 100f), style = MonoMetricStyle)
                    Slider(value = glow, onValueChange = { glow = it }, valueRange = 0f..1f)
                }
            }

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("外观与透明度", style = MaterialTheme.typography.titleSmall)
                    Text("背景不透明度：${opacity.roundToInt()}%", style = MonoMetricStyle)
                    Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0f..100f)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("简洁模式（全画布频谱 + 单击浮层控制）", modifier = Modifier.weight(1f))
                        Switch(checked = minimalMode, onCheckedChange = { minimalMode = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("显示背景辅助网格", modifier = Modifier.weight(1f))
                        Switch(checked = showGrid, onCheckedChange = { showGrid = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("显示重力峰值保持帽 (Peak Hold)", modifier = Modifier.weight(1f))
                        Switch(checked = showPeakHold, onCheckedChange = { showPeakHold = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("叠显当前播放歌名与进度（需通知使用权）", modifier = Modifier.weight(1f))
                        Switch(checked = showNowPlayingOverlay, onCheckedChange = { showNowPlayingOverlay = it })
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) { Text("取消") }
                Button(
                    onClick = { onSave(currentConfig()) },
                    modifier = Modifier.weight(1f)
                ) { Text("保存并应用") }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CompositeWidgetConfigScreen(
    appWidgetId: Int,
    defaultTemplate: HubWidgetTemplate,
    initial: CompositeWidgetInstanceConfig,
    onCancel: () -> Unit,
    onSave: (CompositeWidgetInstanceConfig) -> Unit
) {
    var customTitle by remember { mutableStateOf(initial.customTitle) }
    val selectedInfo = remember { mutableStateListOf<HubInfoModule>().apply { addAll(initial.infoModules) } }
    val selectedActions = remember { mutableStateListOf<HubQuickAction>().apply { addAll(initial.quickActions) } }
    var opacity by remember { mutableFloatStateOf(initial.opacityPercent.toFloat()) }
    var darkTheme by remember { mutableStateOf(initial.darkTheme) }

    fun currentConfig() = CompositeWidgetInstanceConfig(
        customTitle = customTitle.trim(),
        infoModules = selectedInfo.toList(),
        quickActions = selectedActions.toList(),
        opacityPercent = opacity.roundToInt(),
        darkTheme = darkTheme
    ).sanitized()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("组合配置 • ${defaultTemplate.title}") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Rounded.Close, contentDescription = "取消")
                    }
                },
                actions = {
                    TextButton(onClick = { onSave(currentConfig()) }) {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                        Text("应用")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("一键套用组合模板（小组件 #$appWidgetId）", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HubWidgetTemplate.entries.forEach { tpl ->
                            FilterChip(
                                selected = selectedInfo.toList() == tpl.defaultInfoModules &&
                                    selectedActions.toList() == tpl.defaultQuickActions,
                                onClick = {
                                    selectedInfo.clear()
                                    selectedInfo.addAll(tpl.defaultInfoModules)
                                    selectedActions.clear()
                                    selectedActions.addAll(tpl.defaultQuickActions)
                                },
                                label = { Text(tpl.title) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = customTitle,
                        onValueChange = { customTitle = it },
                        label = { Text("自定义小组件标题（留空自动显示设备与预设名）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "信息展示模块（已选 ${selectedInfo.size}/4 项，留空则隐藏信息区）",
                        style = MaterialTheme.typography.titleSmall
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HubInfoModule.entries.forEach { mod ->
                            val picked = selectedInfo.contains(mod)
                            FilterChip(
                                selected = picked,
                                onClick = {
                                    if (picked) {
                                        selectedInfo.remove(mod)
                                    } else if (selectedInfo.size < 4) {
                                        selectedInfo.add(mod)
                                    }
                                },
                                label = { Text(mod.label) }
                            )
                        }
                    }

                    HorizontalDivider()
                    Text(
                        "快捷设置切换按钮（已选 ${selectedActions.size}/8 项，留空则隐藏按键区）",
                        style = MaterialTheme.typography.titleSmall
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HubQuickAction.entries.forEach { act ->
                            val picked = selectedActions.contains(act)
                            FilterChip(
                                selected = picked,
                                onClick = {
                                    if (picked) {
                                        selectedActions.remove(act)
                                    } else if (selectedActions.size < 8) {
                                        selectedActions.add(act)
                                    }
                                },
                                label = { Text(act.label) }
                            )
                        }
                    }
                }
            }

            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("外观主题与透明度", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("深色磨砂卡片风格", modifier = Modifier.weight(1f))
                        Switch(checked = darkTheme, onCheckedChange = { darkTheme = it })
                    }
                    Text("背景不透明度：${opacity.roundToInt()}%", style = MonoMetricStyle)
                    Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0f..100f)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) { Text("取消") }
                Button(
                    onClick = { onSave(currentConfig()) },
                    modifier = Modifier.weight(1f)
                ) { Text("保存并应用") }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

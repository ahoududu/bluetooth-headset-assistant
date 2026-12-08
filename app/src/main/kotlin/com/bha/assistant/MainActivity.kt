package com.bha.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.ui.CodecViewModel
import com.bha.assistant.ui.DashboardScreen
import com.bha.assistant.ui.RulesScreen
import com.bha.assistant.ui.SettingsScreen
import com.bha.assistant.ui.VisualizerStudioScreen
import com.bha.assistant.ui.theme.BluetoothHeadsetAssistantTheme
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.launch

private enum class MainTab(val title: String) {
    DASHBOARD("状态与切换"),
    VISUALIZER("频谱工作台"),
    RULES("自动规则"),
    SETTINGS("设置与诊断")
}

class MainActivity : ComponentActivity() {

    private val viewModel: CodecViewModel by viewModels()

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.onAppStartOrResume()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.onAppStartOrResume()
    }

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshNow()
        viewModel.emitStatusMessage(
            if (granted) "已授予频谱读取权限，实时频谱已开启"
            else "未授予录音权限，首页与桌面频谱将继续展示静态状态视图"
        )
    }

    private var pendingExportJson: String? = null

    private val exportRulesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingExportJson
        pendingExportJson = null
        if (uri == null || payload == null) return@registerForActivityResult
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }
        }.onSuccess {
            viewModel.emitStatusMessage("规则备份已导出到所选文件")
        }.onFailure { err ->
            viewModel.emitStatusMessage("导出失败：${err.localizedMessage ?: "无法写入文件"}")
        }
    }

    private val importRulesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.onSuccess { text ->
            if (!text.isNullOrBlank()) {
                viewModel.importRulesJson(text)
            } else {
                viewModel.emitStatusMessage("导入失败：文件内容为空")
            }
        }.onFailure { err ->
            viewModel.emitStatusMessage("读取导入文件失败：${err.localizedMessage ?: "未知错误"}")
        }
    }

    private val cdmAssociationLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val helper = (application as BluetoothHeadsetAssistantApp).bluetoothRepository.companionAuthHelper
            val device = helper.handleAssociationResult(
                data = result.data,
                hasBluetoothPermission = PermissionHelper.hasBluetoothPermission(this)
            )
            viewModel.onCdmAssociated(device)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (!PermissionHelper.hasBluetoothPermission(this)) {
            bluetoothPermissionLauncher.launch(PermissionHelper.requiredBluetoothPermissions())
        }

        setContent {
            BluetoothHeadsetAssistantTheme {
                BluetoothHeadsetAssistantRoot(
                    viewModel = viewModel,
                    onRequestBluetoothPermissions = {
                        bluetoothPermissionLauncher.launch(PermissionHelper.requiredBluetoothPermissions())
                    },
                    onRequestNotificationPermission = {
                        if (PermissionHelper.needsNotificationPermission()) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onRequestRecordAudioPermission = {
                        recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOpenUsageAccessSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }.onFailure {
                            viewModel.emitStatusMessage("无法直接打开使用情况访问设置，请在系统设置中搜索开启")
                        }
                    },
                    onExportRulesToFile = { jsonText ->
                        pendingExportJson = jsonText
                        exportRulesLauncher.launch("bha_rules_backup.json")
                    },
                    onImportRulesFromFile = {
                        importRulesLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    onOpenBluetoothSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                    },
                    onLaunchCdmAssociation = { device ->
                        val helper = (application as BluetoothHeadsetAssistantApp).bluetoothRepository.companionAuthHelper
                        helper.requestAssociation(
                            device = device,
                            launcher = cdmAssociationLauncher,
                            onError = { err -> viewModel.emitStatusMessage(err) }
                        )
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppStartOrResume()
    }
}

@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BluetoothHeadsetAssistantRoot(
    viewModel: CodecViewModel,
    onRequestBluetoothPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onExportRulesToFile: (String) -> Unit,
    onImportRulesFromFile: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onLaunchCdmAssociation: (android.bluetooth.BluetoothDevice) -> Unit
) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val draftConfig by viewModel.draftConfig.collectAsStateWithLifecycle()
    val connectedDevices by viewModel.connectedDeviceItems.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val appProfiles by viewModel.appProfiles.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val visualizerConfig by viewModel.visualizerConfig.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.DASHBOARD) }
    var isVisualizerFullscreen by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.statusMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.pendingCdmAssociation.collect { device ->
            onLaunchCdmAssociation(device)
        }
    }

    Scaffold(
        topBar = {
            if (!(currentTab == MainTab.VISUALIZER && isVisualizerFullscreen)) {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    actions = {
                        IconButton(onClick = { viewModel.refreshNow() }) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新蓝牙编码状态"
                            )
                        }
                    }
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (!(currentTab == MainTab.VISUALIZER && isVisualizerFullscreen)) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentTab == MainTab.DASHBOARD,
                        onClick = { currentTab = MainTab.DASHBOARD },
                        icon = { Icon(Icons.Rounded.Headphones, contentDescription = null) },
                        label = { Text(MainTab.DASHBOARD.title) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.VISUALIZER,
                        onClick = { currentTab = MainTab.VISUALIZER },
                        icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = null) },
                        label = { Text(MainTab.VISUALIZER.title) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.RULES,
                        onClick = { currentTab = MainTab.RULES },
                        icon = { Icon(Icons.Rounded.AutoMode, contentDescription = null) },
                        label = { Text(MainTab.RULES.title) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.SETTINGS,
                        onClick = { currentTab = MainTab.SETTINGS },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        label = { Text(MainTab.SETTINGS.title) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                MainTab.DASHBOARD -> DashboardScreen(
                    snapshot = snapshot,
                    draftConfig = draftConfig,
                    connectedDevices = connectedDevices,
                    existingRules = rules,
                    onRequestPermissions = onRequestBluetoothPermissions,
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onOpenBluetoothSettings = onOpenBluetoothSettings,
                    onRefresh = { viewModel.refreshNow() },
                    onSelectActiveDevice = { viewModel.selectActiveDevice(it) },
                    onRequestCdmAssociation = { viewModel.requestCdmAssociation() },
                    onApplyQuickPreset = { preset -> viewModel.applyQuickPreset(preset) },
                    onSelectCodec = { type, immediate -> viewModel.selectDraftCodec(type, immediate) },
                    onUpdateSampleRate = { sr, immediate -> viewModel.updateDraftSampleRate(sr, immediate) },
                    onUpdateBitsPerSample = { bps, immediate -> viewModel.updateDraftBitsPerSample(bps, immediate) },
                    onUpdateChannelMode = { ch, immediate -> viewModel.updateDraftChannelMode(ch, immediate) },
                    onUpdateCodecSpecific1 = { q, immediate -> viewModel.updateDraftCodecSpecific1(q, immediate) },
                    onUpdateCodecSpecific2 = { lat, immediate -> viewModel.updateDraftCodecSpecific2(lat, immediate) },
                    onApplyDraftBatch = { viewModel.applyDraftBatch() },
                    onResetDraft = { viewModel.resetDraftToActive() },
                    onSetMediaVolume = { viewModel.setMediaVolume(it) },
                    onSaveAutoRule = { delayMs, vol, twoStep ->
                        viewModel.saveRuleFromCurrentOrDraft(delayMs, vol, twoStep)
                        uiScope.launch {
                            snackbarHostState.showSnackbar("已保存该耳机的连接自动切换规则")
                        }
                    }
                )
                MainTab.VISUALIZER -> VisualizerStudioScreen(
                    snapshot = snapshot,
                    workspaceConfig = visualizerConfig,
                    isFullscreen = isVisualizerFullscreen,
                    onToggleFullscreen = { isVisualizerFullscreen = it },
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onSetGridColumns = { viewModel.setVisualizerColumns(it) },
                    onApplyPreset = { viewModel.applyVisualizerPreset(it) },
                    onAddModule = { viewModel.addVisualizerModule(it) },
                    onDuplicateModule = { viewModel.duplicateVisualizerModule(it) },
                    onRemoveModule = { viewModel.removeVisualizerModule(it) },
                    onMoveModule = { id, delta -> viewModel.moveVisualizerModule(id, delta) },
                    onUpdateModule = { id, transform -> viewModel.updateVisualizerModule(id, transform) },
                    onUpdateDesktopWidgetStyle = { style, palette ->
                        viewModel.updateDesktopWidgetStyle(style, palette)
                    }
                )
                MainTab.RULES -> RulesScreen(
                    snapshot = snapshot,
                    rules = rules,
                    appProfiles = appProfiles,
                    settings = settings,
                    onEnableBackgroundService = {
                        viewModel.setBackgroundServiceEnabled(true)
                        viewModel.updateGlobalSettings { it.copy(autoSwitchEnabled = true) }
                    },
                    onEnableAppAutoSwitch = {
                        viewModel.setBackgroundServiceEnabled(true)
                        viewModel.updateGlobalSettings { it.copy(appAutoSwitchEnabled = true) }
                    },
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                    onSaveRule = {
                        viewModel.upsertRule(it)
                        uiScope.launch { snackbarHostState.showSnackbar("规则已保存") }
                    },
                    onToggleRule = { mac, enabled -> viewModel.toggleRuleEnabled(mac, enabled) },
                    onDeleteRule = { mac -> viewModel.deleteRule(mac) },
                    onApplyRuleNow = { viewModel.applyRuleNow(it) },
                    onSaveAppProfile = { profile: AppCodecProfile ->
                        viewModel.upsertAppProfile(profile)
                        uiScope.launch { snackbarHostState.showSnackbar("已保存应用规则：${profile.appName}") }
                    },
                    onToggleAppProfile = { pkg, enabled -> viewModel.toggleAppProfileEnabled(pkg, enabled) },
                    onDeleteAppProfile = { pkg -> viewModel.deleteAppProfile(pkg) },
                    onExportRules = {
                        uiScope.launch {
                            val json = viewModel.exportRulesJson()
                            onExportRulesToFile(json)
                        }
                    },
                    onImportRulesFromFile = onImportRulesFromFile,
                    onImportRulesFromText = { text -> viewModel.importRulesJson(text) },
                    onExportRulesJsonText = { viewModel.exportRulesJson() },
                    onLoadLaunchableApps = { viewModel.loadLaunchableApps() },
                    onShowMessage = { msg ->
                        uiScope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                )
                MainTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    snapshot = snapshot,
                    associatedMacs = viewModel.getAssociatedMacs(),
                    onSetBackgroundService = { viewModel.setBackgroundServiceEnabled(it) },
                    onUpdateSettings = { viewModel.updateGlobalSettings(it) },
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                    onShowMessage = { msg ->
                        uiScope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                )
            }
        }
    }
}

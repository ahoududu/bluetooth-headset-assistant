package com.bha.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.service.PlaybackCaptureService
import com.bha.assistant.ui.AudioLabScreen
import com.bha.assistant.ui.CodecViewModel
import com.bha.assistant.ui.DashboardScreen
import com.bha.assistant.ui.RulesScreen
import com.bha.assistant.ui.SettingsScreen
import com.bha.assistant.ui.StartupUpdateDialog
import com.bha.assistant.ui.VisualizerStudioScreen
import com.bha.assistant.ui.theme.BluetoothHeadsetAssistantTheme
import com.bha.assistant.util.AppReleaseInfo
import com.bha.assistant.util.AppUpdateHelper
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class MainTab(val title: String, val compactTitle: String) {
    DASHBOARD("状态与切换", "状态"),
    VISUALIZER("频谱工作台", "频谱"),
    AUDIO_LAB("调音与自测", "调音"),
    RULES("自动规则", "规则"),
    SETTINGS("设置与诊断", "设置")
}

private const val ACTION_SHORTCUT_HIRES = "com.bha.assistant.SHORTCUT_HIRES"
private const val ACTION_SHORTCUT_LOW_LATENCY = "com.bha.assistant.SHORTCUT_LOW_LATENCY"
private const val ACTION_SHORTCUT_VISUALIZER = "com.bha.assistant.SHORTCUT_VISUALIZER"
private const val ACTION_SHORTCUT_CLOCK_SCREENSAVER = "com.bha.assistant.SHORTCUT_CLOCK_SCREENSAVER"
private const val ACTION_SHORTCUT_LAN_REMOTE = "com.bha.assistant.SHORTCUT_LAN_REMOTE"
private const val KEY_PENDING_EXPORT_JSON = "pending_export_json"
private const val KEY_PENDING_SHORTCUT_ACTION = "pending_shortcut_action"

class MainActivity : ComponentActivity() {

    private val viewModel: CodecViewModel by viewModels()

    private var pendingExportJson: String? = null
    private var pendingEnableRuleAction: (() -> Unit)? = null
    private var pendingPlaybackCaptureAfterPermission: Boolean = false
    private val resumeTickState = mutableIntStateOf(0)

    private val playbackCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val app = application as BluetoothHeadsetAssistantApp
            val capSize = app.settingsRepository.visualizerConfig.value.visualizerCaptureSize
            val fftSize = when (capSize) {
                1024, 4096 -> capSize
                else -> 2048
            }
            PlaybackCaptureService.start(
                context = this,
                resultCode = result.resultCode,
                data = data,
                fftSize = fftSize
            )
            viewModel.emitStatusMessage("已开启内录立体声频谱采集（可兼容外放空间音效）")
        } else {
            viewModel.emitStatusMessage("已取消内录采集授权")
        }
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.onAppStartOrResume()
        if (PermissionHelper.hasBluetoothPermission(this)) {
            pendingEnableRuleAction?.invoke()
            pendingEnableRuleAction = null
        }
    }

    private val exportRulesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingExportJson
        pendingExportJson = null
        if (uri == null || payload == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = contentResolver.openOutputStream(uri)
                        ?: error("无法打开所选文件的写入流")
                    out.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
            }
            result.onSuccess {
                viewModel.emitStatusMessage("规则备份已导出到所选文件")
            }.onFailure { err ->
                viewModel.emitStatusMessage("导出失败：${err.localizedMessage ?: "无法写入文件"}")
            }
        }
    }

    private val importRulesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }
            }
            result.onSuccess { text ->
                if (!text.isNullOrBlank()) {
                    viewModel.importRulesJson(text)
                } else {
                    viewModel.emitStatusMessage("导入失败：文件内容为空")
                }
            }.onFailure { err ->
                viewModel.emitStatusMessage("读取导入文件失败：${err.localizedMessage ?: "未知错误"}")
            }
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
        } else {
            viewModel.onCdmAssociationCancelled()
        }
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
        if (granted && pendingPlaybackCaptureAfterPermission) {
            pendingPlaybackCaptureAfterPermission = false
            launchMediaProjectionCapturePrompt()
            return@registerForActivityResult
        }
        pendingPlaybackCaptureAfterPermission = false
        viewModel.emitStatusMessage(
            if (granted) "已授予频谱读取权限，实时频谱已开启"
            else "未授予录音权限，首页与桌面频谱将继续展示静态状态视图"
        )
    }

    private fun launchMediaProjectionCapturePrompt() {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        if (mgr == null) {
            viewModel.emitStatusMessage("当前系统不支持 MediaProjection 内录")
            return
        }
        runCatching {
            val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                mgr.createScreenCaptureIntent()
            }
            playbackCaptureLauncher.launch(captureIntent)
        }.onFailure { err ->
            viewModel.emitStatusMessage("无法打开内录授权弹窗：${err.localizedMessage ?: "未知错误"}")
        }
    }

    private val shortcutActionState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingExportJson = savedInstanceState?.getString(KEY_PENDING_EXPORT_JSON)
        shortcutActionState.value = savedInstanceState?.getString(KEY_PENDING_SHORTCUT_ACTION)
            ?: if (savedInstanceState == null) intent?.action else null

        if (!PermissionHelper.hasBluetoothPermission(this)) {
            bluetoothPermissionLauncher.launch(PermissionHelper.requiredBluetoothPermissions())
        }

        setContent {
            BluetoothHeadsetAssistantTheme {
                BluetoothHeadsetAssistantRoot(
                    viewModel = viewModel,
                    resumeTick = resumeTickState.intValue,
                    shortcutAction = shortcutActionState.value,
                    onConsumeShortcutAction = { shortcutActionState.value = null },
                    onRequestBluetoothPermissionsWithPending = { pending ->
                        pendingEnableRuleAction = pending
                        bluetoothPermissionLauncher.launch(PermissionHelper.requiredBluetoothPermissions())
                    },
                    onRequestBluetoothPermissions = {
                        pendingEnableRuleAction = null
                        bluetoothPermissionLauncher.launch(PermissionHelper.requiredBluetoothPermissions())
                    },
                    onRequestNotificationPermission = {
                        if (PermissionHelper.needsNotificationPermission()) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onRequestRecordAudioPermission = {
                        pendingPlaybackCaptureAfterPermission = false
                        recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onStartPlaybackCapture = {
                        if (!PermissionHelper.hasRecordAudioPermission(this)) {
                            pendingPlaybackCaptureAfterPermission = true
                            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            launchMediaProjectionCapturePrompt()
                        }
                    },
                    onStopPlaybackCapture = {
                        PlaybackCaptureService.stop(this)
                        viewModel.emitStatusMessage("已停止内录采集，切回默认混音 Visualizer(0)")
                    },
                    onOpenSoundSettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
                        }.onFailure {
                            viewModel.emitStatusMessage("无法直接打开声音设置，请在系统设置中调整空间音效")
                        }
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
                            onAutoAssociated = { linked -> viewModel.onCdmAssociated(linked) },
                            onError = { err -> viewModel.emitStatusMessage(err) }
                        )
                    }
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingExportJson?.let { outState.putString(KEY_PENDING_EXPORT_JSON, it) }
        shortcutActionState.value?.let { outState.putString(KEY_PENDING_SHORTCUT_ACTION, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shortcutActionState.value = intent.action
    }

    override fun onResume() {
        super.onResume()
        resumeTickState.intValue++
        viewModel.onAppStartOrResume()
        com.bha.assistant.service.MediaSessionRepository.refreshPermissionFlag(this)
        com.bha.assistant.widget.AudioVisualizerWidgetProvider.collapseAllPureHuds(this)
    }
}

@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BluetoothHeadsetAssistantRoot(
    viewModel: CodecViewModel,
    resumeTick: Int,
    shortcutAction: String?,
    onConsumeShortcutAction: () -> Unit,
    onRequestBluetoothPermissionsWithPending: (() -> Unit) -> Unit = {},
    onRequestBluetoothPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestRecordAudioPermission: () -> Unit,
    onStartPlaybackCapture: () -> Unit,
    onStopPlaybackCapture: () -> Unit,
    onOpenSoundSettings: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onExportRulesToFile: (String) -> Unit,
    onImportRulesFromFile: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onLaunchCdmAssociation: (android.bluetooth.BluetoothDevice) -> Unit
) {
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val draftConfig by viewModel.draftConfig.collectAsStateWithLifecycle()
    val instantSwitch by viewModel.instantSwitch.collectAsStateWithLifecycle()
    val connectedDevices by viewModel.connectedDeviceItems.collectAsStateWithLifecycle()
    val rules by viewModel.rules.collectAsStateWithLifecycle()
    val appProfiles by viewModel.appProfiles.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val visualizerConfig by viewModel.visualizerConfig.collectAsStateWithLifecycle()
    val audioFxSettings by viewModel.audioFxSettings.collectAsStateWithLifecycle()
    val audioFxError by viewModel.audioFxError.collectAsStateWithLifecycle()
    val testToneState by viewModel.testToneState.collectAsStateWithLifecycle()
    val spatializerDiagnostics by viewModel.spatializerDiagnostics.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.DASHBOARD) }
    var isVisualizerFullscreen by rememberSaveable { mutableStateOf(false) }
    var remoteCommandEvent by remember { mutableStateOf<Pair<Long, com.bha.assistant.sync.LanRemoteCommand>?>(null) }
    var startupUpdateRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var startupUpdateChecked by rememberSaveable { mutableStateOf(false) }
    var pendingShortcutPreset by remember { mutableStateOf<CodecQuickPreset?>(null) }
    var showUiScaleDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()
    val baseDensity = LocalDensity.current
    val uiScale = com.bha.assistant.data.model.GlobalSettings.normalizeUiScale(settings.uiScale)
    val scaledDensity = remember(baseDensity, uiScale) {
        Density(density = baseDensity.density * uiScale, fontScale = baseDensity.fontScale)
    }

    val lanServerRunning by viewModel.lanServerRunning.collectAsStateWithLifecycle()
    val lanLocalEndpoint by viewModel.lanLocalEndpoint.collectAsStateWithLifecycle()
    val discoveredLanPeers by viewModel.discoveredLanPeers.collectAsStateWithLifecycle()
    val isLanDiscovering by viewModel.isLanDiscovering.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        var seq = 0L
        viewModel.remoteUiCommands.collect { cmd ->
            currentTab = MainTab.VISUALIZER
            seq++
            remoteCommandEvent = seq to cmd
        }
    }

    LaunchedEffect(Unit) {
        if (!startupUpdateChecked) {
            delay(1800L)
            val app = context.applicationContext as? BluetoothHeadsetAssistantApp
            val shouldCheck = app?.settingsRepository?.getSettingsSnapshot()?.autoCheckUpdates
                ?: settings.autoCheckUpdates
            startupUpdateChecked = true
            if (shouldCheck) {
                AppUpdateHelper.checkLatestRelease().onSuccess { rel ->
                    if (rel.hasNewerVersion) {
                        startupUpdateRelease = rel
                    }
                }
            }
        }
    }

    startupUpdateRelease?.let { rel ->
        StartupUpdateDialog(
            release = rel,
            resumeTick = resumeTick,
            onOpenSettings = {
                isVisualizerFullscreen = false
                currentTab = MainTab.SETTINGS
            },
            onDismiss = { startupUpdateRelease = null }
        )
    }

    fun showQuickSnackbar(msg: String) {
        uiScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    BackHandler(enabled = currentTab == MainTab.VISUALIZER && isVisualizerFullscreen) {
        isVisualizerFullscreen = false
    }

    LaunchedEffect(shortcutAction) {
        when (shortcutAction) {
            ACTION_SHORTCUT_VISUALIZER -> {
                currentTab = MainTab.VISUALIZER
                onConsumeShortcutAction()
            }
            ACTION_SHORTCUT_CLOCK_SCREENSAVER -> {
                currentTab = MainTab.VISUALIZER
                viewModel.toggleScreensaverClock(true)
                isVisualizerFullscreen = true
                onConsumeShortcutAction()
            }
            ACTION_SHORTCUT_LAN_REMOTE -> {
                isVisualizerFullscreen = false
                currentTab = MainTab.SETTINGS
                viewModel.startLanDiscovery()
                onConsumeShortcutAction()
            }
            ACTION_SHORTCUT_HIRES -> {
                isVisualizerFullscreen = false
                currentTab = MainTab.DASHBOARD
                onConsumeShortcutAction()
                if (PermissionHelper.hasBluetoothPermission(context)) {
                    pendingShortcutPreset = CodecQuickPreset.HI_RES
                } else {
                    showQuickSnackbar("请先授予蓝牙连接权限后再使用快捷预设")
                }
            }
            ACTION_SHORTCUT_LOW_LATENCY -> {
                isVisualizerFullscreen = false
                currentTab = MainTab.DASHBOARD
                onConsumeShortcutAction()
                if (PermissionHelper.hasBluetoothPermission(context)) {
                    pendingShortcutPreset = CodecQuickPreset.LOW_LATENCY
                } else {
                    showQuickSnackbar("请先授予蓝牙连接权限后再使用快捷预设")
                }
            }
        }
    }

    LaunchedEffect(pendingShortcutPreset) {
        val targetPreset = pendingShortcutPreset ?: return@LaunchedEffect
        viewModel.awaitBluetoothReady()
        viewModel.applyQuickPreset(targetPreset)
        pendingShortcutPreset = null
    }

    LaunchedEffect(Unit) {
        viewModel.statusMessages.collect { msg ->
            uiScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(msg)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.pendingCdmAssociation.collect { device ->
            onLaunchCdmAssociation(device)
        }
    }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
    if (showUiScaleDialog) {
        AlertDialog(
            onDismissRequest = { showUiScaleDialog = false },
            title = { Text("界面缩放与信息密度") },
            text = {
                androidx.compose.foundation.layout.Column {
                    com.bha.assistant.ui.UiScaleControlContent(
                        uiScale = settings.uiScale,
                        onUpdateUiScale = { viewModel.updateUiScale(it) }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showUiScaleDialog = false }) {
                    Text("完成")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            if (!(currentTab == MainTab.VISUALIZER && isVisualizerFullscreen)) {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    actions = {
                        IconButton(onClick = { showUiScaleDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.AspectRatio,
                                contentDescription = "调整界面缩放比例"
                            )
                        }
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
                val containerPx = LocalWindowInfo.current.containerSize.width
                val containerWidthDp = with(LocalDensity.current) { containerPx.toDp() }
                val isCompactNav = containerWidthDp < 600.dp
                NavigationBar {
                    NavigationBarItem(
                        selected = currentTab == MainTab.DASHBOARD,
                        onClick = { currentTab = MainTab.DASHBOARD },
                        icon = { Icon(Icons.Rounded.Headphones, contentDescription = null) },
                        label = {
                            Text(
                                text = if (isCompactNav) MainTab.DASHBOARD.compactTitle else MainTab.DASHBOARD.title,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.VISUALIZER,
                        onClick = { currentTab = MainTab.VISUALIZER },
                        icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = null) },
                        label = {
                            Text(
                                text = if (isCompactNav) MainTab.VISUALIZER.compactTitle else MainTab.VISUALIZER.title,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.AUDIO_LAB,
                        onClick = { currentTab = MainTab.AUDIO_LAB },
                        icon = { Icon(Icons.Rounded.Equalizer, contentDescription = null) },
                        label = {
                            Text(
                                text = if (isCompactNav) MainTab.AUDIO_LAB.compactTitle else MainTab.AUDIO_LAB.title,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.RULES,
                        onClick = { currentTab = MainTab.RULES },
                        icon = { Icon(Icons.Rounded.AutoMode, contentDescription = null) },
                        label = {
                            Text(
                                text = if (isCompactNav) MainTab.RULES.compactTitle else MainTab.RULES.title,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.SETTINGS,
                        onClick = { currentTab = MainTab.SETTINGS },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        label = {
                            Text(
                                text = if (isCompactNav) MainTab.SETTINGS.compactTitle else MainTab.SETTINGS.title,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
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
                    audioFxSettings = audioFxSettings,
                    lastDisconnectRecord = settings.lastDisconnectRecord,
                    adaptiveSamplingEnabled = settings.adaptiveSamplingEnabled,
                    instantSwitch = instantSwitch,
                    onToggleInstantSwitch = { viewModel.setInstantSwitch(it) },
                    onRequestPermissions = onRequestBluetoothPermissions,
                    onOpenBluetoothSettings = onOpenBluetoothSettings,
                    onRefresh = { viewModel.refreshNow() },
                    onSelectActiveDevice = { viewModel.selectActiveDevice(it) },
                    onRequestCdmAssociation = { viewModel.requestCdmAssociation() },
                    onApplyQuickPreset = { preset -> viewModel.applyQuickPreset(preset) },
                    onApplyStableBitrateFallback = { viewModel.applyStableBitrateFallback() },
                    onPlayFinderTone = { viewModel.playHeadsetFinderTone() },
                    onStopFinderTone = { viewModel.stopHeadsetFinderTone() },
                    onProbeRssi = {
                        viewModel.probeBluetoothRssi { rssi ->
                            showQuickSnackbar(
                                if (rssi != null) "测得耳机信号强度：$rssi dBm"
                                else "当前设备不支持 GATT 远端 RSSI 直读"
                            )
                        }
                    },
                    onOpenAudioLabTab = {
                        isVisualizerFullscreen = false
                        currentTab = MainTab.AUDIO_LAB
                    },
                    onSelectCodec = { type, immediate -> viewModel.selectDraftCodec(type, immediate) },
                    onUpdateSampleRate = { sr, immediate -> viewModel.updateDraftSampleRate(sr, immediate) },
                    onUpdateBitsPerSample = { bps, immediate -> viewModel.updateDraftBitsPerSample(bps, immediate) },
                    onUpdateChannelMode = { ch, immediate -> viewModel.updateDraftChannelMode(ch, immediate) },
                    onUpdateCodecSpecific1 = { q, immediate -> viewModel.updateDraftCodecSpecific1(q, immediate) },
                    onUpdateCodecSpecific2 = { lat, immediate -> viewModel.updateDraftCodecSpecific2(lat, immediate) },
                    onApplyDraftBatch = { viewModel.applyDraftBatch() },
                    onResetDraft = { viewModel.resetDraftToActive() },
                    onSetMediaVolume = { viewModel.setMediaVolume(it) },
                    onShowMessage = { showQuickSnackbar(it) },
                    onSaveAutoRule = { delayMs, vol, twoStep, eqPreset, loudness ->
                        val saved = viewModel.saveRuleFromCurrentOrDraft(delayMs, vol, twoStep, eqPreset, loudness)
                        showQuickSnackbar(
                            if (saved) "已保存该耳机的连接自动切换规则"
                            else "当前未连接设备或未读取到有效编码，无法保存规则"
                        )
                    }
                )
                MainTab.VISUALIZER -> VisualizerStudioScreen(
                    snapshot = snapshot,
                    workspaceConfig = visualizerConfig,
                    isFullscreen = isVisualizerFullscreen,
                    onToggleFullscreen = { isVisualizerFullscreen = it },
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onStartPlaybackCapture = onStartPlaybackCapture,
                    onStopPlaybackCapture = onStopPlaybackCapture,
                    onOpenSoundSettings = onOpenSoundSettings,
                    onSetGridColumns = { viewModel.setVisualizerColumns(it) },
                    onApplyPreset = { viewModel.applyVisualizerPreset(it) },
                    onApplyCustomPreset = { viewModel.applyUserCustomVisualizerPreset(it) },
                    onSaveCustomPreset = { name, desc, overwriteId ->
                        viewModel.saveUserVisualizerPreset(name, desc, overwriteId)
                    },
                    onDeleteCustomPreset = { viewModel.deleteUserVisualizerPreset(it) },
                    onRestoreAutoSavedDraft = { viewModel.restoreAutoSavedVisualizerDraft() },
                    onUndoPresetSwitch = { viewModel.undoLastVisualizerPresetSwitch() },
                    onDismissPresetUndoBanner = { viewModel.dismissVisualizerPresetUndoBanner() },
                    onAddModule = { viewModel.addVisualizerModule(it) },
                    onDuplicateModule = { viewModel.duplicateVisualizerModule(it) },
                    onRemoveModule = { viewModel.removeVisualizerModule(it) },
                    onMoveModule = { id, delta -> viewModel.moveVisualizerModule(id, delta) },
                    onReorderModule = { fromId, toId -> viewModel.reorderVisualizerModule(fromId, toId) },
                    onUpdateModule = { id, transform -> viewModel.updateVisualizerModule(id, transform) },
                    onToggleStudioMinimalMode = { viewModel.toggleStudioMinimalMode() },
                    onToggleNowPlayingOverlay = { viewModel.toggleNowPlayingOverlay() },
                    onToggleLyricsOverlay = { viewModel.toggleLyricsOverlay() },
                    onToggleScreensaverClock = { viewModel.toggleScreensaverClock() },
                    onToggleFullscreenCarousel = { viewModel.toggleFullscreenCarousel() },
                    onCycleCarouselInterval = {
                        val nextSec = when (visualizerConfig.fullscreenCarouselIntervalSec) {
                            15 -> 30
                            30 -> 60
                            60 -> 120
                            else -> 15
                        }
                        viewModel.toggleFullscreenCarousel(enabled = true, intervalSec = nextSec)
                    },
                    onToggleTrackSwitchEffect = { viewModel.toggleFullscreenChangeOnTrackSwitch() },
                    discoveredLanPeers = discoveredLanPeers,
                    lanLocalEndpoint = lanLocalEndpoint,
                    onBuildPresetShareJson = { viewModel.buildPresetShareJson() },
                    onImportPresetShareJson = { viewModel.importPresetShareJson(it) },
                    onPushPresetShareToPeer = { host, port -> viewModel.pushCurrentPresetShareToPeer(host, port) },
                    onShowMessage = { showQuickSnackbar(it) },
                    lanStreamSenderEnabled = settings.lanStreamSenderEnabled,
                    lanStreamReceiverEnabled = settings.lanStreamReceiverEnabled,
                    onToggleCompactMultiColumn = { viewModel.toggleCompactMultiColumn() },
                    onUpdateSamplingConfig = { fps, widgetHz, capSize, srOverride ->
                        viewModel.updateSamplingAndFpsSettings(fps, widgetHz, capSize, srOverride)
                    },
                    onUpdateDesktopWidgetStyle = { style, palette, refreshMode, minimalMode, opacityPercent ->
                        viewModel.updateDesktopWidgetStyle(style, palette, refreshMode, minimalMode, opacityPercent)
                    },
                    onCycleStudioFps = {
                        val nextFps = when {
                            visualizerConfig.studioCustomFps < 60 -> 60
                            visualizerConfig.studioCustomFps < 90 -> 90
                            visualizerConfig.studioCustomFps < 120 -> 120
                            visualizerConfig.studioCustomFps < 144 -> 144
                            visualizerConfig.studioCustomFps < 240 -> 240
                            else -> 30
                        }
                        viewModel.updateSamplingAndFpsSettings(studioCustomFps = nextFps)
                    },
                    remoteCommandEvent = remoteCommandEvent,
                    onStudioLiveStateChange = { fs, solo, title, demo ->
                        viewModel.updateStudioLiveState(fs, solo, title, demo)
                    }
                )
                MainTab.AUDIO_LAB -> AudioLabScreen(
                    snapshot = snapshot,
                    audioFxSettings = audioFxSettings,
                    audioFxError = audioFxError,
                    testToneState = testToneState,
                    spatializerDiagnostics = spatializerDiagnostics,
                    globalSettings = settings,
                    existingRules = rules,
                    onPreviewAudioFx = { viewModel.previewAudioFxSettings(it) },
                    onUpdateAudioFx = { viewModel.updateAudioFxSettings(it) },
                    onStartTestTone = { type, sr, bits, gain ->
                        viewModel.startTestTone(type, sr, bits, gain)
                    },
                    onUpdateTestToneGain = { viewModel.updateTestToneGain(it) },
                    onStopTestTone = { viewModel.stopTestTone() },
                    onPlayCalibrationBeep = { viewModel.playCalibrationBeep() },
                    onPlayEarCalibrationTone = { freqHz, leftCh ->
                        viewModel.playEarCalibrationTone(freqHz, leftCh)
                    },
                    onBindPeqToCurrentRule = { peqId ->
                        val ok = viewModel.bindPeqToCurrentHeadsetRule(peqId)
                        showQuickSnackbar(
                            if (ok) "已将当前 PEQ 绑定到耳机自动规则" else "当前未连接蓝牙耳机，无法绑定规则"
                        )
                    },
                    onRecordLatencyBenchmark = { viewModel.recordLatencyBenchmark(it) },
                    onUpdateLatencyBaseline = { viewModel.updateLatencyBaselineMs(it) },
                    onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                    onRefreshProbe = { viewModel.refreshNow() },
                    onRefreshSpatializer = { viewModel.refreshSpatializerDiagnostics() },
                    onOpenBluetoothSettings = onOpenBluetoothSettings
                )
                MainTab.RULES -> RulesScreen(
                    snapshot = snapshot,
                    rules = rules,
                    appProfiles = appProfiles,
                    settings = settings,
                    resumeTick = resumeTick,
                    onEnableBackgroundService = {
                        if (!PermissionHelper.hasBluetoothPermission(context)) {
                            onRequestBluetoothPermissionsWithPending {
                                viewModel.setBackgroundServiceEnabled(true)
                                viewModel.updateGlobalSettings { it.copy(autoSwitchEnabled = true) }
                            }
                        } else {
                            viewModel.setBackgroundServiceEnabled(true)
                            viewModel.updateGlobalSettings { it.copy(autoSwitchEnabled = true) }
                        }
                    },
                    onEnableAppAutoSwitch = {
                        if (!PermissionHelper.hasBluetoothPermission(context)) {
                            onRequestBluetoothPermissionsWithPending {
                                viewModel.setBackgroundServiceEnabled(true)
                                viewModel.updateGlobalSettings { it.copy(appAutoSwitchEnabled = true) }
                            }
                        } else {
                            viewModel.setBackgroundServiceEnabled(true)
                            viewModel.updateGlobalSettings { it.copy(appAutoSwitchEnabled = true) }
                        }
                    },
                    onUpdateSettings = { viewModel.updateGlobalSettings(it) },
                    onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                    onSaveRule = {
                        viewModel.upsertRule(it)
                        showQuickSnackbar("规则已保存")
                    },
                    onToggleRule = { mac, enabled -> viewModel.toggleRuleEnabled(mac, enabled) },
                    onDeleteRule = { mac -> viewModel.deleteRule(mac) },
                    onApplyRuleNow = { viewModel.applyRuleNow(it) },
                    onSaveAppProfile = { profile: AppCodecProfile ->
                        viewModel.upsertAppProfile(profile)
                        showQuickSnackbar("已保存应用规则：${profile.appName}")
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
                    onShowMessage = { msg -> showQuickSnackbar(msg) }
                )
                MainTab.SETTINGS -> {
                    var associatedMacs by remember { mutableStateOf(emptySet<String>()) }
                    LaunchedEffect(resumeTick, snapshot.device?.isCdmAssociated) {
                        associatedMacs = withContext(Dispatchers.IO) { viewModel.getAssociatedMacs() }
                    }
                    SettingsScreen(
                        settings = settings,
                        snapshot = snapshot,
                        associatedMacs = associatedMacs,
                        visualizerConfig = visualizerConfig,
                        resumeTick = resumeTick,
                        lanServerRunning = lanServerRunning,
                        lanLocalEndpoint = lanLocalEndpoint,
                        discoveredLanPeers = discoveredLanPeers,
                        isLanDiscovering = isLanDiscovering,
                        onStartLanDiscovery = { viewModel.startLanDiscovery() },
                        onPushToLanPeer = { host, port -> viewModel.pushConfigToLanPeer(host, port) },
                        onPullFromLanPeer = { host, port -> viewModel.pullConfigFromLanPeer(host, port) },
                        onSendRemoteCommand = { host, port, action, arg ->
                            viewModel.sendLanRemoteCommand(host, port, action, arg)
                        },
                        onUploadWebDav = { cfg -> viewModel.uploadToWebDav(cfg) },
                        onDownloadWebDav = { cfg -> viewModel.downloadFromWebDav(cfg) },
                        onSetBackgroundService = { viewModel.setBackgroundServiceEnabled(it) },
                        onUpdateSettings = { viewModel.updateGlobalSettings(it) },
                        onUpdateVisualizerRefresh = { desktopMode, studioMode, desktopMinimal, desktopOpacity ->
                            viewModel.updateVisualizerRefreshSettings(desktopMode, studioMode, desktopMinimal, desktopOpacity)
                        },
                        onUpdateWallpaperConfig = { style, palette, dim ->
                            viewModel.updateWallpaperConfig(style, palette, dim)
                        },
                        onResetHearingDoseToday = { viewModel.resetHearingDoseToday() },
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onRequestRecordAudioPermission = onRequestRecordAudioPermission,
                        onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                        onResetAudioRoutingSafely = { viewModel.resetAudioRoutingSafely() },
                        onRefreshDumpState = { viewModel.refreshNow() },
                        onShowMessage = { msg -> showQuickSnackbar(msg) }
                    )
                }
            }
        }
    }
    }
}

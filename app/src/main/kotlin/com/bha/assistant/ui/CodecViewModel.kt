package com.bha.assistant.ui

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.audio.SpatializerDiagnosticReport
import com.bha.assistant.audio.TestSignalType
import com.bha.assistant.audio.TestToneState
import com.bha.assistant.bluetooth.CodecQuickPreset
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.CodecPresetRequest
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.PresetSharePayload
import com.bha.assistant.data.model.VisualizerLayoutOps
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerPresets
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.sync.LanCommandResult
import com.bha.assistant.sync.LanPeerInfo
import com.bha.assistant.sync.LanRemoteCommand
import com.bha.assistant.sync.LanSyncAndRemoteManager
import com.bha.assistant.sync.WebDavSyncClient
import com.bha.assistant.util.AppUsageMonitor
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.AudioVisualizerWidgetProvider
import com.bha.assistant.widget.CompositeHubWidgetProvider
import com.bha.assistant.widget.HeadsetStatusWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 界面与后台仓储之间的 ViewModel：负责同步蓝牙快照、批量参数草稿编辑、规则管理与服务开关。
 */
class CodecViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as BluetoothHeadsetAssistantApp
    private val bluetoothRepo = app.bluetoothRepository
    private val settingsRepo = app.settingsRepository
    private val audioFxManager = app.audioFxManager
    private val testToneGenerator = app.testToneGenerator

    val snapshot: StateFlow<BluetoothAudioSnapshot> = bluetoothRepo.snapshot
    val rules: StateFlow<List<DeviceAutoRule>> = settingsRepo.deviceRules
    val appProfiles: StateFlow<List<AppCodecProfile>> = settingsRepo.appProfiles
    val settings: StateFlow<GlobalSettings> = settingsRepo.globalSettings
    val visualizerConfig: StateFlow<VisualizerWorkspaceConfig> = settingsRepo.visualizerConfig
    val audioFxSettings: StateFlow<AudioFxSettings> = settingsRepo.audioFxSettings
    val audioFxError: StateFlow<String?> = audioFxManager.lastFxError
    val testToneState: StateFlow<TestToneState> = testToneGenerator.state
    val statusMessages: SharedFlow<String> = bluetoothRepo.statusMessages
    val pendingCdmAssociation: SharedFlow<BluetoothDevice> = bluetoothRepo.pendingCdmAssociation

    private val _draftConfig = MutableStateFlow<CodecPresetRequest?>(null)
    val draftConfig: StateFlow<CodecPresetRequest?> = _draftConfig.asStateFlow()
    private val _instantSwitch = MutableStateFlow(true)
    val instantSwitch: StateFlow<Boolean> = _instantSwitch.asStateFlow()
    private var isDraftDirty = false
    private var isReconcilingSwitch = false
    private var lastObservedDeviceAddress: String? = null
    private var draftReconcileJob: Job? = null

    private val audioFxMutex = Mutex()
    private var lastFxPreviewAtMs: Long = 0L
    private var fxPreviewJob: Job? = null

    private val _connectedDeviceItems = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val connectedDeviceItems: StateFlow<List<Pair<String, String>>> = _connectedDeviceItems.asStateFlow()

    private val _spatializerDiagnostics = MutableStateFlow(audioFxManager.probeSpatializerDiagnostics())
    val spatializerDiagnostics: StateFlow<SpatializerDiagnosticReport> = _spatializerDiagnostics.asStateFlow()

    private var spatializerUnsubscribe: (() -> Unit)? = null

    @Volatile
    private var liveStudioFullscreen: Boolean = false

    @Volatile
    private var liveStudioSoloFullscreen: Boolean = false

    @Volatile
    private var liveStudioEffectTitle: String = ""

    @Volatile
    private var liveStudioDemoPreview: Boolean = false

    private val _remoteUiCommands = MutableSharedFlow<LanRemoteCommand>(extraBufferCapacity = 16)
    val remoteUiCommands: SharedFlow<LanRemoteCommand> = _remoteUiCommands.asSharedFlow()

    val lanSyncManager: LanSyncAndRemoteManager = LanSyncAndRemoteManager(
        context = application,
        statusProvider = { buildLocalPeerInfo() },
        exportFullConfig = { settingsRepo.exportFullSyncJson(android.os.Build.MODEL) },
        importFullConfig = { raw ->
            val res = settingsRepo.importFullSyncJson(raw)
            if (res.isSuccess) {
                applyPersistedAfterSync()
            }
            res
        },
        onRemoteAutoEq = { rawTxt ->
            val res = com.bha.assistant.audio.PeqEngine.parseAutoEqText(rawTxt, "网页推送 AutoEQ")
            res.map { parsed ->
                updateAudioFxSettings { cur ->
                    cur.copy(
                        peqEnabled = true,
                        activePeqProfileId = parsed.id,
                        savedPeqProfiles = listOf(parsed) + cur.savedPeqProfiles,
                        abBypassPreview = false
                    )
                }
                "已从网页控制台应用 ${parsed.name}"
            }
        },
        exportPresetShare = { buildPresetShareJson() },
        onRemotePresetShare = { shareRaw ->
            importPresetShareJson(shareRaw)
        },
        onRemoteCommand = { cmd -> executeRemoteCommand(cmd) }
    )

    val lanServerRunning: StateFlow<Boolean> = lanSyncManager.isServerRunning
    val lanLocalEndpoint: StateFlow<String?> = lanSyncManager.localEndpoint
    val discoveredLanPeers: StateFlow<List<LanPeerInfo>> = lanSyncManager.discoveredPeers
    val isLanDiscovering: StateFlow<Boolean> = lanSyncManager.isDiscovering

    init {
        viewModelScope.launch {
            settings.collect { curSet ->
                if (curSet.lanRemoteEnabled) {
                    lanSyncManager.startServer()
                } else {
                    lanSyncManager.stopServer()
                }
                if (curSet.lanStreamReceiverEnabled) {
                    com.bha.assistant.sync.LanAudioStreamEngine.startReceiving()
                } else {
                    com.bha.assistant.sync.LanAudioStreamEngine.stopReceiving()
                }
                if (!curSet.lanStreamSenderEnabled) {
                    com.bha.assistant.sync.LanAudioStreamEngine.stopSending()
                }
                if (curSet.floatingOverlayEnabled &&
                    com.bha.assistant.service.FloatingOverlayService.canDrawOverlays(getApplication())
                ) {
                    com.bha.assistant.service.FloatingOverlayService.start(getApplication())
                } else if (!curSet.floatingOverlayEnabled) {
                    com.bha.assistant.service.FloatingOverlayService.stop(getApplication())
                }
            }
        }
        viewModelScope.launch {
            discoveredLanPeers.collect { peers ->
                com.bha.assistant.sync.LanAudioStreamEngine.setTargetHosts(peers.map { it.host })
            }
        }
        viewModelScope.launch {
            lanSyncManager.syncEvents.collect { msg ->
                bluetoothRepo.emitStatusMessage("已收到同步配置：$msg")
            }
        }
        spatializerUnsubscribe = audioFxManager.observeSpatializerChanges(
            androidx.core.content.ContextCompat.getMainExecutor(application)
        ) {
            refreshSpatializerDiagnostics()
        }
        viewModelScope.launch {
            snapshot.collect { snap ->
                syncConnectedList()
                val deviceAddr = snap.device?.address
                val deviceChanged = deviceAddr != lastObservedDeviceAddress
                lastObservedDeviceAddress = deviceAddr
                val active = snap.activeCodec
                if (active == null) {
                    _draftConfig.value = null
                    isDraftDirty = false
                    isReconcilingSwitch = false
                } else if (!isReconcilingSwitch && (_instantSwitch.value || !isDraftDirty || deviceChanged || _draftConfig.value == null)) {
                    _draftConfig.value = activeToDraftRequest(active)
                    isDraftDirty = false
                } else if (deviceChanged) {
                    _draftConfig.value = activeToDraftRequest(active)
                    isDraftDirty = false
                    isReconcilingSwitch = false
                }
            }
        }
    }

    private fun activeToDraftRequest(active: com.bha.assistant.data.model.ActiveCodecInfo): CodecPresetRequest =
        CodecPresetRequest(
            codecType = active.codecType,
            sampleRate = active.sampleRate,
            bitsPerSample = active.bitsPerSample,
            channelMode = active.channelMode,
            codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                active.codecName,
                active.codecSpecific1
            ),
            codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                active.codecName,
                active.codecSpecific2
            )
        )

    fun onAppStartOrResume() {
        val ctx = getApplication<Application>()
        bluetoothRepo.initializeIfPermitted()
        if (PermissionHelper.hasBluetoothPermission(ctx)) {
            viewModelScope.launch {
                val persistedSettings = settingsRepo.getSettingsSnapshot()
                if (persistedSettings.backgroundServiceEnabled) {
                    CodecAutoSwitchService.start(ctx)
                }
            }
        }
    }

    suspend fun awaitBluetoothReady(timeoutMs: Long = 1800L): Boolean =
        bluetoothRepo.awaitReadyForCommand(timeoutMs)

    fun refreshNow() {
        bluetoothRepo.refreshPermissionsSnapshot()
        bluetoothRepo.refreshCodecStatus()
        bluetoothRepo.probeSourceSampleRateAndAdaptIfEnabled()
        syncConnectedList()
    }

    @SuppressLint("MissingPermission")
    private fun syncConnectedList() {
        if (!PermissionHelper.hasBluetoothPermission(getApplication())) {
            _connectedDeviceItems.value = emptyList()
            return
        }
        _connectedDeviceItems.value = bluetoothRepo.getConnectedDevicesList().mapNotNull { dev ->
            val addr = dev.address ?: return@mapNotNull null
            (dev.name ?: addr) to addr
        }
    }

    fun selectActiveDevice(address: String) {
        draftReconcileJob?.cancel()
        isReconcilingSwitch = false
        isDraftDirty = false
        bluetoothRepo.selectActiveDevice(address)
    }

    fun requestCdmAssociation() {
        bluetoothRepo.requestCdmAssociationForCurrent()
    }

    fun onCdmAssociated(device: BluetoothDevice?) {
        bluetoothRepo.onCdmAssociationCompleted(device)
    }

    fun onCdmAssociationCancelled() {
        bluetoothRepo.onCdmAssociationCancelled()
    }

    fun getAssociatedMacs(): Set<String> =
        bluetoothRepo.companionAuthHelper.getAssociatedMacs()

    fun emitStatusMessage(message: String) {
        bluetoothRepo.emitStatusMessage(message)
    }

    fun setInstantSwitch(enabled: Boolean) {
        _instantSwitch.value = enabled
        if (enabled) {
            resetDraftToActive()
        }
    }

    fun selectDraftCodec(codecType: Int, applyImmediately: Boolean) {
        val currentActive = snapshot.value.activeCodec
        val cap = snapshot.value.deviceSupportedCodecs.firstOrNull { it.codecType == codecType }
        val newDraft = if (currentActive != null && currentActive.codecType == codecType) {
            activeToDraftRequest(currentActive)
        } else {
            CodecPresetRequest(
                codecType = codecType,
                sampleRate = cap?.sampleRates?.firstOrNull() ?: 0,
                bitsPerSample = cap?.bitsPerSample?.firstOrNull() ?: 0,
                channelMode = cap?.channelModes?.firstOrNull() ?: 0,
                codecSpecific1 = 0L,
                codecSpecific2 = 0L
            )
        }
        _draftConfig.value = newDraft
        if (applyImmediately) {
            applyRequestAndReconcile(newDraft)
        } else {
            draftReconcileJob?.cancel()
            isReconcilingSwitch = false
            isDraftDirty = true
        }
    }

    private fun updateDraftField(
        applyImmediately: Boolean,
        transform: (CodecPresetRequest) -> CodecPresetRequest
    ) {
        val base = _draftConfig.value ?: return
        val updated = transform(base)
        _draftConfig.value = updated
        if (applyImmediately) {
            applyRequestAndReconcile(updated)
        } else {
            draftReconcileJob?.cancel()
            isReconcilingSwitch = false
            isDraftDirty = true
        }
    }

    private fun applyRequestAndReconcile(
        request: CodecPresetRequest,
        isAutoSwitch: Boolean = false,
        twoStepOverride: Boolean? = null
    ) {
        draftReconcileJob?.cancel()
        isDraftDirty = false
        isReconcilingSwitch = true
        val applied = bluetoothRepo.applyCodec(
            request = request,
            isAutoSwitch = isAutoSwitch,
            twoStepOverride = twoStepOverride
        )
        if (!applied) {
            isReconcilingSwitch = false
            resetDraftToActive()
        } else {
            scheduleDraftReconcileWithActive()
        }
    }

    private fun scheduleDraftReconcileWithActive() {
        draftReconcileJob?.cancel()
        draftReconcileJob = viewModelScope.launch {
            delay(350L)
            isReconcilingSwitch = false
            bluetoothRepo.refreshCodecStatus()
            if (_instantSwitch.value || !isDraftDirty) {
                val active = snapshot.value.activeCodec
                _draftConfig.value = active?.let(::activeToDraftRequest)
                isDraftDirty = false
            }
        }
    }

    fun updateDraftSampleRate(sampleRate: Int, applyImmediately: Boolean = false) =
        updateDraftField(applyImmediately) { it.copy(sampleRate = sampleRate) }

    fun updateDraftBitsPerSample(bitsPerSample: Int, applyImmediately: Boolean = false) =
        updateDraftField(applyImmediately) { it.copy(bitsPerSample = bitsPerSample) }

    fun updateDraftChannelMode(channelMode: Int, applyImmediately: Boolean = false) =
        updateDraftField(applyImmediately) { it.copy(channelMode = channelMode) }

    fun updateDraftCodecSpecific1(codecSpecific1: Long, applyImmediately: Boolean = false) =
        updateDraftField(applyImmediately) { it.copy(codecSpecific1 = codecSpecific1) }

    fun updateDraftCodecSpecific2(codecSpecific2: Long, applyImmediately: Boolean = false) =
        updateDraftField(applyImmediately) { it.copy(codecSpecific2 = codecSpecific2) }

    fun applyQuickPreset(preset: CodecQuickPreset) {
        draftReconcileJob?.cancel()
        isDraftDirty = false
        isReconcilingSwitch = true
        val applied = bluetoothRepo.applyQuickPreset(preset)
        if (!applied) {
            isReconcilingSwitch = false
            resetDraftToActive()
        } else {
            scheduleDraftReconcileWithActive()
        }
    }

    fun resetDraftToActive() {
        draftReconcileJob?.cancel()
        isDraftDirty = false
        isReconcilingSwitch = false
        val active = snapshot.value.activeCodec
        _draftConfig.value = active?.let(::activeToDraftRequest)
    }

    fun applyDraftBatch() {
        val draft = _draftConfig.value ?: return
        applyRequestAndReconcile(draft)
    }

    fun setMediaVolume(percent: Int) {
        bluetoothRepo.setMediaVolumePercent(percent)
    }

    fun saveRuleFromCurrentOrDraft(
        executionDelayMs: Long,
        targetVolumePercent: Int?,
        twoStepSwitch: Boolean,
        eqPreset: EqPreset? = null,
        loudnessEnabled: Boolean? = null,
        targetVisualizerPresetKey: String? = null,
        autoStartFloatingOverlay: Boolean? = null,
        crossfeedEnabled: Boolean? = null
    ): Boolean {
        val snap = snapshot.value
        val dev = snap.device ?: return false
        val draft = _draftConfig.value
        val active = snap.activeCodec

        val codecType = draft?.codecType ?: active?.codecType ?: return false
        val codecName = snap.deviceSupportedCodecs
            .firstOrNull { it.codecType == codecType }?.codecName
            ?: active?.codecName
            ?: CodecTranslator.defaultCodecName(codecType)

        viewModelScope.launch {
            val existing = settingsRepo.findRuleByMac(dev.address)
            val rule = DeviceAutoRule(
                mac = dev.address,
                deviceName = dev.name,
                enabled = true,
                codecType = codecType,
                codecName = codecName,
                sampleRate = draft?.sampleRate ?: active?.sampleRate ?: 0,
                bitsPerSample = draft?.bitsPerSample ?: active?.bitsPerSample ?: 0,
                channelMode = draft?.channelMode ?: active?.channelMode ?: 0,
                codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                    codecName,
                    draft?.codecSpecific1 ?: active?.codecSpecific1 ?: 0L
                ),
                codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                    codecName,
                    draft?.codecSpecific2 ?: active?.codecSpecific2 ?: 0L
                ),
                executionDelayMs = executionDelayMs,
                targetVolumePercent = targetVolumePercent,
                twoStepSwitch = twoStepSwitch,
                eqPreset = eqPreset,
                loudnessEnabled = loudnessEnabled,
                peqProfileId = existing?.peqProfileId,
                targetVisualizerPresetKey = targetVisualizerPresetKey ?: existing?.targetVisualizerPresetKey,
                autoStartFloatingOverlay = autoStartFloatingOverlay ?: existing?.autoStartFloatingOverlay,
                crossfeedEnabled = crossfeedEnabled ?: existing?.crossfeedEnabled
            )
            settingsRepo.upsertRule(rule)
        }
        return true
    }

    fun upsertRule(rule: DeviceAutoRule) {
        viewModelScope.launch {
            settingsRepo.upsertRule(rule)
        }
    }

    fun toggleRuleEnabled(mac: String, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setRuleEnabled(mac, enabled)
        }
    }

    fun deleteRule(mac: String) {
        viewModelScope.launch {
            settingsRepo.deleteRule(mac)
        }
    }

    fun applyRuleNow(rule: DeviceAutoRule) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val curSettings = settingsRepo.getSettingsSnapshot()
            val curVol = snapshot.value.device?.mediaVolumePercent ?: 50
            val safeVol = com.bha.assistant.audio.AudioFxManager.resolveSafeConnectionVolume(
                currentVolumePercent = curVol,
                earProtectionEnabled = curSettings.earProtectionEnabled,
                maxSafeVolumePercent = curSettings.earProtectionMaxVolumePercent,
                ruleTargetVolumePercent = rule.targetVolumePercent
            )
            if (safeVol != null) {
                bluetoothRepo.setMediaVolumePercent(safeVol)
            }
            if (rule.eqPreset != null || rule.loudnessEnabled != null || rule.peqProfileId != null || rule.crossfeedEnabled != null) {
                var updatedFx = com.bha.assistant.data.model.AudioFxSettings()
                audioFxMutex.withLock {
                    updatedFx = settingsRepo.updateAudioFxSettings { cur ->
                        val nextEq = rule.eqPreset ?: cur.eqPreset
                        val nextBands5 = if (rule.eqPreset != null && rule.eqPreset != com.bha.assistant.data.model.EqPreset.CUSTOM) {
                            rule.eqPreset.bandsDb
                        } else {
                            cur.customBandsDb
                        }
                        val nextBands10 = if (rule.eqPreset != null && rule.eqPreset != com.bha.assistant.data.model.EqPreset.CUSTOM) {
                            rule.eqPreset.bands10Db
                        } else {
                            cur.customBands10Db
                        }
                        cur.copy(
                            eqEnabled = rule.eqPreset != null || cur.eqEnabled,
                            eqPreset = nextEq,
                            customBandsDb = nextBands5,
                            customBands10Db = nextBands10,
                            loudnessEnabled = rule.loudnessEnabled ?: cur.loudnessEnabled,
                            peqEnabled = if (rule.peqProfileId != null) true else cur.peqEnabled,
                            activePeqProfileId = rule.peqProfileId ?: cur.activePeqProfileId,
                            crossfeedEnabled = rule.crossfeedEnabled ?: cur.crossfeedEnabled,
                            abBypassPreview = if (rule.eqPreset != null || rule.peqProfileId != null) false else cur.abBypassPreview,
                            activeSavedProfileId = if (rule.eqPreset != null) null else cur.activeSavedProfileId
                        )
                    }
                    audioFxManager.applySettings(updatedFx)
                }
                bluetoothRepo.syncAudioFxAndSpatializerState()
                CompositeHubWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    audioFxOverride = updatedFx
                )
            }
            if (!rule.targetVisualizerPresetKey.isNullOrBlank()) {
                val targetKey = rule.targetVisualizerPresetKey
                settingsRepo.updateVisualizerConfig { cur ->
                    VisualizerPresets.applyByKey(cur, targetKey)
                }
            }
            if (rule.autoStartFloatingOverlay != null) {
                val wantOverlay = rule.autoStartFloatingOverlay
                settingsRepo.updateGlobalSettings { cur ->
                    cur.copy(floatingOverlayEnabled = wantOverlay)
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    val ctx = getApplication<Application>()
                    if (wantOverlay && com.bha.assistant.service.FloatingOverlayService.canDrawOverlays(ctx)) {
                        com.bha.assistant.service.FloatingOverlayService.start(ctx)
                    } else if (!wantOverlay) {
                        com.bha.assistant.service.FloatingOverlayService.stop(ctx)
                    }
                }
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                applyRequestAndReconcile(
                    request = CodecPresetRequest(
                        codecType = rule.codecType,
                        sampleRate = rule.sampleRate,
                        bitsPerSample = rule.bitsPerSample,
                        channelMode = rule.channelMode,
                        codecSpecific1 = rule.codecSpecific1,
                        codecSpecific2 = rule.codecSpecific2
                    ),
                    isAutoSwitch = false,
                    twoStepOverride = rule.twoStepSwitch
                )
            }
        }
    }

    fun upsertAppProfile(profile: AppCodecProfile) {
        viewModelScope.launch {
            settingsRepo.upsertAppProfile(profile)
        }
    }

    fun toggleAppProfileEnabled(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setAppProfileEnabled(packageName, enabled)
        }
    }

    fun deleteAppProfile(packageName: String) {
        viewModelScope.launch {
            settingsRepo.deleteAppProfile(packageName)
        }
    }

    suspend fun exportRulesJson(): String = settingsRepo.exportBackupJson()

    fun importRulesJson(rawJson: String) {
        viewModelScope.launch {
            settingsRepo.importBackupJson(rawJson)
                .onSuccess { (deviceCount, appCount) ->
                    bluetoothRepo.emitStatusMessage("导入成功：设备规则 $deviceCount 条，应用规则 $appCount 条")
                }
                .onFailure { err ->
                    bluetoothRepo.emitStatusMessage("导入失败：${err.localizedMessage ?: "JSON 格式无效"}")
                }
        }
    }

    suspend fun loadLaunchableApps(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        AppUsageMonitor.listLaunchableApps(getApplication())
    }

    fun setBackgroundServiceEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            settingsRepo.updateGlobalSettings { it.copy(backgroundServiceEnabled = enabled) }
            if (enabled) {
                if (PermissionHelper.hasBluetoothPermission(ctx)) {
                    CodecAutoSwitchService.start(ctx)
                }
            } else {
                CodecAutoSwitchService.stop(ctx)
            }
        }
    }

    fun updateGlobalSettings(transform: (GlobalSettings) -> GlobalSettings) {
        viewModelScope.launch {
            val updated = settingsRepo.updateGlobalSettings(transform)
            CompositeHubWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                globalSettingsOverride = updated
            )
        }
    }

    fun updateUiScale(scale: Float) {
        val clamped = GlobalSettings.normalizeUiScale(scale)
        updateGlobalSettings { it.copy(uiScale = clamped) }
    }

    fun setVisualizerColumns(columns: Int) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { it.copy(gridColumns = columns.coerceIn(1, 3)) }
        }
    }

    fun applyVisualizerPreset(presetId: Int) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.applyBuiltIn(cfg, presetId)
            }
        }
    }

    fun applyUserCustomVisualizerPreset(customPresetId: String) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.applyCustomPreset(cfg, customPresetId)
            }
        }
    }

    fun saveUserVisualizerPreset(
        name: String,
        description: String = "",
        overwriteId: String? = null
    ) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.saveUserPreset(cfg, name = name, description = description, overwriteId = overwriteId)
            }
            val cleanName = name.trim().ifBlank { "我的组合" }
            bluetoothRepo.emitStatusMessage("已保存频谱组合「$cleanName」")
        }
    }

    fun deleteUserVisualizerPreset(customPresetId: String) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.deleteUserPreset(cfg, customPresetId)
            }
        }
    }

    fun restoreAutoSavedVisualizerDraft() {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.restoreAutoSavedDraft(cfg)
            }
        }
    }

    fun undoLastVisualizerPresetSwitch() {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.undoLastSwitch(cfg)
            }
        }
    }

    fun dismissVisualizerPresetUndoBanner() {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.dismissUndoSnapshot(cfg)
            }
        }
    }

    fun addVisualizerModule(type: VisualizerWidgetType) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.markEdited(cfg, VisualizerLayoutOps.addModule(cfg.modules, type))
            }
        }
    }

    fun duplicateVisualizerModule(id: String) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.markEdited(cfg, VisualizerLayoutOps.duplicateModule(cfg.modules, id))
            }
        }
    }

    fun removeVisualizerModule(id: String) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.markEdited(cfg, VisualizerLayoutOps.removeModule(cfg.modules, id))
            }
        }
    }

    fun moveVisualizerModule(id: String, delta: Int) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.markEdited(cfg, VisualizerLayoutOps.moveModule(cfg.modules, id, delta))
            }
        }
    }

    fun reorderVisualizerModule(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                VisualizerPresets.markEdited(cfg, VisualizerLayoutOps.moveModuleTo(cfg.modules, sourceId, targetId))
            }
        }
    }

    fun toggleStudioMinimalMode(enabled: Boolean? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(studioMinimalMode = enabled ?: !cfg.studioMinimalMode)
            }
        }
    }

    fun toggleNowPlayingOverlay(enabled: Boolean? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(showNowPlayingOverlay = enabled ?: !cfg.showNowPlayingOverlay)
            }
        }
    }

    fun toggleScreensaverClock(enabled: Boolean? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cur ->
                cur.copy(screensaverClockEnabled = enabled ?: !cur.screensaverClockEnabled)
            }
        }
    }

    fun toggleLyricsOverlay(enabled: Boolean? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cur ->
                cur.copy(showLyricsOverlay = enabled ?: !cur.showLyricsOverlay)
            }
        }
    }

    fun toggleCompactMultiColumn(enabled: Boolean? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(compactMultiColumnEnabled = enabled ?: !cfg.compactMultiColumnEnabled)
            }
        }
    }

    fun updateSamplingAndFpsSettings(
        studioCustomFps: Int? = null,
        widgetCustomRefreshHz: Int? = null,
        visualizerCaptureSize: Int? = null,
        visualizerSampleRateOverrideHz: Int? = null
    ) {
        viewModelScope.launch {
            val updatedCfg = settingsRepo.updateVisualizerConfig { cur ->
                val nextFps = (studioCustomFps ?: cur.studioCustomFps).coerceIn(20, 240)
                val nextWidgetHz = (widgetCustomRefreshHz ?: cur.widgetCustomRefreshHz).coerceIn(2, 120)
                val nextFpsEnum = when {
                    nextFps >= 105 -> StudioFpsMode.FPS_120
                    nextFps >= 75 -> StudioFpsMode.FPS_90
                    nextFps >= 45 -> StudioFpsMode.FPS_60
                    else -> StudioFpsMode.FPS_30
                }
                val nextWidgetEnum = when {
                    nextWidgetHz >= 105 -> WidgetRefreshMode.MAX_120HZ
                    nextWidgetHz >= 75 -> WidgetRefreshMode.ULTRA_90HZ
                    nextWidgetHz >= 45 -> WidgetRefreshMode.HIGH_60HZ
                    nextWidgetHz >= 25 -> WidgetRefreshMode.ULTRA_30HZ
                    nextWidgetHz >= 16 -> WidgetRefreshMode.HIGH_20HZ
                    nextWidgetHz >= 9 -> WidgetRefreshMode.SMOOTH_12HZ
                    nextWidgetHz >= 4 -> WidgetRefreshMode.BALANCED_6HZ
                    else -> WidgetRefreshMode.ECO_2HZ
                }
                cur.copy(
                    studioCustomFps = nextFps,
                    studioFpsMode = nextFpsEnum,
                    widgetCustomRefreshHz = nextWidgetHz,
                    desktopRefreshMode = nextWidgetEnum,
                    visualizerCaptureSize = visualizerCaptureSize ?: cur.visualizerCaptureSize,
                    visualizerSampleRateOverrideHz = visualizerSampleRateOverrideHz ?: cur.visualizerSampleRateOverrideHz
                )
            }
            com.bha.assistant.audio.SharedVisualizerHub.configure(
                captureSize = updatedCfg.visualizerCaptureSize,
                sampleRateOverrideHz = updatedCfg.visualizerSampleRateOverrideHz
            )
            if (widgetCustomRefreshHz != null) {
                AudioVisualizerWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                    forceFull = true,
                    wsConfigOverride = updatedCfg
                )
            }
        }
    }

    fun updateVisualizerModule(
        id: String,
        transform: (VisualizerModuleConfig) -> VisualizerModuleConfig
    ) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                val updatedModules = cfg.modules.map { mod ->
                    if (mod.id == id) {
                        val updated = transform(mod)
                        updated.copy(
                            widthSpan = updated.widthSpan.coerceIn(1, 3),
                            widthCols12 = if (updated.widthCols12 == 0) 0 else updated.widthCols12.coerceIn(3, 12),
                            heightDp = updated.heightDp.coerceIn(
                                VisualizerLayoutOps.MIN_HEIGHT_DP,
                                VisualizerLayoutOps.MAX_HEIGHT_DP
                            )
                        )
                    } else mod
                }
                VisualizerPresets.markEdited(cfg, updatedModules)
            }
        }
    }

    fun previewAudioFxSettings(preview: AudioFxSettings) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastFxPreviewAtMs < 75L) return
        lastFxPreviewAtMs = now
        fxPreviewJob?.cancel()
        fxPreviewJob = viewModelScope.launch(Dispatchers.IO) {
            audioFxMutex.withLock {
                audioFxManager.applySettings(preview)
            }
            withContext(Dispatchers.Main.immediate) {
                bluetoothRepo.syncAudioFxAndSpatializerState()
            }
        }
    }

    fun updateAudioFxSettings(transform: (AudioFxSettings) -> AudioFxSettings) {
        fxPreviewJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            var updatedFx = AudioFxSettings()
            audioFxMutex.withLock {
                updatedFx = settingsRepo.updateAudioFxSettings(transform)
                audioFxManager.applySettings(updatedFx)
            }
            withContext(Dispatchers.Main.immediate) {
                bluetoothRepo.syncAudioFxAndSpatializerState()
                CompositeHubWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    audioFxOverride = updatedFx
                )
            }
        }
    }

    fun startTestTone(
        signalType: TestSignalType,
        sampleRateHz: Int,
        bitDepth: Int,
        gain: Float
    ) {
        testToneGenerator.start(signalType, sampleRateHz, bitDepth, gain)
    }

    fun updateTestToneGain(gain: Float) {
        testToneGenerator.updateGain(gain)
    }

    fun stopTestTone() {
        testToneGenerator.stop()
    }

    fun playCalibrationBeep() {
        testToneGenerator.playCalibrationBeep()
    }

    fun playEarCalibrationTone(freqHz: Int, leftChannel: Boolean, gain: Float = 0.24f) {
        testToneGenerator.playEarCalibrationTone(freqHz, leftChannel, gain)
    }

    fun playHeadsetFinderTone() {
        testToneGenerator.playHeadsetFinderTone()
    }

    fun stopHeadsetFinderTone() {
        testToneGenerator.stopFinderOrCalibrationTone()
    }

    fun bindPeqToCurrentHeadsetRule(peqProfileId: String?): Boolean {
        val dev = snapshot.value.device ?: return false
        val active = snapshot.value.activeCodec
        viewModelScope.launch(Dispatchers.IO) {
            val existing = settingsRepo.findRuleByMac(dev.address)
            val rule = existing?.copy(
                deviceName = dev.name,
                peqProfileId = peqProfileId
            ) ?: DeviceAutoRule(
                mac = dev.address,
                deviceName = dev.name,
                enabled = true,
                codecType = active?.codecType ?: 0,
                codecName = active?.codecName ?: "AAC",
                sampleRate = active?.sampleRate ?: 0,
                bitsPerSample = active?.bitsPerSample ?: 0,
                channelMode = active?.channelMode ?: 0,
                codecSpecific1 = active?.codecSpecific1 ?: 0L,
                codecSpecific2 = active?.codecSpecific2 ?: 0L,
                peqProfileId = peqProfileId
            )
            settingsRepo.upsertRule(rule)
        }
        return true
    }

    fun recordLatencyBenchmark(benchmark: com.bha.assistant.audio.CodecLatencyBenchmark) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepo.updateGlobalSettings { cur ->
                val filtered = cur.latencyBenchmarks.filterNot {
                    it.codecName.equals(benchmark.codecName, ignoreCase = true) &&
                        it.detailLabel == benchmark.detailLabel
                }
                cur.copy(latencyBenchmarks = (listOf(benchmark) + filtered).take(16))
            }
        }
    }

    fun updateLatencyBaselineMs(baselineMs: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepo.updateGlobalSettings { cur ->
                cur.copy(latencyBaselineMs = baselineMs.coerceIn(0, 150))
            }
        }
    }

    fun resetAudioRoutingSafely() {
        bluetoothRepo.resetAudioRoutingSafely()
    }

    fun probeBluetoothRssi(onResult: (Int?) -> Unit = {}) {
        viewModelScope.launch {
            val rssi = bluetoothRepo.probeBluetoothRssiNow()
            onResult(rssi)
        }
    }

    fun applyStableBitrateFallback() {
        val active = snapshot.value.activeCodec ?: return
        val targetSpec1 = when {
            CodecTranslator.isLdac(active.codecName) -> 1001L // 660 kbps 稳连档
            CodecTranslator.isLhdc(active.codecName) -> 0x4005L // LHDC 均衡质量档
            else -> active.codecSpecific1
        }
        val req = CodecPresetRequest(
            codecType = active.codecType,
            sampleRate = active.sampleRate,
            bitsPerSample = active.bitsPerSample,
            channelMode = active.channelMode,
            codecSpecific1 = targetSpec1,
            codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(active.codecName, active.codecSpecific2)
        )
        applyRequestAndReconcile(req, isAutoSwitch = false)
        bluetoothRepo.emitStatusMessage("已尝试切换至 ${active.codecName} 稳连码率档位")
    }

    fun refreshSpatializerDiagnostics() {
        _spatializerDiagnostics.value = audioFxManager.probeSpatializerDiagnostics()
        bluetoothRepo.syncAudioFxAndSpatializerState()
    }

    override fun onCleared() {
        super.onCleared()
        spatializerUnsubscribe?.invoke()
        spatializerUnsubscribe = null
        lanSyncManager.stopDiscovery()
        lanSyncManager.stopServer()
        testToneGenerator.stop()
    }

    fun updateStudioLiveState(
        isFullscreen: Boolean,
        isSoloFullscreen: Boolean,
        activeEffectTitle: String,
        demoPreview: Boolean
    ) {
        liveStudioFullscreen = isFullscreen
        liveStudioSoloFullscreen = isSoloFullscreen
        liveStudioEffectTitle = activeEffectTitle
        liveStudioDemoPreview = demoPreview
    }

    private fun buildLocalPeerInfo(): LanPeerInfo {
        val snap = snapshot.value
        val ws = visualizerConfig.value
        val codecStr = snap.activeCodec?.let {
            "${it.codecName} · ${CodecTranslator.sampleRateShortName(it.sampleRate)}"
        } ?: "未连耳机"
        val effectStr = liveStudioEffectTitle.ifBlank {
            ws.modules.firstOrNull()?.title ?: "默认频谱"
        }
        return LanPeerInfo(
            id = android.os.Build.MODEL,
            deviceName = "${android.os.Build.BRAND.uppercase()} ${android.os.Build.MODEL}",
            appVersion = com.bha.assistant.BuildConfig.VERSION_NAME,
            codecSummary = codecStr,
            activeEffectTitle = effectStr,
            isFullscreen = liveStudioFullscreen,
            isSoloFullscreen = liveStudioSoloFullscreen,
            screensaverClockEnabled = ws.screensaverClockEnabled,
            demoPreview = liveStudioDemoPreview
        )
    }

    private suspend fun applyPersistedAfterSync() {
        val fx = settingsRepo.getAudioFxSettingsSnapshot()
        withContext(Dispatchers.IO) {
            audioFxManager.applySettings(fx)
        }
        val ws = settingsRepo.getVisualizerConfigSnapshot()
        withContext(Dispatchers.Main.immediate) {
            bluetoothRepo.syncAudioFxAndSpatializerState()
            AudioVisualizerWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                forceFull = true,
                wsConfigOverride = ws
            )
            HeadsetStatusWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                wsConfigOverride = ws
            )
            CompositeHubWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                audioFxOverride = fx,
                wsConfigOverride = ws
            )
        }
    }

    private suspend fun executeRemoteCommand(cmd: LanRemoteCommand): LanCommandResult {
        return withContext(Dispatchers.Main.immediate) {
            when (cmd.action) {
                LanSyncAndRemoteManager.CMD_CODEC_HIRES -> {
                    val ok = bluetoothRepo.applyQuickPreset(CodecQuickPreset.HI_RES, triggerSource = "局域网遥控")
                    LanCommandResult(ok = ok, message = if (ok) "已切换 Hi-Res 音质" else "未连接支持设备")
                }
                LanSyncAndRemoteManager.CMD_CODEC_LOW_LATENCY -> {
                    val ok = bluetoothRepo.applyQuickPreset(CodecQuickPreset.LOW_LATENCY, triggerSource = "局域网遥控")
                    LanCommandResult(ok = ok, message = if (ok) "已切换低延迟" else "未连接支持设备")
                }
                LanSyncAndRemoteManager.CMD_CODEC_SAFE_48K -> {
                    val ok = bluetoothRepo.applyQuickPreset(CodecQuickPreset.SAFE_FALLBACK, triggerSource = "局域网遥控")
                    LanCommandResult(ok = ok, message = if (ok) "已切至安全 48k" else "未连接支持设备")
                }
                LanSyncAndRemoteManager.CMD_TOGGLE_EQ -> {
                    updateAudioFxSettings { it.copy(eqEnabled = !it.eqEnabled, abBypassPreview = false) }
                    LanCommandResult(ok = true, message = "已切换 EQ 总开关")
                }
                LanSyncAndRemoteManager.CMD_TOGGLE_AB -> {
                    updateAudioFxSettings { it.copy(abBypassPreview = !it.abBypassPreview) }
                    LanCommandResult(ok = true, message = "已切换 A/B 原声盲听")
                }
                LanSyncAndRemoteManager.CMD_VOL_UP -> {
                    val cur = snapshot.value.device?.mediaVolumePercent ?: 50
                    setMediaVolume((cur + 8).coerceAtMost(100))
                    LanCommandResult(ok = true, message = "音量已增大")
                }
                LanSyncAndRemoteManager.CMD_VOL_DOWN -> {
                    val cur = snapshot.value.device?.mediaVolumePercent ?: 50
                    setMediaVolume((cur - 8).coerceAtLeast(0))
                    LanCommandResult(ok = true, message = "音量已减小")
                }
                LanSyncAndRemoteManager.CMD_TOGGLE_CLOCK -> {
                    toggleScreensaverClock()
                    LanCommandResult(ok = true, message = "已切换 OLED 时钟屏保")
                }
                LanSyncAndRemoteManager.CMD_TOGGLE_NOW_PLAYING -> {
                    toggleNowPlayingOverlay()
                    LanCommandResult(ok = true, message = "已切换歌名进度浮层")
                }
                LanSyncAndRemoteManager.CMD_TOGGLE_MINIMAL -> {
                    toggleStudioMinimalMode()
                    LanCommandResult(ok = true, message = "已切换简洁模式")
                }
                LanSyncAndRemoteManager.CMD_TOGGLE_CAROUSEL -> {
                    toggleFullscreenCarousel()
                    LanCommandResult(ok = true, message = "已切换全屏自动轮播")
                }
                LanSyncAndRemoteManager.CMD_APPLY_PRESET -> {
                    val key = cmd.arg.trim()
                    val target = VisualizerPresets.specByKey(key)
                    if (target != null) {
                        applyVisualizerPreset(target.id)
                        LanCommandResult(ok = true, message = "已切换工作台预置：${target.name}")
                    } else {
                        LanCommandResult(ok = false, message = "未找到预置 $key")
                    }
                }
                LanSyncAndRemoteManager.CMD_MEDIA_PREV -> {
                    dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    LanCommandResult(ok = true, message = "已切到上一首")
                }
                LanSyncAndRemoteManager.CMD_MEDIA_PLAY_PAUSE -> {
                    dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    LanCommandResult(ok = true, message = "已发送播放/暂停指令")
                }
                LanSyncAndRemoteManager.CMD_MEDIA_NEXT -> {
                    dispatchMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
                    LanCommandResult(ok = true, message = "已切到下一首")
                }
                else -> {
                    _remoteUiCommands.tryEmit(cmd)
                    LanCommandResult(ok = true, message = "已执行界面指令 ${cmd.action}")
                }
            }
        }
    }

    private fun dispatchMediaKey(keyCode: Int) {
        val am = getApplication<android.app.Application>().getSystemService(android.media.AudioManager::class.java) ?: return
        val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode)
        val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode)
        runCatching {
            am.dispatchMediaKeyEvent(down)
            am.dispatchMediaKeyEvent(up)
        }
    }

    fun toggleFullscreenCarousel(enabled: Boolean? = null, intervalSec: Int? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cur ->
                cur.copy(
                    fullscreenCarouselEnabled = enabled ?: !cur.fullscreenCarouselEnabled,
                    fullscreenCarouselIntervalSec = intervalSec ?: cur.fullscreenCarouselIntervalSec
                )
            }
        }
    }

    fun toggleFullscreenChangeOnTrackSwitch(enabled: Boolean? = null) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cur ->
                cur.copy(fullscreenChangeOnTrackSwitch = enabled ?: !cur.fullscreenChangeOnTrackSwitch)
            }
        }
    }

    fun updateWallpaperConfig(
        style: WidgetVisualizerStyle? = null,
        palette: VisualizerPalette? = null,
        dimPercent: Int? = null
    ) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cur ->
                cur.copy(
                    wallpaperStyle = style ?: cur.wallpaperStyle,
                    wallpaperPalette = palette ?: cur.wallpaperPalette,
                    wallpaperDimPercent = dimPercent ?: cur.wallpaperDimPercent
                )
            }
        }
    }

    fun resetHearingDoseToday() {
        viewModelScope.launch {
            settingsRepo.updateGlobalSettings { cur ->
                cur.copy(
                    dailyHearingDose = com.bha.assistant.data.model.DailyHearingDoseRecord(
                        dateKey = com.bha.assistant.service.HearingDoseAndProfileTracker.currentDateKey()
                    )
                )
            }
        }
    }

    suspend fun buildPresetShareJson(): String {
        val ws = settingsRepo.getVisualizerConfigSnapshot()
        val fx = settingsRepo.getAudioFxSettingsSnapshot()
        val activePeq = if (fx.peqEnabled && fx.activePeqProfileId != null) {
            (fx.savedPeqProfiles + com.bha.assistant.audio.PeqEngine.BUILT_IN_HEADSET_PRESETS)
                .firstOrNull { it.id == fx.activePeqProfileId }
        } else null
        val payload = PresetSharePayload(
            name = VisualizerPresets.resolveActiveLabel(ws),
            description = "${ws.modules.size} 个可视化组件",
            modules = ws.modules,
            peqProfile = activePeq,
            crossfeedEnabled = fx.crossfeedEnabled
        )
        val shareJson = kotlinx.serialization.json.Json { encodeDefaults = false }
        return shareJson.encodeToString(PresetSharePayload.serializer(), payload)
    }

    suspend fun importPresetShareJson(rawJson: String): Result<String> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("分享码为空"))
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return lanSyncManager.pullPresetShareFromUrl(trimmed)
        }
        val parser = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val payload = runCatching { parser.decodeFromString(PresetSharePayload.serializer(), trimmed) }
            .getOrElse { return Result.failure(it) }
        if (payload.modules.isEmpty()) return Result.failure(IllegalArgumentException("分享数据不含组件"))
        settingsRepo.updateVisualizerConfig { cur ->
            val saved = VisualizerPresets.saveUserPreset(
                cfg = cur.copy(modules = payload.modules),
                name = payload.name,
                description = payload.description
            )
            val newId = saved.userCustomPresets.firstOrNull()?.id
            if (newId != null) VisualizerPresets.applyCustomPreset(saved, newId) else saved
        }
        payload.peqProfile?.let { peq ->
            updateAudioFxSettings { cur ->
                val cleanPeq = peq.sanitized()
                cur.copy(
                    peqEnabled = true,
                    activePeqProfileId = cleanPeq.id,
                    savedPeqProfiles = (listOf(cleanPeq) + cur.savedPeqProfiles.filterNot { it.id == cleanPeq.id }).take(24),
                    crossfeedEnabled = payload.crossfeedEnabled ?: cur.crossfeedEnabled,
                    abBypassPreview = false
                )
            }
        } ?: payload.crossfeedEnabled?.let { cf ->
            updateAudioFxSettings { cur -> cur.copy(crossfeedEnabled = cf) }
        }
        return Result.success("已接收并保存「${payload.name}」")
    }

    suspend fun pushCurrentPresetShareToPeer(host: String, port: Int): Result<String> {
        val payload = buildPresetShareJson()
        return lanSyncManager.pushPresetShareToPeer(host, port, payload)
    }

    fun startLanDiscovery() {
        lanSyncManager.startDiscovery()
    }

    suspend fun pushConfigToLanPeer(host: String, port: Int): Result<String> =
        lanSyncManager.pushConfigToPeer(host, port)

    suspend fun pullConfigFromLanPeer(host: String, port: Int): Result<String> {
        val res = lanSyncManager.pullConfigFromPeer(host, port)
        if (res.isSuccess) applyPersistedAfterSync()
        return res
    }

    suspend fun sendLanRemoteCommand(host: String, port: Int, action: String, arg: String = ""): Result<LanCommandResult> =
        lanSyncManager.sendRemoteCommand(host, port, LanRemoteCommand(action, arg))

    suspend fun uploadToWebDav(cfg: GlobalSettings): Result<String> {
        val payload = settingsRepo.exportFullSyncJson(android.os.Build.MODEL)
        return WebDavSyncClient.uploadJson(
            baseUrl = cfg.webDavUrl,
            remotePath = cfg.webDavRemotePath,
            username = cfg.webDavUsername,
            password = cfg.webDavPassword,
            jsonBody = payload
        )
    }

    suspend fun downloadFromWebDav(cfg: GlobalSettings): Result<String> {
        val raw = WebDavSyncClient.downloadJson(
            baseUrl = cfg.webDavUrl,
            remotePath = cfg.webDavRemotePath,
            username = cfg.webDavUsername,
            password = cfg.webDavPassword
        ).getOrElse { return Result.failure(it) }
        val res = settingsRepo.importFullSyncJson(raw)
        if (res.isSuccess) applyPersistedAfterSync()
        return res
    }

    fun updateDesktopWidgetStyle(
        style: WidgetVisualizerStyle,
        palette: VisualizerPalette,
        refreshMode: WidgetRefreshMode = visualizerConfig.value.desktopRefreshMode,
        minimalMode: Boolean = visualizerConfig.value.desktopWidgetMinimalMode,
        opacityPercent: Int = visualizerConfig.value.desktopWidgetOpacityPercent
    ) {
        val clampedOpacity = opacityPercent.coerceIn(0, 100)
        viewModelScope.launch {
            val updatedCfg = settingsRepo.updateVisualizerConfig { cur ->
                val syncedInstances = cur.widgetVisualizerInstances.mapValues { (_, inst) ->
                    inst.copy(
                        style = style,
                        palette = palette,
                        minimalMode = minimalMode,
                        opacityPercent = clampedOpacity
                    )
                }
                cur.copy(
                    desktopWidgetStyle = style,
                    desktopWidgetPalette = palette,
                    desktopRefreshMode = refreshMode,
                    widgetCustomRefreshHz = refreshMode.hz,
                    desktopWidgetMinimalMode = minimalMode,
                    desktopWidgetOpacityPercent = clampedOpacity,
                    widgetVisualizerInstances = syncedInstances
                )
            }
            AudioVisualizerWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                forceFull = true,
                wsConfigOverride = updatedCfg
            )
            HeadsetStatusWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                wsConfigOverride = updatedCfg
            )
            CompositeHubWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                wsConfigOverride = updatedCfg
            )
            val modeDesc = if (minimalMode) "简洁全画布" else "完整面板"
            bluetoothRepo.emitStatusMessage("已同步桌面小组件：${style.label} · ${refreshMode.shortLabel} · $modeDesc · 透明度 ${clampedOpacity}%")
        }
    }

    fun updateVisualizerRefreshSettings(
        desktopRefreshMode: WidgetRefreshMode? = null,
        studioFpsMode: StudioFpsMode? = null,
        desktopMinimalMode: Boolean? = null,
        desktopOpacityPercent: Int? = null
    ) {
        val clampedOpacity = desktopOpacityPercent?.coerceIn(0, 100)
        viewModelScope.launch {
            val updatedCfg = settingsRepo.updateVisualizerConfig { cur ->
                val nextWidgetHz = desktopRefreshMode?.hz ?: cur.widgetCustomRefreshHz
                val nextStudioFps = when (studioFpsMode) {
                    StudioFpsMode.FPS_120 -> 120
                    StudioFpsMode.FPS_90 -> 90
                    StudioFpsMode.FPS_60 -> 60
                    StudioFpsMode.FPS_30 -> 30
                    null -> cur.studioCustomFps
                }
                val updatedInstances = if (desktopMinimalMode != null || clampedOpacity != null) {
                    cur.widgetVisualizerInstances.mapValues { (_, inst) ->
                        inst.copy(
                            minimalMode = desktopMinimalMode ?: inst.minimalMode,
                            opacityPercent = clampedOpacity ?: inst.opacityPercent
                        )
                    }
                } else {
                    cur.widgetVisualizerInstances
                }
                cur.copy(
                    desktopRefreshMode = desktopRefreshMode ?: cur.desktopRefreshMode,
                    widgetCustomRefreshHz = nextWidgetHz,
                    studioFpsMode = studioFpsMode ?: cur.studioFpsMode,
                    studioCustomFps = nextStudioFps,
                    desktopWidgetMinimalMode = desktopMinimalMode ?: cur.desktopWidgetMinimalMode,
                    desktopWidgetOpacityPercent = clampedOpacity ?: cur.desktopWidgetOpacityPercent,
                    widgetVisualizerInstances = updatedInstances
                )
            }
            if (desktopRefreshMode != null || desktopMinimalMode != null || clampedOpacity != null) {
                AudioVisualizerWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    frame = AudioVisualizerWidgetProvider.recentLiveFrameOrNull(),
                    forceFull = true,
                    wsConfigOverride = updatedCfg
                )
            }
            if (clampedOpacity != null) {
                HeadsetStatusWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    wsConfigOverride = updatedCfg
                )
                CompositeHubWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    wsConfigOverride = updatedCfg
                )
            }
            when {
                clampedOpacity != null -> bluetoothRepo.emitStatusMessage("桌面小组件背景不透明度已设为：${clampedOpacity}%")
                desktopMinimalMode != null -> bluetoothRepo.emitStatusMessage(
                    if (desktopMinimalMode) "已开启桌面频谱简洁模式（全画布仅显示动态频谱）"
                    else "已恢复桌面频谱完整显示（含标题与控制按钮）"
                )
                desktopRefreshMode != null -> bluetoothRepo.emitStatusMessage("桌面频谱刷新率已调整为：${desktopRefreshMode.label}")
                studioFpsMode != null -> bluetoothRepo.emitStatusMessage("频谱工作台帧率已调整为：${studioFpsMode.label}")
            }
        }
    }
}

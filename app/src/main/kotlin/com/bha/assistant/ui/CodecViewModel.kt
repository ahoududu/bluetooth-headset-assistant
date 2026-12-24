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
import com.bha.assistant.util.AppUsageMonitor
import com.bha.assistant.util.PermissionHelper
import com.bha.assistant.widget.AudioVisualizerWidgetProvider
import com.bha.assistant.widget.CompositeHubWidgetProvider
import com.bha.assistant.widget.HeadsetStatusWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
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

    init {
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
        loudnessEnabled: Boolean? = null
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
            loudnessEnabled = loudnessEnabled
        )
        viewModelScope.launch {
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
            if (rule.eqPreset != null || rule.loudnessEnabled != null) {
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
                            abBypassPreview = if (rule.eqPreset != null) false else cur.abBypassPreview,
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

    fun setVisualizerColumns(columns: Int) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { it.copy(gridColumns = columns.coerceIn(1, 3)) }
        }
    }

    fun applyVisualizerPreset(presetId: Int) {
        val modules = when (presetId) {
            0 -> VisualizerPresets.foobarClassicFour()
            1 -> VisualizerPresets.masteringSuiteSix()
            2 -> VisualizerPresets.hiResAnalyzer()
            3 -> VisualizerPresets.ambientDesk()
            4 -> VisualizerPresets.cyberRidgeFour()
            5 -> VisualizerPresets.masteringProSix()
            6 -> VisualizerPresets.rainbowShowcaseFour()
            7 -> VisualizerPresets.cosmicShowcaseFive()
            else -> VisualizerPresets.fountainShowcaseFour()
        }
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { it.copy(modules = modules) }
        }
    }

    fun addVisualizerModule(type: VisualizerWidgetType) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(modules = VisualizerLayoutOps.addModule(cfg.modules, type))
            }
        }
    }

    fun duplicateVisualizerModule(id: String) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(modules = VisualizerLayoutOps.duplicateModule(cfg.modules, id))
            }
        }
    }

    fun removeVisualizerModule(id: String) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(modules = VisualizerLayoutOps.removeModule(cfg.modules, id))
            }
        }
    }

    fun moveVisualizerModule(id: String, delta: Int) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(modules = VisualizerLayoutOps.moveModule(cfg.modules, id, delta))
            }
        }
    }

    fun reorderVisualizerModule(sourceId: String, targetId: String) {
        if (sourceId == targetId) return
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cfg ->
                cfg.copy(modules = VisualizerLayoutOps.moveModuleTo(cfg.modules, sourceId, targetId))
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
                cfg.copy(
                    modules = cfg.modules.map { mod ->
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
                )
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

    fun resetAudioRoutingSafely() {
        bluetoothRepo.resetAudioRoutingSafely()
    }

    fun refreshSpatializerDiagnostics() {
        _spatializerDiagnostics.value = audioFxManager.probeSpatializerDiagnostics()
        bluetoothRepo.syncAudioFxAndSpatializerState()
    }

    override fun onCleared() {
        super.onCleared()
        spatializerUnsubscribe?.invoke()
        spatializerUnsubscribe = null
        testToneGenerator.stop()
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

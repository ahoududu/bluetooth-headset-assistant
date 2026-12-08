package com.bha.assistant.ui

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bha.assistant.BluetoothHeadsetAssistantApp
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    private val _connectedDeviceItems = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val connectedDeviceItems: StateFlow<List<Pair<String, String>>> = _connectedDeviceItems.asStateFlow()

    init {
        viewModelScope.launch {
            snapshot.collect { snap ->
                syncConnectedList()
                val active = snap.activeCodec
                if (active != null && _draftConfig.value == null) {
                    _draftConfig.value = CodecPresetRequest(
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
                } else if (active == null) {
                    _draftConfig.value = null
                }
            }
        }
    }

    fun onAppStartOrResume() {
        val ctx = getApplication<Application>()
        if (PermissionHelper.hasBluetoothPermission(ctx)) {
            bluetoothRepo.initializeIfPermitted()
            if (settings.value.backgroundServiceEnabled) {
                CodecAutoSwitchService.start(ctx)
            }
        }
    }

    fun refreshNow() {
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
        _draftConfig.value = null
        bluetoothRepo.selectActiveDevice(address)
    }

    fun requestCdmAssociation() {
        bluetoothRepo.requestCdmAssociationForCurrent()
    }

    fun onCdmAssociated(device: BluetoothDevice?) {
        bluetoothRepo.onCdmAssociationCompleted(device)
    }

    fun getAssociatedMacs(): Set<String> =
        bluetoothRepo.companionAuthHelper.getAssociatedMacs()

    fun emitStatusMessage(message: String) {
        bluetoothRepo.emitStatusMessage(message)
    }

    fun selectDraftCodec(codecType: Int, applyImmediately: Boolean) {
        val currentActive = snapshot.value.activeCodec
        val cap = snapshot.value.deviceSupportedCodecs.firstOrNull { it.codecType == codecType }
        val newDraft = if (currentActive != null && currentActive.codecType == codecType) {
            CodecPresetRequest(
                codecType = currentActive.codecType,
                sampleRate = currentActive.sampleRate,
                bitsPerSample = currentActive.bitsPerSample,
                channelMode = currentActive.channelMode,
                codecSpecific1 = CodecTranslator.normalizeCodecSpecific1(
                    currentActive.codecName,
                    currentActive.codecSpecific1
                ),
                codecSpecific2 = CodecTranslator.normalizeCodecSpecific2(
                    currentActive.codecName,
                    currentActive.codecSpecific2
                )
            )
        } else {
            CodecPresetRequest(
                codecType = codecType,
                sampleRate = cap?.sampleRates?.firstOrNull() ?: 0,
                bitsPerSample = cap?.bitsPerSample?.firstOrNull() ?: 0,
                channelMode = cap?.channelModes?.firstOrNull() ?: 0,
                codecSpecific1 = 0L
            )
        }
        _draftConfig.value = newDraft
        if (applyImmediately) {
            bluetoothRepo.applyCodec(CodecPresetRequest(codecType = codecType))
        }
    }

    fun updateDraftSampleRate(sampleRate: Int, applyImmediately: Boolean = false) {
        val base = _draftConfig.value ?: return
        val updated = base.copy(sampleRate = sampleRate)
        _draftConfig.value = updated
        if (applyImmediately) {
            bluetoothRepo.applyCodec(base.copy(sampleRate = sampleRate))
        }
    }

    fun updateDraftBitsPerSample(bitsPerSample: Int, applyImmediately: Boolean = false) {
        val base = _draftConfig.value ?: return
        val updated = base.copy(bitsPerSample = bitsPerSample)
        _draftConfig.value = updated
        if (applyImmediately) {
            bluetoothRepo.applyCodec(base.copy(bitsPerSample = bitsPerSample))
        }
    }

    fun updateDraftChannelMode(channelMode: Int, applyImmediately: Boolean = false) {
        val base = _draftConfig.value ?: return
        val updated = base.copy(channelMode = channelMode)
        _draftConfig.value = updated
        if (applyImmediately) {
            bluetoothRepo.applyCodec(base.copy(channelMode = channelMode))
        }
    }

    fun updateDraftCodecSpecific1(codecSpecific1: Long, applyImmediately: Boolean = false) {
        val base = _draftConfig.value ?: return
        val updated = base.copy(codecSpecific1 = codecSpecific1)
        _draftConfig.value = updated
        if (applyImmediately) {
            bluetoothRepo.applyCodec(base.copy(codecSpecific1 = codecSpecific1))
        }
    }

    fun updateDraftCodecSpecific2(codecSpecific2: Long, applyImmediately: Boolean = false) {
        val base = _draftConfig.value ?: return
        val updated = base.copy(codecSpecific2 = codecSpecific2)
        _draftConfig.value = updated
        if (applyImmediately) {
            bluetoothRepo.applyCodec(base.copy(codecSpecific2 = codecSpecific2))
        }
    }

    fun applyQuickPreset(preset: CodecQuickPreset) {
        bluetoothRepo.applyQuickPreset(preset)
        _draftConfig.value = null
    }

    fun resetDraftToActive() {
        val active = snapshot.value.activeCodec ?: return
        _draftConfig.value = CodecPresetRequest(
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
    }

    fun applyDraftBatch() {
        val draft = _draftConfig.value ?: return
        bluetoothRepo.applyCodec(draft)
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
    ) {
        val snap = snapshot.value
        val dev = snap.device ?: return
        val draft = _draftConfig.value
        val active = snap.activeCodec

        val codecType = draft?.codecType ?: active?.codecType ?: return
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
        rule.targetVolumePercent?.let { bluetoothRepo.setMediaVolumePercent(it) }
        bluetoothRepo.applyCodec(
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
            settingsRepo.updateGlobalSettings(transform)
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
            else -> VisualizerPresets.ambientDesk()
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

    fun updateAudioFxSettings(transform: (AudioFxSettings) -> AudioFxSettings) {
        viewModelScope.launch {
            settingsRepo.updateAudioFxSettings(transform)
            val updated = settingsRepo.getAudioFxSettingsSnapshot()
            audioFxManager.applySettings(updated)
            bluetoothRepo.syncAudioFxAndSpatializerState()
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

    override fun onCleared() {
        super.onCleared()
        testToneGenerator.stop()
    }

    fun updateDesktopWidgetStyle(
        style: WidgetVisualizerStyle,
        palette: VisualizerPalette,
        refreshMode: WidgetRefreshMode = visualizerConfig.value.desktopRefreshMode
    ) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig {
                it.copy(
                    desktopWidgetStyle = style,
                    desktopWidgetPalette = palette,
                    desktopRefreshMode = refreshMode
                )
            }
            AudioVisualizerWidgetProvider.updateAll(
                context = getApplication(),
                snapshot = snapshot.value,
                frame = null,
                forceFull = true
            )
            bluetoothRepo.emitStatusMessage("已同步桌面频谱设置：${style.label} · ${refreshMode.label}")
        }
    }

    fun updateVisualizerRefreshSettings(
        desktopRefreshMode: WidgetRefreshMode? = null,
        studioFpsMode: StudioFpsMode? = null
    ) {
        viewModelScope.launch {
            settingsRepo.updateVisualizerConfig { cur ->
                cur.copy(
                    desktopRefreshMode = desktopRefreshMode ?: cur.desktopRefreshMode,
                    studioFpsMode = studioFpsMode ?: cur.studioFpsMode
                )
            }
            if (desktopRefreshMode != null) {
                AudioVisualizerWidgetProvider.updateAll(
                    context = getApplication(),
                    snapshot = snapshot.value,
                    frame = null,
                    forceFull = true
                )
                bluetoothRepo.emitStatusMessage("桌面频谱刷新率已调整为：${desktopRefreshMode.label}")
            } else if (studioFpsMode != null) {
                bluetoothRepo.emitStatusMessage("频谱工作台帧率已调整为：${studioFpsMode.label}")
            }
        }
    }
}

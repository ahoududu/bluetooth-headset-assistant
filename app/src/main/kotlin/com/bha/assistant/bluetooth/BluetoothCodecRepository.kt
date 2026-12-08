package com.bha.assistant.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.bha.assistant.audio.AudioFxManager
import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.BluetoothDeviceSummary
import com.bha.assistant.data.model.CodecAuditRecord
import com.bha.assistant.data.model.CodecCapability
import com.bha.assistant.data.model.CodecError
import com.bha.assistant.data.model.CodecPresetRequest
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.HfpCallState
import com.bha.assistant.data.model.LeAudioState
import com.bha.assistant.data.store.SettingsRepository
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.reflect.InvocationTargetException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale

/**
 * 蓝牙编解码器中央仓库：负责 A2DP / HFP / LE Audio 代理生命周期、状态广播监听、
 * 编码参数读写、协商审计日志、防炸耳保护以及连接自动切换调度。
 */
class BluetoothCodecRepository(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val audioFxManager: AudioFxManager? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(BluetoothManager::class.java)
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter
    private val audioManager: AudioManager? =
        context.getSystemService(AudioManager::class.java)

    val companionAuthHelper = CompanionAuthHelper(context)

    private var a2dpProxy: BluetoothA2dp? = null
    private var headsetProxy: BluetoothHeadset? = null
    private var leAudioProxy: BluetoothProfile? = null
    private val connectedDevices = LinkedHashMap<String, BluetoothDevice>()
    private var selectableConfigsRaw: List<BluetoothCodecConfig> = emptyList()
    private var currentCodecConfigRaw: BluetoothCodecConfig? = null

    private var receiversRegistered = false
    private var proxyRequested = false
    private var privilegedErrorReported = false
    private var invocationRetryCount = 0

    private var autoSwitchJob: Job? = null
    private var pendingReadbackJob: Job? = null
    private var callRestoreJob: Job? = null
    private var volumeRampJob: Job? = null
    private var lastHandledForegroundPkg: String? = null
    private var preCallTargetRequest: CodecPresetRequest? = null

    private val auditLogs = ArrayDeque<CodecAuditRecord>()
    private val historyEvents = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val _snapshot = MutableStateFlow(
        BluetoothAudioSnapshot(
            connectionState = if (PermissionHelper.hasBluetoothPermission(context)) {
                ConnectionState.CONNECTING
            } else {
                ConnectionState.PERMISSION_REQUIRED
            },
            hasDumpPermission = AudioFlingerProbe.hasDumpPermission(context),
            hasRecordAudioPermission = PermissionHelper.hasRecordAudioPermission(context),
            hasUsageStatsPermission = PermissionHelper.hasUsageStatsPermission(context)
        )
    )
    val snapshot: StateFlow<BluetoothAudioSnapshot> = _snapshot.asStateFlow()

    private val _pendingCdmAssociation = MutableSharedFlow<BluetoothDevice>(extraBufferCapacity = 4)
    val pendingCdmAssociation: SharedFlow<BluetoothDevice> = _pendingCdmAssociation.asSharedFlow()

    private val _statusMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val statusMessages: SharedFlow<String> = _statusMessages.asSharedFlow()

    private val _autoSwitchApplied = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 4)
    val autoSwitchApplied: SharedFlow<Pair<String, String>> = _autoSwitchApplied.asSharedFlow()

    private val profileListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (!PermissionHelper.hasBluetoothPermission(context)) {
                emitNoPermission()
                return
            }
            when (profile) {
                BluetoothProfile.HEADSET -> {
                    headsetProxy = proxy as? BluetoothHeadset
                    syncHfpSnapshotFromProxy()
                    return
                }
                BluetoothProfile.LE_AUDIO -> {
                    leAudioProxy = proxy
                    syncLeAudioSnapshotFromProxy()
                    return
                }
            }
            if (profile != BluetoothProfile.A2DP || proxy !is BluetoothA2dp) return
            a2dpProxy = proxy
            val devices = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
            connectedDevices.clear()
            devices.forEach { dev ->
                dev.address?.let { connectedDevices[it] = dev }
            }
            if (connectedDevices.isEmpty()) {
                _snapshot.value = _snapshot.value.copy(
                    connectionState = ConnectionState.NO_DEVICE_CONNECTED,
                    device = null,
                    activeCodec = null,
                    deviceSupportedCodecs = emptyList(),
                    phoneSupportedCodecNames = emptyList(),
                    lastError = null,
                    lastUpdatedAtMs = System.currentTimeMillis()
                )
                return
            }
            scope.launch {
                delay(250L)
                refreshCodecStatus()
                val active = getActiveDevice()
                if (active != null &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    !companionAuthHelper.isDeviceAssociated(active)
                ) {
                    _pendingCdmAssociation.tryEmit(active)
                }
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            when (profile) {
                BluetoothProfile.A2DP -> a2dpProxy = null
                BluetoothProfile.HEADSET -> headsetProxy = null
                BluetoothProfile.LE_AUDIO -> leAudioProxy = null
            }
        }
    }

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            when (state) {
                BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                    autoSwitchJob?.cancel()
                    lastHandledForegroundPkg = null
                    connectedDevices.clear()
                    currentCodecConfigRaw = null
                    selectableConfigsRaw = emptyList()
                    _snapshot.value = _snapshot.value.copy(
                        connectionState = ConnectionState.BLUETOOTH_OFF,
                        device = null,
                        activeCodec = null,
                        deviceSupportedCodecs = emptyList(),
                        sourceTracks = emptyList(),
                        sourceSampleRateHz = null,
                        lastError = null,
                        lastUpdatedAtMs = System.currentTimeMillis()
                    )
                }
                BluetoothAdapter.STATE_ON -> {
                    rebindA2dpProxy()
                }
            }
        }
    }

    private val a2dpConnectionReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return
            if (!PermissionHelper.hasBluetoothPermission(context)) {
                emitNoPermission()
                return
            }
            val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
            val device = extractBluetoothDevice(intent)

            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    val devLabel = device?.name ?: device?.address ?: "蓝牙设备"
                    appendHistory("A2DP 已连接：$devLabel")
                    if (device != null && device.address != null) {
                        // 将最新连接的耳机放到队首作为当前首选设备
                        val previous = connectedDevices.toMap()
                        connectedDevices.clear()
                        connectedDevices[device.address] = device
                        previous.forEach { (mac, dev) ->
                            if (mac != device.address) connectedDevices[mac] = dev
                        }
                        applyEarProtectionIfNeeded(ruleTargetVolumePercent = null)
                        scheduleAutoSwitchForDevice(device)
                    } else {
                        scope.launch {
                            delay(400L)
                            refreshCodecStatus()
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    autoSwitchJob?.cancel()
                    callRestoreJob?.cancel()
                    lastHandledForegroundPkg = null
                    preCallTargetRequest = null
                    val devLabel = device?.name ?: device?.address ?: "蓝牙设备"
                    appendHistory("A2DP 已断开：$devLabel")
                    if (device?.address != null) {
                        connectedDevices.remove(device.address)
                    }
                    if (connectedDevices.isEmpty()) {
                        currentCodecConfigRaw = null
                        selectableConfigsRaw = emptyList()
                        _snapshot.value = _snapshot.value.copy(
                            connectionState = ConnectionState.NO_DEVICE_CONNECTED,
                            device = null,
                            activeCodec = null,
                            deviceSupportedCodecs = emptyList(),
                            sourceTracks = emptyList(),
                            sourceSampleRateHz = null,
                            isHighResSuspendedForCall = false,
                            lastError = null,
                            lastUpdatedAtMs = System.currentTimeMillis()
                        )
                    } else {
                        refreshCodecStatus()
                    }
                }
            }
        }
    }

    private val hfpAndLeAudioReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (!PermissionHelper.hasBluetoothPermission(context)) return
            when (intent?.action) {
                BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothHeadset.STATE_AUDIO_DISCONNECTED)
                    val dev = extractBluetoothDevice(intent)
                    handleHfpAudioStateChange(state, dev)
                }
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    syncHfpSnapshotFromProxy()
                }
                "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED" -> {
                    syncLeAudioSnapshotFromProxy()
                }
            }
        }
    }

    private val mediaAndBatteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                "android.media.VOLUME_CHANGED_ACTION",
                "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" -> {
                    updateDeviceMetricsOnly()
                }
            }
        }
    }

    fun initializeIfPermitted() {
        if (!PermissionHelper.hasBluetoothPermission(context)) {
            emitNoPermission()
            return
        }
        registerReceiversIfNeeded()

        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.BLUETOOTH_OFF,
                device = null,
                activeCodec = null,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
            return
        }

        if (!proxyRequested || a2dpProxy == null) {
            proxyRequested = true
            adapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
            adapter.getProfileProxy(context, profileListener, BluetoothProfile.HEADSET)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    adapter.getProfileProxy(context, profileListener, BluetoothProfile.LE_AUDIO)
                }
            }
        } else {
            refreshCodecStatus()
            syncHfpSnapshotFromProxy()
            syncLeAudioSnapshotFromProxy()
        }
    }

    fun rebindA2dpProxy() {
        if (!PermissionHelper.hasBluetoothPermission(context)) {
            emitNoPermission()
            return
        }
        registerReceiversIfNeeded()
        val adapter = bluetoothAdapter ?: return
        a2dpProxy?.let { runCatching { adapter.closeProfileProxy(BluetoothProfile.A2DP, it) } }
        a2dpProxy = null
        proxyRequested = true
        privilegedErrorReported = false
        adapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
        adapter.getProfileProxy(context, profileListener, BluetoothProfile.HEADSET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                adapter.getProfileProxy(context, profileListener, BluetoothProfile.LE_AUDIO)
            }
        }
    }

    fun getActiveDevice(): BluetoothDevice? = connectedDevices.values.firstOrNull()

    fun getConnectedDevicesList(): List<BluetoothDevice> = connectedDevices.values.toList()

    @SuppressLint("MissingPermission")
    fun selectActiveDevice(address: String) {
        val target = connectedDevices[address] ?: return
        val rest = connectedDevices.filterKeys { it != address }
        connectedDevices.clear()
        connectedDevices[address] = target
        connectedDevices.putAll(rest)
        refreshCodecStatus()
    }

    fun emitStatusMessage(message: String) {
        _statusMessages.tryEmit(message)
    }

    fun requestCdmAssociationForCurrent() {
        val device = getActiveDevice() ?: return
        _pendingCdmAssociation.tryEmit(device)
    }

    fun onCdmAssociationCompleted(associatedDevice: BluetoothDevice?) {
        privilegedErrorReported = false
        if (associatedDevice != null && associatedDevice.address != null) {
            connectedDevices[associatedDevice.address] = associatedDevice
        }
        scope.launch {
            delay(350L)
            refreshCodecStatus()
        }
    }

    /**
     * 读取当前活跃设备的完整 BluetoothCodecStatus 并刷新状态快照。
     */
    @SuppressLint("MissingPermission", "NewApi")
    fun refreshCodecStatus(notifyMessage: String? = null) {
        if (!PermissionHelper.hasBluetoothPermission(context)) {
            emitNoPermission()
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _snapshot.value = _snapshot.value.copy(connectionState = ConnectionState.BLUETOOTH_OFF)
            return
        }

        val proxy = a2dpProxy
        if (proxy == null) {
            rebindA2dpProxy()
            return
        }

        // 若当前集合为空但代理已有连接设备，则补全
        if (connectedDevices.isEmpty()) {
            val devices = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
            devices.forEach { dev -> dev.address?.let { connectedDevices[it] = dev } }
        }

        val device = getActiveDevice()
        if (device == null) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.NO_DEVICE_CONNECTED,
                device = null,
                activeCodec = null,
                deviceSupportedCodecs = emptyList(),
                lastError = null,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
            return
        }

        try {
            val status = BluetoothReflection.getCodecStatus(proxy, device)
            if (status == null) {
                rebindA2dpProxy()
                _snapshot.value = _snapshot.value.copy(
                    lastError = CodecError.PROFILE_PROXY_UNAVAILABLE
                )
                return
            }
            invocationRetryCount = 0
            privilegedErrorReported = false
            updateSnapshotFromStatus(device, status)
            if (!notifyMessage.isNullOrBlank()) {
                _statusMessages.tryEmit(notifyMessage)
            }
        } catch (ite: InvocationTargetException) {
            val causeMsg = ite.cause?.stackTraceToString().orEmpty()
            if (causeMsg.contains("Need BLUETOOTH PRIVILEGED", ignoreCase = true)) {
                handlePrivilegedRequired(device)
            } else if (invocationRetryCount < 2) {
                invocationRetryCount++
                scope.launch {
                    delay(250L)
                    refreshCodecStatus(notifyMessage)
                }
            } else {
                _snapshot.value = _snapshot.value.copy(
                    lastError = CodecError.INVOCATION_FAILED,
                    lastUpdatedAtMs = System.currentTimeMillis()
                )
            }
        } catch (_: NoSuchMethodError) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
        } catch (_: NoSuchMethodException) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
        } catch (t: Throwable) {
            _snapshot.value = _snapshot.value.copy(
                lastError = CodecError.INVOCATION_FAILED,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
            _statusMessages.tryEmit("读取编码状态失败: ${t.localizedMessage ?: "未知错误"}")
        }
    }

    /**
     * 下发编解码器参数配置并在 200ms 后回读协议栈最终生效结果，记录到协商审计日志。
     */
    @SuppressLint("MissingPermission", "NewApi")
    fun applyCodec(
        request: CodecPresetRequest,
        isAutoSwitch: Boolean = false,
        twoStepOverride: Boolean? = null,
        triggerSource: String = if (isAutoSwitch) "自动规则" else "手动切换"
    ) {
        if (!PermissionHelper.hasBluetoothPermission(context)) {
            emitNoPermission()
            return
        }
        val proxy = a2dpProxy
        val device = getActiveDevice()
        if (proxy == null || device == null) {
            _statusMessages.tryEmit("请先连接蓝牙音频设备")
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !companionAuthHelper.isDeviceAssociated(device)
        ) {
            _snapshot.value = _snapshot.value.copy(lastError = CodecError.DEVICE_NOT_ASSOCIATED)
            _pendingCdmAssociation.tryEmit(device)
            return
        }

        val settings = settingsRepository.globalSettings.value
        val currentRaw = currentCodecConfigRaw
        val currentCodecType = currentRaw?.let { BluetoothReflection.getCodecType(it) }
        val sameCodecActive = currentCodecType != null && currentCodecType == request.codecType

        val effectiveRequest = CodecTranslator.resolveEffectiveRequest(
            request = request,
            currentSampleRate = currentRaw?.sampleRate ?: 0,
            currentBitsPerSample = currentRaw?.bitsPerSample ?: 0,
            currentChannelMode = currentRaw?.channelMode ?: 0,
            currentCodecSpecific1 = currentRaw?.codecSpecific1 ?: 0L,
            currentCodecSpecific2 = currentRaw?.codecSpecific2 ?: 0L,
            useAlternativeMethod = settings.useAlternativeMethod,
            hasCurrentSameCodec = sameCodecActive
        )

        if (settings.preventDuplicateApply && currentRaw != null && currentCodecType != null &&
            CodecTranslator.isSameConfig(
                currentType = currentCodecType,
                currentSampleRate = currentRaw.sampleRate,
                currentBitsPerSample = currentRaw.bitsPerSample,
                currentChannelMode = currentRaw.channelMode,
                currentSpecific1 = currentRaw.codecSpecific1,
                target = effectiveRequest,
                currentSpecific2 = currentRaw.codecSpecific2
            )
        ) {
            if (!isAutoSwitch) {
                _statusMessages.tryEmit("当前已处于目标编码配置，无需重复切换")
            }
            return
        }

        try {
            val config = BluetoothReflection.buildCodecConfig(
                codecType = effectiveRequest.codecType,
                sampleRate = effectiveRequest.sampleRate,
                bitsPerSample = effectiveRequest.bitsPerSample,
                channelMode = effectiveRequest.channelMode,
                codecSpecific1 = effectiveRequest.codecSpecific1,
                codecSpecific2 = effectiveRequest.codecSpecific2
            )

            BluetoothReflection.setCodecConfigPreference(proxy, device, config)

            val codecLabel = _snapshot.value.deviceSupportedCodecs
                .firstOrNull { it.codecType == effectiveRequest.codecType }
                ?.codecName
                ?: CodecTranslator.defaultCodecName(effectiveRequest.codecType)

            pendingReadbackJob?.cancel()
            pendingReadbackJob = scope.launch {
                delay(200L)
                val msg = if (isAutoSwitch) "已自动切换至 $codecLabel" else "已下发 $codecLabel 配置"
                refreshCodecStatus(notifyMessage = if (settings.showSwitchNotification) msg else null)
                val audit = CodecTranslator.evaluateNegotiationOutcome(
                    requested = effectiveRequest,
                    actual = _snapshot.value.activeCodec,
                    deviceCodecs = _snapshot.value.deviceSupportedCodecs,
                    triggerSource = triggerSource,
                    timestampMs = System.currentTimeMillis()
                )
                appendAuditRecord(audit)
                if (audit.isDowngradedOrFallback) {
                    appendHistory("${triggerSource}被固件调整：${audit.note}")
                }
                if (isAutoSwitch) {
                    _autoSwitchApplied.tryEmit((device.name ?: device.address) to codecLabel)
                }

                // 两步切换：2000ms 后补发一次以确保 LDAC/LHDC codecSpecific1 在握手完成后稳定生效
                if (twoStepOverride == true) {
                    delay(2000L)
                    runCatching {
                        BluetoothReflection.setCodecConfigPreference(proxy, device, config)
                        delay(200L)
                        refreshCodecStatus()
                    }
                }
            }
        } catch (ite: InvocationTargetException) {
            val causeMsg = ite.cause?.stackTraceToString().orEmpty()
            if (causeMsg.contains("Need BLUETOOTH PRIVILEGED", ignoreCase = true)) {
                handlePrivilegedRequired(device)
            } else {
                _statusMessages.tryEmit("切换编码失败: ${ite.cause?.localizedMessage ?: "系统拒绝"}")
            }
        } catch (_: NoSuchMethodError) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
        } catch (t: Throwable) {
            _statusMessages.tryEmit("切换编码异常: ${t.localizedMessage ?: "未知异常"}")
        }
    }

    /**
     * 立即对当前已连接设备执行已保存的自动切换规则。
     */
    suspend fun executeSavedRuleNow(device: BluetoothDevice? = getActiveDevice()): Boolean {
        val target = device ?: return false
        val mac = target.address ?: return false
        val rule = settingsRepository.findRuleByMac(mac) ?: return false
        if (!rule.enabled) return false

        applyRuleInternal(target, rule)
        return true
    }

    /**
     * 刷新 AudioFlinger 全部蓝牙 A2DP 活跃音轨；若开启自适应采样率且当前编码支持，
     * 则以所有有声播放音轨（S=A 且非 -inf）中的最高采样率同步输出采样率。
     */
    @SuppressLint("NewApi")
    fun probeSourceSampleRateAndAdaptIfEnabled() {
        val hasUsagePerm = PermissionHelper.hasUsageStatsPermission(context)
        val hasRecordPerm = PermissionHelper.hasRecordAudioPermission(context)
        if (!AudioFlingerProbe.hasDumpPermission(context)) {
            val cur = _snapshot.value
            if (cur.hasDumpPermission ||
                cur.hasRecordAudioPermission != hasRecordPerm ||
                cur.hasUsageStatsPermission != hasUsagePerm
            ) {
                _snapshot.value = cur.copy(
                    hasDumpPermission = false,
                    hasRecordAudioPermission = hasRecordPerm,
                    hasUsageStatsPermission = hasUsagePerm,
                    sourceTracks = emptyList(),
                    sourceSampleRateHz = null
                )
            }
            return
        }
        scope.launch(Dispatchers.IO) {
            val tracks = AudioFlingerProbe.queryActiveTracks(context)
            val rateHz = AudioFlingerProbe.selectPrimarySourceSampleRate(tracks)
            scope.launch(Dispatchers.Main.immediate) {
                _snapshot.value = _snapshot.value.copy(
                    hasDumpPermission = true,
                    hasRecordAudioPermission = hasRecordPerm,
                    hasUsageStatsPermission = hasUsagePerm,
                    sourceTracks = tracks,
                    sourceSampleRateHz = rateHz
                )
                val settings = settingsRepository.globalSettings.value
                if (settings.adaptiveSamplingEnabled && rateHz != null) {
                    val active = _snapshot.value.activeCodec ?: return@launch
                    val rateMask = CodecTranslator.sampleRateHzToMask(rateHz) ?: return@launch
                    val cap = _snapshot.value.deviceSupportedCodecs
                        .firstOrNull { it.codecType == active.codecType } ?: return@launch
                    if (cap.sampleRates.contains(rateMask) && active.sampleRate != rateMask) {
                        applyCodec(
                            request = CodecPresetRequest(
                                codecType = active.codecType,
                                sampleRate = rateMask,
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
                            ),
                            isAutoSwitch = true
                        )
                    }
                }
            }
        }
    }

    fun applyQuickPreset(preset: CodecQuickPreset, triggerSource: String = "快捷预设") {
        val snap = _snapshot.value
        val request = CodecTranslator.buildPresetRequest(
            preset = preset,
            deviceCodecs = snap.deviceSupportedCodecs,
            activeCodec = snap.activeCodec
        )
        if (request == null) {
            _statusMessages.tryEmit("请先连接支持编码读取的蓝牙音频设备")
            return
        }
        applyCodec(request = request, isAutoSwitch = false, triggerSource = triggerSource)
    }

    /**
     * 出现异常无声或编码卡死时一键安全重置：恢复普通媒体路由、重绑 A2DP 代理并切至安全 48kHz 默认参数。
     */
    fun resetAudioRoutingSafely() {
        runCatching {
            audioManager?.mode = AudioManager.MODE_NORMAL
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager?.clearCommunicationDevice()
            }
        }
        appendHistory("执行异常无声安全重置与重新路由")
        rebindA2dpProxy()
        scope.launch {
            delay(450L)
            applyQuickPreset(CodecQuickPreset.SAFE_FALLBACK, triggerSource = "安全重置")
            _statusMessages.tryEmit("已执行安全音频重置（重绑 A2DP 并回退 48kHz 安全参数）")
        }
    }

    fun syncAudioFxAndSpatializerState() {
        val spStatus = audioFxManager?.querySpatializerStatus() ?: _snapshot.value.spatializerStatus
        val fxEngine = audioFxManager?.activeEngineName?.value ?: _snapshot.value.audioFxEngineName
        _snapshot.value = _snapshot.value.copy(
            spatializerStatus = spStatus,
            audioFxEngineName = fxEngine
        )
    }

    suspend fun onForegroundAppChanged(packageName: String) {
        if (!settingsRepository.globalSettings.value.appAutoSwitchEnabled) {
            lastHandledForegroundPkg = null
            return
        }
        if (packageName == lastHandledForegroundPkg) return
        lastHandledForegroundPkg = packageName
        _snapshot.value = _snapshot.value.copy(activeForegroundApp = packageName)

        if (_snapshot.value.connectionState != ConnectionState.CONNECTED) return
        val profile = settingsRepository.findAppProfile(packageName) ?: return
        if (!profile.enabled) return

        applyCodec(
            request = CodecPresetRequest(
                codecType = profile.codecType,
                sampleRate = profile.sampleRate,
                bitsPerSample = profile.bitsPerSample,
                channelMode = profile.channelMode,
                codecSpecific1 = profile.codecSpecific1,
                codecSpecific2 = profile.codecSpecific2
            ),
            isAutoSwitch = true
        )
    }

    fun setMediaVolumePercent(percent: Int) {
        val am = audioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVol <= 0) return
        val clamped = percent.coerceIn(0, 100)
        val targetStep = ((clamped / 100f) * maxVol + 0.5f).toInt().coerceIn(0, maxVol)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, AudioManager.FLAG_SHOW_UI)
        updateDeviceMetricsOnly()
    }

    private fun scheduleAutoSwitchForDevice(device: BluetoothDevice) {
        autoSwitchJob?.cancel()
        autoSwitchJob = scope.launch {
            val mac = device.address ?: return@launch
            val settings = settingsRepository.globalSettings.value
            val rule = settingsRepository.findRuleByMac(mac)
            val delayMs = rule?.executionDelayMs ?: 3000L

            delay(delayMs)
            refreshCodecStatus()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                !companionAuthHelper.isDeviceAssociated(device)
            ) {
                _pendingCdmAssociation.tryEmit(device)
                return@launch
            }

            if (settings.autoSwitchEnabled && rule != null && rule.enabled) {
                applyRuleInternal(device, rule)
            }
        }
    }

    private fun applyRuleInternal(device: BluetoothDevice, rule: DeviceAutoRule) {
        if (getActiveDevice()?.address != device.address) return
        val settings = settingsRepository.globalSettings.value
        val safeVolume = AudioFxManager.resolveSafeConnectionVolume(
            currentVolumePercent = readMediaVolumePercent(),
            earProtectionEnabled = settings.earProtectionEnabled,
            maxSafeVolumePercent = settings.earProtectionMaxVolumePercent,
            ruleTargetVolumePercent = rule.targetVolumePercent
        )
        if (safeVolume != null) {
            setMediaVolumeSmoothly(safeVolume)
        }
        // 若规则绑定了默认 EQ 或响度开关，随规则一并下发并生效
        if (rule.eqPreset != null || rule.loudnessEnabled != null) {
            scope.launch {
                settingsRepository.updateAudioFxSettings { cur ->
                    val nextEq = rule.eqPreset ?: cur.eqPreset
                    cur.copy(
                        eqEnabled = rule.eqPreset != null || cur.eqEnabled,
                        eqPreset = nextEq,
                        loudnessEnabled = rule.loudnessEnabled ?: cur.loudnessEnabled
                    )
                }
                audioFxManager?.applySettings(settingsRepository.getAudioFxSettingsSnapshot())
                syncAudioFxAndSpatializerState()
            }
        }
        applyCodec(
            request = CodecPresetRequest(
                codecType = rule.codecType,
                sampleRate = rule.sampleRate,
                bitsPerSample = rule.bitsPerSample,
                channelMode = rule.channelMode,
                codecSpecific1 = rule.codecSpecific1,
                codecSpecific2 = rule.codecSpecific2
            ),
            isAutoSwitch = true,
            twoStepOverride = rule.twoStepSwitch,
            triggerSource = "自动规则"
        )
    }

    private fun applyEarProtectionIfNeeded(ruleTargetVolumePercent: Int?) {
        val settings = settingsRepository.globalSettings.value
        if (!settings.earProtectionEnabled) return
        val currentVol = readMediaVolumePercent()
        val safeVol = AudioFxManager.resolveSafeConnectionVolume(
            currentVolumePercent = currentVol,
            earProtectionEnabled = true,
            maxSafeVolumePercent = settings.earProtectionMaxVolumePercent,
            ruleTargetVolumePercent = ruleTargetVolumePercent
        ) ?: return
        if (safeVol < currentVol) {
            setMediaVolumeSmoothly(safeVol)
            appendHistory("防炸耳保护：音量 $currentVol% 平稳降至 $safeVol%")
            _statusMessages.tryEmit("防炸耳保护：已将耳机音量平稳压低至 $safeVol%")
        }
    }

    private fun setMediaVolumeSmoothly(targetPercent: Int) {
        val current = readMediaVolumePercent()
        if (current <= targetPercent) {
            setMediaVolumePercent(targetPercent)
            return
        }
        volumeRampJob?.cancel()
        volumeRampJob = scope.launch {
            val steps = AudioFxManager.computeSmoothVolumeSteps(current, targetPercent, stepCount = 4)
            for (stepPercent in steps) {
                setMediaVolumePercent(stepPercent)
                delay(120L)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleHfpAudioStateChange(audioState: Int, device: BluetoothDevice?) {
        val devLabel = device?.name ?: device?.address ?: _snapshot.value.device?.name
        when (audioState) {
            BluetoothHeadset.STATE_AUDIO_CONNECTED,
            BluetoothHeadset.STATE_AUDIO_CONNECTING -> {
                callRestoreJob?.cancel()
                val active = _snapshot.value.activeCodec
                if (active != null && preCallTargetRequest == null) {
                    preCallTargetRequest = CodecPresetRequest(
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
                appendHistory("进入通话/语音（HFP），高清编码暂挂")
                _snapshot.value = _snapshot.value.copy(
                    hfpState = HfpCallState.AUDIO_ACTIVE,
                    hfpDeviceName = devLabel,
                    isHighResSuspendedForCall = true
                )
                _statusMessages.tryEmit("通话/语音占线：高清编码已暂挂，挂断后将自动重检恢复")
            }
            BluetoothHeadset.STATE_AUDIO_DISCONNECTED -> {
                appendHistory("通话/语音结束，准备重检并恢复高清编码")
                _snapshot.value = _snapshot.value.copy(
                    hfpState = HfpCallState.IDLE,
                    hfpDeviceName = devLabel,
                    isHighResSuspendedForCall = false
                )
                val restoreTarget = preCallTargetRequest
                preCallTargetRequest = null
                callRestoreJob?.cancel()
                callRestoreJob = scope.launch {
                    delay(1200L)
                    refreshCodecStatus()
                    val current = _snapshot.value.activeCodec
                    if (restoreTarget != null && current != null && !CodecTranslator.isSameConfig(
                            currentType = current.codecType,
                            currentSampleRate = current.sampleRate,
                            currentBitsPerSample = current.bitsPerSample,
                            currentChannelMode = current.channelMode,
                            currentSpecific1 = current.codecSpecific1,
                            target = restoreTarget,
                            currentSpecific2 = current.codecSpecific2
                        )
                    ) {
                        applyCodec(
                            request = restoreTarget,
                            isAutoSwitch = true,
                            triggerSource = "通话恢复"
                        )
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun syncHfpSnapshotFromProxy() {
        val proxy = headsetProxy ?: return
        val devices = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
        val activeAudioDev = devices.firstOrNull { runCatching { proxy.isAudioConnected(it) }.getOrDefault(false) }
        val hfpState = if (activeAudioDev != null) HfpCallState.AUDIO_ACTIVE else HfpCallState.IDLE
        _snapshot.value = _snapshot.value.copy(
            hfpState = hfpState,
            hfpDeviceName = (activeAudioDev ?: devices.firstOrNull())?.let { it.name ?: it.address },
            isHighResSuspendedForCall = hfpState == HfpCallState.AUDIO_ACTIVE
        )
    }

    @SuppressLint("MissingPermission")
    private fun syncLeAudioSnapshotFromProxy() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            _snapshot.value = _snapshot.value.copy(
                leAudioState = LeAudioState.UNSUPPORTED,
                leAudioDeviceName = null
            )
            return
        }
        val proxy = leAudioProxy as? BluetoothLeAudio ?: run {
            _snapshot.value = _snapshot.value.copy(
                leAudioState = LeAudioState.DISCONNECTED,
                leAudioDeviceName = null
            )
            return
        }
        val devices = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
        val first = devices.firstOrNull()
        _snapshot.value = _snapshot.value.copy(
            leAudioState = if (first != null) LeAudioState.CONNECTED else LeAudioState.DISCONNECTED,
            leAudioDeviceName = first?.let { it.name ?: it.address }
        )
    }

    private fun appendAuditRecord(record: CodecAuditRecord) {
        auditLogs.addFirst(record)
        while (auditLogs.size > 20) auditLogs.removeLast()
        _snapshot.value = _snapshot.value.copy(negotiationAuditLogs = auditLogs.toList())
    }

    private fun appendHistory(event: String) {
        val stamped = "${timeFormat.format(Date())}  $event"
        historyEvents.addFirst(stamped)
        while (historyEvents.size > 20) historyEvents.removeLast()
        _snapshot.value = _snapshot.value.copy(connectionHistory = historyEvents.toList())
    }

    @SuppressLint("MissingPermission", "NewApi")
    private fun updateSnapshotFromStatus(device: BluetoothDevice, status: BluetoothCodecStatus) {
        val selectableList = status.codecsSelectableCapabilities
        val localList = status.codecsLocalCapabilities
        val activeRaw = status.codecConfig

        selectableConfigsRaw = selectableList
        currentCodecConfigRaw = activeRaw

        val typeNameMap = LinkedHashMap<Int, String>()
        val capabilities = selectableList.map { cfg ->
            val rawType = BluetoothReflection.getCodecType(cfg)
            val (type, name) = CodecTranslator.parseCodecNameAndType(cfg.toString(), rawType)
            typeNameMap[type] = name
            CodecCapability(
                codecType = type,
                codecName = name,
                sampleRates = CodecTranslator.splitSampleRates(cfg.sampleRate),
                bitsPerSample = CodecTranslator.splitBitsPerSample(cfg.bitsPerSample),
                channelModes = CodecTranslator.splitChannelModes(cfg.channelMode),
                rawSampleRateMask = cfg.sampleRate,
                rawBitsPerSampleMask = cfg.bitsPerSample,
                rawChannelModeMask = cfg.channelMode
            )
        }.distinctBy { it.codecType }

        val localNames = localList.map { cfg ->
            CodecTranslator.parseCodecNameAndType(
                cfg.toString(),
                BluetoothReflection.getCodecType(cfg)
            ).second
        }.distinct()

        val activeInfo = activeRaw?.let { cfg ->
            val (parsedType, parsedName) = CodecTranslator.parseCodecNameAndType(
                cfg.toString(),
                BluetoothReflection.getCodecType(cfg)
            )
            val resolvedName = typeNameMap[parsedType] ?: parsedName
            val qualityLabel = when {
                CodecTranslator.isLdac(resolvedName) -> CodecTranslator.ldacQualityName(cfg.codecSpecific1)
                CodecTranslator.isLhdc(resolvedName) -> CodecTranslator.lhdcQualityName(cfg.codecSpecific1)
                else -> null
            }
            val latencyLabel = if (CodecTranslator.isLhdc(resolvedName) && cfg.codecSpecific2 != 0L) {
                CodecTranslator.lhdcLatencyName(cfg.codecSpecific2)
            } else null
            val (bitrateLabel, isMeasured) = CodecTranslator.resolveBitrateDisplay(
                codecName = resolvedName,
                codecSpecific1 = cfg.codecSpecific1,
                sampleRateMask = cfg.sampleRate,
                channelModeMask = cfg.channelMode
            )
            ActiveCodecInfo(
                codecType = parsedType,
                codecName = resolvedName,
                sampleRate = cfg.sampleRate,
                bitsPerSample = cfg.bitsPerSample,
                channelMode = cfg.channelMode,
                codecSpecific1 = cfg.codecSpecific1,
                codecSpecific2 = cfg.codecSpecific2,
                qualityLabel = qualityLabel,
                latencyLabel = latencyLabel,
                bitrateLabel = bitrateLabel,
                isMeasuredBitrate = isMeasured
            )
        }

        val battery = BluetoothReflection.getBatteryLevel(device)
        val volumePercent = readMediaVolumePercent()
        val summary = BluetoothDeviceSummary(
            name = device.name ?: "未知蓝牙耳机",
            address = device.address ?: "00:00:00:00:00:00",
            batteryLevel = battery,
            mediaVolumePercent = volumePercent,
            isCdmAssociated = companionAuthHelper.isDeviceAssociated(device),
            isBonded = device.bondState == BluetoothDevice.BOND_BONDED
        )

        val hasDump = AudioFlingerProbe.hasDumpPermission(context)
        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
        val isFixed = audioManager?.isVolumeFixed == true
        val avrcpHint = when {
            isFixed -> "固定电平输出（手机音量不可调）"
            maxVol >= 100 -> "支持精细步进 (0..$maxVol，AVRCP 绝对音量)"
            maxVol > 0 -> "标准音量步进 (0..$maxVol)"
            else -> "未知"
        }
        val cur = _snapshot.value
        _snapshot.value = cur.copy(
            connectionState = ConnectionState.CONNECTED,
            device = summary,
            activeCodec = activeInfo,
            deviceSupportedCodecs = capabilities,
            phoneSupportedCodecNames = localNames,
            sourceTracks = if (hasDump) cur.sourceTracks else emptyList(),
            sourceSampleRateHz = if (hasDump) cur.sourceSampleRateHz else null,
            avrcpAbsoluteVolumeHint = avrcpHint,
            spatializerStatus = audioFxManager?.querySpatializerStatus() ?: cur.spatializerStatus,
            audioFxEngineName = audioFxManager?.activeEngineName?.value ?: cur.audioFxEngineName,
            negotiationAuditLogs = auditLogs.toList(),
            connectionHistory = historyEvents.toList(),
            hasDumpPermission = hasDump,
            hasRecordAudioPermission = PermissionHelper.hasRecordAudioPermission(context),
            hasUsageStatsPermission = PermissionHelper.hasUsageStatsPermission(context),
            lastError = null,
            lastUpdatedAtMs = System.currentTimeMillis()
        )
    }

    @SuppressLint("MissingPermission")
    private fun updateDeviceMetricsOnly() {
        val current = _snapshot.value
        val device = getActiveDevice() ?: return
        val existingSummary = current.device ?: return
        val updated = existingSummary.copy(
            batteryLevel = BluetoothReflection.getBatteryLevel(device),
            mediaVolumePercent = readMediaVolumePercent(),
            isCdmAssociated = companionAuthHelper.isDeviceAssociated(device),
            isBonded = device.bondState == BluetoothDevice.BOND_BONDED
        )
        _snapshot.value = current.copy(
            device = updated,
            lastUpdatedAtMs = System.currentTimeMillis()
        )
    }

    private fun readMediaVolumePercent(): Int {
        val am = audioManager ?: return 0
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return 0
        return (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max
    }

    private fun handlePrivilegedRequired(device: BluetoothDevice) {
        if (!privilegedErrorReported) {
            privilegedErrorReported = true
            _snapshot.value = _snapshot.value.copy(
                lastError = CodecError.NEED_BLUETOOTH_PRIVILEGED,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
            _pendingCdmAssociation.tryEmit(device)
        } else {
            _snapshot.value = _snapshot.value.copy(
                lastError = CodecError.NEED_BLUETOOTH_PRIVILEGED,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    private fun emitNoPermission() {
        _snapshot.value = _snapshot.value.copy(
            connectionState = ConnectionState.PERMISSION_REQUIRED,
            device = null,
            activeCodec = null,
            lastUpdatedAtMs = System.currentTimeMillis()
        )
    }

    private fun registerReceiversIfNeeded() {
        if (receiversRegistered) return
        receiversRegistered = true

        ContextCompat.registerReceiver(
            context,
            bluetoothStateReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
        ContextCompat.registerReceiver(
            context,
            a2dpConnectionReceiver,
            IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
        ContextCompat.registerReceiver(
            context,
            mediaAndBatteryReceiver,
            IntentFilter().apply {
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
            },
            ContextCompat.RECEIVER_EXPORTED
        )
        ContextCompat.registerReceiver(
            context,
            hfpAndLeAudioReceiver,
            IntentFilter().apply {
                addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED)
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    addAction("android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED")
                }
            },
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    fun release() {
        autoSwitchJob?.cancel()
        pendingReadbackJob?.cancel()
        callRestoreJob?.cancel()
        volumeRampJob?.cancel()
        if (receiversRegistered) {
            runCatching { context.unregisterReceiver(bluetoothStateReceiver) }
            runCatching { context.unregisterReceiver(a2dpConnectionReceiver) }
            runCatching { context.unregisterReceiver(mediaAndBatteryReceiver) }
            runCatching { context.unregisterReceiver(hfpAndLeAudioReceiver) }
            receiversRegistered = false
        }
        a2dpProxy?.let { proxy ->
            runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy) }
        }
        headsetProxy?.let { proxy ->
            runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HEADSET, proxy) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            leAudioProxy?.let { proxy ->
                runCatching { bluetoothAdapter?.closeProfileProxy(BluetoothProfile.LE_AUDIO, proxy) }
            }
        }
        a2dpProxy = null
        headsetProxy = null
        leAudioProxy = null
        proxyRequested = false
    }
}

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
import android.media.AudioDeviceInfo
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
import com.bha.assistant.data.model.CodecStabilityStats
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.HfpCallState
import com.bha.assistant.data.model.LastDisconnectRecord
import com.bha.assistant.data.model.LeAudioState
import com.bha.assistant.data.model.TriBatteryInfo
import com.bha.assistant.data.model.UsbDacInfo
import com.bha.assistant.data.store.SettingsRepository
import com.bha.assistant.service.SmartScenePolicy
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineExceptionHandler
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
import kotlinx.coroutines.withContext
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
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _statusMessages.tryEmit("蓝牙监控协程异常: ${throwable.localizedMessage ?: "未知错误"}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)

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
    private var a2dpBindingInFlight = false
    private var headsetBindingInFlight = false
    private var leAudioBindingInFlight = false
    private var a2dpActiveCleared = false
    private var pendingAutoRuleDeviceMac: String? = null
    private var lastProxyRebindAtMs = 0L
    private var privilegedErrorReported = false
    private var lastPrivilegedDeviceMac: String? = null
    private var invocationRetryCount = 0
    private var nullStatusRebindAttempted = false

    private var connectRefreshJob: Job? = null
    private var autoSwitchJob: Job? = null
    private var pendingReadbackJob: Job? = null
    private var callRestoreJob: Job? = null
    private var volumeRampJob: Job? = null
    private var audioFlingerProbeJob: Job? = null
    private var lastHandledForegroundPkg: String? = null
    private var preCallTargetRequest: CodecPresetRequest? = null
    private var suppressedAdaptKey: Pair<Int, Int>? = null
    private var suppressedAdaptUntilMs: Long = 0L

    private var stabilityMac: String? = null
    private var stabilityStats = CodecStabilityStats()
    private var lastObservedCodecRank: Pair<Int, Long>? = null // codecType to normalized bitrate rank
    private val rssiHistory = ArrayDeque<Int>()
    private var lastContextWifiState: Boolean? = null
    private var nightProfileActive: Boolean = false
    private var preNightEqEnabled: Boolean = false
    private var preNightPreset: com.bha.assistant.data.model.EqPreset = com.bha.assistant.data.model.EqPreset.FLAT
    private var preNightDynMode: com.bha.assistant.data.model.DynamicContourMode = com.bha.assistant.data.model.DynamicContourMode.OFF
    private val bleTriBatteryCache = HashMap<String, TriBatteryInfo>()
    private var lastBleTriScanAtMs: Long = 0L
    private var lastMinuteHistoryAtMs: Long = 0L
    private var lastRecordedDowngrades: Int = 0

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
                    headsetBindingInFlight = false
                    headsetProxy = proxy as? BluetoothHeadset
                    syncHfpSnapshotFromProxy()
                    return
                }
                BluetoothProfile.LE_AUDIO -> {
                    leAudioBindingInFlight = false
                    leAudioProxy = proxy
                    syncLeAudioSnapshotFromProxy()
                    return
                }
            }
            if (profile != BluetoothProfile.A2DP || proxy !is BluetoothA2dp) return
            a2dpBindingInFlight = false
            a2dpProxy = proxy
            syncConnectedDevicesFromProxy(proxy, bluetoothAdapter)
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
                    !companionAuthHelper.isDeviceAssociated(active) &&
                    !privilegedErrorReported
                ) {
                    privilegedErrorReported = true
                    lastPrivilegedDeviceMac = active.address
                    _pendingCdmAssociation.tryEmit(active)
                }
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            when (profile) {
                BluetoothProfile.A2DP -> {
                    a2dpProxy = null
                    a2dpBindingInFlight = false
                    proxyRequested = false
                }
                BluetoothProfile.HEADSET -> {
                    headsetProxy = null
                    headsetBindingInFlight = false
                }
                BluetoothProfile.LE_AUDIO -> {
                    leAudioProxy = null
                    leAudioBindingInFlight = false
                }
            }
        }
    }

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            when (state) {
                BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                    connectRefreshJob?.cancel()
                    autoSwitchJob?.cancel()
                    pendingReadbackJob?.cancel()
                    callRestoreJob?.cancel()
                    volumeRampJob?.cancel()
                    audioFlingerProbeJob?.cancel()
                    lastHandledForegroundPkg = null
                    preCallTargetRequest = null
                    suppressedAdaptKey = null
                    suppressedAdaptUntilMs = 0L
                    invocationRetryCount = 0
                    nullStatusRebindAttempted = false
                    a2dpBindingInFlight = false
                    headsetBindingInFlight = false
                    leAudioBindingInFlight = false
                    a2dpActiveCleared = false
                    pendingAutoRuleDeviceMac = null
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
                        activeForegroundApp = null,
                        hfpState = HfpCallState.IDLE,
                        hfpDeviceName = null,
                        isHighResSuspendedForCall = false,
                        leAudioState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            LeAudioState.DISCONNECTED
                        } else {
                            LeAudioState.UNSUPPORTED
                        },
                        leAudioDeviceName = null,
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
            val action = intent?.action ?: return
            if (!PermissionHelper.hasBluetoothPermission(context)) {
                emitNoPermission()
                return
            }
            val device = extractBluetoothDevice(intent)

            if (action == "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED") {
                val addr = device?.address
                if (addr.isNullOrBlank() || getActiveDevice()?.address.equals(addr, ignoreCase = true)) {
                    refreshCodecStatus()
                }
                return
            }
            if (action == "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED") {
                val addr = device?.address
                if (!addr.isNullOrBlank()) {
                    a2dpActiveCleared = false
                    promoteOrInsertDevice(device)
                } else {
                    a2dpActiveCleared = true
                    currentCodecConfigRaw = null
                    selectableConfigsRaw = emptyList()
                }
                refreshCodecStatus()
                return
            }
            if (action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return

            val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    val devLabel = runCatching { device?.name }.getOrNull() ?: device?.address ?: "蓝牙设备"
                    appendHistory("A2DP 已连接：$devLabel")
                    a2dpActiveCleared = false
                    nullStatusRebindAttempted = false
                    suppressedAdaptKey = null
                    suppressedAdaptUntilMs = 0L
                    connectRefreshJob?.cancel()
                    if (device != null && device.address != null) {
                        promoteOrInsertDevice(device)
                        val connectedAddr = device.address
                        connectRefreshJob = scope.launch {
                            delay(350L)
                            if (getActiveDevice()?.address.equals(connectedAddr, ignoreCase = true)) {
                                refreshCodecStatus()
                                // 连接瞬间立刻执行防炸耳压低，避免等待规则延迟或 CDM 授权窗口期暴露高音量
                                applyEarProtectionIfNeeded(ruleTargetVolumePercent = null)
                            }
                        }
                        scheduleAutoSwitchForDevice(device)
                    } else {
                        connectRefreshJob = scope.launch {
                            delay(400L)
                            refreshCodecStatus()
                        }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    connectRefreshJob?.cancel()
                    autoSwitchJob?.cancel()
                    pendingReadbackJob?.cancel()
                    callRestoreJob?.cancel()
                    volumeRampJob?.cancel()
                    audioFlingerProbeJob?.cancel()
                    lastHandledForegroundPkg = null
                    preCallTargetRequest = null
                    suppressedAdaptKey = null
                    suppressedAdaptUntilMs = 0L
                    invocationRetryCount = 0
                    nullStatusRebindAttempted = false
                    val devLabel = runCatching { device?.name }.getOrNull() ?: device?.address ?: "蓝牙设备"
                    val devMac = device?.address.orEmpty()
                    appendHistory("A2DP 已断开：$devLabel")
                    scope.launch(Dispatchers.IO) {
                        val netHint = resolveCurrentNetworkHint()
                        settingsRepository.updateGlobalSettings { cur ->
                            cur.copy(
                                lastDisconnectRecord = LastDisconnectRecord(
                                    deviceName = devLabel,
                                    mac = devMac,
                                    timestampMs = System.currentTimeMillis(),
                                    note = netHint
                                )
                            )
                        }
                    }
                    device?.address?.let { removeConnectedDevice(it) }
                    if (connectedDevices.isEmpty()) {
                        currentCodecConfigRaw = null
                        selectableConfigsRaw = emptyList()
                        privilegedErrorReported = false
                        lastPrivilegedDeviceMac = null
                        _snapshot.value = _snapshot.value.copy(
                            connectionState = ConnectionState.NO_DEVICE_CONNECTED,
                            device = null,
                            activeCodec = null,
                            deviceSupportedCodecs = emptyList(),
                            sourceTracks = emptyList(),
                            sourceSampleRateHz = null,
                            hfpState = HfpCallState.IDLE,
                            hfpDeviceName = null,
                            isHighResSuspendedForCall = false,
                            usbDacInfo = probeConnectedUsbDac(),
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
                "android.media.VOLUME_CHANGED_ACTION" -> {
                    updateDeviceMetricsOnly()
                    scope.launch(Dispatchers.IO) {
                        val fx = settingsRepository.getAudioFxSettingsSnapshot()
                        if (fx.adaptiveLoudnessEnabled && !fx.abBypassPreview) {
                            audioFxManager?.applySettings(fx)
                            withContext(Dispatchers.Main.immediate) {
                                syncAudioFxAndSpatializerState()
                            }
                        }
                    }
                }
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

        if (a2dpProxy == null && !a2dpBindingInFlight) {
            proxyRequested = true
            a2dpBindingInFlight = true
            val ok = runCatching {
                adapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
            }.getOrDefault(false)
            if (!ok) {
                a2dpBindingInFlight = false
            }
        } else if (a2dpProxy != null) {
            refreshCodecStatus()
        }

        if (headsetProxy == null) {
            if (!headsetBindingInFlight) {
                headsetBindingInFlight = true
                val ok = runCatching {
                    adapter.getProfileProxy(context, profileListener, BluetoothProfile.HEADSET)
                }.getOrDefault(false)
                if (!ok) headsetBindingInFlight = false
            }
        } else {
            syncHfpSnapshotFromProxy()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (leAudioProxy == null) {
                if (!leAudioBindingInFlight) {
                    leAudioBindingInFlight = true
                    val ok = runCatching {
                        adapter.getProfileProxy(context, profileListener, BluetoothProfile.LE_AUDIO)
                    }.getOrDefault(false)
                    if (!ok) leAudioBindingInFlight = false
                }
            } else {
                syncLeAudioSnapshotFromProxy()
            }
        }
    }

    fun rebindA2dpProxy() {
        if (!PermissionHelper.hasBluetoothPermission(context)) {
            emitNoPermission()
            return
        }
        registerReceiversIfNeeded()
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) {
            a2dpBindingInFlight = false
            return
        }
        lastProxyRebindAtMs = System.currentTimeMillis()
        closeAllProfileProxies(adapter)
        proxyRequested = true
        a2dpBindingInFlight = true
        privilegedErrorReported = false
        lastPrivilegedDeviceMac = null
        nullStatusRebindAttempted = false
        invocationRetryCount = 0
        val ok = runCatching {
            adapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
        }.getOrDefault(false)
        if (!ok) {
            a2dpBindingInFlight = false
        }
        headsetBindingInFlight = true
        if (!runCatching { adapter.getProfileProxy(context, profileListener, BluetoothProfile.HEADSET) }.getOrDefault(false)) {
            headsetBindingInFlight = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            leAudioBindingInFlight = true
            if (!runCatching {
                    adapter.getProfileProxy(context, profileListener, BluetoothProfile.LE_AUDIO)
                }.getOrDefault(false)
            ) {
                leAudioBindingInFlight = false
            }
        }
    }

    private fun throttledRebindA2dpProxy(cooldownMs: Long = 3000L) {
        val now = System.currentTimeMillis()
        if (a2dpBindingInFlight && now - lastProxyRebindAtMs < cooldownMs) return
        if (now - lastProxyRebindAtMs < cooldownMs) return
        rebindA2dpProxy()
    }

    /**
     * 同步系统 A2DP 代理的已连接设备清单；若代理失效或系统已连设备但代理返回空，
     * 通过 AudioManager (TYPE_BLUETOOTH_A2DP) 与 bondedDevices 兜底识别并返回 false 触发重绑。
     */
    @SuppressLint("MissingPermission")
    private fun syncConnectedDevicesFromProxy(
        proxy: BluetoothA2dp?,
        adapter: BluetoothAdapter?
    ): Boolean {
        val systemActiveMac = BluetoothReflection.getActiveA2dpDevice(adapter, proxy)?.address
        val previousActiveMac = getActiveDevice()?.address
        val preferredMac = systemActiveMac ?: if (a2dpActiveCleared) null else previousActiveMac
        if (!systemActiveMac.isNullOrBlank()) {
            a2dpActiveCleared = false
        }

        val proxyDevicesResult = proxy?.let { p -> runCatching { p.connectedDevices } }
        val proxyHealthy = proxyDevicesResult?.isSuccess == true
        val proxyDevices = proxyDevicesResult?.getOrNull().orEmpty()

        val resolved = LinkedHashMap<String, BluetoothDevice>()
        if (proxyDevices.isNotEmpty()) {
            if (!preferredMac.isNullOrBlank()) {
                proxyDevices.firstOrNull { it.address.equals(preferredMac, ignoreCase = true) }?.let { active ->
                    active.address?.let { resolved[it] = active }
                }
            }
            proxyDevices.forEach { dev ->
                dev.address?.let { addr ->
                    if (resolved.keys.none { it.equals(addr, ignoreCase = true) }) {
                        resolved[addr] = dev
                    }
                }
            }
            connectedDevices.clear()
            connectedDevices.putAll(resolved)
            return true
        }

        val fallbackDevices = recoverConnectedDevicesFromAdapter(adapter)
        if (fallbackDevices.isNotEmpty()) {
            if (!preferredMac.isNullOrBlank()) {
                fallbackDevices.firstOrNull { it.address.equals(preferredMac, ignoreCase = true) }?.let { active ->
                    active.address?.let { resolved[it] = active }
                }
            }
            fallbackDevices.forEach { dev ->
                dev.address?.let { addr ->
                    if (resolved.keys.none { it.equals(addr, ignoreCase = true) }) {
                        resolved[addr] = dev
                    }
                }
            }
            connectedDevices.clear()
            connectedDevices.putAll(resolved)
            return false
        }

        if (proxyHealthy) {
            connectedDevices.clear()
            return true
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun recoverConnectedDevicesFromAdapter(adapter: BluetoothAdapter?): List<BluetoothDevice> {
        if (adapter == null || !PermissionHelper.hasBluetoothPermission(context)) return emptyList()
        val a2dpOutputs = runCatching {
            audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
                .orEmpty()
        }.getOrDefault(emptyList())
        val a2dpStateConnected = runCatching {
            adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED
        }.getOrDefault(false)
        if (a2dpOutputs.isEmpty() && !a2dpStateConnected) return emptyList()

        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        if (bonded.isEmpty()) return emptyList()

        val outputAddresses = a2dpOutputs.mapNotNull { info ->
            runCatching { info.address }.getOrNull()?.takeIf { it.isNotBlank() }
        }
        val matchedByAudio = if (outputAddresses.isNotEmpty()) {
            bonded.filter { dev ->
                val mac = dev.address
                !mac.isNullOrBlank() && outputAddresses.any { it.equals(mac, ignoreCase = true) }
            }
        } else emptyList()
        if (matchedByAudio.isNotEmpty()) return matchedByAudio

        val matchedByName = a2dpOutputs.mapNotNull { it.productName?.toString()?.trim() }
            .filter { it.isNotBlank() }
            .let { names ->
                if (names.isEmpty()) emptyList()
                else bonded.filter { dev ->
                    val name = dev.name?.trim()
                    !name.isNullOrBlank() && names.any { it.equals(name, ignoreCase = true) }
                }
            }
        if (matchedByName.isNotEmpty()) return matchedByName

        return bonded.filter { BluetoothReflection.isDeviceConnected(it) }
    }

    private fun closeAllProfileProxies(adapter: BluetoothAdapter) {
        a2dpProxy?.let { runCatching { adapter.closeProfileProxy(BluetoothProfile.A2DP, it) } }
        headsetProxy?.let { runCatching { adapter.closeProfileProxy(BluetoothProfile.HEADSET, it) } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            leAudioProxy?.let { runCatching { adapter.closeProfileProxy(BluetoothProfile.LE_AUDIO, it) } }
        }
        a2dpProxy = null
        headsetProxy = null
        leAudioProxy = null
    }

    fun isReadyForCommand(): Boolean =
        PermissionHelper.hasBluetoothPermission(context) &&
            a2dpProxy != null &&
            getActiveDevice() != null

    suspend fun awaitReadyForCommand(timeoutMs: Long = 1800L): Boolean {
        if (!PermissionHelper.hasBluetoothPermission(context)) return false
        settingsRepository.getSettingsSnapshot()
        initializeIfPermitted()
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (a2dpProxy != null && getActiveDevice() != null &&
                _snapshot.value.deviceSupportedCodecs.isNotEmpty()
            ) {
                return true
            }
            delay(100L)
        }
        return a2dpProxy != null && getActiveDevice() != null
    }

    fun getActiveDevice(): BluetoothDevice? =
        if (a2dpActiveCleared) null else connectedDevices.values.firstOrNull()

    fun getConnectedDevicesList(): List<BluetoothDevice> = connectedDevices.values.toList()

    @SuppressLint("MissingPermission")
    fun selectActiveDevice(address: String) {
        val targetEntry = connectedDevices.entries.firstOrNull {
            it.key.equals(address, ignoreCase = true)
        } ?: return
        a2dpActiveCleared = false
        val rest = connectedDevices.filterKeys { !it.equals(address, ignoreCase = true) }
        connectedDevices.clear()
        connectedDevices[targetEntry.key] = targetEntry.value
        connectedDevices.putAll(rest)
        refreshCodecStatus()
    }

    private fun promoteOrInsertDevice(device: BluetoothDevice) {
        val addr = device.address ?: return
        a2dpActiveCleared = false
        val previous = connectedDevices.toMap()
        connectedDevices.clear()
        connectedDevices[addr] = device
        previous.forEach { (mac, dev) ->
            if (!mac.equals(addr, ignoreCase = true)) {
                connectedDevices[mac] = dev
            }
        }
    }

    private fun removeConnectedDevice(address: String) {
        val key = connectedDevices.keys.firstOrNull { it.equals(address, ignoreCase = true) }
        if (key != null) {
            connectedDevices.remove(key)
        }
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
        val target = associatedDevice ?: getActiveDevice()
        if (associatedDevice != null && associatedDevice.address != null) {
            promoteOrInsertDevice(associatedDevice)
        }
        scope.launch {
            delay(350L)
            refreshCodecStatus()
            val pendingMac = pendingAutoRuleDeviceMac
            if (target != null && pendingMac != null &&
                pendingMac.equals(target.address, ignoreCase = true)
            ) {
                pendingAutoRuleDeviceMac = null
                scheduleAutoSwitchForDevice(target)
            }
        }
    }

    fun refreshPermissionsSnapshot() {
        val hasDump = AudioFlingerProbe.hasDumpPermission(context)
        val hasRecord = PermissionHelper.hasRecordAudioPermission(context)
        val hasUsage = PermissionHelper.hasUsageStatsPermission(context)
        val cur = _snapshot.value
        if (cur.hasDumpPermission != hasDump ||
            cur.hasRecordAudioPermission != hasRecord ||
            cur.hasUsageStatsPermission != hasUsage
        ) {
            _snapshot.value = cur.copy(
                hasDumpPermission = hasDump,
                hasRecordAudioPermission = hasRecord,
                hasUsageStatsPermission = hasUsage,
                sourceTracks = if (hasDump) cur.sourceTracks else emptyList(),
                sourceSampleRateHz = if (hasDump) cur.sourceSampleRateHz else null
            )
        }
    }

    fun onCdmAssociationCancelled() {
        privilegedErrorReported = false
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
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.BLUETOOTH_OFF,
                usbDacInfo = probeConnectedUsbDac()
            )
            return
        }

        val proxy = a2dpProxy
        if (proxy == null) {
            val fallback = recoverConnectedDevicesFromAdapter(adapter)
            if (fallback.isNotEmpty()) {
                fallback.forEach { dev -> dev.address?.let { connectedDevices[it] = dev } }
                val activeFallback = getActiveDevice()
                if (activeFallback != null) {
                    currentCodecConfigRaw = null
                    selectableConfigsRaw = emptyList()
                    _snapshot.value = _snapshot.value.copy(
                        connectionState = ConnectionState.CONNECTED,
                        device = buildDeviceSummary(activeFallback),
                        activeCodec = null,
                        deviceSupportedCodecs = emptyList(),
                        lastUpdatedAtMs = System.currentTimeMillis()
                    )
                }
            } else {
                connectedDevices.clear()
                currentCodecConfigRaw = null
                selectableConfigsRaw = emptyList()
                _snapshot.value = _snapshot.value.copy(
                    connectionState = ConnectionState.CONNECTING,
                    device = null,
                    activeCodec = null,
                    deviceSupportedCodecs = emptyList(),
                    lastUpdatedAtMs = System.currentTimeMillis()
                )
            }
            throttledRebindA2dpProxy()
            return
        }

        val proxyHealthy = syncConnectedDevicesFromProxy(proxy, adapter)
        if (!proxyHealthy) {
            val activeFallback = getActiveDevice()
            if (activeFallback != null) {
                currentCodecConfigRaw = null
                selectableConfigsRaw = emptyList()
                _snapshot.value = _snapshot.value.copy(
                    connectionState = ConnectionState.CONNECTED,
                    device = buildDeviceSummary(activeFallback),
                    activeCodec = null,
                    deviceSupportedCodecs = emptyList(),
                    lastUpdatedAtMs = System.currentTimeMillis()
                )
            }
            throttledRebindA2dpProxy()
            return
        }

        val device = getActiveDevice()
        if (device == null) {
            currentCodecConfigRaw = null
            selectableConfigsRaw = emptyList()
            privilegedErrorReported = false
            lastPrivilegedDeviceMac = null
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.NO_DEVICE_CONNECTED,
                device = null,
                activeCodec = null,
                deviceSupportedCodecs = emptyList(),
                usbDacInfo = probeConnectedUsbDac(),
                lastError = null,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
            return
        }

        try {
            val status = BluetoothReflection.getCodecStatus(proxy, device)
            if (status == null) {
                if (!nullStatusRebindAttempted) {
                    nullStatusRebindAttempted = true
                    throttledRebindA2dpProxy()
                }
                _snapshot.value = _snapshot.value.copy(
                    connectionState = ConnectionState.CONNECTED,
                    device = buildDeviceSummary(device),
                    lastError = CodecError.PROFILE_PROXY_UNAVAILABLE,
                    lastUpdatedAtMs = System.currentTimeMillis()
                )
                return
            }
            nullStatusRebindAttempted = false
            invocationRetryCount = 0
            privilegedErrorReported = false
            updateSnapshotFromStatus(device, status)
            if (!notifyMessage.isNullOrBlank()) {
                _statusMessages.tryEmit(notifyMessage)
            }
        } catch (ite: InvocationTargetException) {
            val causeMsg = ite.cause?.stackTraceToString().orEmpty()
            if (causeMsg.contains("BLUETOOTH_PRIVILEGED", ignoreCase = true) ||
                causeMsg.contains("BLUETOOTH PRIVILEGED", ignoreCase = true)
            ) {
                handlePrivilegedRequired(device)
            } else if (invocationRetryCount < 2) {
                invocationRetryCount++
                scope.launch {
                    delay(250L)
                    refreshCodecStatus(notifyMessage)
                }
            } else {
                invocationRetryCount = 0
                _snapshot.value = _snapshot.value.copy(
                    lastError = CodecError.INVOCATION_FAILED,
                    lastUpdatedAtMs = System.currentTimeMillis()
                )
            }
        } catch (err: NoSuchMethodError) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
            _statusMessages.tryEmit("编码接口不兼容: ${err.localizedMessage ?: "NoSuchMethodError"}")
        } catch (err: NoSuchMethodException) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
            _statusMessages.tryEmit("未找到编码反射方法: ${err.localizedMessage ?: "NoSuchMethodException"}")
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
        triggerSource: String = if (isAutoSwitch) "自动规则" else "手动切换",
        ignoreAlternativeMethod: Boolean = false,
        settingsOverride: GlobalSettings? = null
    ): Boolean {
        if (!PermissionHelper.hasBluetoothPermission(context)) {
            emitNoPermission()
            return false
        }
        val proxy = a2dpProxy
        val device = getActiveDevice()
        if (proxy == null || device == null) {
            _statusMessages.tryEmit("请先连接蓝牙音频设备")
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !companionAuthHelper.isDeviceAssociated(device)
        ) {
            _snapshot.value = _snapshot.value.copy(lastError = CodecError.DEVICE_NOT_ASSOCIATED)
            _pendingCdmAssociation.tryEmit(device)
            return false
        }

        val settings = settingsOverride ?: settingsRepository.globalSettings.value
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
            useAlternativeMethod = settings.useAlternativeMethod && !ignoreAlternativeMethod,
            hasCurrentSameCodec = sameCodecActive
        )

        if (!isAutoSwitch && triggerSource != "自适应采样率") {
            suppressedAdaptKey = null
            suppressedAdaptUntilMs = 0L
        }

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
            return true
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

            val targetAddress = device.address
            pendingReadbackJob?.cancel()
            pendingReadbackJob = scope.launch {
                delay(200L)
                val msg = if (isAutoSwitch) "已自动切换至 $codecLabel" else "已下发 $codecLabel 配置"
                refreshCodecStatus(notifyMessage = if (settings.showSwitchNotification) msg else null)
                if (invocationRetryCount > 0) {
                    delay(300L)
                }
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
                    val nextDowngrades = stabilityStats.unexpectedDowngradeCount + 1
                    stabilityStats = stabilityStats.copy(
                        unexpectedDowngradeCount = nextDowngrades,
                        lastDowngradeNote = "${timeFormat.format(Date())} ${audit.note}",
                        shouldSuggestStableFallback = nextDowngrades >= 2
                    )
                    _snapshot.value = _snapshot.value.copy(stabilityStats = stabilityStats)
                    if (triggerSource == "自适应采样率" && effectiveRequest.sampleRate != 0) {
                        suppressedAdaptKey = effectiveRequest.codecType to effectiveRequest.sampleRate
                        suppressedAdaptUntilMs = System.currentTimeMillis() + 30_000L
                    }
                }
                if (isAutoSwitch) {
                    val safeName = runCatching { device.name }.getOrNull() ?: device.address
                    _autoSwitchApplied.tryEmit(safeName to codecLabel)
                }

                // 两步切换：2000ms 后仅在设备仍活跃且未通话挂起时补发一次
                if (twoStepOverride == true) {
                    delay(2000L)
                    val curProxy = a2dpProxy
                    val curActive = getActiveDevice()
                    if (curProxy != null &&
                        curActive != null &&
                        curActive.address.equals(targetAddress, ignoreCase = true) &&
                        !_snapshot.value.isHighResSuspendedForCall
                    ) {
                        runCatching {
                            BluetoothReflection.setCodecConfigPreference(curProxy, curActive, config)
                            delay(200L)
                            refreshCodecStatus()
                        }
                    }
                }
            }
            return true
        } catch (ite: InvocationTargetException) {
            val causeMsg = ite.cause?.stackTraceToString().orEmpty()
            if (causeMsg.contains("BLUETOOTH_PRIVILEGED", ignoreCase = true) ||
                causeMsg.contains("BLUETOOTH PRIVILEGED", ignoreCase = true)
            ) {
                handlePrivilegedRequired(device)
            } else {
                _statusMessages.tryEmit("切换编码失败: ${ite.cause?.localizedMessage ?: "系统拒绝"}")
            }
            return false
        } catch (err: NoSuchMethodError) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
            _statusMessages.tryEmit("下发编码接口不兼容: ${err.localizedMessage ?: "NoSuchMethodError"}")
            return false
        } catch (err: NoSuchMethodException) {
            _snapshot.value = _snapshot.value.copy(
                connectionState = ConnectionState.UNSUPPORTED,
                lastError = CodecError.UNSUPPORTED
            )
            _statusMessages.tryEmit("未找到下发编码反射方法: ${err.localizedMessage ?: "NoSuchMethodException"}")
            return false
        } catch (t: Throwable) {
            _statusMessages.tryEmit("切换编码异常: ${t.localizedMessage ?: "未知异常"}")
            return false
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

        return applyRuleInternal(target, rule)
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
        val probeTargetMac = getActiveDevice()?.address
        if (probeTargetMac == null) {
            refreshPermissionsSnapshot()
            return
        }
        if (audioFlingerProbeJob?.isActive == true) return
        audioFlingerProbeJob = scope.launch(Dispatchers.IO) {
            val tracks = AudioFlingerProbe.queryActiveTracks(context)
            val rateHz = AudioFlingerProbe.selectPrimarySourceSampleRate(tracks)
            withContext(Dispatchers.Main.immediate) {
                val activeDev = getActiveDevice()
                if (activeDev == null || !activeDev.address.equals(probeTargetMac, ignoreCase = true)) {
                    return@withContext
                }
                _snapshot.value = _snapshot.value.copy(
                    hasDumpPermission = true,
                    hasRecordAudioPermission = hasRecordPerm,
                    hasUsageStatsPermission = hasUsagePerm,
                    sourceTracks = tracks,
                    sourceSampleRateHz = rateHz
                )
                val snap = _snapshot.value
                val settings = settingsRepository.getSettingsSnapshot()
                if (pendingReadbackJob?.isActive == true) return@withContext
                if (settings.adaptiveSamplingEnabled &&
                    rateHz != null &&
                    !snap.isHighResSuspendedForCall &&
                    snap.hfpState == HfpCallState.IDLE
                ) {
                    val active = snap.activeCodec ?: return@withContext
                    val rateMask = CodecTranslator.sampleRateHzToMask(rateHz) ?: return@withContext
                    val cap = snap.deviceSupportedCodecs
                        .firstOrNull { it.codecType == active.codecType } ?: return@withContext
                    val nowMs = System.currentTimeMillis()
                    val isSuppressed = suppressedAdaptKey == (active.codecType to rateMask) &&
                        nowMs < suppressedAdaptUntilMs
                    if (!isSuppressed && cap.sampleRates.contains(rateMask) && active.sampleRate != rateMask) {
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
                            isAutoSwitch = true,
                            triggerSource = "自适应采样率",
                            settingsOverride = settings
                        )
                    }
                }
            }
        }
    }

    fun applyQuickPreset(
        preset: CodecQuickPreset,
        triggerSource: String = "快捷预设",
        ignoreAlternativeMethod: Boolean = false
    ): Boolean {
        val snap = _snapshot.value
        val request = CodecTranslator.buildPresetRequest(
            preset = preset,
            deviceCodecs = snap.deviceSupportedCodecs,
            activeCodec = snap.activeCodec
        )
        if (request == null) {
            _statusMessages.tryEmit("请先连接支持编码读取的蓝牙音频设备")
            return false
        }
        return applyCodec(
            request = request,
            isAutoSwitch = false,
            triggerSource = triggerSource,
            ignoreAlternativeMethod = ignoreAlternativeMethod || preset == CodecQuickPreset.SAFE_FALLBACK
        )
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
            awaitReadyForCommand(timeoutMs = 1500L)
            refreshCodecStatus()
            val ok = applyQuickPreset(
                preset = CodecQuickPreset.SAFE_FALLBACK,
                triggerSource = "安全重置",
                ignoreAlternativeMethod = true
            )
            if (ok) {
                _statusMessages.tryEmit("已执行安全音频重置（重绑 A2DP 并回退 48kHz 安全参数）")
            } else {
                _statusMessages.tryEmit("已完成音频路由重置（未检测到可用蓝牙设备，请重连后重试）")
            }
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
        val settings = settingsRepository.getSettingsSnapshot()
        if (!settings.appAutoSwitchEnabled) {
            lastHandledForegroundPkg = null
            return
        }
        _snapshot.value = _snapshot.value.copy(activeForegroundApp = packageName)
        val snap = _snapshot.value
        if (snap.connectionState != ConnectionState.CONNECTED) return
        if (snap.isHighResSuspendedForCall || snap.hfpState != HfpCallState.IDLE) return
        if (packageName == lastHandledForegroundPkg) return

        val profile = settingsRepository.findAppProfile(packageName)
        if (profile == null || !profile.enabled) {
            lastHandledForegroundPkg = packageName
            return
        }

        val ok = applyCodec(
            request = CodecPresetRequest(
                codecType = profile.codecType,
                sampleRate = profile.sampleRate,
                bitsPerSample = profile.bitsPerSample,
                channelMode = profile.channelMode,
                codecSpecific1 = profile.codecSpecific1,
                codecSpecific2 = profile.codecSpecific2
            ),
            isAutoSwitch = true,
            triggerSource = "应用规则",
            settingsOverride = settings
        )
        if (ok) {
            lastHandledForegroundPkg = packageName
        }
    }

    fun setMediaVolumePercent(percent: Int) {
        val am = audioManager ?: return
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVol <= 0) return
        val clamped = percent.coerceIn(0, 100)
        val targetStep = ((clamped / 100f) * maxVol + 0.5f).toInt().coerceIn(0, maxVol)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, AudioManager.FLAG_SHOW_UI) }
        updateDeviceMetricsOnly()
    }

    private fun scheduleAutoSwitchForDevice(device: BluetoothDevice) {
        autoSwitchJob?.cancel()
        autoSwitchJob = scope.launch {
            val mac = device.address ?: return@launch
            val initialRule = settingsRepository.findRuleByMac(mac)
            val delayMs = initialRule?.executionDelayMs ?: 3000L

            delay(delayMs)
            refreshCodecStatus()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                !companionAuthHelper.isDeviceAssociated(device)
            ) {
                pendingAutoRuleDeviceMac = mac
                _pendingCdmAssociation.tryEmit(device)
                return@launch
            }
            pendingAutoRuleDeviceMac = null

            val latestSettings = settingsRepository.getSettingsSnapshot()
            val latestRule = settingsRepository.findRuleByMac(mac)
            if (latestSettings.autoSwitchEnabled && latestRule != null && latestRule.enabled) {
                applyRuleInternal(device, latestRule)
            }
        }
    }

    private suspend fun applyRuleInternal(device: BluetoothDevice, rule: DeviceAutoRule): Boolean {
        if (!getActiveDevice()?.address.equals(device.address, ignoreCase = true)) return false
        val settings = settingsRepository.getSettingsSnapshot()
        val safeVolume = AudioFxManager.resolveSafeConnectionVolume(
            currentVolumePercent = readMediaVolumePercent(),
            earProtectionEnabled = settings.earProtectionEnabled,
            maxSafeVolumePercent = settings.earProtectionMaxVolumePercent,
            ruleTargetVolumePercent = rule.targetVolumePercent
        )
        if (safeVolume != null) {
            setMediaVolumeSmoothly(safeVolume)
        }
        // 若规则绑定了默认 EQ、PEQ、Crossfeed 或响度开关，随规则一并下发并生效
        if (rule.eqPreset != null || rule.loudnessEnabled != null || rule.peqProfileId != null || rule.crossfeedEnabled != null) {
            scope.launch(Dispatchers.IO) {
                val updatedFx = settingsRepository.updateAudioFxSettings { cur ->
                    val nextEq = rule.eqPreset ?: cur.eqPreset
                    cur.copy(
                        eqEnabled = rule.eqPreset != null || cur.eqEnabled,
                        eqPreset = nextEq,
                        loudnessEnabled = rule.loudnessEnabled ?: cur.loudnessEnabled,
                        peqEnabled = if (rule.peqProfileId != null) true else cur.peqEnabled,
                        activePeqProfileId = rule.peqProfileId ?: cur.activePeqProfileId,
                        crossfeedEnabled = rule.crossfeedEnabled ?: cur.crossfeedEnabled,
                        abBypassPreview = false,
                        activeSavedProfileId = null
                    )
                }
                audioFxManager?.applySettings(updatedFx)
                scope.launch(Dispatchers.Main.immediate) {
                    syncAudioFxAndSpatializerState()
                }
            }
        }
        if (!rule.targetVisualizerPresetKey.isNullOrBlank()) {
            val targetKey = rule.targetVisualizerPresetKey
            scope.launch(Dispatchers.IO) {
                settingsRepository.updateVisualizerConfig { cur ->
                    com.bha.assistant.data.model.VisualizerPresets.applyByKey(cur, targetKey)
                }
            }
        }
        if (rule.autoStartFloatingOverlay != null) {
            val wantOverlay = rule.autoStartFloatingOverlay
            scope.launch(Dispatchers.IO) {
                settingsRepository.updateGlobalSettings { cur ->
                    cur.copy(floatingOverlayEnabled = wantOverlay)
                }
                scope.launch(Dispatchers.Main.immediate) {
                    if (wantOverlay && com.bha.assistant.service.FloatingOverlayService.canDrawOverlays(context)) {
                        com.bha.assistant.service.FloatingOverlayService.start(context)
                    } else if (!wantOverlay) {
                        com.bha.assistant.service.FloatingOverlayService.stop(context)
                    }
                }
            }
        }
        return applyCodec(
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
            triggerSource = "自动规则",
            settingsOverride = settings
        )
    }

    private suspend fun applyEarProtectionIfNeeded(ruleTargetVolumePercent: Int?) {
        val settings = settingsRepository.getSettingsSnapshot()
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
        val activeA2dp = getActiveDevice()
        if (device != null && activeA2dp != null &&
            !device.address.isNullOrBlank() &&
            !device.address.equals(activeA2dp.address, ignoreCase = true)
        ) {
            return
        }
        val devLabel = runCatching { device?.name }.getOrNull() ?: device?.address ?: _snapshot.value.device?.name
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
                callRestoreJob?.cancel()
                val restoreTarget = preCallTargetRequest ?: return
                callRestoreJob = scope.launch {
                    var current: com.bha.assistant.data.model.ActiveCodecInfo? = null
                    val delays = longArrayOf(1200L, 1000L, 1000L)
                    for (waitMs in delays) {
                        delay(waitMs)
                        refreshCodecStatus()
                        current = _snapshot.value.activeCodec
                        if (current != null) break
                    }
                    preCallTargetRequest = null
                    if (current != null && !CodecTranslator.isSameConfig(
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
        val activeA2dpMac = getActiveDevice()?.address
        val scopedDevices = if (!activeA2dpMac.isNullOrBlank()) {
            devices.filter { it.address.equals(activeA2dpMac, ignoreCase = true) }
        } else {
            devices
        }
        val activeAudioDev = scopedDevices.firstOrNull {
            runCatching { proxy.isAudioConnected(it) }.getOrDefault(false)
        }
        val hfpState = if (activeAudioDev != null) HfpCallState.AUDIO_ACTIVE else HfpCallState.IDLE
        _snapshot.value = _snapshot.value.copy(
            hfpState = hfpState,
            hfpDeviceName = (activeAudioDev ?: scopedDevices.firstOrNull())?.let {
                runCatching { it.name }.getOrNull() ?: it.address
            },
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
        val detail = BluetoothReflection.getLeAudioCodecDetail(proxy, first)
        _snapshot.value = _snapshot.value.copy(
            leAudioState = if (first != null) LeAudioState.CONNECTED else LeAudioState.DISCONNECTED,
            leAudioDeviceName = first?.let { runCatching { it.name }.getOrNull() ?: it.address },
            leAudioDetail = detail
        )
    }

    private fun appendAuditRecord(record: CodecAuditRecord) {
        auditLogs.addFirst(record)
        while (auditLogs.size > 20) auditLogs.removeLast()
        _snapshot.value = _snapshot.value.copy(negotiationAuditLogs = auditLogs.toList())
    }

    fun recordExternalEvent(event: String) = appendHistory(event)

    private fun appendHistory(event: String) {
        val stamped = "${timeFormat.format(Date())}  $event"
        historyEvents.addFirst(stamped)
        while (historyEvents.size > 20) historyEvents.removeLast()
        _snapshot.value = _snapshot.value.copy(connectionHistory = historyEvents.toList())
    }

    @SuppressLint("MissingPermission", "NewApi")
    private fun updateSnapshotFromStatus(device: BluetoothDevice, status: BluetoothCodecStatus) {
        val selectableList = BluetoothReflection.getCodecsSelectableCapabilities(status)
        val localList = BluetoothReflection.getCodecsLocalCapabilities(status)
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

        val summary = buildDeviceSummary(device)
        val devAddr = summary.address
        if (!devAddr.equals(stabilityMac, ignoreCase = true)) {
            stabilityMac = devAddr
            stabilityStats = CodecStabilityStats(sessionStartMs = System.currentTimeMillis())
            lastObservedCodecRank = null
        }
        if (activeInfo != null) {
            val isLdac = CodecTranslator.isLdac(activeInfo.codecName)
            val isLhdc = CodecTranslator.isLhdc(activeInfo.codecName)
            val curRank = when {
                isLdac -> when (activeInfo.codecSpecific1) {
                    1000L -> 3L // 990k
                    1001L -> 2L // 660k
                    1002L -> 1L // 330k
                    else -> 2L  // ABR
                }
                isLhdc -> (activeInfo.codecSpecific1 and 0xFFL)
                else -> 0L
            }
            val prev = lastObservedCodecRank
            if (prev != null && prev.first == activeInfo.codecType && curRank != prev.second) {
                val switchedCount = stabilityStats.switchCount + 1
                val autoDrop = pendingReadbackJob?.isActive != true && curRank < prev.second
                val downgrades = if (autoDrop) stabilityStats.unexpectedDowngradeCount + 1 else stabilityStats.unexpectedDowngradeCount
                val note = if (autoDrop) {
                    "${timeFormat.format(Date())} ${activeInfo.codecName} 链路自动降档至 ${activeInfo.qualityLabel ?: activeInfo.bitrateLabel ?: "低档"}"
                } else stabilityStats.lastDowngradeNote
                if (autoDrop) {
                    appendHistory("${activeInfo.codecName} 检测到抗干扰自动降档")
                }
                stabilityStats = stabilityStats.copy(
                    switchCount = switchedCount,
                    unexpectedDowngradeCount = downgrades,
                    lastDowngradeNote = note,
                    shouldSuggestStableFallback = downgrades >= 2
                )
            }
            lastObservedCodecRank = activeInfo.codecType to curRank
        }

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
        val updatedDump = AudioFlingerProbe.hasDumpPermission(context)
        val updatedRec = PermissionHelper.hasRecordAudioPermission(context)
        val updatedUsage = PermissionHelper.hasUsageStatsPermission(context)
        val updatedSpatial = audioFxManager?.querySpatializerStatus() ?: cur.spatializerStatus
        val updatedFx = audioFxManager?.activeEngineName?.value ?: cur.audioFxEngineName
        val candidate = cur.copy(
            connectionState = ConnectionState.CONNECTED,
            device = summary,
            activeCodec = activeInfo,
            deviceSupportedCodecs = capabilities,
            phoneSupportedCodecNames = localNames,
            sourceTracks = if (updatedDump) cur.sourceTracks else emptyList(),
            sourceSampleRateHz = if (updatedDump) cur.sourceSampleRateHz else null,
            avrcpAbsoluteVolumeHint = avrcpHint,
            spatializerStatus = updatedSpatial,
            audioFxEngineName = updatedFx,
            usbDacInfo = probeConnectedUsbDac(),
            auracastStatus = BleAdvertisementBatteryParser.probeAuracastStatus(bluetoothAdapter),
            stabilityStats = stabilityStats,
            negotiationAuditLogs = auditLogs.toList(),
            connectionHistory = historyEvents.toList(),
            hasDumpPermission = updatedDump,
            hasRecordAudioPermission = updatedRec,
            hasUsageStatsPermission = updatedUsage,
            lastError = null
        )
        val semanticChanged = cur.copy(lastUpdatedAtMs = 0L) != candidate.copy(lastUpdatedAtMs = 0L)
        if (semanticChanged) {
            _snapshot.value = candidate.copy(lastUpdatedAtMs = System.currentTimeMillis())
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateDeviceMetricsOnly() {
        if (!PermissionHelper.hasBluetoothPermission(context)) return
        val current = _snapshot.value
        val device = getActiveDevice() ?: return
        val existingSummary = current.device ?: return
        val updated = existingSummary.copy(
            batteryLevel = BluetoothReflection.getBatteryLevel(device),
            mediaVolumePercent = readMediaVolumePercent(),
            isCdmAssociated = companionAuthHelper.isDeviceAssociated(device),
            isBonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(existingSummary.isBonded),
            triBattery = BluetoothReflection.getTriBatteryInfo(device)
        )
        if (updated == existingSummary) return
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

    @SuppressLint("MissingPermission")
    private fun buildDeviceSummary(device: BluetoothDevice): BluetoothDeviceSummary {
        val rawTri = BluetoothReflection.getTriBatteryInfo(device)
        val macKey = (device.address ?: "").uppercase(Locale.ROOT)
        val tri = if (rawTri.hasTriDetail) rawTri else bleTriBatteryCache[macKey] ?: rawTri
        if (!rawTri.hasTriDetail && macKey.isNotBlank()) {
            triggerBleTriBatteryFallback(device, macKey)
        }
        val mainBat = BluetoothReflection.getBatteryLevel(device).takeIf { it in 0..100 }
            ?: tri.mainPercent
            ?: -1
        return BluetoothDeviceSummary(
            name = runCatching { device.name }.getOrNull() ?: "未知蓝牙耳机",
            address = device.address ?: "00:00:00:00:00:00",
            batteryLevel = mainBat,
            mediaVolumePercent = readMediaVolumePercent(),
            isCdmAssociated = companionAuthHelper.isDeviceAssociated(device),
            isBonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(true),
            triBattery = tri
        )
    }

    private fun triggerBleTriBatteryFallback(device: BluetoothDevice, macKey: String) {
        val now = System.currentTimeMillis()
        if (now - lastBleTriScanAtMs < 120_000L) return
        lastBleTriScanAtMs = now
        scope.launch(Dispatchers.IO) {
            val scanned = BleAdvertisementBatteryParser.scanNearbyForTriBattery(context, bluetoothAdapter, macKey)
            if (scanned != null && scanned.hasTriDetail) {
                bleTriBatteryCache[macKey] = scanned
                val cur = _snapshot.value
                val curDev = cur.device
                if (curDev != null && curDev.address.equals(macKey, ignoreCase = true)) {
                    withContext(Dispatchers.Main.immediate) {
                        _snapshot.value = _snapshot.value.copy(
                            device = curDev.copy(triBattery = scanned),
                            lastUpdatedAtMs = System.currentTimeMillis()
                        )
                    }
                }
            }
        }
    }

    /**
     * 累计日常 85dB 听力健康暴露剂量，并按分钟写入分耳机 30 天连接质量历史档案。
     */
    fun recordPeriodicListeningMetrics(isMusicActive: Boolean, elapsedSec: Float) {
        val snap = _snapshot.value
        val dev = snap.device ?: return
        if (snap.connectionState != ConnectionState.CONNECTED) return
        val now = System.currentTimeMillis()
        val addMinute = if (now - lastMinuteHistoryAtMs >= 60_000L) {
            lastMinuteHistoryAtMs = now
            1
        } else 0
        val downgradeDelta = (snap.stabilityStats.unexpectedDowngradeCount - lastRecordedDowngrades).coerceAtLeast(0)
        if (downgradeDelta > 0) {
            lastRecordedDowngrades = snap.stabilityStats.unexpectedDowngradeCount
        }
        if (!isMusicActive && addMinute == 0 && downgradeDelta == 0) return

        scope.launch(Dispatchers.IO) {
            var warningMsg: String? = null
            settingsRepository.updateGlobalSettings { cur ->
                val nextDose = if (isMusicActive) {
                    var d = com.bha.assistant.service.HearingDoseAndProfileTracker.accumulateHearingDose(
                        existing = cur.dailyHearingDose,
                        volumePercent = dev.mediaVolumePercent,
                        elapsedSeconds = elapsedSec,
                        nowMs = now
                    )
                    if (cur.soundDoseReminderEnabled && d.cumulativeDosePercent >= 95f &&
                        now - d.lastWarningShownAtMs >= 3600_000L
                    ) {
                        d = d.copy(lastWarningShownAtMs = now)
                        warningMsg = "今日高音量累计暴露已达 ${d.cumulativeDosePercent.toInt()}%，建议调低音量或休息片刻"
                    }
                    d
                } else {
                    cur.dailyHearingDose
                }

                val nextHistories = if (addMinute > 0 || downgradeDelta > 0) {
                    com.bha.assistant.service.HearingDoseAndProfileTracker.recordDeviceQualitySample(
                        existingList = cur.deviceQualityHistories,
                        mac = dev.address,
                        deviceName = dev.name,
                        activeCodec = snap.activeCodec,
                        rssiDbm = snap.currentRssiDbm,
                        downgradeCountDelta = downgradeDelta,
                        addConnectedMinutes = addMinute,
                        nowMs = now
                    )
                } else {
                    cur.deviceQualityHistories
                }

                cur.copy(
                    dailyHearingDose = nextDose,
                    deviceQualityHistories = nextHistories
                )
            }
            warningMsg?.let { msg ->
                _statusMessages.tryEmit(msg)
            }
        }
    }

    private fun probeConnectedUsbDac(): UsbDacInfo? = runCatching {
        val am = audioManager ?: return null
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val usbDev = devices.firstOrNull { d ->
            d.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
        } ?: return null

        val name = usbDev.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "USB Audio DAC"
        val rates = usbDev.sampleRates.toList().filter { it > 0 }.sorted()
        val chs = usbDev.channelCounts.toList().filter { it > 0 }.sorted()
        val encs = usbDev.encodings.toList().mapNotNull { enc ->
            when (enc) {
                android.media.AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit"
                android.media.AudioFormat.ENCODING_PCM_32BIT -> "32-bit"
                android.media.AudioFormat.ENCODING_PCM_FLOAT -> "Float"
                android.media.AudioFormat.ENCODING_DSD -> "DSD"
                else -> null
            }
        }.distinct()
        UsbDacInfo(
            productName = name,
            sampleRatesHz = rates,
            channelCounts = chs,
            encodingLabels = encs
        )
    }.getOrNull()

    suspend fun probeBluetoothRssiNow(): Int? {
        if (!PermissionHelper.hasBluetoothPermission(context)) return null
        val dev = getActiveDevice() ?: return null
        val rssi = withContext(Dispatchers.IO) {
            BleRssiMonitor.readRemoteRssiDbm(context, dev)
        } ?: return null
        rssiHistory.addLast(rssi)
        while (rssiHistory.size > 20) rssiHistory.removeFirst()
        _snapshot.value = _snapshot.value.copy(
            currentRssiDbm = rssi,
            rssiHistoryDbm = rssiHistory.toList(),
            lastUpdatedAtMs = System.currentTimeMillis()
        )
        return rssi
    }

    /**
     * 评估 Wi-Fi/外出编码切换与深夜时段自动保护策略（由后台服务周期触发）。
     */
    fun evaluateSmartContextScenes(settings: GlobalSettings) {
        val snap = _snapshot.value
        val connected = snap.connectionState == ConnectionState.CONNECTED && snap.device != null

        val wifiNow = SmartScenePolicy.isWifiActive(context)
        val wifiAction = SmartScenePolicy.evaluateWifiTransition(
            wifiSwitchEnabled = settings.wifiContextAutoSwitchEnabled,
            isConnectedBluetooth = connected,
            isWifiNow = wifiNow,
            lastAppliedWifiState = lastContextWifiState
        )
        if (wifiAction != SmartScenePolicy.ContextAction.NONE) {
            lastContextWifiState = wifiNow
            if (wifiAction == SmartScenePolicy.ContextAction.SWITCH_WIFI_HIRES) {
                applyQuickPreset(CodecQuickPreset.HI_RES, triggerSource = "Wi-Fi场景联动")
                appendHistory("检测到进入 Wi-Fi 环境：自动切换 Hi-Res")
            } else {
                val active = snap.activeCodec
                if (active != null && CodecTranslator.isLdac(active.codecName)) {
                    applyCodec(
                        request = CodecPresetRequest(
                            codecType = active.codecType,
                            sampleRate = active.sampleRate,
                            bitsPerSample = active.bitsPerSample,
                            channelMode = active.channelMode,
                            codecSpecific1 = 1001L,
                            codecSpecific2 = active.codecSpecific2
                        ),
                        isAutoSwitch = true,
                        triggerSource = "户外稳连联动"
                    )
                } else {
                    applyQuickPreset(CodecQuickPreset.LOW_LATENCY, triggerSource = "户外稳连联动")
                }
                appendHistory("离开 Wi-Fi 环境：自动切至稳连档位")
            }
        } else if (!settings.wifiContextAutoSwitchEnabled) {
            lastContextWifiState = null
        }

        if (settings.nightProfileEnabled) {
            val isNight = SmartScenePolicy.isNightHour(SmartScenePolicy.currentHourOfDay())
            if (isNight && !nightProfileActive) {
                nightProfileActive = true
                scope.launch(Dispatchers.IO) {
                    val curFx = settingsRepository.getAudioFxSettingsSnapshot()
                    preNightEqEnabled = curFx.eqEnabled
                    preNightPreset = curFx.eqPreset
                    preNightDynMode = curFx.dynamicMode
                    val nextFx = settingsRepository.updateAudioFxSettings { cur ->
                        cur.copy(
                            eqEnabled = true,
                            eqPreset = com.bha.assistant.data.model.EqPreset.LATE_NIGHT,
                            dynamicMode = com.bha.assistant.data.model.DynamicContourMode.NIGHT_LEVELING,
                            abBypassPreview = false,
                            activeSavedProfileId = null
                        )
                    }
                    audioFxManager?.applySettings(nextFx)
                    withContext(Dispatchers.Main.immediate) {
                        syncAudioFxAndSpatializerState()
                        if (connected) applyEarProtectionIfNeeded(ruleTargetVolumePercent = null)
                    }
                }
                appendHistory("已进入深夜柔听保护时段 (23:00–07:00)")
            } else if (!isNight && nightProfileActive) {
                nightProfileActive = false
                scope.launch(Dispatchers.IO) {
                    val restored = settingsRepository.updateAudioFxSettings { cur ->
                        cur.copy(
                            eqEnabled = preNightEqEnabled,
                            eqPreset = preNightPreset,
                            dynamicMode = preNightDynMode
                        )
                    }
                    audioFxManager?.applySettings(restored)
                    withContext(Dispatchers.Main.immediate) { syncAudioFxAndSpatializerState() }
                }
                appendHistory("离开深夜时段：已恢复原调音设置")
            }
        } else {
            nightProfileActive = false
        }
    }

    private fun resolveCurrentNetworkHint(): String = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return "断连记录"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "无活跃网络"
        when {
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi 环境下断开"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动网络环境下断开"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线网络环境下断开"
            else -> "已记录断开时刻"
        }
    }.getOrDefault("已记录断开时刻")

    private fun handlePrivilegedRequired(device: BluetoothDevice) {
        val mac = device.address
        if (!mac.isNullOrBlank() && !mac.equals(lastPrivilegedDeviceMac, ignoreCase = true)) {
            privilegedErrorReported = false
            lastPrivilegedDeviceMac = mac
        }
        currentCodecConfigRaw = null
        selectableConfigsRaw = emptyList()
        val summary = buildDeviceSummary(device)
        val cur = _snapshot.value
        val updatedDump = AudioFlingerProbe.hasDumpPermission(context)
        val updatedRec = PermissionHelper.hasRecordAudioPermission(context)
        val updatedUsage = PermissionHelper.hasUsageStatsPermission(context)
        _snapshot.value = cur.copy(
            connectionState = ConnectionState.CONNECTED,
            device = summary,
            activeCodec = null,
            deviceSupportedCodecs = emptyList(),
            spatializerStatus = audioFxManager?.querySpatializerStatus() ?: cur.spatializerStatus,
            audioFxEngineName = audioFxManager?.activeEngineName?.value ?: cur.audioFxEngineName,
            hasDumpPermission = updatedDump,
            hasRecordAudioPermission = updatedRec,
            hasUsageStatsPermission = updatedUsage,
            lastError = CodecError.NEED_BLUETOOTH_PRIVILEGED,
            lastUpdatedAtMs = System.currentTimeMillis()
        )
        if (!privilegedErrorReported) {
            privilegedErrorReported = true
            _pendingCdmAssociation.tryEmit(device)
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
            IntentFilter().apply {
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction("android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED")
                addAction("android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED")
            },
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
        audioFlingerProbeJob?.cancel()
        if (receiversRegistered) {
            runCatching { context.unregisterReceiver(bluetoothStateReceiver) }
            runCatching { context.unregisterReceiver(a2dpConnectionReceiver) }
            runCatching { context.unregisterReceiver(mediaAndBatteryReceiver) }
            runCatching { context.unregisterReceiver(hfpAndLeAudioReceiver) }
            receiversRegistered = false
        }
        bluetoothAdapter?.let { closeAllProfileProxies(it) }
        proxyRequested = false
        a2dpBindingInFlight = false
    }
}

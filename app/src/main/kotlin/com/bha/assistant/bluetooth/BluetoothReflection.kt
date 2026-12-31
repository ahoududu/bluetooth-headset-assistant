package com.bha.assistant.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothProfile
import android.os.Build
import com.bha.assistant.data.model.LeAudioDetailInfo
import com.bha.assistant.data.model.TriBatteryInfo
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 封装对 Android A2DP 编解码器及蓝牙设备电量隐藏/系统 API 的反射调用。
 * 对所有核心方法缓存 Method 句柄，并提供 getMethod -> getDeclaredMethod 双路回退。
 */
object BluetoothReflection {

    private val methodCache = ConcurrentHashMap<String, Method>()

    private fun resolveMethod(
        cls: Class<*>,
        name: String,
        vararg paramTypes: Class<*>
    ): Method {
        val key = "${cls.name}#$name(${paramTypes.joinToString(",") { it.name }})"
        methodCache[key]?.let { return it }
        val method = try {
            cls.getMethod(name, *paramTypes)
        } catch (_: NoSuchMethodException) {
            cls.getDeclaredMethod(name, *paramTypes).apply { isAccessible = true }
        } catch (_: NoSuchMethodError) {
            cls.getDeclaredMethod(name, *paramTypes).apply { isAccessible = true }
        }
        methodCache[key] = method
        return method
    }

    /**
     * 获取当前系统路由真正的 A2DP 活跃设备（通过反射兼容 API 33+ BluetoothAdapter.getActiveDevices 与旧版 A2DP.getActiveDevice）。
     */
    @SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "NewApi")
    fun getActiveA2dpDevice(adapter: BluetoothAdapter?, a2dp: BluetoothA2dp?): BluetoothDevice? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && adapter != null) {
            val activeList = runCatching {
                val method = resolveMethod(adapter.javaClass, "getActiveDevices", Int::class.javaPrimitiveType!!)
                method.invoke(adapter, BluetoothProfile.A2DP) as? List<*>
            }.getOrNull()
            if (activeList != null) {
                return activeList.filterIsInstance<BluetoothDevice>().firstOrNull()
            }
        }
        if (a2dp != null) {
            return runCatching {
                val method = resolveMethod(a2dp.javaClass, "getActiveDevice")
                method.invoke(a2dp) as? BluetoothDevice
            }.getOrNull()
        }
        return null
    }

    @SuppressLint("DiscouragedPrivateApi", "NewApi")
    fun getCodecStatus(a2dp: BluetoothA2dp?, device: BluetoothDevice?): BluetoothCodecStatus? {
        if (a2dp == null || device == null) return null
        val method = resolveMethod(a2dp.javaClass, "getCodecStatus", BluetoothDevice::class.java)
        return method.invoke(a2dp, device) as? BluetoothCodecStatus
    }

    /**
     * 兼容提取可选编解码器列表：
     * Android 13 (API 33)+ 直接调用返回 List<BluetoothCodecConfig> 的公开 API；
     * Android 10–12 (API 29–32) 返回的是 BluetoothCodecConfig[] 数组，直接调用会触发 NoSuchMethodError，须经反射兼容转换为 List。
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "NewApi")
    fun getCodecsSelectableCapabilities(status: BluetoothCodecStatus): List<BluetoothCodecConfig> =
        extractCodecConfigList(status, "getCodecsSelectableCapabilities") {
            status.codecsSelectableCapabilities
        }

    /**
     * 兼容提取本机支持编解码器列表（Android 10–12 返回数组，Android 13+ 返回 List）。
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "NewApi")
    fun getCodecsLocalCapabilities(status: BluetoothCodecStatus): List<BluetoothCodecConfig> =
        extractCodecConfigList(status, "getCodecsLocalCapabilities") {
            status.codecsLocalCapabilities
        }

    private inline fun extractCodecConfigList(
        status: BluetoothCodecStatus,
        methodName: String,
        modernCall: () -> List<BluetoothCodecConfig>
    ): List<BluetoothCodecConfig> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return modernCall()
        }
        val raw = resolveMethod(status.javaClass, methodName).invoke(status) ?: return emptyList()
        return when (raw) {
            is List<*> -> raw.filterIsInstance<BluetoothCodecConfig>()
            is Array<*> -> raw.filterIsInstance<BluetoothCodecConfig>()
            else -> emptyList()
        }
    }

    @SuppressLint("DiscouragedPrivateApi", "NewApi")
    fun setCodecConfigPreference(
        a2dp: BluetoothA2dp?,
        device: BluetoothDevice?,
        config: BluetoothCodecConfig
    ) {
        if (a2dp == null || device == null) return
        val method = resolveMethod(
            a2dp.javaClass,
            "setCodecConfigPreference",
            BluetoothDevice::class.java,
            BluetoothCodecConfig::class.java
        )
        method.invoke(a2dp, device, config)
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    fun getBatteryLevel(device: BluetoothDevice?): Int {
        if (device == null) return -1
        return runCatching {
            val method = resolveMethod(device.javaClass, "getBatteryLevel")
            (method.invoke(device) as? Int) ?: -1
        }.getOrDefault(-1)
    }

    /**
     * 读取 TWS 耳机三电量（左耳 / 右耳 / 充电仓 / 主电量）：
     * 通过 Android 10+ 隐藏/伴侣元数据接口 BluetoothDevice.getMetadata(18..21) 读取，固件未上报则优雅回退为 null。
     */
    @SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi")
    fun getTriBatteryInfo(device: BluetoothDevice?): TriBatteryInfo {
        if (device == null) return TriBatteryInfo()
        val mainRaw = getBatteryLevel(device).takeIf { it in 0..100 }
        fun readMetaPercent(metaKey: Int): Int? = runCatching {
            val m = resolveMethod(device.javaClass, "getMetadata", Int::class.javaPrimitiveType!!)
            val bytes = m.invoke(device, metaKey) as? ByteArray ?: return null
            val txt = bytes.toString(Charsets.UTF_8).trim('\u0000', ' ')
            txt.toIntOrNull()?.takeIf { it in 0..100 }
        }.getOrNull()

        val metaMain = readMetaPercent(18) // METADATA_MAIN_BATTERY
        val left = readMetaPercent(19)     // METADATA_UNTETHERED_LEFT_BATTERY
        val right = readMetaPercent(20)    // METADATA_UNTETHERED_RIGHT_BATTERY
        val box = readMetaPercent(21)      // METADATA_UNTETHERED_CASE_BATTERY
        return TriBatteryInfo(
            leftPercent = left,
            rightPercent = right,
            casePercent = box,
            mainPercent = metaMain ?: mainRaw
        )
    }

    /**
     * Android 13+ 通过反射读取 BluetoothLeAudioCodecStatus 与 LC3 帧间隔/每帧字节数/声道细节。
     */
    @SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "NewApi")
    fun getLeAudioCodecDetail(proxy: BluetoothLeAudio?, device: BluetoothDevice?): LeAudioDetailInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || proxy == null || device == null) return null
        return runCatching {
            val groupIdMethod = resolveMethod(proxy.javaClass, "getGroupId", BluetoothDevice::class.java)
            val groupId = (groupIdMethod.invoke(proxy, device) as? Int) ?: return null
            if (groupId < 0) return null
            val statusMethod = resolveMethod(proxy.javaClass, "getCodecStatus", Int::class.javaPrimitiveType!!)
            val status = statusMethod.invoke(proxy, groupId) ?: return null
            val outCfg = resolveMethod(status.javaClass, "getOutputCodecConfig").invoke(status) ?: return null
            val cfgCls = outCfg.javaClass
            val codecType = (resolveMethod(cfgCls, "getCodecType").invoke(outCfg) as? Int) ?: 0
            val srFlag = (resolveMethod(cfgCls, "getSampleRate").invoke(outCfg) as? Int) ?: 0
            val bpsFlag = (resolveMethod(cfgCls, "getBitsPerSample").invoke(outCfg) as? Int) ?: 0
            val chFlag = (resolveMethod(cfgCls, "getChannelCount").invoke(outCfg) as? Int) ?: 0
            val fdFlag = (resolveMethod(cfgCls, "getFrameDuration").invoke(outCfg) as? Int) ?: 0
            val octets = (resolveMethod(cfgCls, "getOctetsPerFrame").invoke(outCfg) as? Int) ?: 0

            val srHz = when (srFlag) {
                0x01 -> 8000
                0x02 -> 16000
                0x04 -> 24000
                0x08 -> 32000
                0x10 -> 44100
                0x20 -> 48000
                else -> 0
            }
            val bits = when (bpsFlag) {
                0x01 -> 16
                0x02 -> 24
                0x04 -> 32
                else -> 0
            }
            val chCount = Integer.bitCount(chFlag).coerceAtLeast(if (chFlag > 0) 1 else 0)
            val (fdLabel, frameMs) = when (fdFlag) {
                0x01 -> "7.5 ms" to 7.5
                0x02 -> "10 ms" to 10.0
                else -> "" to 0.0
            }
            val bitrateKbps = if (octets > 0 && frameMs > 0.0) {
                ((octets * 8.0) / frameMs).toInt() * chCount.coerceAtLeast(1)
            } else 0
            LeAudioDetailInfo(
                codecName = if (codecType == 0) "LC3" else "LE Audio #$codecType",
                sampleRateHz = srHz,
                bitsPerSample = bits,
                frameDurationLabel = fdLabel,
                octetsPerFrame = octets,
                bitrateKbps = bitrateKbps,
                channelCount = chCount
            )
        }.getOrNull()
    }

    /**
     * 通过隐藏 API BluetoothDevice.isConnected() 兜底判断设备是否处于蓝牙连接态。
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    fun isDeviceConnected(device: BluetoothDevice?): Boolean {
        if (device == null) return false
        return runCatching {
            val method = resolveMethod(device.javaClass, "isConnected")
            (method.invoke(device) as? Boolean) ?: false
        }.getOrDefault(false)
    }

    /**
     * 读取 BluetoothCodecConfig 中的编解码器类型编号（兼容 Android 15 废弃标记）。
     */
    @SuppressLint("NewApi")
    @Suppress("DEPRECATION")
    fun getCodecType(config: BluetoothCodecConfig): Int = config.codecType

    /**
     * 构造 BluetoothCodecConfig：
     * - Android 13 (API 33)+ 使用公开 BluetoothCodecConfig.Builder；
     * - Android 10–12 (API 29–32) 通过反射 Builder 或 9 参数构造器兼容。
     */
    @SuppressLint("NewApi", "PrivateApi", "WrongConstant")
    fun buildCodecConfig(
        codecType: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        channelMode: Int,
        codecSpecific1: Long,
        codecSpecific2: Long = 0L,
        codecPriority: Int = CodecConstants.CODEC_PRIORITY_HIGHEST
    ): BluetoothCodecConfig {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            return BluetoothCodecConfig.Builder()
                .setCodecType(codecType)
                .setCodecPriority(codecPriority)
                .setSampleRate(sampleRate)
                .setBitsPerSample(bitsPerSample)
                .setChannelMode(channelMode)
                .setCodecSpecific1(codecSpecific1)
                .setCodecSpecific2(codecSpecific2)
                .build()
        }

        // API 29..32 兼容路径：优先反射 Builder，失败后反射 9 参构造方法
        return runCatching {
            val builderCls = Class.forName("android.bluetooth.BluetoothCodecConfig\$Builder")
            val builder = builderCls.getDeclaredConstructor().newInstance()
            builderCls.getMethod("setCodecType", Int::class.javaPrimitiveType).invoke(builder, codecType)
            builderCls.getMethod("setCodecPriority", Int::class.javaPrimitiveType).invoke(builder, codecPriority)
            builderCls.getMethod("setSampleRate", Int::class.javaPrimitiveType).invoke(builder, sampleRate)
            builderCls.getMethod("setBitsPerSample", Int::class.javaPrimitiveType).invoke(builder, bitsPerSample)
            builderCls.getMethod("setChannelMode", Int::class.javaPrimitiveType).invoke(builder, channelMode)
            builderCls.getMethod("setCodecSpecific1", Long::class.javaPrimitiveType).invoke(builder, codecSpecific1)
            builderCls.getMethod("setCodecSpecific2", Long::class.javaPrimitiveType).invoke(builder, codecSpecific2)
            builderCls.getMethod("build").invoke(builder) as BluetoothCodecConfig
        }.getOrElse {
            val ctor = BluetoothCodecConfig::class.java.getDeclaredConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType
            )
            ctor.isAccessible = true
            ctor.newInstance(
                codecType,
                codecPriority,
                sampleRate,
                bitsPerSample,
                channelMode,
                codecSpecific1,
                codecSpecific2,
                0L,
                0L
            )
        }
    }
}

package com.bha.assistant.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.os.Build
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

package com.bha.assistant.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.os.Build

/**
 * 封装对 Android A2DP 编解码器及蓝牙设备电量隐藏/系统 API 的反射调用。
 * 对所有核心方法提供 getMethod -> getDeclaredMethod 双路回退。
 */
object BluetoothReflection {

    @SuppressLint("DiscouragedPrivateApi", "NewApi")
    fun getCodecStatus(a2dp: BluetoothA2dp?, device: BluetoothDevice?): BluetoothCodecStatus? {
        if (a2dp == null || device == null) return null
        return try {
            val method = a2dp.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java)
            method.invoke(a2dp, device) as? BluetoothCodecStatus
        } catch (_: NoSuchMethodException) {
            invokeDeclaredGetCodecStatus(a2dp, device)
        } catch (_: NoSuchMethodError) {
            invokeDeclaredGetCodecStatus(a2dp, device)
        }
    }

    @SuppressLint("DiscouragedPrivateApi", "NewApi")
    private fun invokeDeclaredGetCodecStatus(
        a2dp: BluetoothA2dp,
        device: BluetoothDevice
    ): BluetoothCodecStatus? {
        val method = a2dp.javaClass.getDeclaredMethod("getCodecStatus", BluetoothDevice::class.java)
        method.isAccessible = true
        return method.invoke(a2dp, device) as? BluetoothCodecStatus
    }

    @SuppressLint("DiscouragedPrivateApi", "NewApi")
    fun setCodecConfigPreference(
        a2dp: BluetoothA2dp?,
        device: BluetoothDevice?,
        config: BluetoothCodecConfig
    ) {
        if (a2dp == null || device == null) return
        try {
            val method = a2dp.javaClass.getMethod(
                "setCodecConfigPreference",
                BluetoothDevice::class.java,
                BluetoothCodecConfig::class.java
            )
            method.invoke(a2dp, device, config)
        } catch (_: NoSuchMethodException) {
            invokeDeclaredSetCodecConfig(a2dp, device, config)
        } catch (_: NoSuchMethodError) {
            invokeDeclaredSetCodecConfig(a2dp, device, config)
        }
    }

    @SuppressLint("DiscouragedPrivateApi", "NewApi")
    private fun invokeDeclaredSetCodecConfig(
        a2dp: BluetoothA2dp,
        device: BluetoothDevice,
        config: BluetoothCodecConfig
    ) {
        val method = a2dp.javaClass.getDeclaredMethod(
            "setCodecConfigPreference",
            BluetoothDevice::class.java,
            BluetoothCodecConfig::class.java
        )
        method.isAccessible = true
        method.invoke(a2dp, device, config)
    }

    fun getBatteryLevel(device: BluetoothDevice?): Int {
        if (device == null) return -1
        return runCatching {
            val method = device.javaClass.getMethod("getBatteryLevel")
            (method.invoke(device) as? Int) ?: -1
        }.getOrElse {
            runCatching {
                val method = device.javaClass.getDeclaredMethod("getBatteryLevel")
                method.isAccessible = true
                (method.invoke(device) as? Int) ?: -1
            }.getOrDefault(-1)
        }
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

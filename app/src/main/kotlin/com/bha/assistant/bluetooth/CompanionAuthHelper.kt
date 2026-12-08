package com.bha.assistant.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Android 13/14+ CompanionDeviceManager (CDM) 伴侣设备关联助手。
 * 通过关联目标蓝牙耳机 MAC 地址，免 Root 获得对蓝牙编码配置的读写授权。
 */
class CompanionAuthHelper(private val context: Context) {

    private val companionManager: CompanionDeviceManager? =
        context.getSystemService(CompanionDeviceManager::class.java)

    /**
     * 检查是否具备 CDM 服务。
     */
    fun isSupported(): Boolean = companionManager != null

    /**
     * 返回所有已关联设备的 MAC（小写）。
     */
    fun getAssociatedMacs(): Set<String> {
        val manager = companionManager ?: return emptySet()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                manager.myAssociations
                    .mapNotNull { it.deviceMacAddress?.toString()?.lowercase(Locale.ROOT) }
                    .toSet()
            }.getOrDefault(emptySet())
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                manager.associations
                    .map { it.lowercase(Locale.ROOT) }
                    .toSet()
            }.getOrDefault(emptySet())
        }
    }

    /**
     * 判断指定蓝牙设备是否已经与本应用完成 CDM 关联。
     */
    fun isDeviceAssociated(device: BluetoothDevice?): Boolean {
        if (device == null) return false
        val mac = device.address?.lowercase(Locale.ROOT) ?: return false
        return getAssociatedMacs().contains(mac)
    }

    /**
     * 针对特定蓝牙设备发起伴侣设备关联请求，并在收到 IntentSender 或自动关联回调时通知上层。
     */
    @SuppressLint("MissingPermission")
    fun requestAssociation(
        device: BluetoothDevice,
        launcher: ActivityResultLauncher<IntentSenderRequest>,
        onAutoAssociated: (BluetoothDevice?) -> Unit = {},
        onError: (String) -> Unit
    ) {
        val manager = companionManager
        if (manager == null) {
            onError("当前系统未安装 CompanionDeviceManager 服务")
            return
        }

        val addr = device.address
        if (addr.isNullOrBlank() || !BluetoothAdapter.checkBluetoothAddress(addr)) {
            onError("蓝牙设备 MAC 地址无效，无法发起伴侣设备授权")
            return
        }

        runCatching {
            val filter = BluetoothDeviceFilter.Builder()
                .setAddress(addr)
                .build()

            val request = AssociationRequest.Builder()
                .addDeviceFilter(filter)
                .setSingleDevice(true)
                .build()

            val callback = object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) {
                    runCatching {
                        launcher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }.onFailure { err ->
                        onError(err.localizedMessage ?: "无法拉起伴侣设备授权弹窗")
                    }
                }

                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    val linked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        associationInfo.associatedDevice?.bluetoothDevice ?: device
                    } else {
                        device
                    }
                    onAutoAssociated(linked)
                }

                @Deprecated("Deprecated in Java")
                override fun onDeviceFound(chooserLauncher: IntentSender) {
                    onAssociationPending(chooserLauncher)
                }

                override fun onFailure(error: CharSequence?) {
                    onError(error?.toString() ?: "伴侣设备关联请求失败")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.associate(request, ContextCompat.getMainExecutor(context), callback)
            } else {
                manager.associate(request, callback, Handler(Looper.getMainLooper()))
            }
        }.onFailure { err ->
            onError(err.localizedMessage ?: "发起伴侣设备关联失败")
        }
    }

    /**
     * 解析伴侣设备弹窗返回的 Intent，取出对应的 BluetoothDevice，并在未配对时发起 createBond。
     */
    @SuppressLint("MissingPermission")
    fun handleAssociationResult(data: Intent?, hasBluetoothPermission: Boolean): BluetoothDevice? {
        if (data == null) return null
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val info = data.getParcelableExtra(
                CompanionDeviceManager.EXTRA_ASSOCIATION,
                AssociationInfo::class.java
            )
            @Suppress("DEPRECATION")
            info?.associatedDevice?.bluetoothDevice
                ?: data.getParcelableExtra(
                    CompanionDeviceManager.EXTRA_DEVICE,
                    BluetoothDevice::class.java
                )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            data.getParcelableExtra(
                CompanionDeviceManager.EXTRA_DEVICE,
                BluetoothDevice::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            data.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE)
        }

        if (device != null && hasBluetoothPermission && device.bondState == BluetoothDevice.BOND_NONE) {
            runCatching { device.createBond() }
        }
        return device
    }
}

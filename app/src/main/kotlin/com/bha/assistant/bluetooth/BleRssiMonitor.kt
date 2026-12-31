package com.bha.assistant.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothProfile
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 通过轻量级 BluetoothGatt.readRemoteRssi() 读取双模 TWS / LE Audio 设备的真实连接信号强度（dBm）。
 * 对于仅支持经典 BR/EDR 不开放 GATT 通道的耳机，将在超时或拒绝连接后安全关闭 GATT 并返回 null。
 */
object BleRssiMonitor {

    fun classifySignalDbm(rssiDbm: Int): String = when {
        rssiDbm >= -58 -> "极佳（$rssiDbm dBm · 适合 990k Hi-Res）"
        rssiDbm >= -70 -> "良好（$rssiDbm dBm）"
        rssiDbm >= -80 -> "较弱（$rssiDbm dBm · 建议留意穿墙距离）"
        else -> "微弱易卡顿（$rssiDbm dBm · 建议切稳连档）"
    }

    @SuppressLint("MissingPermission")
    suspend fun readRemoteRssiDbm(context: Context, device: BluetoothDevice): Int? {
        val deferred = CompletableDeferred<Int?>()
        var gattRef: BluetoothGatt? = null

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    val ok = runCatching { gatt.readRemoteRssi() }.getOrDefault(false)
                    if (!ok && !deferred.isCompleted) deferred.complete(null)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!deferred.isCompleted) deferred.complete(null)
                }
            }

            override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
                if (!deferred.isCompleted) {
                    deferred.complete(if (status == BluetoothGatt.GATT_SUCCESS) rssi else null)
                }
            }
        }

        return try {
            gattRef = runCatching {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_AUTO)
            }.getOrNull() ?: return null
            withTimeoutOrNull(4_500L) { deferred.await() }
        } finally {
            runCatching { gattRef?.disconnect() }
            runCatching { gattRef?.close() }
        }
    }
}

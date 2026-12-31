package com.bha.assistant.bluetooth

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import com.bha.assistant.data.model.AuracastStatusInfo
import com.bha.assistant.data.model.TriBatteryInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 蓝牙 TWS BLE 厂商广播扩展电量解析与 Android 14/15+ LE Audio Broadcast (Auracast) 状态探测：
 * - 兼容 Apple Continuity Proximity Pairing (Company ID 0x004C, Type 0x07) 与 Google Fast Pair (0xFE2C) 公开电池帧；
 * - 仅用于从空口标准/公开广播帧补充识别 L / R / Case 三电量，无需 Root 或配对私有 SDK。
 */
object BleAdvertisementBatteryParser {

    const val APPLE_COMPANY_ID = 0x004C
    const val FAST_PAIR_SERVICE_UUID_SHORT = "0000fe2c"

    /**
     * 解析 Apple Proximity Pairing (0x004C, Type 0x07) 广播字节：
     * Byte 0: Type (0x07), Byte 1: Length (>= 0x19), Byte 5: Flip/Side bit,
     * Byte 6: Left (low nibble * 10, 0..10, 0xF=unknown) | Right (high nibble * 10, 0..10, 0xF=unknown),
     * Byte 7: Case (low nibble * 10, 0..10, 0xF=unknown) & charging flags (bit 4..6).
     */
    fun parseAppleContinuityBattery(data: ByteArray): TriBatteryInfo? {
        if (data.size < 8) return null
        if ((data[0].toInt() and 0xFF) != 0x07) return null
        val len = data[1].toInt() and 0xFF
        if (len < 9) return null

        val flags = data[5].toInt() and 0xFF
        val flipped = (flags and 0x20) == 0
        val b6 = data[6].toInt() and 0xFF
        val b7 = data[7].toInt() and 0xFF

        val rawA = b6 and 0x0F
        val rawB = (b6 ushr 4) and 0x0F
        val rawCase = b7 and 0x0F

        val aPct = if (rawA in 0..10) rawA * 10 else null
        val bPct = if (rawB in 0..10) rawB * 10 else null
        val casePct = if (rawCase in 0..10) rawCase * 10 else null

        val left = if (flipped) bPct else aPct
        val right = if (flipped) aPct else bPct
        val tri = TriBatteryInfo(leftPercent = left, rightPercent = right, casePercent = casePct)
        return if (tri.hasTriDetail) tri else null
    }

    /**
     * 解析 Google Fast Pair (Service UUID 0xFE2C) 扩展账户/电量数据中的三电量段（L/R/Case）。
     * Fast Pair battery notification tag: upper nibble = 0x3 (show UI) or 0x4 (hide UI), low nibble = 3 bytes battery values (0..100 or 0x7F unknown).
     */
    fun parseFastPairBattery(serviceData: ByteArray): TriBatteryInfo? {
        if (serviceData.size < 4) return null
        var idx = 0
        // 跳过 0x00 account key filter 等 TLV 块查找电池字段
        while (idx < serviceData.size) {
            val header = serviceData[idx].toInt() and 0xFF
            val type = header and 0x0F
            val length = (header ushr 4) and 0x0F
            if (length == 0) {
                idx++
                continue
            }
            if ((type == 0x3 || type == 0x4) && length >= 3 && idx + 3 < serviceData.size) {
                val bL = serviceData[idx + 1].toInt() and 0x7F
                val bR = serviceData[idx + 2].toInt() and 0x7F
                val bC = serviceData[idx + 3].toInt() and 0x7F
                val left = if (bL in 0..100) bL else null
                val right = if (bR in 0..100) bR else null
                val caseP = if (bC in 0..100) bC else null
                val tri = TriBatteryInfo(leftPercent = left, rightPercent = right, casePercent = caseP)
                if (tri.hasTriDetail) return tri
            }
            idx += 1 + length
        }
        return null
    }

    fun parseFromScanResult(result: ScanResult): TriBatteryInfo? {
        val record = result.scanRecord ?: return null
        record.getManufacturerSpecificData(APPLE_COMPANY_ID)?.let { appleBytes ->
            parseAppleContinuityBattery(appleBytes)?.let { return it }
        }
        record.serviceData?.forEach { (uuid, bytes) ->
            if (uuid.uuid.toString().lowercase().startsWith(FAST_PAIR_SERVICE_UUID_SHORT) && bytes != null) {
                parseFastPairBattery(bytes)?.let { return it }
            }
        }
        return null
    }

    @Suppress("MissingPermission")
    suspend fun scanNearbyForTriBattery(
        context: Context,
        adapter: BluetoothAdapter?,
        targetMac: String,
        timeoutMs: Long = 2200L
    ): TriBatteryInfo? = withContext(Dispatchers.IO) {
        if (!com.bha.assistant.util.PermissionHelper.hasBluetoothScanPermission(context)) {
            return@withContext null
        }
        val scanner: BluetoothLeScanner = adapter?.bluetoothLeScanner ?: return@withContext null
        val done = CompletableDeferred<TriBatteryInfo?>()
        val normMac = targetMac.trim().uppercase()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val parsed = parseFromScanResult(result) ?: return
                val matchMac = result.device?.address?.uppercase() == normMac
                if (matchMac && !done.isCompleted) {
                    done.complete(parsed)
                }
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        runCatching {
            scanner.startScan(null, settings, cb)
            withTimeoutOrNull(timeoutMs) { done.await() }
        }.getOrNull().also {
            runCatching { scanner.stopScan(cb) }
        }
    }

    /**
     * 安全反射探测 Android 13/14/15+ LE Audio Broadcast (Auracast) 硬件与广播支持能力。
     */
    fun probeAuracastStatus(adapter: BluetoothAdapter?): AuracastStatusInfo {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || adapter == null || !adapter.isEnabled) {
            return AuracastStatusInfo(
                isHardwareSupported = false,
                activeBroadcastCount = 0,
                summary = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    "需 Android 13+ 系统支持 LE Audio Auracast"
                } else {
                    "蓝牙未开启"
                }
            )
        }
        val supportedCode = runCatching {
            val m = BluetoothAdapter::class.java.getMethod("isLeAudioBroadcastSourceSupported")
            m.invoke(adapter) as? Int ?: -1
        }.getOrDefault(-1)
        val assistantSupportedCode = runCatching {
            val m = BluetoothAdapter::class.java.getMethod("isLeAudioBroadcastAssistantSupported")
            m.invoke(adapter) as? Int ?: -1
        }.getOrDefault(-1)

        // BluetoothStatusCodes.FEATURE_SUPPORTED == 10
        val srcOk = supportedCode == 10
        val astOk = assistantSupportedCode == 10
        val summary = when {
            srcOk && astOk -> "本机支持 Auracast 发射 + 接收助理"
            srcOk -> "本机支持 Auracast 广播发射"
            astOk -> "本机支持 Auracast 广播接收助理"
            supportedCode >= 0 || assistantSupportedCode >= 0 -> "当前手机硬件/ROM 未启用 Auracast 广播"
            else -> "系统隐藏接口不可见或不支持 Auracast"
        }
        return AuracastStatusInfo(
            isHardwareSupported = srcOk || astOk,
            activeBroadcastCount = 0,
            summary = summary
        )
    }
}

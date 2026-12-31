package com.bha.assistant.service

import com.bha.assistant.data.model.ActiveCodecInfo
import com.bha.assistant.data.model.DailyHearingDoseRecord
import com.bha.assistant.data.model.DeviceQualityHistory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 听力健康累计剂量 (NIOSH 85dB 8 小时基准) 与分设备 30 天连接质量统计追踪工具。
 */
object HearingDoseAndProfileTracker {

    /**
     * 依据当前媒体音量百分比推算贴近真实的耳道估算声压级（dB SPL，范围约 52~102dB）。
     */
    fun estimateEarSplDb(volumePercent: Int): Float {
        val v = volumePercent.coerceIn(0, 100)
        return 52f + (v / 100f) * 50f
    }

    fun currentDateKey(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(nowMs))

    /**
     * 累计 elapsedSeconds 秒在高/中/安全音量下的暴露百分比（NIOSH 标准：85dB 每日限 480 分钟 = 100%，每高 3dB 限值减半）。
     */
    fun accumulateHearingDose(
        existing: DailyHearingDoseRecord?,
        volumePercent: Int,
        elapsedSeconds: Float,
        nowMs: Long = System.currentTimeMillis()
    ): DailyHearingDoseRecord {
        val dateKey = currentDateKey(nowMs)
        val base = if (existing?.dateKey == dateKey) existing else DailyHearingDoseRecord(dateKey = dateKey)
        if (elapsedSeconds <= 0f) return base

        val spl = estimateEarSplDb(volumePercent)
        val elapsedMinutes = elapsedSeconds / 60f
        val doseDeltaPercent = if (spl < 78f) {
            0f
        } else {
            val allowedMinutes = 480.0 * 2.0.pow((85.0 - spl.toDouble()) / 3.0)
            ((elapsedMinutes.toDouble() / allowedMinutes.coerceAtLeast(1.0)) * 100.0).toFloat()
        }

        val addSafe = if (spl < 80f) elapsedMinutes else 0f
        val addElev = if (spl in 80f..87.9f) elapsedMinutes else 0f
        val addHigh = if (spl >= 88f) elapsedMinutes else 0f

        return base.copy(
            safeMinutes = base.safeMinutes + addSafe,
            elevatedMinutes = base.elevatedMinutes + addElev,
            highMinutes = base.highMinutes + addHigh,
            cumulativeDosePercent = (base.cumulativeDosePercent + doseDeltaPercent).coerceIn(0f, 999f),
            peakEstimatedDb = maxOf(base.peakEstimatedDb, spl)
        )
    }

    /**
     * 更新分耳机的近 30 天连接质量历史（累加连接时长、RSSI 最小/均值、意外降档次数与常用采样率）。
     */
    fun recordDeviceQualitySample(
        existingList: List<DeviceQualityHistory>,
        mac: String,
        deviceName: String,
        activeCodec: ActiveCodecInfo?,
        rssiDbm: Int?,
        downgradeCountDelta: Int = 0,
        addConnectedMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ): List<DeviceQualityHistory> {
        val normMac = mac.trim().uppercase(Locale.ROOT)
        if (normMac.isBlank()) return existingList

        val cutoff30Days = nowMs - 30L * 24L * 3600L * 1000L
        val filtered = existingList.filter { it.lastConnectedAtMs <= 0L || it.lastConnectedAtMs >= cutoff30Days }
            .toMutableList()

        val idx = filtered.indexOfFirst { it.mac.uppercase(Locale.ROOT) == normMac }
        val prev = if (idx >= 0) filtered[idx] else DeviceQualityHistory(mac = normMac, deviceName = deviceName)

        val newMinRssi = when {
            rssiDbm == null -> prev.minRssiDbm
            prev.minRssiDbm == null -> rssiDbm
            else -> minOf(prev.minRssiDbm, rssiDbm)
        }
        val (newRssiCount, newAvgRssi) = if (rssiDbm != null) {
            val prevCount = prev.rssiSamplesCount.coerceAtLeast(0)
            val prevAvg = prev.avgRssiDbm ?: rssiDbm.toFloat()
            val nextCount = prevCount + 1
            nextCount to ((prevAvg * prevCount + rssiDbm) / nextCount)
        } else {
            prev.rssiSamplesCount to prev.avgRssiDbm
        }

        val sr = activeCodec?.sampleRate?.takeIf { it > 0 } ?: prev.avgSampleRateHz
        val nextAvgSr = if (activeCodec != null && prev.totalConnectedMinutes > 0) {
            ((prev.avgSampleRateHz * 3L + sr) / 4L).toInt()
        } else {
            sr
        }

        val updated = prev.copy(
            mac = normMac,
            deviceName = deviceName.ifBlank { prev.deviceName },
            totalConnectedMinutes = (prev.totalConnectedMinutes + addConnectedMinutes).coerceAtLeast(0),
            lastCodecName = activeCodec?.codecName ?: prev.lastCodecName,
            avgSampleRateHz = nextAvgSr,
            minRssiDbm = newMinRssi,
            rssiSamplesCount = newRssiCount,
            avgRssiDbm = newAvgRssi,
            downgradeCount = (prev.downgradeCount + downgradeCountDelta).coerceAtLeast(0),
            lastConnectedAtMs = nowMs
        )
        if (idx >= 0) {
            filtered[idx] = updated
        } else {
            filtered.add(0, updated)
        }
        return filtered.sortedByDescending { it.lastConnectedAtMs }.take(24)
    }
}

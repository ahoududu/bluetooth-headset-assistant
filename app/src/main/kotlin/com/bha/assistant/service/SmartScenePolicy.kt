package com.bha.assistant.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.Calendar

/**
 * 场景级智能联动策略（纯函数核心 + 网络/时段探测器）：
 * - Wi-Fi 环境自动切 Hi-Res 音质，离开 Wi-Fi（外出移动网络）切至抗干扰稳连；
 * - 夜间时段（23:00–07:00）自动进入「深夜柔听 EQ + 夜间压限」模式；退出时段时恢复原有调音。
 */
object SmartScenePolicy {

    enum class ContextAction {
        NONE,
        SWITCH_WIFI_HIRES,
        SWITCH_OUTDOOR_STABLE
    }

    fun isNightHour(hourOfDay: Int): Boolean {
        val h = hourOfDay.coerceIn(0, 23)
        return h >= 23 || h < 7
    }

    fun currentHourOfDay(): Int =
        Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    fun isWifiActive(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    fun evaluateWifiTransition(
        wifiSwitchEnabled: Boolean,
        isConnectedBluetooth: Boolean,
        isWifiNow: Boolean,
        lastAppliedWifiState: Boolean?
    ): ContextAction {
        if (!wifiSwitchEnabled || !isConnectedBluetooth) return ContextAction.NONE
        if (lastAppliedWifiState == isWifiNow) return ContextAction.NONE
        return if (isWifiNow) ContextAction.SWITCH_WIFI_HIRES else ContextAction.SWITCH_OUTDOOR_STABLE
    }
}

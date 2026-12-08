package com.bha.assistant.util

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * 可选按应用切换编码的前台应用检测与可启动应用列表工具。
 */
object AppUsageMonitor {

    fun queryForegroundPackage(context: Context, lookbackMs: Long = 10_000L): String? {
        if (!PermissionHelper.hasUsageStatsPermission(context)) return null
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return null
        return runCatching {
            val now = System.currentTimeMillis()
            fun scanEvents(windowMs: Long): String? {
                val events = usm.queryEvents(now - windowMs, now)
                val event = UsageEvents.Event()
                var latestPkg: String? = null
                var latestTime = 0L
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    val isForegroundEvent =
                        event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                            @Suppress("DEPRECATION")
                            (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                    if (isForegroundEvent && event.timeStamp >= latestTime && !event.packageName.isNullOrBlank()) {
                        latestTime = event.timeStamp
                        latestPkg = event.packageName
                    }
                }
                return latestPkg
            }
            // 短窗口无切换事件时扩大回溯并用 UsageStats 兜底，避免长驻同一应用超过 10s 后丢失前景判断
            scanEvents(lookbackMs)
                ?: scanEvents(300_000L)
                ?: usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 300_000L, now)
                    ?.asSequence()
                    ?.filter { !it.packageName.isNullOrBlank() && it.lastTimeUsed > 0L }
                    ?.maxByOrNull { it.lastTimeUsed }
                    ?.packageName
        }.getOrNull()
    }

    fun listLaunchableApps(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolveInfos
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm).toString().ifBlank { pkg }
                pkg to label
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
            .toList()
    }
}

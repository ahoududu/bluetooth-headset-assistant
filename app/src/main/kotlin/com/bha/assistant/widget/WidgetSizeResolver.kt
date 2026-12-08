package com.bha.assistant.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle

enum class SharedWidgetSizeTier {
    MINI,
    BAR,
    STANDARD,
    LARGE
}

/**
 * 统一解析系统小组件宿主给出的真实 dp 宽高，避免窄高尺寸误用多列大布局或大屏留白。
 */
object WidgetSizeResolver {

    fun resolveTier(options: Bundle?, defaultTier: SharedWidgetSizeTier): SharedWidgetSizeTier {
        if (options == null) return defaultTier
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        if (minW <= 0 && minH <= 0) return defaultTier

        return when {
            // 极窄或 2x1/2x2 小方格先保障可读性，避免强行塞入多列按钮
            minW < 180 && minH < 140 -> SharedWidgetSizeTier.MINI
            minW < 180 && minH >= 140 -> SharedWidgetSizeTier.MINI
            minH >= 165 -> SharedWidgetSizeTier.LARGE
            minH < 95 -> SharedWidgetSizeTier.BAR
            else -> SharedWidgetSizeTier.STANDARD
        }
    }
}

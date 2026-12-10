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
        return resolveTierFromDp(minW, minH, defaultTier)
    }

    fun resolveTierFromDp(
        minW: Int,
        minH: Int,
        defaultTier: SharedWidgetSizeTier = SharedWidgetSizeTier.STANDARD
    ): SharedWidgetSizeTier {
        if (minW <= 0 && minH <= 0) return defaultTier

        return when {
            // 极窄或 2x1/2x2 小宽度方格使用紧凑头部布局，避免多列按钮挤出边界
            minW < 200 -> SharedWidgetSizeTier.MINI
            minH < 95 -> SharedWidgetSizeTier.BAR
            minH >= 175 -> SharedWidgetSizeTier.LARGE
            else -> SharedWidgetSizeTier.STANDARD
        }
    }
}

package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState

/**
 * 桌面小组件 2：音频状态与频谱可视化小组件。
 * - 已授 RECORD_AUDIO 且音频播放时：渲染实时频谱柱状 Bitmap；
 * - 未授权限或未播放音频时：优雅降级为静态音频采样率/码率波形卡片或授权引导。
 */
class AudioVisualizerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        updateWidgets(context, appWidgetManager, appWidgetIds, snapshot, null)
    }

    companion object {
        private val STATIC_WAVE_BARS = listOf(
            0.18f, 0.34f, 0.56f, 0.42f, 0.72f, 0.88f, 0.64f, 0.94f,
            0.76f, 0.52f, 0.82f, 0.60f, 0.46f, 0.68f, 0.36f, 0.22f
        )

        fun hasWidgets(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AudioVisualizerWidgetProvider::class.java)
            )
            return ids.isNotEmpty()
        }

        fun updateAll(
            context: Context,
            snapshot: BluetoothAudioSnapshot,
            liveBars: List<Float>? = null
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, AudioVisualizerWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            updateWidgets(context, manager, ids, snapshot, liveBars)
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            snapshot: BluetoothAudioSnapshot,
            liveBars: List<Float>?
        ) {
            val isLive = liveBars != null && liveBars.any { it > 0.04f }
            val barsToDraw = if (isLive) liveBars!! else STATIC_WAVE_BARS
            val bitmap = renderSpectrumBitmap(barsToDraw, isLive = isLive)

            val codec = snapshot.activeCodec
            val title = if (snapshot.connectionState == ConnectionState.CONNECTED) {
                snapshot.device?.name ?: "音频状态与频谱"
            } else {
                "音频状态与频谱"
            }

            val badgeText = when {
                isLive -> "实时频谱"
                !snapshot.hasRecordAudioPermission -> "静态波形"
                snapshot.sourceSampleRateHz != null -> "播放中"
                else -> "待机中"
            }

            val metricsText = if (codec != null) {
                val outSr = CodecTranslator.sampleRateShortName(codec.sampleRate)
                val srcText = when {
                    !snapshot.hasDumpPermission -> "音源需 DUMP"
                    snapshot.sourceSampleRateHz != null -> "音源 ${snapshot.sourceSampleRateHz} Hz"
                    else -> "无有声音频流"
                }
                "${codec.codecName} • $outSr | $srcText"
            } else {
                "等待蓝牙音频设备连接"
            }

            val hintText = when {
                !snapshot.hasRecordAudioPermission -> "未授录音权限（已降级为静态视图，点击首页开启）"
                isLive && codec != null -> CodecTranslator.analyzeSrcMatch(
                    snapshot.sourceSampleRateHz,
                    codec.sampleRate
                ).label
                else -> codec?.bitrateLabel ?: "点击打开蓝牙耳机助手"
            }

            val openIntent = PendingIntent.getActivity(
                context,
                210,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_audio_visualizer)
                views.setTextViewText(R.id.viz_widget_title, title)
                views.setTextViewText(R.id.viz_widget_badge, badgeText)
                views.setTextViewText(R.id.viz_widget_metrics, metricsText)
                views.setTextViewText(R.id.viz_widget_hint, hintText)
                views.setImageViewBitmap(R.id.viz_widget_image, bitmap)
                views.setOnClickPendingIntent(R.id.viz_widget_root, openIntent)
                manager.updateAppWidget(widgetId, views)
            }
        }

        private fun renderSpectrumBitmap(bars: List<Float>, isLive: Boolean): Bitmap {
            val width = 520
            val height = 110
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f,
                height.toFloat(),
                0f,
                0f,
                if (isLive) 0xFF0284C7.toInt() else 0xFF1E4968.toInt(),
                if (isLive) 0xFF2DD4BF.toInt() else 0xFF38BDF8.toInt(),
                Shader.TileMode.CLAMP
            )
            if (!isLive) {
                paint.alpha = 135
            }

            val count = bars.size.coerceAtLeast(1)
            val gap = 10f
            val totalGap = gap * (count - 1)
            val barWidth = ((width - totalGap) / count).coerceAtLeast(6f)
            val rect = RectF()

            for (i in 0 until count) {
                val amplitude = bars[i].coerceIn(0.08f, 1f)
                val barHeight = (height - 10f) * amplitude
                val left = i * (barWidth + gap)
                val top = height - barHeight
                rect.set(left, top, left + barWidth, height.toFloat())
                canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, paint)
            }
            return bitmap
        }
    }
}

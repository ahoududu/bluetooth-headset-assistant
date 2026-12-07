package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.service.CodecAutoSwitchService

/**
 * 桌面小组件 1：展示已连接蓝牙耳机名称、电量、编码与参数，并提供 Hi-Res / 低延迟 / 自动规则 / 刷新快捷按钮。
 */
class HeadsetStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        updateWidgets(context, appWidgetManager, appWidgetIds, snapshot)
    }

    companion object {

        fun updateAll(context: Context, snapshot: BluetoothAudioSnapshot) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, HeadsetStatusWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            updateWidgets(context, manager, ids, snapshot)
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            snapshot: BluetoothAudioSnapshot
        ) {
            for (widgetId in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_headset_status)
                bindSnapshot(views, snapshot)

                val openAppIntent = PendingIntent.getActivity(
                    context,
                    200,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, openAppIntent)

                views.setOnClickPendingIntent(
                    R.id.widget_btn_hires,
                    serviceActionPendingIntent(
                        context,
                        201,
                        CodecAutoSwitchService.ACTION_WIDGET_PRESET_HIRES
                    )
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_low_latency,
                    serviceActionPendingIntent(
                        context,
                        202,
                        CodecAutoSwitchService.ACTION_WIDGET_PRESET_LOW_LATENCY
                    )
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_apply_rule,
                    serviceActionPendingIntent(
                        context,
                        203,
                        CodecAutoSwitchService.ACTION_APPLY_RULE_NOW
                    )
                )
                views.setOnClickPendingIntent(
                    R.id.widget_btn_refresh,
                    serviceActionPendingIntent(
                        context,
                        204,
                        CodecAutoSwitchService.ACTION_WIDGET_REFRESH
                    )
                )

                manager.updateAppWidget(widgetId, views)
            }
        }

        private fun bindSnapshot(views: RemoteViews, snapshot: BluetoothAudioSnapshot) {
            val dev = snapshot.device
            val codec = snapshot.activeCodec
            when (snapshot.connectionState) {
                ConnectionState.CONNECTED -> {
                    views.setTextViewText(R.id.widget_device_name, dev?.name ?: "已连接耳机")
                    val batteryText = if (dev != null && dev.batteryLevel in 0..100) {
                        "电量 ${dev.batteryLevel}%"
                    } else {
                        "已连接"
                    }
                    views.setTextViewText(R.id.widget_battery, batteryText)

                    if (codec != null) {
                        val sr = CodecTranslator.sampleRateShortName(codec.sampleRate)
                        val bits = CodecTranslator.bitsPerSampleName(codec.bitsPerSample)
                        views.setTextViewText(
                            R.id.widget_codec_summary,
                            "${codec.codecName} • $sr • $bits"
                        )
                        val detail = codec.qualityLabel ?: codec.bitrateLabel ?: "蓝牙音频已就绪"
                        views.setTextViewText(R.id.widget_sub_status, detail)
                    } else {
                        views.setTextViewText(R.id.widget_codec_summary, "正在读取编码参数…")
                        views.setTextViewText(R.id.widget_sub_status, "点击刷新获取最新状态")
                    }
                }
                ConnectionState.BLUETOOTH_OFF -> {
                    views.setTextViewText(R.id.widget_device_name, "蓝牙耳机助手")
                    views.setTextViewText(R.id.widget_battery, "蓝牙已关闭")
                    views.setTextViewText(R.id.widget_codec_summary, "请开启系统蓝牙")
                    views.setTextViewText(R.id.widget_sub_status, "连接耳机后自动展示编码参数")
                }
                ConnectionState.PERMISSION_REQUIRED -> {
                    views.setTextViewText(R.id.widget_device_name, "蓝牙耳机助手")
                    views.setTextViewText(R.id.widget_battery, "待授权")
                    views.setTextViewText(R.id.widget_codec_summary, "需要蓝牙连接权限")
                    views.setTextViewText(R.id.widget_sub_status, "点击打开应用完成授权")
                }
                else -> {
                    views.setTextViewText(R.id.widget_device_name, "蓝牙耳机助手")
                    views.setTextViewText(R.id.widget_battery, "等待连接")
                    views.setTextViewText(R.id.widget_codec_summary, "暂无已连接蓝牙音频设备")
                    views.setTextViewText(R.id.widget_sub_status, "耳机连接后点击刷新或自动恢复规则")
                }
            }
        }

        private fun serviceActionPendingIntent(
            context: Context,
            requestCode: Int,
            action: String
        ): PendingIntent {
            val intent = Intent(context, CodecAutoSwitchService::class.java).setAction(action)
            return PendingIntent.getForegroundService(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

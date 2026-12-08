package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.bluetooth.SrcMatchStatus
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.util.PermissionHelper

enum class StatusWidgetTier {
    MINI,
    COMPACT_BAR,
    STANDARD,
    EXPANDED
}

/**
 * 蓝牙耳机状态桌面小组件公共基类：
 * 根据系统回调的小组件实际宽高在 迷你(2x1) / 紧凑条(4x1) / 标准(4x2) / 控制台(4x3+) 之间自动切换布局，
 * 避免小屏截断或大屏留白。
 */
open class BaseHeadsetStatusWidgetProvider(
    private val defaultTier: StatusWidgetTier
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        if (app != null &&
            app.settingsRepository.globalSettings.value.backgroundServiceEnabled &&
            PermissionHelper.hasBluetoothPermission(context)
        ) {
            CodecAutoSwitchService.start(context)
        }
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        HeadsetStatusWidgetProvider.updateWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            snapshot = snapshot,
            defaultTier = defaultTier
        )
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        HeadsetStatusWidgetProvider.updateWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = intArrayOf(appWidgetId),
            snapshot = snapshot,
            defaultTier = defaultTier
        )
    }
}

class HeadsetStatusMiniWidgetProvider : BaseHeadsetStatusWidgetProvider(StatusWidgetTier.MINI)

class HeadsetStatusBarWidgetProvider : BaseHeadsetStatusWidgetProvider(StatusWidgetTier.COMPACT_BAR)

class HeadsetStatusLargeWidgetProvider : BaseHeadsetStatusWidgetProvider(StatusWidgetTier.EXPANDED)

/**
 * 标准 4×2 蓝牙耳机状态桌面小组件，同时作为全尺寸状态小组件家族的统一更新入口。
 */
class HeadsetStatusWidgetProvider : BaseHeadsetStatusWidgetProvider(StatusWidgetTier.STANDARD) {

    companion object {
        private val PROVIDER_TIERS = listOf(
            HeadsetStatusMiniWidgetProvider::class.java to StatusWidgetTier.MINI,
            HeadsetStatusBarWidgetProvider::class.java to StatusWidgetTier.COMPACT_BAR,
            HeadsetStatusWidgetProvider::class.java to StatusWidgetTier.STANDARD,
            HeadsetStatusLargeWidgetProvider::class.java to StatusWidgetTier.EXPANDED
        )

        fun updateAll(context: Context, snapshot: BluetoothAudioSnapshot) {
            val manager = AppWidgetManager.getInstance(context)
            for ((cls, tier) in PROVIDER_TIERS) {
                val ids = manager.getAppWidgetIds(ComponentName(context, cls))
                if (ids.isNotEmpty()) {
                    updateWidgets(context, manager, ids, snapshot, tier)
                }
            }
        }

        internal fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            appWidgetIds: IntArray,
            snapshot: BluetoothAudioSnapshot,
            defaultTier: StatusWidgetTier
        ) {
            val openAppIntent = PendingIntent.getActivity(
                context,
                200,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val hiresIntent = serviceActionPendingIntent(
                context, 201, CodecAutoSwitchService.ACTION_WIDGET_PRESET_HIRES
            )
            val lowLatIntent = serviceActionPendingIntent(
                context, 202, CodecAutoSwitchService.ACTION_WIDGET_PRESET_LOW_LATENCY
            )
            val applyRuleIntent = serviceActionPendingIntent(
                context, 203, CodecAutoSwitchService.ACTION_APPLY_RULE_NOW
            )
            val refreshIntent = serviceActionPendingIntent(
                context, 204, CodecAutoSwitchService.ACTION_WIDGET_REFRESH
            )
            val safeIntent = serviceActionPendingIntent(
                context, 205, CodecAutoSwitchService.ACTION_WIDGET_SAFE_FALLBACK
            )
            val volDownIntent = serviceActionPendingIntent(
                context, 206, CodecAutoSwitchService.ACTION_WIDGET_VOL_DOWN
            )
            val volUpIntent = serviceActionPendingIntent(
                context, 207, CodecAutoSwitchService.ACTION_WIDGET_VOL_UP
            )

            for (widgetId in appWidgetIds) {
                val tier = resolveTier(manager.getAppWidgetOptions(widgetId), defaultTier)
                val layoutId = when (tier) {
                    StatusWidgetTier.MINI -> R.layout.widget_headset_status_mini
                    StatusWidgetTier.COMPACT_BAR -> R.layout.widget_headset_status_bar
                    StatusWidgetTier.STANDARD -> R.layout.widget_headset_status
                    StatusWidgetTier.EXPANDED -> R.layout.widget_headset_status_large
                }
                val views = RemoteViews(context.packageName, layoutId)
                bindSnapshot(views, snapshot, tier)

                views.setOnClickPendingIntent(R.id.widget_root, openAppIntent)
                views.setOnClickPendingIntent(R.id.widget_btn_apply_rule, applyRuleIntent)
                views.setOnClickPendingIntent(R.id.widget_btn_refresh, refreshIntent)

                if (tier != StatusWidgetTier.MINI) {
                    views.setOnClickPendingIntent(R.id.widget_btn_hires, hiresIntent)
                    views.setOnClickPendingIntent(R.id.widget_btn_low_latency, lowLatIntent)
                }
                if (tier == StatusWidgetTier.STANDARD || tier == StatusWidgetTier.EXPANDED) {
                    views.setOnClickPendingIntent(R.id.widget_btn_safe, safeIntent)
                }
                if (tier == StatusWidgetTier.EXPANDED) {
                    views.setOnClickPendingIntent(R.id.widget_btn_vol_down, volDownIntent)
                    views.setOnClickPendingIntent(R.id.widget_btn_vol_up, volUpIntent)
                    views.setOnClickPendingIntent(R.id.widget_btn_open_app, openAppIntent)
                }

                manager.updateAppWidget(widgetId, views)
            }
        }

        private fun resolveTier(options: Bundle?, defaultTier: StatusWidgetTier): StatusWidgetTier {
            if (options == null) return defaultTier
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            if (minW <= 0 && minH <= 0) return defaultTier

            return when {
                minH >= 165 -> StatusWidgetTier.EXPANDED
                minW < 200 -> StatusWidgetTier.MINI
                minH < 95 -> StatusWidgetTier.COMPACT_BAR
                else -> StatusWidgetTier.STANDARD
            }
        }

        private fun bindSnapshot(
            views: RemoteViews,
            snapshot: BluetoothAudioSnapshot,
            tier: StatusWidgetTier
        ) {
            val dev = snapshot.device
            val codec = snapshot.activeCodec

            val title = when (snapshot.connectionState) {
                ConnectionState.CONNECTED -> dev?.name ?: "已连接耳机"
                else -> "蓝牙耳机助手"
            }
            val batteryBadge = when (snapshot.connectionState) {
                ConnectionState.CONNECTED -> if (dev != null && dev.batteryLevel in 0..100) {
                    if (tier == StatusWidgetTier.MINI) "${dev.batteryLevel}%" else "电量 ${dev.batteryLevel}%"
                } else "已连"
                ConnectionState.BLUETOOTH_OFF -> if (tier == StatusWidgetTier.MINI) "关" else "蓝牙关闭"
                ConnectionState.PERMISSION_REQUIRED -> "待授权"
                else -> if (tier == StatusWidgetTier.MINI) "未连" else "未连接"
            }

            views.setTextViewText(R.id.widget_device_name, title)
            views.setTextViewText(R.id.widget_battery, batteryBadge)

            val summaryText = when (snapshot.connectionState) {
                ConnectionState.CONNECTED -> if (codec != null) {
                    val sr = CodecTranslator.sampleRateShortName(codec.sampleRate)
                    val bits = CodecTranslator.bitsPerSampleName(codec.bitsPerSample)
                    if (tier == StatusWidgetTier.MINI) "${codec.codecName} • $sr"
                    else "${codec.codecName} • $sr • $bits"
                } else "读取编码中…"
                ConnectionState.BLUETOOTH_OFF -> "请开启系统蓝牙"
                ConnectionState.PERMISSION_REQUIRED -> "需授予蓝牙权限"
                else -> if (tier == StatusWidgetTier.MINI) "暂无已连接耳机" else "暂无已连接蓝牙音频设备"
            }

            if (tier != StatusWidgetTier.EXPANDED) {
                views.setTextViewText(R.id.widget_codec_summary, summaryText)
            }

            if (tier == StatusWidgetTier.STANDARD || tier == StatusWidgetTier.EXPANDED) {
                val subText = when (snapshot.connectionState) {
                    ConnectionState.CONNECTED -> if (codec != null) {
                        val quality = codec.qualityLabel ?: codec.bitrateLabel ?: "已就绪"
                        val latency = codec.latencyLabel?.let { " · $it" }.orEmpty()
                        "$quality$latency"
                    } else "点击刷新获取最新参数"
                    ConnectionState.BLUETOOTH_OFF -> "连接耳机后自动接管编码"
                    ConnectionState.PERMISSION_REQUIRED -> "点击打开应用完成蓝牙授权"
                    else -> "耳机连接后将自动恢复预设规则"
                }
                views.setTextViewText(R.id.widget_sub_status, subText)
            }

            if (tier == StatusWidgetTier.STANDARD) {
                val ratePill = codec?.let {
                    "${CodecTranslator.sampleRateShortName(it.sampleRate)} / ${shortBits(it.bitsPerSample)}"
                } ?: "采样 --"
                val qualPill = codec?.let {
                    it.qualityLabel?.substringBefore(" (")
                        ?: it.latencyLabel?.substringBefore(" (")
                        ?: it.bitrateLabel?.substringBefore(" (")
                        ?: shortChannel(it.channelMode)
                } ?: "档位 --"
                val volPill = dev?.let { "音量 ${it.mediaVolumePercent}%" } ?: "音量 --"

                views.setTextViewText(R.id.widget_pill_rate, ratePill)
                views.setTextViewText(R.id.widget_pill_quality, qualPill)
                views.setTextViewText(R.id.widget_pill_volume, volPill)
            }

            if (tier == StatusWidgetTier.EXPANDED) {
                val cdmText = when {
                    dev == null -> "未关联"
                    dev.isCdmAssociated -> "CDM 已授权"
                    else -> "需 CDM 授权"
                }
                views.setTextViewText(R.id.widget_cdm_badge, cdmText)

                val codecVal = codec?.codecName ?: "--"
                val rateVal = codec?.let { CodecTranslator.sampleRateShortName(it.sampleRate) } ?: "--"
                val bitsVal = codec?.let {
                    "${shortBits(it.bitsPerSample)} · ${shortChannel(it.channelMode)}"
                } ?: "--"
                val qualVal = codec?.let {
                    val q = it.qualityLabel?.substringBefore(" (") ?: it.bitrateLabel?.substringBefore(" (") ?: "默认"
                    val l = it.latencyLabel?.substringBefore(" (")?.let { lat -> " / $lat" }.orEmpty()
                    "$q$l"
                } ?: "--"
                val srcVal = when {
                    !snapshot.hasDumpPermission -> "需 DUMP"
                    snapshot.sourceSampleRateHz != null && codec != null -> {
                        val src = CodecTranslator.analyzeSrcMatch(snapshot.sourceSampleRateHz, codec.sampleRate)
                        val tag = when (src.status) {
                            SrcMatchStatus.MATCHED -> "直通"
                            SrcMatchStatus.RESAMPLED_UP -> "升频"
                            SrcMatchStatus.RESAMPLED_DOWN -> "降频"
                            SrcMatchStatus.NO_ACTIVE_SOURCE -> "无流"
                        }
                        "${snapshot.sourceSampleRateHz / 1000}k ($tag)"
                    }
                    snapshot.sourceTracks.isNotEmpty() -> "仅暂停/静音"
                    else -> "无活跃音轨"
                }
                val volVal = dev?.let { "${it.mediaVolumePercent}%" } ?: "--"

                views.setTextViewText(R.id.widget_tile_codec, "编码器\n$codecVal")
                views.setTextViewText(R.id.widget_tile_rate, "采样率\n$rateVal")
                views.setTextViewText(R.id.widget_tile_bits, "位深/声道\n$bitsVal")
                views.setTextViewText(R.id.widget_tile_quality, "音质/延迟\n$qualVal")
                views.setTextViewText(R.id.widget_tile_src, "音源/SRC\n$srcVal")
                views.setTextViewText(R.id.widget_tile_volume, "媒体音量\n$volVal")
            }
        }

        private fun shortBits(bitsMask: Int): String = when (bitsMask) {
            CodecConstants.BITS_PER_SAMPLE_16 -> "16bit"
            CodecConstants.BITS_PER_SAMPLE_24 -> "24bit"
            CodecConstants.BITS_PER_SAMPLE_32 -> "32bit"
            else -> "默认"
        }

        private fun shortChannel(chMask: Int): String = when (chMask) {
            CodecConstants.CHANNEL_MODE_MONO -> "单声道"
            CodecConstants.CHANNEL_MODE_STEREO -> "立体声"
            CodecConstants.CHANNEL_MODE_DUAL_CHANNEL -> "双声道"
            else -> "默认"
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

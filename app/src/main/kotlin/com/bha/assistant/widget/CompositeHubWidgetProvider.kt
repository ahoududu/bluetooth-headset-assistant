package com.bha.assistant.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.bha.assistant.BluetoothHeadsetAssistantApp
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.bluetooth.CodecTranslator
import com.bha.assistant.bluetooth.SrcMatchStatus
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.CompositeWidgetInstanceConfig
import com.bha.assistant.data.model.ConnectionState
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.HfpCallState
import com.bha.assistant.data.model.HubInfoModule
import com.bha.assistant.data.model.HubQuickAction
import com.bha.assistant.data.model.HubWidgetTemplate
import com.bha.assistant.data.model.LeAudioState
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.service.CodecAutoSwitchService
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 可自由组合「信息展示模块 + 快捷设置切换按钮」的多形态桌面小组件公共基类：
 * - 支持音频链路与音源看板、快捷开关控制台、自由组合信息控制台三种入口与对应默认模板；
 * - 每个添加到桌面的 appWidgetId 拥有独立配置（可在添加或点击 ⚙ 配置页中自由增删组合信息/按钮与主题透明度）；
 * - 按桌面实际尺寸在 MINI / BAR / STANDARD / LARGE 间自适应排布。
 */
open class BaseCompositeHubWidgetProvider(
    val defaultTemplate: HubWidgetTemplate
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        CompositeHubWidgetProvider.updateProviderWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            template = defaultTemplate
        )
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        if (app != null) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val wsCfg = app.settingsRepository.getVisualizerConfigSnapshot()
                    val fxCfg = app.settingsRepository.getAudioFxSettingsSnapshot()
                    val globalCfg = app.settingsRepository.getSettingsSnapshot()
                    CompositeHubWidgetProvider.updateProviderWidgets(
                        context = context,
                        manager = appWidgetManager,
                        appWidgetIds = appWidgetIds,
                        template = defaultTemplate,
                        snapshotOverride = app.bluetoothRepository.snapshot.value,
                        wsConfigOverride = wsCfg,
                        audioFxOverride = fxCfg,
                        globalSettingsOverride = globalCfg
                    )
                    if (PermissionHelper.hasBluetoothPermission(context) && globalCfg.backgroundServiceEnabled) {
                        CodecAutoSwitchService.start(context)
                    }
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        CompositeHubWidgetProvider.updateProviderWidgets(
            context = context,
            manager = appWidgetManager,
            appWidgetIds = intArrayOf(appWidgetId),
            template = defaultTemplate
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp ?: return
        val deletedKeys = appWidgetIds.map { it.toString() }.toSet()
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.settingsRepository.updateVisualizerConfig { cur ->
                    cur.copy(compositeWidgetInstances = cur.compositeWidgetInstances - deletedKeys)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class AudioLinkInfoWidgetProvider : BaseCompositeHubWidgetProvider(HubWidgetTemplate.INFO_LINK)

class QuickControlWidgetProvider : BaseCompositeHubWidgetProvider(HubWidgetTemplate.QUICK_CONTROLS)

class CompositeDashboardWidgetProvider : BaseCompositeHubWidgetProvider(HubWidgetTemplate.COMPOSITE_HUB)

object CompositeHubWidgetProvider {

    private data class HubProviderSpec(
        val cls: Class<out BaseCompositeHubWidgetProvider>,
        val template: HubWidgetTemplate
    )

    private val HUB_PROVIDERS = listOf(
        HubProviderSpec(AudioLinkInfoWidgetProvider::class.java, HubWidgetTemplate.INFO_LINK),
        HubProviderSpec(QuickControlWidgetProvider::class.java, HubWidgetTemplate.QUICK_CONTROLS),
        HubProviderSpec(CompositeDashboardWidgetProvider::class.java, HubWidgetTemplate.COMPOSITE_HUB)
    )

    private val INFO_CARD_IDS = intArrayOf(
        R.id.hub_info_card_0,
        R.id.hub_info_card_1,
        R.id.hub_info_card_2,
        R.id.hub_info_card_3
    )
    private val INFO_LABEL_IDS = intArrayOf(
        R.id.hub_info_label_0,
        R.id.hub_info_label_1,
        R.id.hub_info_label_2,
        R.id.hub_info_label_3
    )
    private val INFO_VAL_IDS = intArrayOf(
        R.id.hub_info_val_0,
        R.id.hub_info_val_1,
        R.id.hub_info_val_2,
        R.id.hub_info_val_3
    )
    private val BTN_IDS = intArrayOf(
        R.id.hub_btn_0,
        R.id.hub_btn_1,
        R.id.hub_btn_2,
        R.id.hub_btn_3,
        R.id.hub_btn_4,
        R.id.hub_btn_5,
        R.id.hub_btn_6,
        R.id.hub_btn_7
    )

    fun updateAll(
        context: Context,
        snapshot: BluetoothAudioSnapshot? = null,
        wsConfigOverride: VisualizerWorkspaceConfig? = null,
        audioFxOverride: AudioFxSettings? = null,
        globalSettingsOverride: GlobalSettings? = null
    ) {
        val manager = AppWidgetManager.getInstance(context)
        for (spec in HUB_PROVIDERS) {
            val ids = manager.getAppWidgetIds(ComponentName(context, spec.cls))
            if (ids.isNotEmpty()) {
                updateProviderWidgets(
                    context = context,
                    manager = manager,
                    appWidgetIds = ids,
                    template = spec.template,
                    snapshotOverride = snapshot,
                    wsConfigOverride = wsConfigOverride,
                    audioFxOverride = audioFxOverride,
                    globalSettingsOverride = globalSettingsOverride
                )
            }
        }
    }

    fun updateSingleWidget(
        context: Context,
        widgetId: Int,
        wsConfigOverride: VisualizerWorkspaceConfig? = null
    ) {
        val manager = AppWidgetManager.getInstance(context)
        for (spec in HUB_PROVIDERS) {
            val ids = manager.getAppWidgetIds(ComponentName(context, spec.cls))
            if (ids.contains(widgetId)) {
                updateProviderWidgets(
                    context = context,
                    manager = manager,
                    appWidgetIds = intArrayOf(widgetId),
                    template = spec.template,
                    wsConfigOverride = wsConfigOverride
                )
                return
            }
        }
    }

    fun updateProviderWidgets(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
        template: HubWidgetTemplate,
        snapshotOverride: BluetoothAudioSnapshot? = null,
        wsConfigOverride: VisualizerWorkspaceConfig? = null,
        audioFxOverride: AudioFxSettings? = null,
        globalSettingsOverride: GlobalSettings? = null
    ) {
        val app = context.applicationContext as? BluetoothHeadsetAssistantApp
        val snapshot = snapshotOverride ?: app?.bluetoothRepository?.snapshot?.value ?: BluetoothAudioSnapshot()
        val wsConfig = wsConfigOverride ?: app?.settingsRepository?.visualizerConfig?.value ?: VisualizerWorkspaceConfig()
        val fxSettings = audioFxOverride ?: app?.settingsRepository?.audioFxSettings?.value ?: AudioFxSettings()
        val globalSettings = globalSettingsOverride ?: app?.settingsRepository?.globalSettings?.value ?: GlobalSettings()

        val openAppIntent = PendingIntent.getActivity(
            context,
            510,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        for (widgetId in appWidgetIds) {
            val instCfg = wsConfig.compositeInstanceOrDefault(widgetId, template)
            val tier = WidgetSizeResolver.resolveTier(manager.getAppWidgetOptions(widgetId), SharedWidgetSizeTier.STANDARD)
            val views = buildViews(
                context = context,
                widgetId = widgetId,
                template = template,
                cfg = instCfg,
                tier = tier,
                snapshot = snapshot,
                fxSettings = fxSettings,
                globalSettings = globalSettings,
                openAppIntent = openAppIntent
            )
            manager.updateAppWidget(widgetId, views)
        }
    }

    private fun buildViews(
        context: Context,
        widgetId: Int,
        template: HubWidgetTemplate,
        cfg: CompositeWidgetInstanceConfig,
        tier: SharedWidgetSizeTier,
        snapshot: BluetoothAudioSnapshot,
        fxSettings: AudioFxSettings,
        globalSettings: GlobalSettings,
        openAppIntent: PendingIntent
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_hub_composite)
        val dark = cfg.darkTheme
        val bgAlpha = ((cfg.opacityPercent.coerceIn(0, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
        views.setImageViewResource(
            R.id.hub_bg_image,
            if (dark) R.drawable.widget_dark_card_bg else R.drawable.widget_card_bg
        )
        views.setInt(R.id.hub_bg_image, "setImageAlpha", bgAlpha)

        val titleColor = if (dark) Color.parseColor("#E2F1FA") else Color.parseColor("#0F172A")
        val subColor = if (dark) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
        val badgeBg = if (dark) R.drawable.widget_dark_badge_bg else R.drawable.widget_badge_bg
        val badgeColor = if (dark) Color.parseColor("#7DD3FC") else Color.parseColor("#00506E")

        val dev = snapshot.device
        val codec = snapshot.activeCodec
        val resolvedTitle = cfg.customTitle.trim().ifEmpty {
            when {
                snapshot.connectionState == ConnectionState.CONNECTED && dev != null && dev.name.isNotBlank() ->
                    if (tier == SharedWidgetSizeTier.MINI) dev.name else "${dev.name} · ${template.title}"
                else -> template.title
            }
        }
        views.setTextViewText(R.id.hub_title, resolvedTitle)
        views.setTextColor(R.id.hub_title, titleColor)

        val statusText = when (snapshot.connectionState) {
            ConnectionState.CONNECTED -> codec?.let {
                val sr = CodecTranslator.sampleRateShortName(it.sampleRate)
                if (tier == SharedWidgetSizeTier.MINI) it.codecName else "${it.codecName} $sr"
            } ?: "已连"
            ConnectionState.BLUETOOTH_OFF -> "蓝牙关"
            ConnectionState.PERMISSION_REQUIRED -> "待授权"
            else -> "未连接"
        }
        views.setTextViewText(R.id.hub_status_badge, statusText)
        views.setInt(R.id.hub_status_badge, "setBackgroundResource", badgeBg)
        views.setTextColor(R.id.hub_status_badge, badgeColor)
        views.setInt(R.id.hub_btn_configure, "setBackgroundResource", badgeBg)
        views.setTextColor(R.id.hub_btn_configure, if (dark) Color.parseColor("#CBD5E1") else Color.parseColor("#334155"))

        views.setOnClickPendingIntent(R.id.hub_widget_root, openAppIntent)
        val configureIntent = PendingIntent.getActivity(
            context,
            widgetId,
            Intent(context, WidgetConfigureActivity::class.java)
                .setData(Uri.parse("bha://widget/hub/config/$widgetId"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.hub_btn_configure, configureIntent)

        // 根据尺寸自适应可见信息块数量与按钮行数，避免 2x1、4x1 或 4x2 高度下裁切
        val maxInfoSlots = when (tier) {
            SharedWidgetSizeTier.MINI -> if (cfg.quickActions.isEmpty()) 2 else 0
            SharedWidgetSizeTier.BAR -> if (cfg.quickActions.isEmpty()) 2 else 1
            SharedWidgetSizeTier.STANDARD -> if (cfg.quickActions.isEmpty()) 4 else 2
            SharedWidgetSizeTier.LARGE -> 4
        }
        val visibleInfos = cfg.infoModules.take(maxInfoSlots)
        views.setViewVisibility(R.id.hub_info_section, if (visibleInfos.isEmpty()) View.GONE else View.VISIBLE)
        if (visibleInfos.isNotEmpty()) {
            val pillBg = if (dark) R.drawable.widget_dark_btn_bg else R.drawable.widget_pill_bg
            val row0Visible = visibleInfos.isNotEmpty()
            val row1Visible = visibleInfos.size > 2
            views.setViewVisibility(R.id.hub_info_row_0, if (row0Visible) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.hub_info_row_1, if (row1Visible) View.VISIBLE else View.GONE)

            for (i in 0 until 4) {
                val mod = visibleInfos.getOrNull(i)
                if (mod == null) {
                    views.setViewVisibility(INFO_CARD_IDS[i], View.GONE)
                } else {
                    views.setViewVisibility(INFO_CARD_IDS[i], View.VISIBLE)
                    views.setInt(INFO_CARD_IDS[i], "setBackgroundResource", pillBg)
                    val (lbl, value) = resolveInfoContent(mod, snapshot, fxSettings, globalSettings, tier)
                    views.setTextViewText(INFO_LABEL_IDS[i], lbl)
                    views.setTextColor(INFO_LABEL_IDS[i], subColor)
                    views.setTextViewText(INFO_VAL_IDS[i], value)
                    views.setTextColor(INFO_VAL_IDS[i], titleColor)
                }
            }
        }

        val maxActions = when (tier) {
            SharedWidgetSizeTier.MINI -> 2
            SharedWidgetSizeTier.BAR -> 4
            SharedWidgetSizeTier.STANDARD -> 4
            SharedWidgetSizeTier.LARGE -> 8
        }
        val visibleActions = cfg.quickActions.take(maxActions)
        views.setViewVisibility(R.id.hub_actions_section, if (visibleActions.isEmpty()) View.GONE else View.VISIBLE)
        if (visibleActions.isNotEmpty()) {
            val row0Visible = visibleActions.isNotEmpty()
            val row1Visible = visibleActions.size > 4
            views.setViewVisibility(R.id.hub_action_row_0, if (row0Visible) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.hub_action_row_1, if (row1Visible) View.VISIBLE else View.GONE)

            val offBg = if (dark) R.drawable.widget_dark_btn_bg else R.drawable.widget_btn_tonal_bg
            val offText = if (dark) Color.parseColor("#CBD5E1") else Color.parseColor("#0F172A")

            for (i in 0 until 8) {
                val act = visibleActions.getOrNull(i)
                if (act == null) {
                    views.setViewVisibility(BTN_IDS[i], View.GONE)
                } else {
                    views.setViewVisibility(BTN_IDS[i], View.VISIBLE)
                    val isOn = isActionActive(act, fxSettings, globalSettings)
                    views.setTextViewText(BTN_IDS[i], formatActionButtonText(act, isOn))
                    views.setInt(
                        BTN_IDS[i],
                        "setBackgroundResource",
                        if (isOn) R.drawable.widget_btn_primary_bg else offBg
                    )
                    views.setTextColor(
                        BTN_IDS[i],
                        if (isOn) Color.WHITE else offText
                    )
                    val actionStr = toBroadcastAction(act)
                    val intent = Intent(context, WidgetActionReceiver::class.java)
                        .setAction(actionStr)
                        .setData(Uri.parse("bha://widget/hub/action/$widgetId/$i/$actionStr"))
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    val reqCode = (widgetId and 0xFFFF) * 16 + i
                    val pi = PendingIntent.getBroadcast(
                        context,
                        reqCode,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(BTN_IDS[i], pi)
                }
            }
        }
        return views
    }

    private fun resolveInfoContent(
        module: HubInfoModule,
        snapshot: BluetoothAudioSnapshot,
        fx: AudioFxSettings,
        global: GlobalSettings,
        tier: SharedWidgetSizeTier
    ): Pair<String, String> {
        val dev = snapshot.device
        val codec = snapshot.activeCodec
        val isCompact = tier == SharedWidgetSizeTier.MINI || tier == SharedWidgetSizeTier.BAR
        return when (module) {
            HubInfoModule.CODEC_DETAIL -> {
                val valStr = if (codec != null) {
                    val sr = CodecTranslator.sampleRateShortName(codec.sampleRate)
                    val bits = CodecTranslator.bitsPerSampleName(codec.bitsPerSample)
                    val qual = codec.qualityLabel?.substringBefore(" (")
                        ?: codec.latencyLabel?.substringBefore(" (")
                        ?: codec.bitrateLabel?.substringBefore(" (")
                    if (isCompact || qual == null) "${codec.codecName} $sr $bits"
                    else "${codec.codecName} $sr · $qual"
                } else {
                    "暂无编码"
                }
                "编码规格" to valStr
            }
            HubInfoModule.AUDIO_SOURCE_SRC -> {
                val activeTrack = snapshot.sourceTracks.firstOrNull { it.isPlaying && it.isAudible }
                    ?: snapshot.sourceTracks.firstOrNull { it.isPlaying }
                val valStr = when {
                    !snapshot.hasDumpPermission -> "需 DUMP 权限"
                    activeTrack != null && codec != null -> {
                        val srcSr = CodecTranslator.sampleRateShortNameFromHz(activeTrack.sampleRateHz)
                        val appName = activeTrack.appName?.take(6) ?: "音轨"
                        val srcMatch = CodecTranslator.analyzeSrcMatch(activeTrack.sampleRateHz, codec.sampleRate)
                        val tag = if (srcMatch.status == SrcMatchStatus.MATCHED) "直通" else "SRC"
                        "$appName $srcSr ($tag)"
                    }
                    snapshot.sourceSampleRateHz != null ->
                        CodecTranslator.sampleRateShortNameFromHz(snapshot.sourceSampleRateHz)
                    snapshot.sourceTracks.isNotEmpty() -> "暂停/静音流"
                    else -> "无活跃音频流"
                }
                "音源 & SRC" to valStr
            }
            HubInfoModule.AUDIOFX_SPATIAL -> {
                val eqPart = when {
                    fx.abBypassPreview -> "A/B直通"
                    !fx.eqEnabled -> "EQ关闭"
                    else -> fx.eqPreset.label
                }
                val spatialPart = when {
                    !snapshot.spatializerStatus.isSupported -> ""
                    snapshot.spatializerStatus.isHeadTrackerAvailable -> " · 头追开"
                    snapshot.spatializerStatus.isEnabled -> " · 空间开"
                    else -> ""
                }
                "调音与空间" to "$eqPart$spatialPart"
            }
            HubInfoModule.DEVICE_LINK_DIAG -> {
                val bat = if (dev != null && dev.batteryLevel in 0..100) "${dev.batteryLevel}%" else "--"
                val vol = dev?.let { "音${it.mediaVolumePercent}%" } ?: ""
                val link = when {
                    snapshot.hfpState == HfpCallState.AUDIO_ACTIVE || snapshot.isHighResSuspendedForCall -> "通话"
                    snapshot.leAudioState == LeAudioState.CONNECTED -> "LC3"
                    dev?.isCdmAssociated == true -> "CDM"
                    dev != null -> "未CDM"
                    else -> "未连"
                }
                val extra = if (global.adaptiveSamplingEnabled) "·自适" else ""
                "链路与电量" to "$bat $vol · $link$extra".trim()
            }
        }
    }

    private fun isActionActive(
        action: HubQuickAction,
        fx: AudioFxSettings,
        global: GlobalSettings
    ): Boolean = when (action) {
        HubQuickAction.EQ_TOGGLE -> fx.eqEnabled && !fx.abBypassPreview
        HubQuickAction.PEQ_TOGGLE -> fx.peqEnabled && !fx.abBypassPreview
        HubQuickAction.AB_BYPASS -> fx.abBypassPreview
        HubQuickAction.BASS_BOOST -> fx.bassBoostEnabled
        HubQuickAction.ADAPTIVE_SAMPLING -> global.adaptiveSamplingEnabled
        HubQuickAction.EAR_PROTECTION -> global.earProtectionEnabled
        else -> false
    }

    private fun formatActionButtonText(action: HubQuickAction, isOn: Boolean): String =
        if (action.isStateful) {
            if (isOn) "${action.shortLabel}·开" else action.shortLabel
        } else {
            action.shortLabel
        }

    private fun toBroadcastAction(action: HubQuickAction): String = when (action) {
        HubQuickAction.HIRES -> CodecAutoSwitchService.ACTION_WIDGET_PRESET_HIRES
        HubQuickAction.LOW_LATENCY -> CodecAutoSwitchService.ACTION_WIDGET_PRESET_LOW_LATENCY
        HubQuickAction.SAFE_FALLBACK -> CodecAutoSwitchService.ACTION_WIDGET_SAFE_FALLBACK
        HubQuickAction.APPLY_RULE -> CodecAutoSwitchService.ACTION_APPLY_RULE_NOW
        HubQuickAction.EQ_TOGGLE -> CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_EQ
        HubQuickAction.EQ_PRESET_CYCLE -> CodecAutoSwitchService.ACTION_WIDGET_CYCLE_EQ_PRESET
        HubQuickAction.AB_BYPASS -> CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_AB_BYPASS
        HubQuickAction.BASS_BOOST -> CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_BASS_BOOST
        HubQuickAction.ADAPTIVE_SAMPLING -> CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_ADAPTIVE_SAMPLING
        HubQuickAction.EAR_PROTECTION -> CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_EAR_PROTECTION
        HubQuickAction.VOL_DOWN -> CodecAutoSwitchService.ACTION_WIDGET_VOL_DOWN
        HubQuickAction.VOL_UP -> CodecAutoSwitchService.ACTION_WIDGET_VOL_UP
        HubQuickAction.AUDIO_RESET -> CodecAutoSwitchService.ACTION_WIDGET_RESET_AUDIO_ROUTING
        HubQuickAction.REFRESH -> CodecAutoSwitchService.ACTION_WIDGET_REFRESH
        HubQuickAction.PEQ_TOGGLE -> CodecAutoSwitchService.ACTION_WIDGET_TOGGLE_PEQ
        HubQuickAction.OPEN_CLOCK_SCREENSAVER -> CodecAutoSwitchService.ACTION_WIDGET_OPEN_CLOCK_SCREENSAVER
        HubQuickAction.OPEN_LAN_REMOTE -> CodecAutoSwitchService.ACTION_WIDGET_OPEN_LAN_REMOTE
    }
}

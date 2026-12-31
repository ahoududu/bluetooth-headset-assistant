package com.bha.assistant.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.Spatializer
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import java.util.concurrent.Executor
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.DynamicContourMode
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.SpatializerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

data class SpatializerDiagnosticReport(
    val isSupported: Boolean = false,
    val isAvailable: Boolean = false,
    val isEnabled: Boolean = false,
    val isHeadTrackerAvailable: Boolean = false,
    val immersiveLevelLabel: String = "未检测",
    val supportedChannelMasks: List<String> = emptyList(),
    val canSpatializeMovie51: Boolean = false,
    val canSpatializeMusic51: Boolean = false,
    val canSpatializeMovie71: Boolean = false
)

/**
 * 全局音效与空间音频管理模块：
 * - 优先使用 API 28+ DynamicsProcessing（10 段高精度 Pre-EQ + 3 段多段动态压缩 MBC + 前级增益/左右声道平衡 + 防削波限幅器）；
 * - 系统受限时自动回退系统 Equalizer(0, 0) 并按对数频率空间平滑插值 10 段曲线；
 * - 支持 BassBoost 重低音硬件增强、LoudnessEnhancer 响度增强、A/B 盲听直通对比及 Android 13+ Spatializer 状态查询；
 * - 提供连接防炸耳安全音量计算与平滑步进曲线。
 */
class AudioFxManager(private val context: Context) {

    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val fxLock = Any()

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var dpMbcConfigured: Boolean = false
    private var dpPostEqConfigured: Boolean = false
    private var dpLimiterConfigured: Boolean = false
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var bassBoost: BassBoost? = null

    private val _activeEngineName = MutableStateFlow("未启用")
    val activeEngineName: StateFlow<String> = _activeEngineName.asStateFlow()

    private val _lastFxError = MutableStateFlow<String?>(null)
    val lastFxError: StateFlow<String?> = _lastFxError.asStateFlow()

    fun applySettings(settings: AudioFxSettings) = synchronized(fxLock) {
        val cleanSettings = settings.sanitized()
        if (cleanSettings.abBypassPreview) {
            releaseDynamicsProcessing()
            releaseEqualizer()
            releaseLoudnessEnhancer()
            releaseBassBoost()
            _activeEngineName.value = "A/B 原声直通对比中"
            _lastFxError.value = null
            return@synchronized
        }

        val activePeq = resolveActivePeqProfile(cleanSettings)
        val mediaVolPct = readMediaVolumePercent()
        val hasAdaptiveLoudness = cleanSettings.adaptiveLoudnessEnabled && mediaVolPct < 80
        val hasPeqOrEarTweaks = (cleanSettings.peqEnabled && activePeq != null && activePeq.bands.any { it.enabled && abs(it.gainDb) >= 0.05f }) ||
            (cleanSettings.earCalibration.enabled && (cleanSettings.earCalibration.leftOffsetsDb.any { abs(it) >= 0.05f } || cleanSettings.earCalibration.rightOffsetsDb.any { abs(it) >= 0.05f })) ||
            hasAdaptiveLoudness ||
            cleanSettings.crossfeedEnabled

        val hasDpTweaks = cleanSettings.eqEnabled ||
            hasPeqOrEarTweaks ||
            abs(cleanSettings.preAmpDb) >= 0.05f ||
            abs(cleanSettings.channelBalanceDb) >= 0.05f ||
            cleanSettings.dynamicMode != DynamicContourMode.OFF

        val activeLabels = mutableListOf<String>()
        var eqRestricted = false
        var errMsg: String? = null

        if (hasDpTweaks) {
            val bands10 = resolveBands10ForSettings(cleanSettings)
            var applied = false
            if (cleanSettings.useDynamicsProcessing) {
                applied = applyWithDynamicsProcessing(cleanSettings, bands10, activePeq, hasPeqOrEarTweaks, mediaVolPct)
                if (applied) {
                    releaseEqualizer()
                    val features = buildList {
                        if (cleanSettings.eqEnabled) add("10段")
                        if (cleanSettings.peqEnabled && activePeq != null) add("PEQ")
                        if (cleanSettings.earCalibration.enabled) add("偏音补偿")
                        if (hasAdaptiveLoudness) add("等响度")
                        if (cleanSettings.crossfeedEnabled) add("Crossfeed")
                        if (cleanSettings.dynamicMode != DynamicContourMode.OFF) add("MBC")
                        if (cleanSettings.limiterEnabled) add("限幅")
                        if (abs(cleanSettings.channelBalanceDb) >= 0.05f) add("L/R平衡")
                    }.joinToString("+")
                    activeLabels.add("DynamicsProcessing ($features)")
                }
            }
            if (!applied) {
                releaseDynamicsProcessing()
                if (cleanSettings.eqEnabled) {
                    applied = applyWithEqualizer(bands10)
                    if (applied) {
                        activeLabels.add("Equalizer (系统均衡器)")
                    } else {
                        eqRestricted = true
                        errMsg = "当前系统禁止对全局混音 session 0 挂载 EQ"
                    }
                } else {
                    eqRestricted = true
                    errMsg = "当前系统禁止对全局混音挂载 DynamicsProcessing（前级/平衡/MBC）"
                }
            }
        } else {
            releaseDynamicsProcessing()
            releaseEqualizer()
        }

        if (cleanSettings.bassBoostEnabled) {
            val ok = applyBassBoost(cleanSettings.bassBoostStrength)
            if (ok) {
                activeLabels.add("BassBoost")
            } else if (errMsg == null) {
                errMsg = "当前系统不支持全局 BassBoost"
            }
        } else {
            releaseBassBoost()
        }

        if (cleanSettings.loudnessEnabled) {
            val ok = applyLoudnessEnhancer(cleanSettings.loudnessGainMb)
            if (ok) {
                activeLabels.add("响度")
            } else if (errMsg == null) {
                errMsg = "当前系统不支持全局响度增强"
            }
        } else {
            releaseLoudnessEnhancer()
        }

        _activeEngineName.value = when {
            activeLabels.isNotEmpty() -> activeLabels.joinToString(" + ")
            eqRestricted -> "系统限制全局音效"
            else -> "未启用"
        }
        _lastFxError.value = errMsg
    }

    private fun resolveActivePeqProfile(settings: AudioFxSettings): PeqProfile? {
        val id = settings.activePeqProfileId ?: return null
        return (settings.savedPeqProfiles + PeqEngine.BUILT_IN_HEADSET_PRESETS).firstOrNull { it.id == id }
    }

    private fun readMediaVolumePercent(): Int {
        val am = audioManager ?: return 80
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return 80
        return (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max
    }

    private fun applyWithDynamicsProcessing(
        settings: AudioFxSettings,
        bands10Db: List<Float>,
        activePeq: PeqProfile?,
        postEqActive: Boolean,
        mediaVolumePercent: Int
    ): Boolean = runCatching {
        val mbcActive = settings.dynamicMode != DynamicContourMode.OFF
        val limiterActive = settings.limiterEnabled
        if (dynamicsProcessing != null &&
            (dpMbcConfigured != mbcActive ||
                dpPostEqConfigured != postEqActive ||
                dpLimiterConfigured != limiterActive)
        ) {
            releaseDynamicsProcessing()
        }

        val dp = dynamicsProcessing ?: run {
            val postBandsCount = if (postEqActive) PeqEngine.POST_EQ_24_CUTOFFS_HZ.size else 0
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true,
                10,
                mbcActive,
                if (mbcActive) 3 else 0,
                postEqActive,
                postBandsCount,
                limiterActive
            ).build()
            DynamicsProcessing(0, 0, cfg).also {
                dynamicsProcessing = it
                dpMbcConfigured = mbcActive
                dpPostEqConfigured = postEqActive
                dpLimiterConfigured = limiterActive
            }
        }

        val peqPreamp = if (settings.peqEnabled && activePeq != null) activePeq.preampDb else 0f
        val (leftGainDb, rightGainDb) = computeChannelInputGainsDb(
            preAmpDb = (settings.preAmpDb + peqPreamp).coerceIn(-18f, 6f),
            channelBalanceDb = settings.channelBalanceDb
        )
        dp.setInputGainbyChannel(0, leftGainDb)
        dp.setInputGainbyChannel(1, rightGainDb)

        val cutoffs = floatArrayOf(45f, 90f, 180f, 360f, 720f, 1450f, 2900f, 5800f, 11500f, 20000f)
        val eqStage = DynamicsProcessing.Eq(true, settings.eqEnabled, 10)
        for (i in 0 until 10) {
            val gain = if (settings.eqEnabled) bands10Db.getOrElse(i) { 0f }.coerceIn(-12f, 12f) else 0f
            eqStage.setBand(i, DynamicsProcessing.EqBand(settings.eqEnabled, cutoffs[i], gain))
        }
        dp.setPreEqAllChannelsTo(eqStage)

        if (postEqActive) {
            val peqBands = if (settings.peqEnabled && activePeq != null) activePeq.bands else emptyList()
            val earLeft = if (settings.earCalibration.enabled) settings.earCalibration.leftOffsetsDb else null
            val earRight = if (settings.earCalibration.enabled) settings.earCalibration.rightOffsetsDb else null
            val postCutoffs = PeqEngine.POST_EQ_24_CUTOFFS_HZ
            val leftPostGains = PeqEngine.evaluateChannelPostEqGains(
                peqBands = peqBands,
                earOffsets8Db = earLeft,
                cutoffs = postCutoffs,
                adaptiveLoudnessEnabled = settings.adaptiveLoudnessEnabled,
                mediaVolumePercent = mediaVolumePercent,
                adaptiveLoudnessIntensity = settings.adaptiveLoudnessIntensity,
                crossfeedEnabled = settings.crossfeedEnabled,
                crossfeedLevel = settings.crossfeedLevel,
                crossfeedCutoffHz = settings.crossfeedCutoffHz
            )
            val rightPostGains = PeqEngine.evaluateChannelPostEqGains(
                peqBands = peqBands,
                earOffsets8Db = earRight,
                cutoffs = postCutoffs,
                adaptiveLoudnessEnabled = settings.adaptiveLoudnessEnabled,
                mediaVolumePercent = mediaVolumePercent,
                adaptiveLoudnessIntensity = settings.adaptiveLoudnessIntensity,
                crossfeedEnabled = settings.crossfeedEnabled,
                crossfeedLevel = settings.crossfeedLevel,
                crossfeedCutoffHz = settings.crossfeedCutoffHz
            )

            val leftStage = DynamicsProcessing.Eq(true, true, postCutoffs.size)
            val rightStage = DynamicsProcessing.Eq(true, true, postCutoffs.size)
            for (i in postCutoffs.indices) {
                leftStage.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], leftPostGains[i]))
                rightStage.setBand(i, DynamicsProcessing.EqBand(true, postCutoffs[i], rightPostGains[i]))
            }
            dp.setPostEqByChannelIndex(0, leftStage)
            dp.setPostEqByChannelIndex(1, rightStage)
        }

        if (mbcActive) {
            val mbcStage = DynamicsProcessing.Mbc(true, true, 3)
            val mbcCutoffs = floatArrayOf(250f, 4000f, 20000f)
            val isNight = settings.dynamicMode == DynamicContourMode.NIGHT_LEVELING
            for (b in 0 until 3) {
                val thresh = if (isNight) {
                    when (b) { 0 -> -32f; 1 -> -30f; else -> -32f }
                } else {
                    when (b) { 0 -> -24f; 1 -> -22f; else -> -24f }
                }
                val ratio = if (isNight) 3.2f else 1.55f
                val postGain = if (isNight) {
                    when (b) { 0 -> 3.0f; 1 -> 3.2f; else -> 2.0f }
                } else {
                    when (b) { 0 -> 1.5f; 1 -> 1.0f; else -> 1.2f }
                }
                val band = DynamicsProcessing.MbcBand(
                    true,
                    mbcCutoffs[b],
                    if (isNight) 8f else 15f,
                    if (isNight) 140f else 90f,
                    ratio,
                    thresh,
                    6f,
                    -90f,
                    1.0f,
                    0f,
                    postGain
                )
                mbcStage.setBand(b, band)
            }
            dp.setMbcAllChannelsTo(mbcStage)
        }

        if (limiterActive) {
            val limiter = DynamicsProcessing.Limiter(
                true,
                true,
                0,
                2.0f,
                60.0f,
                10.0f,
                -0.8f,
                0.0f
            )
            dp.setLimiterAllChannelsTo(limiter)
        }

        val status = dp.setEnabled(true)
        if (status != AudioEffect.SUCCESS) {
            releaseDynamicsProcessing()
            return false
        }
        true
    }.getOrElse {
        releaseDynamicsProcessing()
        false
    }

    private fun applyWithEqualizer(bands10Db: List<Float>): Boolean = runCatching {
        val eq = equalizer ?: Equalizer(0, 0).also { equalizer = it }
        val numBands = eq.numberOfBands.toInt().coerceAtLeast(0)
        if (numBands <= 0) {
            releaseEqualizer()
            return false
        }
        val range = eq.bandLevelRange
        val minMb = range.getOrElse(0) { (-1500).toShort() }.toInt()
        val maxMb = range.getOrElse(1) { 1500.toShort() }.toInt()
        for (i in 0 until numBands) {
            val centerHz = runCatching { eq.getCenterFreq(i.toShort()) / 1000f }.getOrDefault(0f)
            val db = if (centerHz > 0f) {
                interpolateBandGain10Db(centerHz, bands10Db)
            } else {
                bands10Db.getOrElse(i) { bands10Db.lastOrNull() ?: 0f }.coerceIn(-12f, 12f)
            }
            val mb = (db * 100f).roundToInt().coerceIn(minMb, maxMb).toShort()
            eq.setBandLevel(i.toShort(), mb)
        }
        val status = eq.setEnabled(true)
        if (status != AudioEffect.SUCCESS) {
            releaseEqualizer()
            return false
        }
        true
    }.getOrElse {
        releaseEqualizer()
        false
    }

    private fun applyBassBoost(strength: Int): Boolean = runCatching {
        val bb = bassBoost ?: BassBoost(0, 0).also { bassBoost = it }
        if (!bb.strengthSupported) {
            releaseBassBoost()
            return false
        }
        bb.setStrength(strength.coerceIn(0, 1000).toShort())
        val status = bb.setEnabled(true)
        if (status != AudioEffect.SUCCESS) {
            releaseBassBoost()
            return false
        }
        true
    }.getOrElse {
        releaseBassBoost()
        false
    }

    private fun applyLoudnessEnhancer(gainMb: Int): Boolean = runCatching {
        val enhancer = loudnessEnhancer ?: LoudnessEnhancer(0).also { loudnessEnhancer = it }
        enhancer.setTargetGain(gainMb.coerceIn(0, 1500))
        val status = enhancer.setEnabled(true)
        if (status != AudioEffect.SUCCESS) {
            releaseLoudnessEnhancer()
            return false
        }
        true
    }.getOrElse {
        releaseLoudnessEnhancer()
        false
    }

    fun querySpatializerStatus(): SpatializerStatus {
        val diag = probeSpatializerDiagnostics()
        return SpatializerStatus(
            isSupported = diag.isSupported,
            isAvailable = diag.isAvailable,
            isEnabled = diag.isEnabled,
            isHeadTrackerAvailable = diag.isHeadTrackerAvailable,
            immersiveLevelLabel = diag.immersiveLevelLabel
        )
    }

    fun probeSpatializerDiagnostics(): SpatializerDiagnosticReport {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return SpatializerDiagnosticReport(
                isSupported = false,
                immersiveLevelLabel = "需 Android 13+"
            )
        }
        val am = audioManager ?: return SpatializerDiagnosticReport(isSupported = false)
        return runCatching {
            val sp = am.spatializer
            val level = sp.immersiveAudioLevel
            val levelText = when (level) {
                Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_MULTICHANNEL -> "多声道空间音频"
                Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_OTHER -> "基础空间音频"
                else -> "硬件不支持"
            }
            val movieAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val musicAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val fmt51 = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48_000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
                .build()
            val fmt71 = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48_000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1_SURROUND)
                .build()

            val canMovie51 = runCatching { sp.canBeSpatialized(movieAttrs, fmt51) }.getOrDefault(false)
            val canMusic51 = runCatching { sp.canBeSpatialized(musicAttrs, fmt51) }.getOrDefault(false)
            val canMovie71 = runCatching { sp.canBeSpatialized(movieAttrs, fmt71) }.getOrDefault(false)

            val masks = if (Build.VERSION.SDK_INT >= 36) {
                runCatching {
                    sp.spatializedChannelMasks.map { mask ->
                        when (mask) {
                            AudioFormat.CHANNEL_OUT_5POINT1 -> "5.1 环绕"
                            AudioFormat.CHANNEL_OUT_7POINT1_SURROUND -> "7.1 环绕"
                            AudioFormat.CHANNEL_OUT_QUAD -> "四声道"
                            AudioFormat.CHANNEL_OUT_STEREO -> "立体声"
                            else -> "0x${mask.toString(16)}"
                        }
                    }.distinct()
                }.getOrDefault(emptyList())
            } else {
                buildList {
                    if (canMovie51 || canMusic51) add("5.1 环绕")
                    if (canMovie71) add("7.1 环绕")
                }
            }

            SpatializerDiagnosticReport(
                isSupported = level != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE,
                isAvailable = sp.isAvailable,
                isEnabled = sp.isEnabled,
                isHeadTrackerAvailable = sp.isHeadTrackerAvailable,
                immersiveLevelLabel = levelText,
                supportedChannelMasks = masks,
                canSpatializeMovie51 = canMovie51,
                canSpatializeMusic51 = canMusic51,
                canSpatializeMovie71 = canMovie71
            )
        }.getOrDefault(SpatializerDiagnosticReport(isSupported = false, immersiveLevelLabel = "读取受限"))
    }

    /**
     * 监听系统空间音频开关与头部追踪传感器状态变化；返回取消监听的清理闭包。
     */
    fun observeSpatializerChanges(executor: Executor, onChanged: () -> Unit): () -> Unit {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return {}
        val sp = runCatching { audioManager?.spatializer }.getOrNull() ?: return {}
        val stateListener = object : Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerEnabledChanged(spat: Spatializer, enabled: Boolean) {
                onChanged()
            }

            override fun onSpatializerAvailableChanged(spat: Spatializer, available: Boolean) {
                onChanged()
            }
        }
        val headListener = Spatializer.OnHeadTrackerAvailableListener { _, _ -> onChanged() }
        runCatching { sp.addOnSpatializerStateChangedListener(executor, stateListener) }
        runCatching { sp.addOnHeadTrackerAvailableListener(executor, headListener) }
        return {
            runCatching { sp.removeOnSpatializerStateChangedListener(stateListener) }
            runCatching { sp.removeOnHeadTrackerAvailableListener(headListener) }
        }
    }

    fun releaseAll() = synchronized(fxLock) {
        releaseDynamicsProcessing()
        releaseEqualizer()
        releaseLoudnessEnhancer()
        releaseBassBoost()
        _activeEngineName.value = "未启用"
        _lastFxError.value = null
    }

    private fun releaseDynamicsProcessing() {
        runCatching { dynamicsProcessing?.enabled = false }
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        dpMbcConfigured = false
        dpPostEqConfigured = false
        dpLimiterConfigured = false
    }

    private fun releaseEqualizer() {
        runCatching { equalizer?.enabled = false }
        runCatching { equalizer?.release() }
        equalizer = null
    }

    private fun releaseLoudnessEnhancer() {
        runCatching { loudnessEnhancer?.enabled = false }
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
    }

    private fun releaseBassBoost() {
        runCatching { bassBoost?.enabled = false }
        runCatching { bassBoost?.release() }
        bassBoost = null
    }

    companion object {
        val EQ_CENTER_FREQS_HZ = listOf(60, 230, 910, 3600, 14000)
        val EQ10_CENTER_FREQS_HZ = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

        fun resolveBandsForPreset(preset: EqPreset, customBandsDb: List<Float>): List<Float> {
            val source = if (preset == EqPreset.CUSTOM) customBandsDb else preset.bandsDb
            return List(5) { idx -> source.getOrElse(idx) { 0f }.coerceIn(-12f, 12f) }
        }

        /**
         * 解析最终应用的 10 段专业 EQ 曲线（若自定义 10 段为空，则从旧版 5 段或所选预设自动插值升维）。
         */
        fun resolveBands10ForSettings(settings: AudioFxSettings): List<Float> {
            if (settings.eqPreset != EqPreset.CUSTOM) {
                return List(10) { idx ->
                    settings.eqPreset.bands10Db.getOrElse(idx) { 0f }.coerceIn(-12f, 12f)
                }
            }
            if (settings.customBands10Db.size >= 10) {
                return List(10) { idx -> settings.customBands10Db[idx].coerceIn(-12f, 12f) }
            }
            return EQ10_CENTER_FREQS_HZ.map { hz ->
                interpolateBandGainDb(hz.toFloat(), settings.customBandsDb)
            }
        }

        /**
         * 基于前级增益与左右声道平衡（负偏左、正偏右）计算安全的双声道输入增益（dB），避免偏置时单边削波。
         */
        fun computeChannelInputGainsDb(preAmpDb: Float, channelBalanceDb: Float): Pair<Float, Float> {
            val safePreAmp = preAmpDb.coerceIn(-12f, 6f)
            val safeBal = channelBalanceDb.coerceIn(-6f, 6f)
            val left = (safePreAmp - maxOf(0f, safeBal)).coerceIn(-18f, 6f)
            val right = (safePreAmp - maxOf(0f, -safeBal)).coerceIn(-18f, 6f)
            return left to right
        }

        fun interpolateBandGainDb(targetFreqHz: Float, fiveBandDb: List<Float>): Float =
            interpolateAnchoredCurveDb(targetFreqHz, EQ_CENTER_FREQS_HZ, fiveBandDb)

        fun interpolateBandGain10Db(targetFreqHz: Float, tenBandDb: List<Float>): Float =
            interpolateAnchoredCurveDb(targetFreqHz, EQ10_CENTER_FREQS_HZ, tenBandDb)

        /**
         * 将任意硬件中心频率按对数频率空间分段线性插值到目标 EQ 曲线。
         */
        private fun interpolateAnchoredCurveDb(
            targetFreqHz: Float,
            anchors: List<Int>,
            bandValuesDb: List<Float>
        ): Float {
            val safeBands = List(anchors.size) { idx -> bandValuesDb.getOrElse(idx) { 0f }.coerceIn(-12f, 12f) }
            if (targetFreqHz <= anchors.first()) return safeBands.first()
            if (targetFreqHz >= anchors.last()) return safeBands.last()
            for (i in 0 until anchors.lastIndex) {
                val f0 = anchors[i].toFloat()
                val f1 = anchors[i + 1].toFloat()
                if (targetFreqHz in f0..f1) {
                    val t = (ln(targetFreqHz.toDouble()) - ln(f0.toDouble())) /
                        (ln(f1.toDouble()) - ln(f0.toDouble()))
                    return (safeBands[i] + (safeBands[i + 1] - safeBands[i]) * t.toFloat())
                        .coerceIn(-12f, 12f)
                }
            }
            return safeBands.last()
        }

        /**
         * 连接防炸耳保护计算：若开启保护且当前（或规则目标）音量超过安全阈值，则返回需要平稳压低到的安全百分比。
         */
        fun resolveSafeConnectionVolume(
            currentVolumePercent: Int,
            earProtectionEnabled: Boolean,
            maxSafeVolumePercent: Int,
            ruleTargetVolumePercent: Int?
        ): Int? {
            if (!earProtectionEnabled) return ruleTargetVolumePercent
            val safeCap = maxSafeVolumePercent.coerceIn(15, 95)
            return when {
                ruleTargetVolumePercent != null -> ruleTargetVolumePercent.coerceAtMost(safeCap)
                currentVolumePercent > safeCap -> safeCap
                else -> null
            }
        }

        /**
         * 生成从当前音量平滑降至安全音量的步进序列。
         */
        fun computeSmoothVolumeSteps(fromPercent: Int, toPercent: Int, stepCount: Int = 4): List<Int> {
            if (fromPercent <= toPercent || stepCount <= 1) return listOf(toPercent)
            val diff = fromPercent - toPercent
            return (1..stepCount).map { step ->
                (fromPercent - (diff * step.toFloat() / stepCount)).roundToInt().coerceAtLeast(toPercent)
            }
        }
    }
}

package com.bha.assistant.audio

import android.content.Context
import android.media.AudioManager
import android.media.Spatializer
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.SpatializerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * 全局音效与空间音频管理模块：
 * - 优先使用 API 28+ DynamicsProcessing（5 段高精度 Pre-EQ），系统受限或关闭时自动回退 Equalizer(0, 0)；
 * - 支持 LoudnessEnhancer 响度增强与 Android 13+ Spatializer 状态查询；
 * - 提供连接防炸耳安全音量计算与平滑步进曲线。
 */
class AudioFxManager(private val context: Context) {

    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private val _activeEngineName = MutableStateFlow("未启用")
    val activeEngineName: StateFlow<String> = _activeEngineName.asStateFlow()

    private val _lastFxError = MutableStateFlow<String?>(null)
    val lastFxError: StateFlow<String?> = _lastFxError.asStateFlow()

    fun applySettings(settings: AudioFxSettings) {
        var engineLabel = "未启用"
        var errMsg: String? = null

        if (settings.eqEnabled) {
            val bands = resolveBandsForPreset(settings.eqPreset, settings.customBandsDb)
            var applied = false
            if (settings.useDynamicsProcessing) {
                applied = applyWithDynamicsProcessing(bands)
                if (applied) {
                    releaseEqualizer()
                    engineLabel = "DynamicsProcessing (5段)"
                }
            }
            if (!applied) {
                releaseDynamicsProcessing()
                applied = applyWithEqualizer(bands)
                if (applied) {
                    engineLabel = "Equalizer (系统均衡器)"
                } else {
                    engineLabel = "系统限制全局音效"
                    errMsg = "当前系统禁止对全局混音 session 0 挂载 EQ"
                }
            }
        } else {
            releaseDynamicsProcessing()
            releaseEqualizer()
        }

        if (settings.loudnessEnabled) {
            val ok = applyLoudnessEnhancer(settings.loudnessGainMb)
            if (ok) {
                engineLabel = if (engineLabel == "未启用") "LoudnessEnhancer" else "$engineLabel + 响度"
            } else if (errMsg == null) {
                errMsg = "当前系统不支持全局响度增强"
            }
        } else {
            releaseLoudnessEnhancer()
        }

        _activeEngineName.value = engineLabel
        _lastFxError.value = errMsg
    }

    private fun applyWithDynamicsProcessing(bandsDb: List<Float>): Boolean = runCatching {
        val cutoffs = floatArrayOf(120f, 450f, 1800f, 6500f, 16000f)
        val dp = dynamicsProcessing ?: run {
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true,
                5,
                false,
                0,
                false,
                0,
                false
            ).build()
            DynamicsProcessing(0, 0, cfg).also { dynamicsProcessing = it }
        }
        val eqStage = DynamicsProcessing.Eq(true, true, 5)
        for (i in 0 until 5) {
            val gain = bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
            eqStage.setBand(i, DynamicsProcessing.EqBand(true, cutoffs[i], gain))
        }
        dp.setPreEqAllChannelsTo(eqStage)
        dp.enabled = true
        true
    }.getOrElse {
        releaseDynamicsProcessing()
        false
    }

    private fun applyWithEqualizer(bandsDb: List<Float>): Boolean = runCatching {
        val eq = equalizer ?: Equalizer(0, 0).also { equalizer = it }
        val numBands = eq.numberOfBands.toInt().coerceAtLeast(0)
        val range = eq.bandLevelRange
        val minMb = range.getOrElse(0) { (-1500).toShort() }.toInt()
        val maxMb = range.getOrElse(1) { 1500.toShort() }.toInt()
        for (i in 0 until numBands) {
            val db = bandsDb.getOrElse(i) { bandsDb.lastOrNull() ?: 0f }.coerceIn(-12f, 12f)
            val mb = (db * 100f).roundToInt().coerceIn(minMb, maxMb).toShort()
            eq.setBandLevel(i.toShort(), mb)
        }
        eq.enabled = true
        true
    }.getOrElse {
        releaseEqualizer()
        false
    }

    private fun applyLoudnessEnhancer(gainMb: Int): Boolean = runCatching {
        val enhancer = loudnessEnhancer ?: LoudnessEnhancer(0).also { loudnessEnhancer = it }
        enhancer.setTargetGain(gainMb.coerceIn(0, 1500))
        enhancer.enabled = true
        true
    }.getOrElse {
        releaseLoudnessEnhancer()
        false
    }

    fun querySpatializerStatus(): SpatializerStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return SpatializerStatus(
                isSupported = false,
                immersiveLevelLabel = "需 Android 13+"
            )
        }
        val am = audioManager ?: return SpatializerStatus(isSupported = false)
        return runCatching {
            val sp = am.spatializer
            val level = sp.immersiveAudioLevel
            val levelText = when (level) {
                Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_MULTICHANNEL -> "多声道空间音频"
                Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_OTHER -> "基础空间音频"
                else -> "硬件不支持"
            }
            SpatializerStatus(
                isSupported = level != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE,
                isAvailable = sp.isAvailable,
                isEnabled = sp.isEnabled,
                isHeadTrackerAvailable = sp.isHeadTrackerAvailable,
                immersiveLevelLabel = levelText
            )
        }.getOrDefault(SpatializerStatus(isSupported = false, immersiveLevelLabel = "读取受限"))
    }

    fun releaseAll() {
        releaseDynamicsProcessing()
        releaseEqualizer()
        releaseLoudnessEnhancer()
    }

    private fun releaseDynamicsProcessing() {
        runCatching { dynamicsProcessing?.enabled = false }
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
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

    companion object {
        val EQ_CENTER_FREQS_HZ = listOf(60, 230, 910, 3600, 14000)

        fun resolveBandsForPreset(preset: EqPreset, customBandsDb: List<Float>): List<Float> {
            val source = if (preset == EqPreset.CUSTOM) customBandsDb else preset.bandsDb
            return List(5) { idx -> source.getOrElse(idx) { 0f }.coerceIn(-12f, 12f) }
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

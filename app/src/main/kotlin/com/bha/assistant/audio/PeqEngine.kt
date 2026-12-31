package com.bha.assistant.audio

import com.bha.assistant.data.model.AudioFxSettings
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
enum class PeqFilterType(val shortLabel: String) {
    PK("峰值 PK"),
    LSQ("低架 LSQ"),
    HSQ("高架 HSQ")
}

@Serializable
data class PeqBand(
    val freqHz: Float,
    val q: Float = 1.41f,
    val gainDb: Float = 0f,
    val type: PeqFilterType = PeqFilterType.PK,
    val enabled: Boolean = true
) {
    fun sanitized(): PeqBand = copy(
        freqHz = freqHz.coerceIn(20f, 20_000f),
        q = q.coerceIn(0.1f, 16f),
        gainDb = gainDb.coerceIn(-15f, 15f)
    )
}

@Serializable
data class PeqProfile(
    val id: String,
    val name: String,
    val preampDb: Float = 0f,
    val bands: List<PeqBand> = emptyList(),
    val matchedDeviceKeyword: String = ""
) {
    fun sanitized(): PeqProfile = copy(
        id = id.ifBlank { "peq_${name.hashCode()}" },
        name = name.ifBlank { "自定义 PEQ" },
        preampDb = preampDb.coerceIn(-15f, 6f),
        bands = bands.take(24).map { it.sanitized() }
    )
}

/**
 * 纯 Kotlin 参数化均衡（RBJ Biquad 频响综合）+ AutoEQ / Squiglink / Wavelet `.txt` 解析引擎：
 * - 将任意数量、任意中心频点/Q 值/滤波器类型的 PEQ 精确映射为 DynamicsProcessing Post-EQ 的 24 段高密对数滤波器增益；
 * - 支持独立合成左右耳补偿曲线，避免与 10 段图形 EQ 互相冲突。
 */
object PeqEngine {

    val POST_EQ_24_CUTOFFS_HZ = floatArrayOf(
        32f, 45f, 63f, 90f, 125f, 175f, 250f, 350f,
        500f, 700f, 1000f, 1400f, 2000f, 2800f, 4000f, 5200f,
        6800f, 8500f, 10500f, 12500f, 14500f, 16500f, 18500f, 20000f
    )

    val EAR_CALIBRATION_FREQS_HZ = listOf(125, 250, 500, 1000, 2000, 4000, 8000, 12000)

    val BUILT_IN_HEADSET_PRESETS: List<PeqProfile> = listOf(
        PeqProfile(
            id = "builtin_autoeq_xm5",
            name = "Sony WH-1000XM5 (AutoEQ Harman)",
            preampDb = -6.4f,
            matchedDeviceKeyword = "WH-1000XM5",
            bands = listOf(
                PeqBand(105f, 0.70f, -5.2f, PeqFilterType.LSQ),
                PeqBand(240f, 1.35f, -3.1f, PeqFilterType.PK),
                PeqBand(1250f, 1.60f, 2.4f, PeqFilterType.PK),
                PeqBand(3100f, 1.90f, 4.6f, PeqFilterType.PK),
                PeqBand(6200f, 2.80f, -2.5f, PeqFilterType.PK),
                PeqBand(9800f, 1.40f, 3.8f, PeqFilterType.HSQ)
            )
        ),
        PeqProfile(
            id = "builtin_autoeq_wfxm5",
            name = "Sony WF-1000XM5 (AutoEQ Harman)",
            preampDb = -5.1f,
            matchedDeviceKeyword = "WF-1000XM5",
            bands = listOf(
                PeqBand(95f, 0.75f, -2.4f, PeqFilterType.LSQ),
                PeqBand(420f, 1.50f, -1.6f, PeqFilterType.PK),
                PeqBand(2900f, 1.80f, 3.8f, PeqFilterType.PK),
                PeqBand(5400f, 2.60f, 4.5f, PeqFilterType.PK),
                PeqBand(8200f, 2.20f, -2.2f, PeqFilterType.PK)
            )
        ),
        PeqProfile(
            id = "builtin_autoeq_app2",
            name = "AirPods Pro 2 (Harman 润色)",
            preampDb = -3.8f,
            matchedDeviceKeyword = "AirPods Pro",
            bands = listOf(
                PeqBand(75f, 0.70f, 2.2f, PeqFilterType.LSQ),
                PeqBand(520f, 1.40f, -1.2f, PeqFilterType.PK),
                PeqBand(2800f, 2.10f, 1.8f, PeqFilterType.PK),
                PeqBand(6500f, 2.60f, -2.4f, PeqFilterType.PK),
                PeqBand(11500f, 0.90f, 2.8f, PeqFilterType.HSQ)
            )
        ),
        PeqProfile(
            id = "builtin_autoeq_buds2pro",
            name = "Galaxy Buds2 Pro (柔顺齿音)",
            preampDb = -3.2f,
            matchedDeviceKeyword = "Buds2 Pro",
            bands = listOf(
                PeqBand(120f, 0.80f, -1.5f, PeqFilterType.PK),
                PeqBand(3400f, 2.20f, -1.8f, PeqFilterType.PK),
                PeqBand(7600f, 3.20f, -3.2f, PeqFilterType.PK),
                PeqBand(12000f, 0.85f, 1.6f, PeqFilterType.HSQ)
            )
        ),
        PeqProfile(
            id = "builtin_autoeq_xiaomi_buds",
            name = "Xiaomi Buds Pro (哈曼清晰调音)",
            preampDb = -4.2f,
            matchedDeviceKeyword = "Xiaomi Buds",
            bands = listOf(
                PeqBand(90f, 0.72f, -2.6f, PeqFilterType.LSQ),
                PeqBand(280f, 1.40f, -1.8f, PeqFilterType.PK),
                PeqBand(2400f, 1.75f, 3.2f, PeqFilterType.PK),
                PeqBand(5800f, 2.40f, -2.1f, PeqFilterType.PK),
                PeqBand(10500f, 0.90f, 2.4f, PeqFilterType.HSQ)
            )
        ),
        PeqProfile(
            id = "builtin_autoeq_momentum4",
            name = "Sennheiser Momentum 4 (均衡)",
            preampDb = -4.8f,
            matchedDeviceKeyword = "MOMENTUM 4",
            bands = listOf(
                PeqBand(85f, 0.70f, -4.1f, PeqFilterType.LSQ),
                PeqBand(300f, 1.40f, -1.9f, PeqFilterType.PK),
                PeqBand(2600f, 1.70f, 3.4f, PeqFilterType.PK),
                PeqBand(5100f, 2.20f, 2.5f, PeqFilterType.PK)
            )
        )
    )

    fun findRecommendedPresetForDevice(deviceName: String?): PeqProfile? {
        val clean = deviceName?.trim()?.lowercase().orEmpty()
        if (clean.isBlank()) return null
        return BUILT_IN_HEADSET_PRESETS.firstOrNull { preset ->
            val kw = preset.matchedDeviceKeyword.trim().lowercase()
            kw.isNotBlank() && clean.contains(kw)
        }
    }

    /**
     * 解析开源 AutoEQ / Squiglink ParametricEQ.txt 或 Wavelet GraphicEQ.txt 文本。
     */
    fun parseAutoEqText(raw: String, fallbackName: String = "导入的 AutoEQ 曲线"): Result<PeqProfile> = runCatching {
        val lines = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        require(lines.isNotEmpty()) { "输入内容为空" }

        // 1. 先检查 Wavelet GraphicEQ 行格式
        val graphicLine = lines.firstOrNull { it.startsWith("GraphicEQ:", ignoreCase = true) }
        if (graphicLine != null) {
            val body = graphicLine.substringAfter(':').trim()
            val points = body.split(';')
                .mapNotNull { seg ->
                    val parts = seg.trim().split(Regex("\\s+"))
                    val f = parts.getOrNull(0)?.toFloatOrNull()
                    val g = parts.getOrNull(1)?.toFloatOrNull()
                    if (f != null && g != null) f to g else null
                }
                .sortedBy { it.first }
            require(points.size >= 3) { "Wavelet GraphicEQ 数据点不足" }
            val anchors = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 12000f, 16000f)
            val bands = anchors.map { targetF ->
                val g = interpolatePoints(targetF, points)
                PeqBand(freqHz = targetF, q = 1.41f, gainDb = g.coerceIn(-15f, 15f), type = PeqFilterType.PK)
            }
            val maxPositive = bands.maxOfOrNull { it.gainDb }?.coerceAtLeast(0f) ?: 0f
            return@runCatching PeqProfile(
                id = "peq_${System.currentTimeMillis()}",
                name = fallbackName.ifBlank { "Wavelet 导入曲线" },
                preampDb = (-maxPositive).coerceIn(-15f, 0f),
                bands = bands
            ).sanitized()
        }

        // 2. 标准 AutoEQ / Squiglink ParametricEQ.txt
        var preampDb = 0f
        val parsedBands = mutableListOf<PeqBand>()
        val preampRegex = Regex("""Preamp:\s*([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
        val filterRegex = Regex(
            """Filter\s+\d+:\s*(ON|OFF)\s+([A-Z]+)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB(?:\s+Q\s+(\d+(?:\.\d+)?))?""",
            RegexOption.IGNORE_CASE
        )

        for (line in lines) {
            preampRegex.find(line)?.let { m ->
                preampDb = m.groupValues[1].toFloatOrNull() ?: preampDb
                return@let
            }
            filterRegex.find(line)?.let { m ->
                val enabled = m.groupValues[1].equals("ON", ignoreCase = true)
                val typeStr = m.groupValues[2].uppercase()
                val fc = m.groupValues[3].toFloatOrNull() ?: return@let
                val gain = m.groupValues[4].toFloatOrNull() ?: return@let
                val q = m.groupValues[5].toFloatOrNull() ?: 0.707f
                val fType = when {
                    typeStr.startsWith("LS") -> PeqFilterType.LSQ
                    typeStr.startsWith("HS") -> PeqFilterType.HSQ
                    else -> PeqFilterType.PK
                }
                parsedBands += PeqBand(
                    freqHz = fc,
                    q = q,
                    gainDb = gain,
                    type = fType,
                    enabled = enabled
                ).sanitized()
            }
        }
        require(parsedBands.isNotEmpty()) { "未识别到 Filter 或 GraphicEQ 行，请粘贴 AutoEQ / Squiglink / Wavelet 格式文本" }

        PeqProfile(
            id = "peq_${System.currentTimeMillis()}",
            name = fallbackName.ifBlank { "AutoEQ 导入方案" },
            preampDb = preampDb,
            bands = parsedBands
        ).sanitized()
    }

    /**
     * 计算 RBJ 二阶双二阶滤波器在指定频率 f (Hz) 处的幅频响应（dB）。
     */
    fun evalBiquadMagnitudeDb(
        band: PeqBand,
        freqHz: Double,
        sampleRateHz: Double = 48_000.0
    ): Double {
        if (!band.enabled || kotlin.math.abs(band.gainDb) < 1e-3f) return 0.0
        val fc = band.freqHz.toDouble().coerceIn(20.0, sampleRateHz * 0.48)
        val q = band.q.toDouble().coerceIn(0.1, 16.0)
        val a = 10.0.pow(band.gainDb.toDouble() / 40.0)
        val w0 = 2.0 * PI * fc / sampleRateHz
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double

        when (band.type) {
            PeqFilterType.PK -> {
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
            PeqFilterType.LSQ -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            PeqFilterType.HSQ -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
        }

        val w = 2.0 * PI * freqHz.coerceIn(10.0, sampleRateHz * 0.49) / sampleRateHz
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val numMagSq = (numRe * numRe + numIm * numIm).coerceAtLeast(1e-18)
        val denMagSq = (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18)
        return 10.0 * log10(numMagSq / denMagSq)
    }

    /**
     * 计算 ISO 226 Fletcher-Munson 动态等响度补偿（低音量温柔抬升低频与极高频，>=80% 自动归零平直）。
     */
    fun evaluateAdaptiveLoudnessAt(
        freqHz: Double,
        volumePercent: Int,
        intensity: Float = 0.65f
    ): Float {
        val vol = volumePercent.coerceIn(0, 100)
        if (vol >= 80) return 0f
        val deficit = ((80 - vol) / 65f).coerceIn(0f, 1f) * intensity.coerceIn(0.1f, 1f)
        val f = freqHz.coerceIn(20.0, 20_000.0)
        val bassBoost = when {
            f <= 60.0 -> 6.8f
            f < 260.0 -> {
                val u = (ln(260.0 / f) / ln(260.0 / 60.0)).toFloat().coerceIn(0f, 1f)
                6.8f * u * u
            }
            else -> 0f
        }
        val trebleBoost = when {
            f >= 12_000.0 -> 4.0f
            f > 3500.0 -> {
                val u = (ln(f / 3500.0) / ln(12_000.0 / 3500.0)).toFloat().coerceIn(0f, 1f)
                4.0f * u * u
            }
            else -> 0f
        }
        return ((bassBoost + trebleBoost) * deficit).coerceIn(0f, 7.5f)
    }

    /**
     * 计算 Headphone Crossfeed（耳机声场交叉馈送）自然音箱频响轮廓补偿（dB）：
     * 模拟音箱低频耦合温暖度与减少耳道 2.5~4kHz 压迫感，缓解头中效应。
     */
    fun evaluateCrossfeedContourAt(
        freqHz: Double,
        level: Float = 0.45f,
        cutoffHz: Int = 700
    ): Float {
        val lvl = level.coerceIn(0.1f, 0.9f)
        val fc = cutoffHz.toDouble().coerceIn(400.0, 1200.0)
        val f = freqHz.coerceIn(20.0, 20_000.0)
        val lowWarmth = if (f < fc) {
            val u = ((ln(fc / f)) / ln(fc / 60.0)).toFloat().coerceIn(0f, 1f)
            2.6f * lvl * u
        } else 0f
        // 对耳道 3kHz 压迫谷微幅舒缓、同时补足 10kHz+ 远场空间空气感
        val presenceEase = -1.8f * lvl * kotlin.math.exp(-((ln(f / 3200.0)) * (ln(f / 3200.0))) / 0.25).toFloat()
        val airLift = if (f > 7500.0) {
            1.4f * lvl * ((ln(f / 7500.0)) / ln(16_000.0 / 7500.0)).toFloat().coerceIn(0f, 1f)
        } else 0f
        return (lowWarmth + presenceEase + airLift).coerceIn(-4f, 4f)
    }

    /**
     * 计算指定 PEQ 曲线 + 可选单声道耳道补偿 + 可选 ISO 226 动态等响度 + 可选 Crossfeed 轮廓在各 Post-EQ 频段中心点处的总增益数组（dB）。
     */
    fun evaluateChannelPostEqGains(
        peqBands: List<PeqBand>,
        earOffsets8Db: List<Float>?,
        cutoffs: FloatArray = POST_EQ_24_CUTOFFS_HZ,
        adaptiveLoudnessEnabled: Boolean = false,
        mediaVolumePercent: Int = 80,
        adaptiveLoudnessIntensity: Float = 0.65f,
        crossfeedEnabled: Boolean = false,
        crossfeedLevel: Float = 0.45f,
        crossfeedCutoffHz: Int = 700
    ): FloatArray {
        val out = FloatArray(cutoffs.size)
        for (i in cutoffs.indices) {
            val prevCutoff = if (i == 0) 20.0 else cutoffs[i - 1].toDouble()
            val curCutoff = cutoffs[i].toDouble()
            val centerHz = sqrt(prevCutoff * curCutoff)
            var sumDb = 0.0
            for (band in peqBands) {
                sumDb += evalBiquadMagnitudeDb(band, centerHz, 48_000.0)
            }
            if (!earOffsets8Db.isNullOrEmpty()) {
                sumDb += interpolateEarOffsetsDb(centerHz.toFloat(), earOffsets8Db).toDouble()
            }
            if (adaptiveLoudnessEnabled) {
                sumDb += evaluateAdaptiveLoudnessAt(centerHz, mediaVolumePercent, adaptiveLoudnessIntensity).toDouble()
            }
            if (crossfeedEnabled) {
                sumDb += evaluateCrossfeedContourAt(centerHz, crossfeedLevel, crossfeedCutoffHz).toDouble()
            }
            out[i] = sumDb.toFloat().coerceIn(-15f, 15f)
        }
        return out
    }

    fun interpolateEarOffsetsDb(targetHz: Float, offsets8Db: List<Float>): Float {
        val anchors = EAR_CALIBRATION_FREQS_HZ
        val safe = List(anchors.size) { idx -> offsets8Db.getOrElse(idx) { 0f }.coerceIn(-9f, 9f) }
        if (targetHz <= anchors.first()) return safe.first()
        if (targetHz >= anchors.last()) return safe.last()
        for (i in 0 until anchors.lastIndex) {
            val f0 = anchors[i].toFloat()
            val f1 = anchors[i + 1].toFloat()
            if (targetHz in f0..f1) {
                val t = (ln(targetHz.toDouble()) - ln(f0.toDouble())) /
                    (ln(f1.toDouble()) - ln(f0.toDouble()))
                return (safe[i] + (safe[i + 1] - safe[i]) * t.toFloat()).coerceIn(-9f, 9f)
            }
        }
        return safe.last()
    }

    private fun interpolatePoints(targetHz: Float, points: List<Pair<Float, Float>>): Float {
        if (targetHz <= points.first().first) return points.first().second
        if (targetHz >= points.last().first) return points.last().second
        for (i in 0 until points.lastIndex) {
            val (f0, g0) = points[i]
            val (f1, g1) = points[i + 1]
            if (targetHz in f0..f1 && f1 > f0) {
                val t = (ln(targetHz.toDouble()) - ln(f0.toDouble())) /
                    (ln(f1.toDouble()) - ln(f0.toDouble()))
                return g0 + (g1 - g0) * t.toFloat()
            }
        }
        return points.last().second
    }

    /**
     * 综合计算 Pre-EQ (10段图形均衡)、PEQ (RBJ Biquad)、左右耳独立补偿与前后级增益的复合幅频响应曲线（dB），
     * 返回 (左声道 dB 列表, 右声道 dB 列表)，供 AudioLabScreen Bode 图与测试共用。
     */
    fun evaluateCompositeBodeCurve(
        settings: AudioFxSettings,
        freqsHz: List<Double>,
        mediaVolumePercent: Int = 80
    ): Pair<List<Float>, List<Float>> {
        val clean = settings.sanitized()
        if (clean.abBypassPreview) {
            val flat = List(freqsHz.size) { 0f }
            return flat to flat
        }
        val bands10 = AudioFxManager.resolveBands10ForSettings(clean)
        val allPeq = clean.savedPeqProfiles + BUILT_IN_HEADSET_PRESETS
        val activePeq = if (clean.peqEnabled) {
            allPeq.firstOrNull { it.id == clean.activePeqProfileId }
        } else null
        val (leftInputGain, rightInputGain) = AudioFxManager.computeChannelInputGainsDb(
            preAmpDb = (clean.preAmpDb + (activePeq?.preampDb ?: 0f)).coerceIn(-18f, 6f),
            channelBalanceDb = clean.channelBalanceDb
        )

        val leftCurve = ArrayList<Float>(freqsHz.size)
        val rightCurve = ArrayList<Float>(freqsHz.size)
        for (f in freqsHz) {
            var base = 0.0
            if (clean.eqEnabled) {
                base += AudioFxManager.interpolateBandGain10Db(f.toFloat(), bands10).toDouble()
            }
            if (activePeq != null) {
                for (band in activePeq.bands) {
                    base += evalBiquadMagnitudeDb(band, f, 48_000.0)
                }
            }
            if (clean.adaptiveLoudnessEnabled) {
                base += evaluateAdaptiveLoudnessAt(f, mediaVolumePercent, clean.adaptiveLoudnessIntensity).toDouble()
            }
            if (clean.crossfeedEnabled) {
                base += evaluateCrossfeedContourAt(f, clean.crossfeedLevel, clean.crossfeedCutoffHz).toDouble()
            }
            val earLeft = if (clean.earCalibration.enabled) {
                interpolateEarOffsetsDb(f.toFloat(), clean.earCalibration.leftOffsetsDb).toDouble()
            } else 0.0
            val earRight = if (clean.earCalibration.enabled) {
                interpolateEarOffsetsDb(f.toFloat(), clean.earCalibration.rightOffsetsDb).toDouble()
            } else 0.0
            leftCurve += (base + earLeft + leftInputGain).toFloat().coerceIn(-18f, 18f)
            rightCurve += (base + earRight + rightInputGain).toFloat().coerceIn(-18f, 18f)
        }
        return leftCurve to rightCurve
    }
}

package com.bha.assistant.audio

import kotlin.math.max
import kotlin.math.sqrt

data class BeatOnsetOutput(
    val beatPulse: Float = 0f,
    val bassPunch: Float = 0f,
    val isBeatHit: Boolean = false,
    val beatCount: Long = 0L,
    val fluxScore: Float = 0f
)

/**
 * 纯 Kotlin 实时瞬态鼓点检测器（Spectral Flux + 自适应滚动均值方差阈值 + 冷却防连击）：
 * - 聚焦低频底鼓与中低频军鼓能量段（bins 0..24），计算半波整流正谱通量；
 * - 维护平滑衰减的 beatPulse (0..1) 与 bassPunch，驱动喷泉冲顶、花火绽放与激光加速踩点律动。
 */
class BeatOnsetDetector(
    private val historyWindow: Int = 24,
    private val thresholdSigma: Float = 1.40f,
    private val minFluxTrigger: Float = 0.065f,
    private val cooldownMs: Long = 145L
) {
    private val prevLowBins = FloatArray(28)
    private val fluxHistory = FloatArray(historyWindow.coerceAtLeast(8))
    private var historyCursor = 0
    private var historyFilled = 0
    private var lastBeatAtMs = -10_000L
    private var currentPulse = 0f
    private var beatCounter = 0L

    fun reset() {
        prevLowBins.fill(0f)
        fluxHistory.fill(0f)
        historyCursor = 0
        historyFilled = 0
        lastBeatAtMs = -10_000L
        currentPulse = 0f
        beatCounter = 0L
    }

    fun step(
        bars: List<Float>,
        nowMs: Long,
        frameIntervalMs: Long = 16L,
        isSilent: Boolean = false
    ): BeatOnsetOutput {
        val decayRate = 0.86f
        val steps = (frameIntervalMs / 16f).coerceIn(0.25f, 3.0f)
        var decayMul = 1f
        var rem = steps
        while (rem >= 1f) {
            decayMul *= decayRate
            rem -= 1f
        }
        if (rem > 0.01f) {
            decayMul *= (1f - (1f - decayRate) * rem)
        }
        currentPulse *= decayMul

        if (isSilent || bars.isEmpty()) {
            prevLowBins.fill(0f)
            return BeatOnsetOutput(
                beatPulse = currentPulse.coerceIn(0f, 1f),
                bassPunch = 0f,
                isBeatHit = false,
                beatCount = beatCounter,
                fluxScore = 0f
            )
        }

        val checkBins = minOf(prevLowBins.size, bars.size, 26)
        var weightedFlux = 0f
        var bassSum = 0f
        for (i in 0 until checkBins) {
            val v = bars[i].coerceIn(0f, 1.5f)
            // 低频（前 10 段）权重更高，突出底鼓瞬态冲击
            val weight = when {
                i < 8 -> 1.45f
                i < 16 -> 1.0f
                else -> 0.55f
            }
            val diff = v - prevLowBins[i]
            if (diff > 0f) {
                weightedFlux += diff * weight
            }
            if (i < 12) bassSum += v
            prevLowBins[i] = v
        }
        val normFlux = (weightedFlux / 6.5f).coerceIn(0f, 2.5f)
        val bassPunch = (bassSum / 12f).coerceIn(0f, 1.25f)

        fluxHistory[historyCursor] = normFlux
        historyCursor = (historyCursor + 1) % fluxHistory.size
        if (historyFilled < fluxHistory.size) historyFilled++

        var mean = 0f
        for (i in 0 until historyFilled) mean += fluxHistory[i]
        mean /= historyFilled.coerceAtLeast(1)

        var varSum = 0f
        for (i in 0 until historyFilled) {
            val d = fluxHistory[i] - mean
            varSum += d * d
        }
        val stdDev = sqrt((varSum / historyFilled.coerceAtLeast(1)).toDouble()).toFloat()
        val adaptiveThreshold = max(minFluxTrigger, mean + thresholdSigma * stdDev)

        val isHit = historyFilled >= 4 &&
            normFlux >= adaptiveThreshold &&
            (nowMs - lastBeatAtMs) >= cooldownMs

        if (isHit) {
            lastBeatAtMs = nowMs
            beatCounter++
            val hitStrength = ((normFlux - mean) / adaptiveThreshold.coerceAtLeast(0.05f)).coerceIn(0.68f, 1f)
            currentPulse = max(currentPulse, hitStrength)
        } else if (bassPunch > 0.65f) {
            currentPulse = max(currentPulse, (bassPunch - 0.55f) * 0.45f)
        }

        return BeatOnsetOutput(
            beatPulse = currentPulse.coerceIn(0f, 1f),
            bassPunch = bassPunch,
            isBeatHit = isHit,
            beatCount = beatCounter,
            fluxScore = normFlux
        )
    }
}

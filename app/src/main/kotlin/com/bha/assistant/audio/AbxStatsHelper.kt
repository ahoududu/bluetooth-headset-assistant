package com.bha.assistant.audio

import kotlin.math.pow

/**
 * 发烧级 ABX 双盲听测统计学计算引擎（精确二项式检验 Binomial Test）：
 * - 计算在纯随机盲猜 (p=0.5) 下命中 >= correct / total 的单侧显著性 p 值；
 * - p < 0.05 视为存在统计学显著听感可辨度。
 */
object AbxStatsHelper {

    fun computeOneSidedPValue(totalTrials: Int, correctTrials: Int): Double {
        if (totalTrials <= 0) return 1.0
        val kMin = correctTrials.coerceIn(0, totalTrials)
        if (kMin == 0) return 1.0
        var sum = 0.0
        val base = 0.5.pow(totalTrials.toDouble())
        for (k in kMin..totalTrials) {
            sum += binomialCoeff(totalTrials, k) * base
        }
        return sum.coerceIn(0.0, 1.0)
    }

    fun formatConclusion(totalTrials: Int, correctTrials: Int): String {
        if (totalTrials < 5) {
            return "已完成 $correctTrials / $totalTrials 轮（建议至少完成 8 轮形成统计结论）"
        }
        val p = computeOneSidedPValue(totalTrials, correctTrials)
        val pct = (correctTrials * 100f / totalTrials).toInt()
        val pStr = String.format(java.util.Locale.ROOT, "%.4f", p)
        return when {
            p <= 0.01 -> "命中 $correctTrials/$totalTrials ($pct%, p=$pStr) · 极显著可辨（能明确听出差异）"
            p <= 0.05 -> "命中 $correctTrials/$totalTrials ($pct%, p=$pStr) · 达到显著阈值 (p<=0.05)"
            else -> "命中 $correctTrials/$totalTrials ($pct%, p=$pStr) · 未达显著差异（接近盲听随机）"
        }
    }

    private fun binomialCoeff(n: Int, k: Int): Double {
        val m = minOf(k, n - k)
        var res = 1.0
        for (i in 1..m) {
            res = res * (n - m + i) / i
        }
        return res
    }
}

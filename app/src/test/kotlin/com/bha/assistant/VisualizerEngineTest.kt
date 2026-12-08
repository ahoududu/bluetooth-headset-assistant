package com.bha.assistant

import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.data.model.VisualizerLayoutOps
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerPresets
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class VisualizerEngineTest {

    @Test
    fun visualizerLayoutOps_packIntoRowsHandlesSpansAndReordering() {
        val base = VisualizerPresets.hiResAnalyzer()
        // hiResAnalyzer: [widthCols12=12, widthCols12=8, widthCols12=4]
        val rows12 = VisualizerLayoutOps.packIntoRows12(base, legacyGridColumns = 2, isCompact = false)
        assertEquals(2, rows12.size)
        assertEquals(1, rows12[0].size) // 全宽 12/12 占满第一行
        assertEquals(2, rows12[1].size) // 8/12 + 4/12 并排占第二行

        val rowsCompact = VisualizerLayoutOps.packIntoRows12(base, legacyGridColumns = 2, isCompact = true)
        assertEquals(3, rowsCompact.size)

        // 兼容旧版持久化数据（widthCols12 == 0 时按 widthSpan 与 legacyGridColumns 换算）
        val legacyMod = VisualizerModuleConfig(
            id = "legacy_1",
            type = VisualizerWidgetType.VU_METER,
            widthSpan = 1,
            widthCols12 = 0
        )
        assertEquals(6, legacyMod.effectiveCols12(legacyGridColumns = 2))
        assertEquals(4, legacyMod.effectiveCols12(legacyGridColumns = 3))

        val moved = VisualizerLayoutOps.moveModule(base, base[2].id, -1)
        assertEquals(base[2].id, moved[1].id)

        val resized = VisualizerLayoutOps.resizeModule(
            moved,
            moved[0].id,
            widthSpan = 9,
            heightDp = 999,
            widthCols12 = 8
        )
        assertEquals(8, resized[0].widthCols12)
        assertEquals(VisualizerLayoutOps.MAX_HEIGHT_DP, resized[0].heightDp)

        val added = VisualizerLayoutOps.addModule(resized, VisualizerWidgetType.LISSAJOUS_PHASE, newId = "custom_phase")
        assertEquals(4, added.size)
        assertEquals("custom_phase", added.last().id)

        val duped = VisualizerLayoutOps.duplicateModule(added, "custom_phase", newId = "custom_phase_2")
        assertEquals(5, duped.size)
        assertEquals("custom_phase_2", duped[4].id)

        val removed = VisualizerLayoutOps.removeModule(duped, "custom_phase")
        assertEquals(4, removed.size)
        assertFalse(removed.any { it.id == "custom_phase" })
        assertEquals(10, VisualizerWidgetType.entries.size)
    }

    @Test
    fun audioSpectrumMonitor_computesWaveformZeroCrossingAndLevels() {
        // 构造一个无符号 8-bit 正弦波（中心 128，振幅 64），包含先负后正的过零点
        val rawWave = ByteArray(128) { idx ->
            val v = (128 + 64 * sin((idx - 10) * 0.25)).toInt().coerceIn(0, 255)
            v.toByte()
        }

        val wave = AudioSpectrumMonitor.computeWaveformSamples(rawWave, sampleCount = 64)
        assertEquals(64, wave.size)
        assertTrue(wave.all { it in -1f..1f })
        // 上升沿触发后第一个采样点应大于 0
        assertTrue(wave.first() > 0f)

        val (rms, peak, dbfs) = AudioSpectrumMonitor.computeAudioLevels(rawWave)
        assertTrue(rms in 0.2f..0.6f)
        assertTrue(peak in 0.4f..0.6f)
        assertTrue(dbfs in -12f..-2f)

        val silentWave = ByteArray(64) { 128.toByte() }
        val (sRms, sPeak, sDbfs) = AudioSpectrumMonitor.computeAudioLevels(silentWave)
        assertEquals(0f, sRms, 0.001f)
        assertEquals(0f, sPeak, 0.001f)
        assertEquals(-60f, sDbfs, 0.001f)
    }

    @Test
    fun resampleBarsAndDemoFrame_produceBoundedConsistentOutput() {
        val bars48 = List(48) { idx -> (idx + 1) / 48f }
        val resampled16 = AudioSpectrumMonitor.resampleBars(bars48, 16)
        assertEquals(16, resampled16.size)
        assertTrue(resampled16.last() >= resampled16.first())

        val demo = AudioSpectrumMonitor.generateDemoFrame(1.25f)
        assertEquals(48, demo.fftBars48.size)
        assertEquals(96, demo.waveform.size)
        assertFalse(demo.isSilent)
        assertTrue(demo.fftBars48.all { it in 0f..1f })
    }

    @Test
    fun smoothSpectrumBarsAndHighSampleRateMapping_preventSpikesAndBlankTreble() {
        val prev = FloatArray(16) { 0.2f }
        val spike = List(16) { 1.0f }
        val afterAttack = AudioSpectrumMonitor.smoothSpectrumBars(
            previous = prev,
            target = spike,
            attackAlpha = 0.36f,
            decayAlpha = 0.14f
        )
        // 单帧突变不应直接跳满 1.0，而是平稳过渡
        assertTrue(afterAttack[0] in 0.45f..0.55f)

        val drop = List(16) { 0f }
        val afterDecay = AudioSpectrumMonitor.smoothSpectrumBars(
            previous = prev,
            target = drop,
            attackAlpha = 0.36f,
            decayAlpha = 0.14f
        )
        assertTrue(afterDecay[0] in 0.38f..0.46f)

        // 模拟 192kHz 混音下 1024 点 FFT：能量集中在 10kHz（bin ~53），验证高频柱能正确响应而非空转
        val fft1024 = ByteArray(1024)
        fft1024[53 * 2] = 60
        fft1024[53 * 2 + 1] = 20
        val barsAt192k = AudioSpectrumMonitor.computeSpectrumBars(fft1024, barCount = 32, sampleRateHz = 192_000)
        assertEquals(32, barsAt192k.size)
        // 后半区（中高频）应出现明显响应，且低频不会因为未映射而饱和
        assertTrue(barsAt192k.subList(16, 32).max() > 0.45f)
        assertTrue(barsAt192k[0] < 0.05f)

        // 测试子频段裁剪 + 增益倍率（专注低音 50..320Hz 与高频 3k..18kHz）
        val boostedHigh = AudioSpectrumMonitor.extractModuleBars(
            bars48 = barsAt192k.let { AudioSpectrumMonitor.computeSpectrumBars(fft1024, 48, 192_000) },
            targetCount = 24,
            minFreqHz = 3000,
            maxFreqHz = 18000,
            gainMultiplier = 1.5f
        )
        assertEquals(24, boostedHigh.size)
        assertTrue(boostedHigh.max() > 0.55f)
        assertTrue(boostedHigh.all { it in 0f..1f })
    }

    @Test
    fun widgetVisualizerStylesAndRefreshModes_coverAllTenTypesAndSmoothIntervals() {
        val mapped = WidgetVisualizerStyle.entries.map { it.toWidgetType() }.toSet()
        assertEquals(VisualizerWidgetType.entries.toSet(), mapped)
        assertEquals(10, WidgetVisualizerStyle.entries.size)
        assertEquals(5, WidgetRefreshMode.entries.size)
        assertEquals(4, StudioFpsMode.entries.size)
        assertTrue(WidgetRefreshMode.ULTRA_30HZ.intervalMs <= 35L)
        assertTrue(WidgetRefreshMode.HIGH_20HZ.intervalMs <= 50L)
        assertTrue(StudioFpsMode.FPS_120.intervalMs <= 10L)

        val alpha120 = AudioSpectrumMonitor.scaleAlphaForFps(0.36f, StudioFpsMode.FPS_120.intervalMs)
        val alpha60 = AudioSpectrumMonitor.scaleAlphaForFps(0.36f, StudioFpsMode.FPS_60.intervalMs)
        val alpha30 = AudioSpectrumMonitor.scaleAlphaForFps(0.36f, StudioFpsMode.FPS_30.intervalMs)
        assertTrue(alpha120 < alpha60 && alpha60 < alpha30)
        assertTrue(WidgetRefreshMode.entries.all { it.shortLabel.endsWith("Hz") })
    }

    @Test
    fun zeroAllocDspAndLayoutEdgeCases_behaveSafely() {
        val raw = ByteArray(1024)
        for (k in 4 until 80) {
            raw[2 * k] = (40 - k / 3).coerceAtLeast(5).toByte()
        }
        val bars48 = AudioSpectrumMonitor.computeSpectrumBars(raw, 48, 96_000)
        val arr48 = bars48.toFloatArray()
        val out = FloatArray(32)
        val count = AudioSpectrumMonitor.extractModuleBarsInto(
            bars48 = arr48,
            out = out,
            targetCount = 32,
            minFreqHz = 250,
            maxFreqHz = 4000,
            gainMultiplier = 1.4f
        )
        assertEquals(32, count)
        val expected = AudioSpectrumMonitor.extractModuleBars(bars48, 32, 250, 4000, 1.4f)
        for (i in 0 until 32) {
            assertEquals(expected[i], out[i], 0.0001f)
        }

        val smoothBuf = FloatArray(12) { 0.5f }
        AudioSpectrumMonitor.smoothSpectrumBarsInPlace(smoothBuf, bars48, 0.5f, 0.2f)
        assertTrue(smoothBuf.all { it in 0f..1f })

        val badConfig = VisualizerModuleConfig(
            id = "bad",
            type = VisualizerWidgetType.RADIAL_SPECTRUM,
            widthCols12 = 1,
            heightDp = 10,
            barCount = 2,
            gainMultiplier = 9f,
            minFreqHz = 20_000,
            maxFreqHz = 100
        ).sanitized()
        assertEquals(3, badConfig.widthCols12)
        assertEquals(VisualizerLayoutOps.MIN_HEIGHT_DP, badConfig.heightDp)
        assertEquals(16, badConfig.barCount)
        assertEquals(2.5f, badConfig.gainMultiplier, 0.001f)
        assertTrue(badConfig.maxFreqHz >= badConfig.minFreqHz + 100)

        val ms = VisualizerPresets.masteringSuiteSix()
        assertEquals(5, ms.size)
        val ambient = VisualizerPresets.ambientDesk()
        assertEquals(4, ambient.size)
        assertEquals(ms, VisualizerLayoutOps.moveModule(ms, "non_existent", -1))
        assertEquals(ms, VisualizerLayoutOps.duplicateModule(ms, "non_existent"))
    }
}

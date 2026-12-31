package com.bha.assistant

import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.data.model.CompositeWidgetInstanceConfig
import com.bha.assistant.data.model.HubInfoModule
import com.bha.assistant.data.model.HubQuickAction
import com.bha.assistant.data.model.HubWidgetTemplate
import com.bha.assistant.data.model.VisualizerLayoutOps
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerPresets
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.StudioFpsMode
import com.bha.assistant.data.model.WidgetRefreshMode
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.widget.SharedWidgetSizeTier
import com.bha.assistant.widget.WidgetSizeResolver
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
        assertEquals(33, VisualizerWidgetType.entries.size)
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
        assertTrue(barsAt192k.subList(16, 32).max() > 0.38f)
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
    fun widgetVisualizerStylesAndRefreshModes_coverAllTwentyEightTypesAndSmoothIntervals() {
        val mapped = WidgetVisualizerStyle.entries.map { it.toWidgetType() }.toSet()
        assertEquals(VisualizerWidgetType.entries.toSet(), mapped)
        assertEquals(33, WidgetVisualizerStyle.entries.size)
        assertEquals(10, VisualizerPalette.entries.size)
        assertEquals(8, WidgetRefreshMode.entries.size)
        assertEquals(4, StudioFpsMode.entries.size)
        assertTrue(WidgetRefreshMode.MAX_120HZ.intervalMs <= 10L)
        assertTrue(WidgetRefreshMode.HIGH_60HZ.intervalMs <= 18L)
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

    @Test
    fun bentoSkylinePacking_spansMultipleRowsLikeHtmlRowspanAndSupportsDragMoveTo() {
        // 左侧高模块（420）占两行高度，右侧连续堆叠两个矮模块（200 + 20 + 200 = 420），总高应保持 420 而非 640
        val twoRowPack = VisualizerLayoutOps.computeBentoPlacements(
            itemIds = listOf("tall", "short1", "short2"),
            colSpans = listOf(6, 6, 6),
            itemHeightsPx = listOf(420, 200, 200),
            totalWidthPx = 1200,
            gapPx = 20
        )
        assertEquals(3, twoRowPack.placements.size)
        val pTall = twoRowPack.placements[0]
        val pShort1 = twoRowPack.placements[1]
        val pShort2 = twoRowPack.placements[2]
        assertEquals(0, pTall.colStart)
        assertEquals(0, pTall.yPx)
        assertEquals(6, pShort1.colStart)
        assertEquals(0, pShort1.yPx)
        assertEquals(6, pShort2.colStart)
        assertEquals(220, pShort2.yPx)
        assertEquals(420, twoRowPack.totalHeightPx)

        // 占 3 行的极高模块（380）旁自动堆叠 3 个 120 高模块（120 + 10 + 120 + 10 + 120 = 380）
        val threeRowPack = VisualizerLayoutOps.computeBentoPlacements(
            itemIds = listOf("tall3", "s1", "s2", "s3"),
            colSpans = listOf(4, 8, 8, 8),
            itemHeightsPx = listOf(380, 120, 120, 120),
            totalWidthPx = 1200,
            gapPx = 10
        )
        assertEquals(0, threeRowPack.placements[1].yPx)
        assertEquals(130, threeRowPack.placements[2].yPx)
        assertEquals(260, threeRowPack.placements[3].yPx)
        assertEquals(380, threeRowPack.totalHeightPx)

        val list = VisualizerPresets.foobarClassicFour()
        val reordered = VisualizerLayoutOps.moveModuleTo(list, list[0].id, list[3].id)
        assertEquals(list[0].id, reordered[3].id)
        assertEquals(list[1].id, reordered[0].id)

        // 验证 128 段高精度 FFT 频谱与 128 段输出
        val demo128 = AudioSpectrumMonitor.generateDemoFrame(0.8f)
        assertEquals(AudioSpectrumMonitor.SPECTRUM_BINS, demo128.fftBars128.size)
        val out128 = FloatArray(128)
        val n = AudioSpectrumMonitor.extractModuleBarsInto(
            bars48 = demo128.fftBars128.toFloatArray(),
            out = out128,
            targetCount = 128,
            minFreqHz = 50,
            maxFreqHz = 18000,
            gainMultiplier = 1.2f
        )
        assertEquals(128, n)
        assertTrue(out128.all { it in 0f..1f })
    }

    @Test
    fun peakFrequencyDetectionAndBandCrest_workAndPresetsSanitizeParameters() {
        val testBars = FloatArray(48) { idx -> if (idx == 24) 0.92f else 0.05f }
        val (peakHz, noteName) = AudioSpectrumMonitor.detectPeakFrequencyAndNote(
            bars = testBars,
            minFreqHz = 20,
            maxFreqHz = 20000
        )
        assertTrue(peakHz in 400..1200)
        assertTrue(noteName != "--" && noteName.isNotBlank())

        val (lowAvg, midAvg, highAvg) = AudioSpectrumMonitor.computeBandEnergyAndCrest(
            bars = testBars,
            rmsLevel = 0.25f,
            peakLevel = 0.90f
        )
        assertTrue(midAvg > lowAvg)
        assertTrue(midAvg > highAvg)

        val cyber4 = VisualizerPresets.cyberRidgeFour()
        val mastering6 = VisualizerPresets.masteringProSix()
        val rainbow4 = VisualizerPresets.rainbowShowcaseFour()
        val cosmic5 = VisualizerPresets.cosmicShowcaseFive()
        val fountain4 = VisualizerPresets.fountainShowcaseFour()
        assertEquals(4, cyber4.size)
        assertEquals(6, mastering6.size)
        assertEquals(5, rainbow4.size)
        assertEquals(5, cosmic5.size)
        assertEquals(4, fountain4.size)
        assertEquals(VisualizerWidgetType.RAINBOW_FOUNTAIN, rainbow4.first().type)
        assertEquals(VisualizerPalette.RAINBOW_PRISM, rainbow4.first().palette)
        assertEquals(VisualizerWidgetType.HORIZON_REFLECTION, cosmic5.first().type)
        assertEquals(VisualizerWidgetType.MUSIC_FOUNTAIN, fountain4.first().type)

        val clamped = VisualizerModuleConfig(
            id = "clamp_test",
            type = VisualizerWidgetType.FLOATING_PARTICLE_SPECTRUM,
            title = "Test",
            minFreqHz = 5,
            maxFreqHz = 30000,
            cornerRadiusDp = 99f,
            barGapDp = 0.1f,
            glowIntensity = 3.5f
        ).sanitized()
        assertTrue(clamped.minFreqHz >= 20)
        assertTrue(clamped.maxFreqHz <= 20000)
        assertTrue(clamped.cornerRadiusDp in 0f..12f)
        assertTrue(clamped.barGapDp in 0.5f..8f)
        assertTrue(clamped.glowIntensity in 0f..1f)
    }

    @Test
    fun widgetSizeResolver_mapsDiverseLauncherDimensionsToExpectedTiers() {
        assertEquals(SharedWidgetSizeTier.STANDARD, WidgetSizeResolver.resolveTier(null, SharedWidgetSizeTier.STANDARD))
        assertEquals(SharedWidgetSizeTier.MINI, WidgetSizeResolver.resolveTierFromDp(160, 75))
        assertEquals(SharedWidgetSizeTier.MINI, WidgetSizeResolver.resolveTierFromDp(180, 180))
        assertEquals(SharedWidgetSizeTier.BAR, WidgetSizeResolver.resolveTierFromDp(320, 82))
        assertEquals(SharedWidgetSizeTier.STANDARD, WidgetSizeResolver.resolveTierFromDp(320, 140))
        assertEquals(SharedWidgetSizeTier.LARGE, WidgetSizeResolver.resolveTierFromDp(340, 220))
    }

    @Test
    fun perWidgetInstanceAndComposableHubConfigs_isolateInstancesAndClampLimits() {
        val base = VisualizerWorkspaceConfig(
            desktopWidgetStyle = WidgetVisualizerStyle.SPECTRUM_PEAK,
            desktopWidgetPalette = VisualizerPalette.CYBER_CYAN,
            desktopWidgetOpacityPercent = 80,
            widgetVisualizerInstances = mapOf(
                "101" to WidgetVisualizerInstanceConfig(
                    style = WidgetVisualizerStyle.SPECTROGRAM,
                    palette = VisualizerPalette.THERMAL_FIRE,
                    minFreqHz = 5,
                    maxFreqHz = 25000,
                    barCount = 999,
                    gainMultiplier = 5.0f,
                    opacityPercent = 45
                ),
                "102" to WidgetVisualizerInstanceConfig(
                    style = WidgetVisualizerStyle.RADIAL_SPECTRUM,
                    palette = VisualizerPalette.NEON_VIOLET,
                    minimalMode = true
                )
            ),
            compositeWidgetInstances = mapOf(
                "201" to CompositeWidgetInstanceConfig(
                    customTitle = "我的组合看板",
                    infoModules = HubInfoModule.entries + HubInfoModule.entries,
                    quickActions = HubQuickAction.entries,
                    opacityPercent = 120,
                    darkTheme = true
                )
            )
        ).sanitized()

        val inst101 = base.visualizerInstanceOrDefault(101)
        val inst102 = base.visualizerInstanceOrDefault(102)
        val instDefault = base.visualizerInstanceOrDefault(999)

        assertEquals(WidgetVisualizerStyle.SPECTROGRAM, inst101.style)
        assertEquals(VisualizerPalette.THERMAL_FIRE, inst101.palette)
        assertEquals(20, inst101.minFreqHz)
        assertEquals(20_000, inst101.maxFreqHz)
        assertEquals(96, inst101.barCount)
        assertEquals(2.2f, inst101.gainMultiplier, 0.001f)
        assertEquals(45, inst101.opacityPercent)

        assertEquals(WidgetVisualizerStyle.RADIAL_SPECTRUM, inst102.style)
        assertTrue(inst102.minimalMode)
        assertEquals(WidgetVisualizerStyle.SPECTRUM_PEAK, instDefault.style)
        assertEquals(80, instDefault.opacityPercent)

        val comp201 = base.compositeInstanceOrDefault(201, HubWidgetTemplate.COMPOSITE_HUB)
        val compDefaultInfo = base.compositeInstanceOrDefault(301, HubWidgetTemplate.INFO_LINK)
        val compDefaultQuick = base.compositeInstanceOrDefault(302, HubWidgetTemplate.QUICK_CONTROLS)

        assertEquals(4, comp201.infoModules.size)
        assertEquals(8, comp201.quickActions.size)
        assertEquals(100, comp201.opacityPercent)
        assertTrue(comp201.darkTheme)
        assertEquals(HubWidgetTemplate.INFO_LINK.defaultInfoModules, compDefaultInfo.infoModules)
        assertTrue(compDefaultQuick.infoModules.isEmpty())
        assertEquals(8, compDefaultQuick.quickActions.size)
    }

    @Test
    fun computeWaveformSamples_preservesFullWindowWhenTriggerOccursLate() {
        // 前 470 点为平直负低谷触发武装区，第 480 点跨越零点上升沿，之后是高幅正弦波
        val rawWave = ByteArray(1024) { idx ->
            when {
                idx < 480 -> (128 - 20).toByte()
                else -> (128 + (90.0 * sin((idx - 480) * 0.14)).toInt()).coerceIn(0, 255).toByte()
            }
        }
        val samples = AudioSpectrumMonitor.computeWaveformSamples(rawWave, sampleCount = 96)
        assertEquals(96, samples.size)
        val distinctRange = (samples.maxOrNull() ?: 0f) - (samples.minOrNull() ?: 0f)
        // 修复前由于误用 remaining-1 钳位，后半段会全被压成常数死线；修复后应呈现完整峰谷起伏
        assertTrue(distinctRange > 0.8f)
        assertTrue(samples.takeLast(24).distinct().size > 5)
    }

    @Test
    fun computeBentoPlacements_handlesNarrowWidthsWithoutException() {
        val result = VisualizerLayoutOps.computeBentoPlacements(
            itemIds = listOf("a", "b", "c"),
            colSpans = listOf(3, 6, 3),
            itemHeightsPx = listOf(120, 120, 120),
            totalWidthPx = 48,
            gapPx = 36
        )
        assertEquals(3, result.placements.size)
        assertTrue(result.placements.all { it.widthPx >= 1 && it.xPx in 0..47 })
    }

    @Test
    fun extractModuleBarsInto_mapsActualHighSampleRateBounds() {
        // 当 192kHz 1024-pt FFT 实际低频起点 ~150Hz 时，指定提取 150..600Hz 不应被错误映射回 20Hz 起算位置
        val bars = FloatArray(128) { idx -> if (idx < 8) 0.9f else 0.05f }
        val out = FloatArray(16)
        AudioSpectrumMonitor.extractModuleBarsInto(
            bars48 = bars,
            out = out,
            targetCount = 16,
            minFreqHz = 150,
            maxFreqHz = 600,
            gainMultiplier = 1f,
            actualMinFreqHz = 150.0,
            actualMaxFreqHz = 20000.0
        )
        assertTrue(out[0] > 0.8f)
    }

    @Test
    fun visualizerPresets_all17SpecsValidAndNonDestructiveDraftProtection() {
        val specs = VisualizerPresets.ALL_PRESETS
        assertEquals(17, specs.size)
        assertEquals(specs.size, specs.map { it.id }.distinct().size)
        assertEquals(specs.size, specs.map { it.key }.distinct().size)
        specs.forEach { spec ->
            val mods = spec.builder()
            assertTrue("Preset ${spec.name} should not be empty", mods.isNotEmpty())
            mods.forEach { m ->
                assertEquals(m, m.sanitized())
            }
        }

        // 1. 初始手调修改后标记 hasCustomEditsSincePreset + autoSavedCustomModules
        val base = VisualizerWorkspaceConfig(
            modules = VisualizerPresets.foobarClassicFour(),
            activePresetKey = "classic_foobar"
        )
        val editedModules = base.modules.mapIndexed { idx, mod ->
            if (idx == 0) mod.copy(barCount = 96, gainMultiplier = 1.65f, palette = VisualizerPalette.NEON_VIOLET)
            else mod
        }
        val editedState = VisualizerPresets.markEdited(base, editedModules, nowMs = 1000L)
        assertTrue(editedState.hasCustomEditsSincePreset)
        assertEquals(editedModules, editedState.autoSavedCustomModules)

        // 2. 连续点击切换多个内置预置，不应覆盖早前手调好的 autoSavedCustomModules
        val switched1 = VisualizerPresets.applyBuiltIn(editedState, 6, nowMs = 2000L)
        assertEquals("rainbow_showcase", switched1.activePresetKey)
        assertFalse(switched1.hasCustomEditsSincePreset)
        assertEquals(editedModules, switched1.autoSavedCustomModules)
        assertEquals(editedModules, switched1.previousModulesSnapshot)

        val switched2 = VisualizerPresets.applyBuiltIn(switched1, 9, nowMs = 3000L)
        assertEquals("agsl_liquid_art", switched2.activePresetKey)
        assertEquals(editedModules, switched2.autoSavedCustomModules)
        assertEquals(VisualizerPresets.rainbowShowcaseFour(), switched2.previousModulesSnapshot)

        // 3. 撤回切换可回退到上一次方案；恢复最近手调草稿可找回最初自定义的 96 段组合
        val undone = VisualizerPresets.undoLastSwitch(switched2)
        assertEquals("rainbow_showcase", undone.activePresetKey)
        val restoredDraft = VisualizerPresets.restoreAutoSavedDraft(switched2)
        assertEquals(editedModules, restoredDraft.modules)
        assertTrue(restoredDraft.hasCustomEditsSincePreset)

        // 4. 保存为我的组合后，切换至其他内置预置，再随时一键切回我的组合
        val savedCustomState = VisualizerPresets.saveUserPreset(
            cfg = restoredDraft,
            name = "夜景霓虹调音台",
            nowMs = 4000L
        )
        assertEquals(1, savedCustomState.userCustomPresets.size)
        val savedId = savedCustomState.userCustomPresets.first().id
        assertEquals("user:$savedId", savedCustomState.activePresetKey)

        val away = VisualizerPresets.applyBuiltIn(savedCustomState, 15, nowMs = 5000L)
        assertEquals("pure_solo_fountain", away.activePresetKey)
        val backToCustom = VisualizerPresets.applyCustomPreset(away, savedId, nowMs = 6000L)
        assertEquals(editedModules, backToCustom.modules)
        assertEquals("user:$savedId", backToCustom.activePresetKey)

        val deleted = VisualizerPresets.deleteUserPreset(backToCustom, savedId)
        assertTrue(deleted.userCustomPresets.isEmpty())
    }
}

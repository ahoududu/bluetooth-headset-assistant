package com.bha.assistant

import com.bha.assistant.audio.BeatOnsetDetector
import com.bha.assistant.service.MediaSessionRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientAndBeatTest {

    @Test
    fun beatOnsetDetector_triggersOnSuddenLowEndSurgeAndDecaysSmoothly() {
        val detector = BeatOnsetDetector(historyWindow = 16, cooldownMs = 140L)
        val quiet = List(48) { 0.08f }
        var ts = 0L
        repeat(8) {
            val out = detector.step(quiet, nowMs = ts, frameIntervalMs = 16L, isSilent = false)
            assertFalse("稳态安静帧不应误触发鼓点", out.isBeatHit)
            ts += 16L
        }

        // 突然低频冲击（底鼓）
        val kick = List(48) { idx -> if (idx < 10) 0.92f else 0.14f }
        val hitOut = detector.step(kick, nowMs = ts, frameIntervalMs = 16L, isSilent = false)
        assertTrue("低频突增应检测到鼓点触发", hitOut.isBeatHit)
        assertTrue("触发时 beatPulse 应跃升", hitOut.beatPulse >= 0.68f)
        assertEquals(1L, hitOut.beatCount)

        // 冷却期内连续高电平不得连击
        ts += 32L
        val coolOut = detector.step(kick, nowMs = ts, frameIntervalMs = 16L, isSilent = false)
        assertFalse(coolOut.isBeatHit)

        // 回到静默后应平滑衰减
        ts += 160L
        val decayed = detector.step(quiet, nowMs = ts, frameIntervalMs = 160L, isSilent = true)
        assertTrue("静默期 beatPulse 应明显衰减", decayed.beatPulse < hitOut.beatPulse)
    }

    @Test
    fun extractAlbumColorPalette_picksDistinctVibrantColorsFromPixels() {
        // 构造前半暖橙红 + 后半霓虹青蓝的模拟封面像素块
        val pixels = IntArray(24 * 24) { idx ->
            if (idx < 12 * 24) 0xFFFF5722.toInt() else 0xFF00BCD4.toInt()
        }
        val pal = MediaSessionRepository.extractAlbumColorPalette(pixels)
        assertNotEquals(0, pal.lowArgb)
        assertNotEquals(0, pal.midArgb)
        assertNotEquals(pal.lowArgb, pal.midArgb)
        // 背景色应为深色（低亮度），保证暗夜画布对比度
        val bgR = (pal.backgroundArgb ushr 16) and 0xFF
        val bgG = (pal.backgroundArgb ushr 8) and 0xFF
        val bgB = pal.backgroundArgb and 0xFF
        assertTrue("动态背景色亮度应保持低暗夜水准", bgR <= 60 && bgG <= 64 && bgB <= 72)
    }
}

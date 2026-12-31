package com.bha.assistant

import com.bha.assistant.audio.AutoEqDirectoryClient
import com.bha.assistant.data.model.HubQuickAction
import com.bha.assistant.data.model.LastDisconnectRecord
import com.bha.assistant.data.model.UsbDacInfo
import com.bha.assistant.service.LyricsEngine
import com.bha.assistant.sync.LanAudioStreamEngine
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ExtendedCapabilitiesTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun lanAudioStreamEngine_quantizesAndDecodesBars48Accurately() {
        val original = List(48) { idx -> ((idx % 12) / 11f * 1.1f).coerceIn(0f, 1.25f) }
        val hex = LanAudioStreamEngine.encodeBars48ToHex(original)
        assertEquals(96, hex.length)
        val decoded = LanAudioStreamEngine.decodeBars48FromHex(hex)
        assertEquals(48, decoded.size)
        for (i in 0 until 48) {
            assertTrue("频段 $i 量化误差过大: ${original[i]} vs ${decoded[i]}", abs(original[i] - decoded[i]) <= 0.01f)
        }
    }

    @Test
    fun lyricsEngine_parsesMultiTagLrcAndFindsActiveLine() {
        val lrc = """
            [ti:Sample Song]
            [00:05.50]First Line
            [00:12.00][01:02.25]Chorus Line
            [00:25.800]Last Line
        """.trimIndent()
        val lines = LyricsEngine.parseLrc(lrc)
        assertEquals(4, lines.size)
        assertEquals(5_500L, lines[0].timeMs)
        assertEquals("First Line", lines[0].text)
        assertEquals(12_000L, lines[1].timeMs)
        assertEquals("Chorus Line", lines[1].text)
        assertEquals(62_250L, lines[3].timeMs)

        assertEquals(0, LyricsEngine.findActiveLineIndex(lines, 1_000L))
        assertEquals(1, LyricsEngine.findActiveLineIndex(lines, 14_500L))
        assertEquals(2, LyricsEngine.findActiveLineIndex(lines, 30_000L))
        assertEquals(3, LyricsEngine.findActiveLineIndex(lines, 70_000L))
    }

    @Test
    fun autoEqDirectoryClient_parsesMarkdownIndexWithUrlEncoding() {
        val md = """
            # Index
            - [Sony WH-1000XM5](./oratory1990/over-ear/Sony WH-1000XM5)
            - [Sennheiser HD 600](./crinacle/over-ear/Sennheiser HD 600/)
        """.trimIndent()
        val entries = AutoEqDirectoryClient.parseIndexMarkdown(md)
        assertEquals(2, entries.size)
        assertEquals("Sony WH-1000XM5", entries[0].modelName)
        assertEquals("oratory1990", entries[0].sourceLabel)
        assertTrue(entries[0].paramEqFileUrl.endsWith("Sony%20WH-1000XM5%20ParametricEQ.txt"))
        assertEquals("crinacle", entries[1].sourceLabel)
    }

    @Test
    fun usbDacDisconnectMemoryAndQuickActions_areValid() {
        val dac = UsbDacInfo("FiiO KA13", listOf(48000, 96000, 192000), listOf(2), listOf("24-bit", "32-bit"))
        assertEquals(192000, dac.sampleRatesHz.max())

        val disc = LastDisconnectRecord("Sony WH-1000XM5", "AA:BB:CC:DD:EE:FF", 1767000000000L, "Wi-Fi 环境下断开")
        val decoded = json.decodeFromString<LastDisconnectRecord>(json.encodeToString(disc))
        assertEquals(disc, decoded)

        assertTrue(HubQuickAction.entries.contains(HubQuickAction.PEQ_TOGGLE))
        assertTrue(HubQuickAction.entries.contains(HubQuickAction.OPEN_CLOCK_SCREENSAVER))
        assertTrue(HubQuickAction.entries.contains(HubQuickAction.OPEN_LAN_REMOTE))
    }
}

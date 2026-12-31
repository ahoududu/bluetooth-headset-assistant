package com.bha.assistant

import com.bha.assistant.audio.PeqBand
import com.bha.assistant.audio.PeqFilterType
import com.bha.assistant.audio.PeqProfile
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.EarCalibrationConfig
import com.bha.assistant.data.model.FullSyncPayload
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.sync.LanRemoteCommand
import com.bha.assistant.sync.LanSyncAndRemoteManager
import com.bha.assistant.sync.WebDavSyncClient
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncAndRemoteTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun fullSyncPayload_roundTripsPeqEarCalibrationAndWorkspaceConfig() {
        val payload = FullSyncPayload(
            timestampMs = 1_767_000_000_000L,
            sourceDeviceName = "Xiaomi 15",
            deviceRules = listOf(
                DeviceAutoRule(
                    mac = "AA:BB:CC:DD:EE:FF",
                    deviceName = "WH-1000XM5",
                    codecType = 4,
                    codecName = "LDAC",
                    peqProfileId = "builtin_autoeq_xm5"
                )
            ),
            globalSettings = GlobalSettings(adaptiveSamplingEnabled = true, lanRemoteEnabled = true),
            visualizerConfig = VisualizerWorkspaceConfig(
                screensaverClockEnabled = true,
                showNowPlayingOverlay = true
            ),
            audioFxSettings = AudioFxSettings(
                peqEnabled = true,
                activePeqProfileId = "custom_peq_1",
                savedPeqProfiles = listOf(
                    PeqProfile(
                        id = "custom_peq_1",
                        name = "My Harman",
                        preampDb = -4.5f,
                        bands = listOf(PeqBand(1000f, 1.5f, 3.2f, PeqFilterType.PK))
                    )
                ),
                earCalibration = EarCalibrationConfig(
                    enabled = true,
                    leftOffsetsDb = listOf(0f, 0f, 0f, 2.5f, 0f, 0f, 0f, 0f),
                    rightOffsetsDb = List(8) { 0f }
                )
            )
        )

        val encoded = json.encodeToString(payload)
        val decoded = json.decodeFromString<FullSyncPayload>(encoded)
        assertEquals("Xiaomi 15", decoded.sourceDeviceName)
        assertEquals("builtin_autoeq_xm5", decoded.deviceRules.first().peqProfileId)
        assertTrue(decoded.visualizerConfig?.screensaverClockEnabled == true)
        assertTrue(decoded.audioFxSettings?.peqEnabled == true)
        assertEquals(2.5f, decoded.audioFxSettings?.earCalibration?.leftOffsetsDb?.get(3) ?: 0f, 0.01f)
    }

    @Test
    fun webDavSyncClient_resolvesUrlsCleanlyAndLanIpIsValid() {
        assertEquals(
            "http://10.1.1.31:5005/dav/bha/backup.json",
            WebDavSyncClient.resolveTargetUrl("http://10.1.1.31:5005/dav/", "/bha/backup.json")
        )
        val cmd = LanRemoteCommand(LanSyncAndRemoteManager.CMD_NEXT_EFFECT, "")
        val roundTrip = json.decodeFromString<LanRemoteCommand>(json.encodeToString(cmd))
        assertEquals(LanSyncAndRemoteManager.CMD_NEXT_EFFECT, roundTrip.action)
        assertTrue(LanSyncAndRemoteManager.resolveLocalLanIp().isNotBlank())
    }
}

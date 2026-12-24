package com.bha.assistant

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.bha.assistant.bluetooth.CodecConstants
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.DynamicContourMode
import com.bha.assistant.data.model.EqPreset
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.SavedEqProfile
import com.bha.assistant.data.model.VisualizerPalette
import com.bha.assistant.data.model.VisualizerPresets
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.data.store.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newPrefsFile(name: String): File = File(tempFolder.root, "$name.preferences_pb")

    @Test
    fun defaultState_returnsEmptyRulesAndDefaultGlobalSettings() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("defaults") }
        )
        val repo = SettingsRepository(dataStore, backgroundScope)

        assertTrue(repo.getRulesSnapshot().isEmpty())
        assertEquals(GlobalSettings(), repo.getSettingsSnapshot())
        assertNull(repo.findRuleByMac("AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun upsertAndFindRule_isCaseInsensitiveOnMacAndAvoidsDuplicates() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("upsert") }
        )
        val repo = SettingsRepository(dataStore, backgroundScope)

        val rule1 = DeviceAutoRule(
            mac = "AA:BB:CC:11:22:33",
            deviceName = "WH-1000XM5",
            enabled = true,
            codecType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
            codecName = "LDAC",
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = CodecConstants.LDAC_QUALITY_HIGH,
            executionDelayMs = 3000L,
            targetVolumePercent = 60,
            twoStepSwitch = false
        )
        val rule2 = DeviceAutoRule(
            mac = "11:22:33:44:55:66",
            deviceName = "AirPods Pro",
            codecType = CodecConstants.SOURCE_CODEC_TYPE_AAC,
            codecName = "AAC"
        )

        repo.upsertRule(rule1)
        repo.upsertRule(rule2)

        val rulesAfterInsert = repo.getRulesSnapshot()
        assertEquals(2, rulesAfterInsert.size)
        assertEquals("11:22:33:44:55:66", rulesAfterInsert[0].mac)
        assertEquals("AA:BB:CC:11:22:33", rulesAfterInsert[1].mac)

        val foundLower = repo.findRuleByMac("aa:bb:cc:11:22:33")
        assertNotNull(foundLower)
        assertEquals("WH-1000XM5", foundLower?.deviceName)

        val updatedRule1 = rule1.copy(
            mac = "aa:bb:cc:11:22:33",
            executionDelayMs = 1500L,
            targetVolumePercent = 75,
            twoStepSwitch = true
        )
        repo.upsertRule(updatedRule1)

        val rulesAfterUpdate = repo.getRulesSnapshot()
        assertEquals(2, rulesAfterUpdate.size)
        val replaced = rulesAfterUpdate[1]
        assertEquals(1500L, replaced.executionDelayMs)
        assertEquals(75, replaced.targetVolumePercent)
        assertTrue(replaced.twoStepSwitch)
    }

    @Test
    fun setRuleEnabledAndDeleteRule_updatesAndRemovesMatchingMac() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("toggle_delete") }
        )
        val repo = SettingsRepository(dataStore, backgroundScope)

        repo.upsertRule(
            DeviceAutoRule(
                mac = "AA:11:BB:22:CC:33",
                deviceName = "Headset A",
                codecType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
                codecName = "LDAC"
            )
        )
        repo.upsertRule(
            DeviceAutoRule(
                mac = "DD:44:EE:55:FF:66",
                deviceName = "Headset B",
                codecType = CodecConstants.SOURCE_CODEC_TYPE_APTX_HD,
                codecName = "aptX HD"
            )
        )

        repo.setRuleEnabled("aa:11:bb:22:cc:33", false)
        assertFalse(repo.findRuleByMac("AA:11:BB:22:CC:33")!!.enabled)
        assertTrue(repo.findRuleByMac("dd:44:ee:55:ff:66")!!.enabled)

        repo.deleteRule("AA:11:BB:22:CC:33")
        assertNull(repo.findRuleByMac("AA:11:BB:22:CC:33"))
        assertEquals(1, repo.getRulesSnapshot().size)
        assertEquals("DD:44:EE:55:FF:66", repo.getRulesSnapshot().single().mac)
    }

    @Test
    fun updateGlobalSettings_persistsAllFlags() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("settings") }
        )
        val repo = SettingsRepository(dataStore, backgroundScope)

        repo.updateGlobalSettings {
            it.copy(
                backgroundServiceEnabled = false,
                autoSwitchEnabled = false,
                useAlternativeMethod = true,
                preventDuplicateApply = false,
                showSwitchNotification = false,
                adaptiveSamplingEnabled = true
            )
        }

        val saved = repo.getSettingsSnapshot()
        assertFalse(saved.backgroundServiceEnabled)
        assertFalse(saved.autoSwitchEnabled)
        assertTrue(saved.useAlternativeMethod)
        assertFalse(saved.preventDuplicateApply)
        assertFalse(saved.showSwitchNotification)
        assertTrue(saved.adaptiveSamplingEnabled)

        val emitted = repo.globalSettings.first { !it.backgroundServiceEnabled }
        assertEquals(saved, emitted)
    }

    @Test
    fun corruptedOrForwardCompatibleJson_fallsBackSafelyAndIgnoresUnknownKeys() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("json_compat") }
        )
        val keyRules = stringPreferencesKey("device_auto_rules_json")
        val keySettings = stringPreferencesKey("global_settings_json")

        dataStore.edit { prefs ->
            prefs[keyRules] = "{not-valid-json"
            prefs[keySettings] = """{"autoSwitchEnabled":false,"futureFlag":true}"""
        }

        val repo = SettingsRepository(dataStore, backgroundScope)
        assertTrue(repo.getRulesSnapshot().isEmpty())
        val settings = repo.getSettingsSnapshot()
        assertFalse(settings.autoSwitchEnabled)
        assertTrue(settings.backgroundServiceEnabled)
        assertTrue(settings.preventDuplicateApply)

        dataStore.edit { prefs ->
            prefs[keyRules] = """[{"mac":"00:11:22:33:44:55","deviceName":"LegacyBuds","codecType":1,"codecName":"AAC","extra":42}]"""
            prefs[keySettings] = "broken-settings-json"
        }

        val rules = repo.getRulesSnapshot()
        assertEquals(1, rules.size)
        assertEquals("LegacyBuds", rules[0].deviceName)
        assertEquals(3000L, rules[0].executionDelayMs)
        assertEquals(GlobalSettings(), repo.getSettingsSnapshot())
    }

    @Test
    fun appProfilesAndJsonBackupExportImport_roundTripsCleanly() = runTest {
        val ds1 = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("backup_src") }
        )
        val repo1 = SettingsRepository(ds1, backgroundScope)

        val rule = DeviceAutoRule(
            mac = "6C:16:29:7A:1F:64",
            deviceName = "EDIFIER W830NB",
            codecType = 15,
            codecName = "LHDC V5",
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24,
            channelMode = CodecConstants.CHANNEL_MODE_STEREO,
            codecSpecific1 = 4L or CodecConstants.LHDC_QUALITY_FLAG,
            codecSpecific2 = CodecConstants.LHDC_LATENCY_LOW
        )
        val appProfile = AppCodecProfile(
            packageName = "com.netease.cloudmusic",
            appName = "网易云音乐",
            codecType = 15,
            codecName = "LHDC V5",
            sampleRate = CodecConstants.SAMPLE_RATE_96000,
            bitsPerSample = CodecConstants.BITS_PER_SAMPLE_24
        )
        repo1.upsertRule(rule)
        repo1.upsertAppProfile(appProfile)
        repo1.setAppProfileEnabled("com.netease.cloudmusic", false)
        assertFalse(repo1.findAppProfile("com.netease.cloudmusic")!!.enabled)

        val exported = repo1.exportBackupJson()

        val ds2 = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("backup_dst") }
        )
        val repo2 = SettingsRepository(ds2, backgroundScope)
        val importRes = repo2.importBackupJson(exported)
        assertTrue(importRes.isSuccess)
        assertEquals(1 to 1, importRes.getOrThrow())
        assertEquals(CodecConstants.LHDC_LATENCY_LOW, repo2.findRuleByMac("6c:16:29:7a:1f:64")?.codecSpecific2)
        assertEquals("网易云音乐", repo2.findAppProfile("com.netease.cloudmusic")?.appName)

        // 兼容纯设备规则数组格式导入，且错误 JSON 返回失败不破坏已有数据
        val arrayImport = repo2.importBackupJson("""[{"mac":"AA:BB:CC:DD:EE:FF","deviceName":"BudsX","codecType":4,"codecName":"LDAC"}]""")
        assertTrue(arrayImport.isSuccess)
        assertEquals(1 to 0, arrayImport.getOrThrow())
        assertEquals(2, repo2.getRulesSnapshot().size)

        val badImport = repo2.importBackupJson("{broken")
        assertTrue(badImport.isFailure)
        assertEquals(2, repo2.getRulesSnapshot().size)

        repo2.deleteAppProfile("com.netease.cloudmusic")
        assertNull(repo2.findAppProfile("com.netease.cloudmusic"))
    }

    @Test
    fun visualizerWorkspaceConfig_persistsModulesGridAndDesktopWidgetStyle() = runTest {
        val ds = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("visualizer_ws") }
        )
        val repo = SettingsRepository(ds, backgroundScope)

        val defaultWs = repo.getVisualizerConfigSnapshot()
        assertEquals(2, defaultWs.gridColumns)
        assertEquals(4, defaultWs.modules.size)

        repo.updateVisualizerConfig {
            VisualizerWorkspaceConfig(
                gridColumns = 3,
                modules = VisualizerPresets.hiResAnalyzer(),
                desktopWidgetStyle = WidgetVisualizerStyle.SPECTROGRAM,
                desktopWidgetPalette = VisualizerPalette.THERMAL_FIRE
            )
        }

        val saved = repo.getVisualizerConfigSnapshot()
        assertEquals(3, saved.gridColumns)
        assertEquals(3, saved.modules.size)
        assertEquals(WidgetVisualizerStyle.SPECTROGRAM, saved.desktopWidgetStyle)
        assertEquals(VisualizerPalette.THERMAL_FIRE, saved.desktopWidgetPalette)
    }

    @Test
    fun audioFxSettingsAndRuleEqAndEarProtection_persistCleanly() = runTest {
        val ds = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("audiofx_settings") }
        )
        val repo = SettingsRepository(ds, backgroundScope)

        assertEquals(AudioFxSettings(), repo.getAudioFxSettingsSnapshot())

        repo.updateAudioFxSettings {
            it.copy(
                eqEnabled = true,
                eqPreset = EqPreset.CUSTOM,
                customBandsDb = listOf(4f, 2f, 0f, 1.5f, 3f),
                loudnessEnabled = true,
                loudnessGainMb = 900
            )
        }
        val fx = repo.getAudioFxSettingsSnapshot()
        assertTrue(fx.eqEnabled)
        assertEquals(EqPreset.CUSTOM, fx.eqPreset)
        assertEquals(listOf(4f, 2f, 0f, 1.5f, 3f), fx.customBandsDb)
        assertTrue(fx.loudnessEnabled)
        assertEquals(900, fx.loudnessGainMb)

        repo.updateGlobalSettings {
            it.copy(
                earProtectionEnabled = true,
                earProtectionMaxVolumePercent = 48,
                externalControlEnabled = true
            )
        }
        val gs = repo.getSettingsSnapshot()
        assertTrue(gs.earProtectionEnabled)
        assertEquals(48, gs.earProtectionMaxVolumePercent)
        assertTrue(gs.externalControlEnabled)

        repo.upsertRule(
            DeviceAutoRule(
                mac = "11:22:33:44:55:66",
                deviceName = "Studio Buds",
                codecType = CodecConstants.SOURCE_CODEC_TYPE_LDAC,
                codecName = "LDAC",
                eqPreset = EqPreset.HARMAN,
                loudnessEnabled = true
            )
        )
        val rule = repo.findRuleByMac("11:22:33:44:55:66")
        assertEquals(EqPreset.HARMAN, rule?.eqPreset)
        assertEquals(true, rule?.loudnessEnabled)
    }

    @Test
    fun unknownEnumValuesAndOutOfBoundsValues_coerceSafelyWithoutWipingOtherFields() = runTest {
        val ds = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("coerce_bounds") }
        )
        val keyFx = stringPreferencesKey("audio_fx_settings_json")
        val keySettings = stringPreferencesKey("global_settings_json")
        val keyWs = stringPreferencesKey("visualizer_workspace_json")

        ds.edit { prefs ->
            prefs[keyFx] = """{"eqEnabled":true,"eqPreset":"FUTURE_PRESET","loudnessEnabled":true,"loudnessGainMb":5000}"""
            prefs[keySettings] = """{"earProtectionEnabled":true,"earProtectionMaxVolumePercent":5}"""
            prefs[keyWs] = """{"gridColumns":9,"desktopWidgetStyle":"FUTURE_STYLE","modules":[]}"""
        }

        val repo = SettingsRepository(ds, backgroundScope)
        val fx = repo.getAudioFxSettingsSnapshot()
        assertTrue(fx.eqEnabled)
        assertEquals(EqPreset.FLAT, fx.eqPreset)
        assertTrue(fx.loudnessEnabled)
        assertEquals(1500, fx.loudnessGainMb)

        val gs = repo.getSettingsSnapshot()
        assertTrue(gs.earProtectionEnabled)
        assertEquals(15, gs.earProtectionMaxVolumePercent)

        val ws = repo.getVisualizerConfigSnapshot()
        assertEquals(3, ws.gridColumns)
        assertEquals(WidgetVisualizerStyle.SPECTRUM_PEAK, ws.desktopWidgetStyle)
        assertFalse(ws.desktopWidgetMinimalMode)
        assertEquals(100, ws.desktopWidgetOpacityPercent)

        val updatedWs = repo.updateVisualizerConfig {
            it.copy(desktopWidgetMinimalMode = true, desktopWidgetOpacityPercent = 180)
        }
        assertTrue(updatedWs.desktopWidgetMinimalMode)
        assertEquals(100, updatedWs.desktopWidgetOpacityPercent)

        val semiTransparentWs = repo.updateVisualizerConfig {
            it.copy(
                desktopWidgetOpacityPercent = 40,
                studioMinimalMode = true,
                studioCustomFps = 999,
                widgetCustomRefreshHz = 200,
                visualizerCaptureSize = 4096,
                visualizerSampleRateOverrideHz = 192_000,
                compactMultiColumnEnabled = true
            )
        }
        assertEquals(40, semiTransparentWs.desktopWidgetOpacityPercent)
        assertTrue(semiTransparentWs.studioMinimalMode)
        assertEquals(240, semiTransparentWs.studioCustomFps)
        assertEquals(120, semiTransparentWs.widgetCustomRefreshHz)
        assertEquals(4096, semiTransparentWs.visualizerCaptureSize)
        assertEquals(192_000, semiTransparentWs.visualizerSampleRateOverrideHz)
        assertTrue(semiTransparentWs.compactMultiColumnEnabled)

        val persisted = repo.getVisualizerConfigSnapshot()
        assertTrue(persisted.desktopWidgetMinimalMode)
        assertEquals(40, persisted.desktopWidgetOpacityPercent)
        assertTrue(persisted.studioMinimalMode)
        assertEquals(240, persisted.studioCustomFps)
        assertEquals(120, persisted.widgetCustomRefreshHz)
        assertEquals(4096, persisted.visualizerCaptureSize)
        assertEquals(192_000, persisted.visualizerSampleRateOverrideHz)
        assertTrue(persisted.compactMultiColumnEnabled)

        val updatedFx = repo.updateAudioFxSettings {
            it.copy(
                loudnessGainMb = 9999,
                preAmpDb = 20f,
                channelBalanceDb = -12f,
                bassBoostEnabled = true,
                bassBoostStrength = 2500,
                dynamicMode = DynamicContourMode.NIGHT_LEVELING,
                savedProfiles = listOf(
                    SavedEqProfile(
                        id = "p1",
                        name = "夜听微调",
                        bands10Db = EqPreset.LATE_NIGHT.bands10Db,
                        dynamicMode = DynamicContourMode.NIGHT_LEVELING
                    )
                ),
                activeSavedProfileId = "p1"
            )
        }
        assertEquals(1500, updatedFx.loudnessGainMb)
        assertEquals(6f, updatedFx.preAmpDb, 0.001f)
        assertEquals(-6f, updatedFx.channelBalanceDb, 0.001f)
        assertEquals(1000, updatedFx.bassBoostStrength)
        assertEquals(DynamicContourMode.NIGHT_LEVELING, updatedFx.dynamicMode)
        assertEquals(1, updatedFx.savedProfiles.size)
        assertEquals("夜听微调", updatedFx.savedProfiles[0].name)
        assertEquals("p1", repo.getAudioFxSettingsSnapshot().activeSavedProfileId)
    }

    @Test
    fun decodeRules_toleratesSingleCorruptedEntryWithoutWipingValidRules() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("corrupt_rule_item") }
        )
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey("device_auto_rules_json")] = """
                [
                  {"bad_missing_required": 123},
                  {"mac":"AA:BB:CC:DD:EE:FF","deviceName":"ValidHeadset","codecType":4,"codecName":"LDAC","sampleRate":4}
                ]
            """.trimIndent()
        }
        val repo = SettingsRepository(dataStore, backgroundScope)
        val rules = repo.getRulesSnapshot()
        assertEquals(1, rules.size)
        assertEquals("ValidHeadset", rules[0].deviceName)
    }

    @Test
    fun decodeVisualizerAndAudioFx_preservesValidItemsWhenOneItemHasUnknownEnum() = runTest {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { newPrefsFile("corrupt_viz_fx_item") }
        )
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey("visualizer_workspace_json")] = """
                {
                  "gridColumns": 2,
                  "modules": [
                    {"id":"bad","type":"UNKNOWN_FUTURE_EFFECT"},
                    {"id":"ok_mod","type":"MUSIC_FOUNTAIN","barCount":72}
                  ]
                }
            """.trimIndent()
            prefs[stringPreferencesKey("audio_fx_settings_json")] = """
                {
                  "eqEnabled": true,
                  "savedProfiles": [
                    {"id":"p_ok","name":"保留曲线","bands10Db":[3.0,2.0]},
                    {"id":"p_bad","dynamicMode":"UNKNOWN_CONTOUR"}
                  ]
                }
            """.trimIndent()
        }
        val repo = SettingsRepository(dataStore, backgroundScope)
        val ws = repo.getVisualizerConfigSnapshot()
        assertEquals(1, ws.modules.size)
        assertEquals("ok_mod", ws.modules[0].id)

        val fx = repo.getAudioFxSettingsSnapshot()
        assertTrue(fx.eqEnabled)
        assertEquals(1, fx.savedProfiles.size)
        assertEquals("保留曲线", fx.savedProfiles[0].name)
        assertEquals(10, fx.savedProfiles[0].bands10Db.size)
    }
}

package com.bha.assistant.data.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.RulesBackupPayload
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import java.util.Locale

private val Context.assistantDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bluetooth_headset_assistant_prefs"
)

/**
 * 持久化管理全局设置、按设备 MAC 区分的自动切编码规则与按应用切换配置。
 */
class SettingsRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {

    constructor(context: Context) : this(context.assistantDataStore)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val keyRules = stringPreferencesKey("device_auto_rules_json")
    private val keyAppProfiles = stringPreferencesKey("app_codec_profiles_json")
    private val keySettings = stringPreferencesKey("global_settings_json")
    private val keyVisualizerConfig = stringPreferencesKey("visualizer_workspace_json")
    private val keyAudioFxSettings = stringPreferencesKey("audio_fx_settings_json")

    val deviceRules: StateFlow<List<DeviceAutoRule>> = dataStore.data
        .map { prefs -> decodeRules(prefs[keyRules]) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val appProfiles: StateFlow<List<AppCodecProfile>> = dataStore.data
        .map { prefs -> decodeAppProfiles(prefs[keyAppProfiles]) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val globalSettings: StateFlow<GlobalSettings> = dataStore.data
        .map { prefs -> decodeSettings(prefs[keySettings]) }
        .stateIn(scope, SharingStarted.Eagerly, GlobalSettings())

    val visualizerConfig: StateFlow<VisualizerWorkspaceConfig> = dataStore.data
        .map { prefs -> decodeVisualizerConfig(prefs[keyVisualizerConfig]) }
        .stateIn(scope, SharingStarted.Eagerly, VisualizerWorkspaceConfig())

    val audioFxSettings: StateFlow<AudioFxSettings> = dataStore.data
        .map { prefs -> decodeAudioFx(prefs[keyAudioFxSettings]) }
        .stateIn(scope, SharingStarted.Eagerly, AudioFxSettings())

    suspend fun getRulesSnapshot(): List<DeviceAutoRule> =
        decodeRules(dataStore.data.first()[keyRules])

    suspend fun getAppProfilesSnapshot(): List<AppCodecProfile> =
        decodeAppProfiles(dataStore.data.first()[keyAppProfiles])

    suspend fun getSettingsSnapshot(): GlobalSettings =
        decodeSettings(dataStore.data.first()[keySettings])

    suspend fun getVisualizerConfigSnapshot(): VisualizerWorkspaceConfig =
        decodeVisualizerConfig(dataStore.data.first()[keyVisualizerConfig])

    suspend fun getAudioFxSettingsSnapshot(): AudioFxSettings =
        decodeAudioFx(dataStore.data.first()[keyAudioFxSettings])

    suspend fun findRuleByMac(mac: String): DeviceAutoRule? {
        val target = mac.lowercase(Locale.ROOT)
        return getRulesSnapshot().firstOrNull { it.mac.lowercase(Locale.ROOT) == target }
    }

    suspend fun findAppProfile(packageName: String): AppCodecProfile? =
        getAppProfilesSnapshot().firstOrNull { it.packageName == packageName }

    suspend fun upsertRule(rule: DeviceAutoRule) {
        dataStore.edit { prefs ->
            val current = decodeRules(prefs[keyRules]).toMutableList()
            val normMac = rule.mac.lowercase(Locale.ROOT)
            val idx = current.indexOfFirst { it.mac.lowercase(Locale.ROOT) == normMac }
            if (idx >= 0) {
                current[idx] = rule
            } else {
                current.add(0, rule)
            }
            prefs[keyRules] = json.encodeToString(current)
        }
    }

    suspend fun deleteRule(mac: String) {
        val normMac = mac.lowercase(Locale.ROOT)
        dataStore.edit { prefs ->
            val filtered = decodeRules(prefs[keyRules])
                .filterNot { it.mac.lowercase(Locale.ROOT) == normMac }
            prefs[keyRules] = json.encodeToString(filtered)
        }
    }

    suspend fun setRuleEnabled(mac: String, enabled: Boolean) {
        val normMac = mac.lowercase(Locale.ROOT)
        dataStore.edit { prefs ->
            val updated = decodeRules(prefs[keyRules]).map { item ->
                if (item.mac.lowercase(Locale.ROOT) == normMac) item.copy(enabled = enabled) else item
            }
            prefs[keyRules] = json.encodeToString(updated)
        }
    }

    suspend fun upsertAppProfile(profile: AppCodecProfile) {
        dataStore.edit { prefs ->
            val current = decodeAppProfiles(prefs[keyAppProfiles]).toMutableList()
            val idx = current.indexOfFirst { it.packageName == profile.packageName }
            if (idx >= 0) {
                current[idx] = profile
            } else {
                current.add(0, profile)
            }
            prefs[keyAppProfiles] = json.encodeToString(current)
        }
    }

    suspend fun deleteAppProfile(packageName: String) {
        dataStore.edit { prefs ->
            val filtered = decodeAppProfiles(prefs[keyAppProfiles])
                .filterNot { it.packageName == packageName }
            prefs[keyAppProfiles] = json.encodeToString(filtered)
        }
    }

    suspend fun setAppProfileEnabled(packageName: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            val updated = decodeAppProfiles(prefs[keyAppProfiles]).map { item ->
                if (item.packageName == packageName) item.copy(enabled = enabled) else item
            }
            prefs[keyAppProfiles] = json.encodeToString(updated)
        }
    }

    suspend fun exportBackupJson(): String {
        val payload = RulesBackupPayload(
            version = 1,
            deviceRules = getRulesSnapshot(),
            appProfiles = getAppProfilesSnapshot()
        )
        return json.encodeToString(payload)
    }

    /**
     * 导入规则 JSON（同时兼容 RulesBackupPayload 对象格式和纯 List<DeviceAutoRule> 数组格式）。
     * 返回成功合并的 (设备规则数, 应用规则数)。
     */
    suspend fun importBackupJson(rawJson: String): Result<Pair<Int, Int>> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "导入内容为空" }

        val payload = if (trimmed.startsWith("[")) {
            RulesBackupPayload(deviceRules = json.decodeFromString<List<DeviceAutoRule>>(trimmed))
        } else {
            json.decodeFromString<RulesBackupPayload>(trimmed)
        }

        val validRules = payload.deviceRules.filter { it.mac.isNotBlank() && it.codecName.isNotBlank() }
        val validApps = payload.appProfiles.filter { it.packageName.isNotBlank() && it.codecName.isNotBlank() }
        require(validRules.isNotEmpty() || validApps.isNotEmpty()) { "未解析到有效的设备或应用规则" }

        dataStore.edit { prefs ->
            val mergedRules = decodeRules(prefs[keyRules]).toMutableList()
            for (rule in validRules) {
                val normMac = rule.mac.lowercase(Locale.ROOT)
                val idx = mergedRules.indexOfFirst { it.mac.lowercase(Locale.ROOT) == normMac }
                if (idx >= 0) mergedRules[idx] = rule else mergedRules.add(0, rule)
            }
            prefs[keyRules] = json.encodeToString(mergedRules)

            val mergedApps = decodeAppProfiles(prefs[keyAppProfiles]).toMutableList()
            for (profile in validApps) {
                val idx = mergedApps.indexOfFirst { it.packageName == profile.packageName }
                if (idx >= 0) mergedApps[idx] = profile else mergedApps.add(0, profile)
            }
            prefs[keyAppProfiles] = json.encodeToString(mergedApps)
        }

        validRules.size to validApps.size
    }

    suspend fun updateGlobalSettings(transform: (GlobalSettings) -> GlobalSettings) {
        dataStore.edit { prefs ->
            val updated = transform(decodeSettings(prefs[keySettings]))
            prefs[keySettings] = json.encodeToString(updated)
        }
    }

    suspend fun updateVisualizerConfig(transform: (VisualizerWorkspaceConfig) -> VisualizerWorkspaceConfig) {
        dataStore.edit { prefs ->
            val updated = transform(decodeVisualizerConfig(prefs[keyVisualizerConfig]))
            prefs[keyVisualizerConfig] = json.encodeToString(updated)
        }
    }

    suspend fun updateAudioFxSettings(transform: (AudioFxSettings) -> AudioFxSettings) {
        dataStore.edit { prefs ->
            val updated = transform(decodeAudioFx(prefs[keyAudioFxSettings]))
            prefs[keyAudioFxSettings] = json.encodeToString(updated)
        }
    }

    private fun decodeRules(raw: String?): List<DeviceAutoRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<DeviceAutoRule>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun decodeAppProfiles(raw: String?): List<AppCodecProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<AppCodecProfile>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun decodeSettings(raw: String?): GlobalSettings {
        if (raw.isNullOrBlank()) return GlobalSettings()
        return runCatching { json.decodeFromString<GlobalSettings>(raw) }
            .getOrDefault(GlobalSettings())
    }

    private fun decodeVisualizerConfig(raw: String?): VisualizerWorkspaceConfig {
        if (raw.isNullOrBlank()) return VisualizerWorkspaceConfig()
        return runCatching { json.decodeFromString<VisualizerWorkspaceConfig>(raw) }
            .getOrDefault(VisualizerWorkspaceConfig())
    }

    private fun decodeAudioFx(raw: String?): AudioFxSettings {
        if (raw.isNullOrBlank()) return AudioFxSettings()
        return runCatching { json.decodeFromString<AudioFxSettings>(raw) }
            .getOrDefault(AudioFxSettings())
    }
}

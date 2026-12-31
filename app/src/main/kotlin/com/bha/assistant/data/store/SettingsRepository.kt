package com.bha.assistant.data.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bha.assistant.data.model.AppCodecProfile
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.DeviceAutoRule
import com.bha.assistant.data.model.FullSyncPayload
import com.bha.assistant.data.model.GlobalSettings
import com.bha.assistant.data.model.RulesBackupPayload
import com.bha.assistant.data.model.VisualizerWorkspaceConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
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
        coerceInputValues = true
        prettyPrint = true
    }

    private val keyRules = stringPreferencesKey("device_auto_rules_json")
    private val keyAppProfiles = stringPreferencesKey("app_codec_profiles_json")
    private val keySettings = stringPreferencesKey("global_settings_json")
    private val keyVisualizerConfig = stringPreferencesKey("visualizer_workspace_json")
    private val keyAudioFxSettings = stringPreferencesKey("audio_fx_settings_json")

    private val safePrefsFlow: Flow<Preferences> = dataStore.data.catch { err ->
        if (err is IOException) {
            emit(emptyPreferences())
        } else {
            throw err
        }
    }

    val deviceRules: StateFlow<List<DeviceAutoRule>> = safePrefsFlow
        .map { prefs -> decodeRules(prefs[keyRules]) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val appProfiles: StateFlow<List<AppCodecProfile>> = safePrefsFlow
        .map { prefs -> decodeAppProfiles(prefs[keyAppProfiles]) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val globalSettings: StateFlow<GlobalSettings> = safePrefsFlow
        .map { prefs -> decodeSettings(prefs[keySettings]) }
        .stateIn(scope, SharingStarted.Eagerly, GlobalSettings())

    val visualizerConfig: StateFlow<VisualizerWorkspaceConfig> = safePrefsFlow
        .map { prefs -> decodeVisualizerConfig(prefs[keyVisualizerConfig]) }
        .stateIn(scope, SharingStarted.Eagerly, VisualizerWorkspaceConfig())

    val audioFxSettings: StateFlow<AudioFxSettings> = safePrefsFlow
        .map { prefs -> decodeAudioFx(prefs[keyAudioFxSettings]) }
        .stateIn(scope, SharingStarted.Eagerly, AudioFxSettings())

    suspend fun getRulesSnapshot(): List<DeviceAutoRule> =
        decodeRules(safePrefsFlow.first()[keyRules])

    suspend fun getAppProfilesSnapshot(): List<AppCodecProfile> =
        decodeAppProfiles(safePrefsFlow.first()[keyAppProfiles])

    suspend fun getSettingsSnapshot(): GlobalSettings =
        decodeSettings(safePrefsFlow.first()[keySettings])

    suspend fun getVisualizerConfigSnapshot(): VisualizerWorkspaceConfig =
        decodeVisualizerConfig(safePrefsFlow.first()[keyVisualizerConfig])

    suspend fun getAudioFxSettingsSnapshot(): AudioFxSettings =
        decodeAudioFx(safePrefsFlow.first()[keyAudioFxSettings])

    suspend fun findRuleByMac(mac: String): DeviceAutoRule? {
        val target = mac.lowercase(Locale.ROOT)
        return getRulesSnapshot().firstOrNull { it.mac.lowercase(Locale.ROOT) == target }
    }

    suspend fun findAppProfile(packageName: String): AppCodecProfile? =
        getAppProfilesSnapshot().firstOrNull { it.packageName == packageName }

    suspend fun upsertRule(rule: DeviceAutoRule) {
        val cleanRule = rule.sanitized()
        dataStore.edit { prefs ->
            val current = decodeRules(prefs[keyRules]).toMutableList()
            val normMac = cleanRule.mac.lowercase(Locale.ROOT)
            val idx = current.indexOfFirst { it.mac.lowercase(Locale.ROOT) == normMac }
            if (idx >= 0) {
                current[idx] = cleanRule
            } else {
                current.add(0, cleanRule)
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
        val cleanProfile = profile.sanitized()
        dataStore.edit { prefs ->
            val current = decodeAppProfiles(prefs[keyAppProfiles]).toMutableList()
            val idx = current.indexOfFirst { it.packageName == cleanProfile.packageName }
            if (idx >= 0) {
                current[idx] = cleanProfile
            } else {
                current.add(0, cleanProfile)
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

    suspend fun exportFullSyncJson(deviceName: String): String {
        val rawSettings = getSettingsSnapshot()
        // 导出时不向外透传本机 WebDAV 明文账号密码
        val safeSettings = rawSettings.copy(webDavUsername = "", webDavPassword = "")
        val payload = FullSyncPayload(
            format = "bha_full_sync_v1",
            timestampMs = System.currentTimeMillis(),
            sourceDeviceName = deviceName,
            deviceRules = getRulesSnapshot(),
            appProfiles = getAppProfilesSnapshot(),
            globalSettings = safeSettings,
            visualizerConfig = getVisualizerConfigSnapshot(),
            audioFxSettings = getAudioFxSettingsSnapshot()
        )
        return json.encodeToString(payload)
    }

    /**
     * 导入多设备全量同步 JSON（兼容仅包含规则的旧版 RulesBackupPayload）。
     * 返回同步摘要说明。
     */
    suspend fun importFullSyncJson(rawJson: String): Result<String> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "同步数据为空" }
        val rootObj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
        val isFullSync = rootObj?.get("format")?.let {
            runCatching { it.toString().contains("bha_full_sync") }.getOrDefault(false)
        } == true || (rootObj != null && (rootObj.containsKey("visualizerConfig") || rootObj.containsKey("audioFxSettings")))

        if (!isFullSync) {
            val (rCnt, aCnt) = importBackupJson(trimmed).getOrThrow()
            return@runCatching "已合并设备规则 $rCnt 条、应用规则 $aCnt 条"
        }

        val payload = json.decodeFromString<FullSyncPayload>(trimmed)
        val validRules = payload.deviceRules.map { it.sanitized() }.filter { it.mac.isNotBlank() && it.codecName.isNotBlank() }
        val validApps = payload.appProfiles.map { it.sanitized() }.filter { it.packageName.isNotBlank() && it.codecName.isNotBlank() }

        dataStore.edit { prefs ->
            if (validRules.isNotEmpty()) {
                val mergedRules = decodeRules(prefs[keyRules]).toMutableList()
                for (rule in validRules) {
                    val normMac = rule.mac.lowercase(Locale.ROOT)
                    val idx = mergedRules.indexOfFirst { it.mac.lowercase(Locale.ROOT) == normMac }
                    if (idx >= 0) mergedRules[idx] = rule else mergedRules.add(0, rule)
                }
                prefs[keyRules] = json.encodeToString(mergedRules)
            }
            if (validApps.isNotEmpty()) {
                val mergedApps = decodeAppProfiles(prefs[keyAppProfiles]).toMutableList()
                for (profile in validApps) {
                    val idx = mergedApps.indexOfFirst { it.packageName == profile.packageName }
                    if (idx >= 0) mergedApps[idx] = profile else mergedApps.add(0, profile)
                }
                prefs[keyAppProfiles] = json.encodeToString(mergedApps)
            }
            payload.visualizerConfig?.let { vis ->
                prefs[keyVisualizerConfig] = json.encodeToString(vis.sanitized())
            }
            payload.audioFxSettings?.let { fx ->
                prefs[keyAudioFxSettings] = json.encodeToString(fx.sanitized())
            }
            payload.globalSettings?.let { remoteSet ->
                val cur = decodeSettings(prefs[keySettings])
                val merged = remoteSet.copy(
                    webDavUrl = cur.webDavUrl.ifBlank { remoteSet.webDavUrl },
                    webDavUsername = cur.webDavUsername,
                    webDavPassword = cur.webDavPassword,
                    webDavRemotePath = cur.webDavRemotePath
                ).sanitized()
                prefs[keySettings] = json.encodeToString(merged)
            }
        }

        val src = payload.sourceDeviceName.ifBlank { "远端设备" }
        "已从「$src」同步工作台排版、EQ/PEQ 调音与 ${validRules.size} 条设备规则"
    }

    /**
     * 导入规则 JSON（同时兼容 RulesBackupPayload 对象格式和纯 List<DeviceAutoRule> 数组格式）。
     * 返回成功合并的 (设备规则数, 应用规则数)。
     */
    suspend fun importBackupJson(rawJson: String): Result<Pair<Int, Int>> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "导入内容为空" }

        val root = json.parseToJsonElement(trimmed)
        val (rawRulesArray, rawAppsArray) = if (trimmed.startsWith("[")) {
            root.jsonArray to null
        } else {
            val obj = root.jsonObject
            obj["deviceRules"]?.let { elem -> runCatching { elem.jsonArray }.getOrNull() } to
                obj["appProfiles"]?.let { elem -> runCatching { elem.jsonArray }.getOrNull() }
        }

        val validRules = rawRulesArray.orEmpty().mapNotNull { elem ->
            runCatching { json.decodeFromJsonElement<DeviceAutoRule>(elem).sanitized() }.getOrNull()
        }.filter { it.mac.isNotBlank() && it.codecName.isNotBlank() }
        val validApps = rawAppsArray.orEmpty().mapNotNull { elem ->
            runCatching { json.decodeFromJsonElement<AppCodecProfile>(elem).sanitized() }.getOrNull()
        }.filter { it.packageName.isNotBlank() && it.codecName.isNotBlank() }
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

    suspend fun updateGlobalSettings(transform: (GlobalSettings) -> GlobalSettings): GlobalSettings {
        var result = GlobalSettings()
        dataStore.edit { prefs ->
            result = transform(decodeSettings(prefs[keySettings])).sanitized()
            prefs[keySettings] = json.encodeToString(result)
        }
        return result
    }

    suspend fun updateVisualizerConfig(
        transform: (VisualizerWorkspaceConfig) -> VisualizerWorkspaceConfig
    ): VisualizerWorkspaceConfig {
        var result = VisualizerWorkspaceConfig()
        dataStore.edit { prefs ->
            result = transform(decodeVisualizerConfig(prefs[keyVisualizerConfig])).sanitized()
            prefs[keyVisualizerConfig] = json.encodeToString(result)
        }
        return result
    }

    suspend fun updateAudioFxSettings(transform: (AudioFxSettings) -> AudioFxSettings): AudioFxSettings {
        var result = AudioFxSettings()
        dataStore.edit { prefs ->
            result = transform(decodeAudioFx(prefs[keyAudioFxSettings])).sanitized()
            prefs[keyAudioFxSettings] = json.encodeToString(result)
        }
        return result
    }

    private fun decodeRules(raw: String?): List<DeviceAutoRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { elem ->
                runCatching { json.decodeFromJsonElement<DeviceAutoRule>(elem).sanitized() }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeAppProfiles(raw: String?): List<AppCodecProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { elem ->
                runCatching { json.decodeFromJsonElement<AppCodecProfile>(elem).sanitized() }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeSettings(raw: String?): GlobalSettings {
        if (raw.isNullOrBlank()) return GlobalSettings()
        return runCatching { json.decodeFromString<GlobalSettings>(raw).sanitized() }
            .getOrDefault(GlobalSettings())
    }

    private fun decodeVisualizerConfig(raw: String?): VisualizerWorkspaceConfig {
        if (raw.isNullOrBlank()) return VisualizerWorkspaceConfig()
        runCatching { return json.decodeFromString<VisualizerWorkspaceConfig>(raw).sanitized() }
        return runCatching {
            val rootObj = json.parseToJsonElement(raw).jsonObject
            val safeRoot = buildJsonObject {
                for ((k, v) in rootObj) {
                    when (k) {
                        "modules", "autoSavedCustomModules", "previousModulesSnapshot" -> {
                            val arr = runCatching { v.jsonArray }.getOrNull()
                            if (arr != null) {
                                putJsonArray(k) {
                                    arr.forEach { elem ->
                                        runCatching {
                                            json.decodeFromJsonElement<com.bha.assistant.data.model.VisualizerModuleConfig>(elem)
                                        }.getOrNull()?.let { add(elem) }
                                    }
                                }
                            }
                        }
                        "userCustomPresets" -> {
                            val arr = runCatching { v.jsonArray }.getOrNull()
                            if (arr != null) {
                                putJsonArray(k) {
                                    arr.forEach { elem ->
                                        runCatching {
                                            json.decodeFromJsonElement<com.bha.assistant.data.model.CustomVisualizerPreset>(elem)
                                        }.getOrNull()?.let { add(elem) }
                                    }
                                }
                            }
                        }
                        "widgetVisualizerInstances" -> {
                            val mapObj = runCatching { v.jsonObject }.getOrNull()
                            if (mapObj != null) {
                                putJsonObject("widgetVisualizerInstances") {
                                    mapObj.forEach { (idKey, instElem) ->
                                        runCatching {
                                            json.decodeFromJsonElement<com.bha.assistant.data.model.WidgetVisualizerInstanceConfig>(instElem)
                                        }.getOrNull()?.let { put(idKey, instElem) }
                                    }
                                }
                            }
                        }
                        "compositeWidgetInstances" -> {
                            val mapObj = runCatching { v.jsonObject }.getOrNull()
                            if (mapObj != null) {
                                putJsonObject("compositeWidgetInstances") {
                                    mapObj.forEach { (idKey, instElem) ->
                                        val cleanedElem = sanitizeCompositeInstanceElem(instElem)
                                        if (cleanedElem != null) put(idKey, cleanedElem)
                                    }
                                }
                            }
                        }
                        else -> put(k, v)
                    }
                }
            }
            json.decodeFromJsonElement<VisualizerWorkspaceConfig>(safeRoot).sanitized()
        }.getOrDefault(VisualizerWorkspaceConfig())
    }

    private fun sanitizeCompositeInstanceElem(elem: kotlinx.serialization.json.JsonElement): JsonObject? {
        runCatching {
            json.decodeFromJsonElement<com.bha.assistant.data.model.CompositeWidgetInstanceConfig>(elem)
            return elem as? JsonObject
        }
        val obj = runCatching { elem.jsonObject }.getOrNull() ?: return null
        return runCatching {
            buildJsonObject {
                for ((k, v) in obj) {
                    when (k) {
                        "infoModules" -> {
                            val arr = runCatching { v.jsonArray }.getOrNull()
                            if (arr != null) {
                                putJsonArray("infoModules") {
                                    arr.forEach { item ->
                                        if (runCatching {
                                                json.decodeFromJsonElement<com.bha.assistant.data.model.HubInfoModule>(item)
                                            }.isSuccess
                                        ) add(item)
                                    }
                                }
                            }
                        }
                        "quickActions" -> {
                            val arr = runCatching { v.jsonArray }.getOrNull()
                            if (arr != null) {
                                putJsonArray("quickActions") {
                                    arr.forEach { item ->
                                        if (runCatching {
                                                json.decodeFromJsonElement<com.bha.assistant.data.model.HubQuickAction>(item)
                                            }.isSuccess
                                        ) add(item)
                                    }
                                }
                            }
                        }
                        else -> put(k, v)
                    }
                }
            }
        }.getOrNull()
    }

    private fun decodeAudioFx(raw: String?): AudioFxSettings {
        if (raw.isNullOrBlank()) return AudioFxSettings()
        runCatching { return json.decodeFromString<AudioFxSettings>(raw).sanitized() }
        return runCatching {
            val rootObj = json.parseToJsonElement(raw).jsonObject
            val safeRoot = buildJsonObject {
                for ((k, v) in rootObj) {
                    if (k == "savedProfiles") {
                        val arr = runCatching { v.jsonArray }.getOrNull()
                        if (arr != null) {
                            putJsonArray("savedProfiles") {
                                arr.forEach { elem ->
                                    if (runCatching {
                                            json.decodeFromJsonElement<com.bha.assistant.data.model.SavedEqProfile>(elem)
                                        }.isSuccess
                                    ) add(elem)
                                }
                            }
                        }
                    } else if (v !is JsonPrimitive || k != "eqPreset" && k != "dynamicMode") {
                        put(k, v)
                    } else {
                        val enumOk = when (k) {
                            "eqPreset" -> runCatching {
                                json.decodeFromJsonElement<com.bha.assistant.data.model.EqPreset>(v)
                            }.isSuccess
                            "dynamicMode" -> runCatching {
                                json.decodeFromJsonElement<com.bha.assistant.data.model.DynamicContourMode>(v)
                            }.isSuccess
                            else -> true
                        }
                        if (enumOk) put(k, v)
                    }
                }
            }
            json.decodeFromJsonElement<AudioFxSettings>(safeRoot).sanitized()
        }.getOrDefault(AudioFxSettings())
    }
}

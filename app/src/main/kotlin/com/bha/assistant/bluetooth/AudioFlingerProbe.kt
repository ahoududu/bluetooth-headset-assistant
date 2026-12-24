package com.bha.assistant.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.content.ContextCompat
import com.bha.assistant.data.model.ActiveAudioTrack
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap

/**
 * 供频谱无信号诊断使用的全量输出线程摘要（涵盖外放扬声器、空间化与 offload/direct 线程）。
 */
data class OutputPathDiagnostic(
    val activeDevices: List<String> = emptyList(),
    val threadFlags: List<String> = emptyList(),
    val hasSpatializerThread: Boolean = false,
    val hasOffloadOrDirectThread: Boolean = false,
    val activeTrackCount: Int = 0
)

/**
 * 活跃输出音轨的 AudioFlinger Session 描述，供 Visualizer(sessionId) 绕过空闲混音线程时直连探测。
 */
data class ActiveTrackSession(
    val sessionId: Int,
    val sampleRateHz: Int,
    val uid: Int? = null,
    val isPlaying: Boolean = true,
    val isAudible: Boolean = true,
    val threadKind: String = "MIXER"
)

/**
 * 可选增强探针：在用户通过 ADB 授予 android.permission.DUMP 后，
 * 转储系统服务 media.audio_flinger 的状态并提取蓝牙 A2DP 所有活跃音轨与真实音源采样率。
 */
object AudioFlingerProbe {

    private val SUPPORTED_SAMPLE_RATES = setOf(44100, 48000, 88200, 96000, 176400, 192000)
    private val ACTIVE_TRACKS_REGEX = Regex("Tracks of which (\\d+) are active")
    private val ACTIVE_YES_REGEX = Regex("\\byes\\b")
    private val CLIENT_UID_REGEX = Regex("\\b\\d+/\\s*(\\d+)\\b")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val HEX_FLAG_REGEX = Regex("^0x[0-9a-fA-F]+$")
    private val STATE_TOKEN_REGEX = Regex("^[AIPSRT]$")
    private val BT_OUTPUT_DEVICES = listOf(
        "AUDIO_DEVICE_OUT_BLUETOOTH_A2DP",
        "AUDIO_DEVICE_OUT_BLE_HEADSET",
        "AUDIO_DEVICE_OUT_BLE_SPEAKER"
    )

    private val uidAppCache = ConcurrentHashMap<Int, Pair<String?, String?>>()

    fun hasDumpPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.DUMP) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * 读取全量活跃音频输出线程摘要（包含外放扬声器、SPATIALIZER / OFFLOAD / DIRECT），
     * 供频谱工作台在 Visualizer(0) 持续无信号时诊断根因。
     */
    @SuppressLint("PrivateApi")
    fun queryOutputPathDiagnostic(context: Context): OutputPathDiagnostic? {
        if (!hasDumpPermission(context)) return null
        return runCatching {
            val dumpText = readAudioFlingerDump() ?: return null
            parseOutputPathDiagnostic(dumpText)
        }.getOrNull()
    }

    /**
     * 查询当前所有输出线程（含 SPATIALIZER / DEEP_BUFFER / OFFLOAD / MIXER / A2DP）中
     * 活跃且有声的音轨 Session ID，按“播放且有声 > SPATIALIZER/DEEP_BUFFER 优先 > 采样率降序”排序。
     */
    @SuppressLint("PrivateApi")
    fun queryActiveAudibleSessions(context: Context): List<ActiveTrackSession> {
        if (!hasDumpPermission(context)) return emptyList()
        return runCatching {
            val dumpText = readAudioFlingerDump() ?: return emptyList()
            parseActiveAudibleSessions(dumpText)
        }.getOrDefault(emptyList())
    }

    internal fun parseActiveAudibleSessions(dumpText: String): List<ActiveTrackSession> {
        val lines = dumpText.lines()
        val sections = mutableListOf<List<String>>()
        var current: MutableList<String>? = null
        var inHistory = false
        for (line in lines) {
            when {
                line.startsWith("Output thread ") -> {
                    current?.let { sections.add(it) }
                    current = mutableListOf(line)
                    inHistory = false
                }
                line.startsWith("- Output thread ") -> {
                    current?.let { sections.add(it) }
                    current = null
                    inHistory = true
                }
                !inHistory && current != null -> current.add(line)
            }
        }
        current?.let { sections.add(it) }

        val deduped = LinkedHashMap<Int, ActiveTrackSession>()
        for (sec in sections) {
            val activeCount = sec.firstNotNullOfOrNull { line ->
                ACTIVE_TRACKS_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
            } ?: 0
            if (activeCount <= 0) continue

            val header = sec.firstOrNull().orEmpty()
            val secText = sec.joinToString("\n")
            val threadKind = when {
                header.contains("SPATIALIZER", ignoreCase = true) ||
                    secText.contains("AUDIO_OUTPUT_FLAG_SPATIALIZER", ignoreCase = true) -> "SPATIALIZER"
                header.contains("OFFLOAD", ignoreCase = true) ||
                    secText.contains("AUDIO_OUTPUT_FLAG_COMPRESS_OFFLOAD", ignoreCase = true) -> "OFFLOAD"
                secText.contains("AUDIO_OUTPUT_FLAG_DEEP_BUFFER", ignoreCase = true) -> "DEEP_BUFFER"
                else -> "MIXER"
            }

            val tracksHeaderIdx = sec.indexOfFirst { line ->
                val count = ACTIVE_TRACKS_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                count > 0
            }
            if (tracksHeaderIdx == -1) continue

            val endIdx = sec.withIndex()
                .firstOrNull { (idx, line) ->
                    idx > tracksHeaderIdx && (line.contains("Effect Chains") || line.contains("WakeLock debug"))
                }?.index ?: sec.size

            val blockLines = sec.subList(tracksHeaderIdx + 1, endIdx)
            val colHeaderLine = blockLines.firstOrNull { it.contains("SRate") && it.contains("Session") }
                ?: continue
            val sRateColEnd = colHeaderLine.indexOf("SRate") + "SRate".length
            val sessionColEnd = colHeaderLine.indexOf("Session") + "Session".length
            val hasGainCol = colHeaderLine.contains("G db")
            val gDbColEnd = if (hasGainCol) colHeaderLine.indexOf("G db") + "G db".length else -1
            val hasStateCol = colHeaderLine.contains(" S ")

            for (line in blockLines) {
                if (!ACTIVE_YES_REGEX.containsMatchIn(line)) continue
                val (stateCode, isPlaying, isAudible) = evaluateTrackActivity(line, hasStateCol, gDbColEnd)
                if (!isPlaying || !isAudible || stateCode == "P" || stateCode == "p") continue
                val rate = extractSampleRateFromTrackLine(line, sRateColEnd) ?: continue
                val sessionId = extractSessionIdFromTrackLine(line, sessionColEnd, hasStateCol) ?: continue
                if (sessionId <= 0) continue
                val uid = CLIENT_UID_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val existing = deduped[sessionId]
                val candidate = ActiveTrackSession(
                    sessionId = sessionId,
                    sampleRateHz = rate,
                    uid = uid,
                    isPlaying = true,
                    isAudible = true,
                    threadKind = threadKind
                )
                if (existing == null || threadPriority(candidate.threadKind) > threadPriority(existing.threadKind)) {
                    deduped[sessionId] = candidate
                }
            }
        }

        return deduped.values.sortedWith(
            compareByDescending<ActiveTrackSession> { threadPriority(it.threadKind) }
                .thenByDescending { it.sampleRateHz }
                .thenByDescending { it.sessionId }
        )
    }

    private fun threadPriority(kind: String): Int = when (kind) {
        "SPATIALIZER" -> 4
        "OFFLOAD" -> 3
        "DEEP_BUFFER" -> 2
        else -> 1
    }

    private fun extractSessionIdFromTrackLine(
        line: String,
        sessionColEnd: Int,
        hasStateCol: Boolean
    ): Int? {
        if (sessionColEnd > 0) {
            val winStart = maxOf(0, sessionColEnd - 10)
            val winEnd = minOf(line.length, sessionColEnd + 2)
            if (winStart < winEnd) {
                val parsed = line.substring(winStart, winEnd)
                    .trim()
                    .split(WHITESPACE_REGEX)
                    .lastOrNull()
                    ?.toIntOrNull()
                if (parsed != null && parsed > 0) return parsed
            }
        }
        val tokens = line.trim().split(WHITESPACE_REGEX)
        val flagsIdx = if (hasStateCol) {
            (1 until tokens.size).firstOrNull { idx ->
                HEX_FLAG_REGEX.matches(tokens[idx]) && STATE_TOKEN_REGEX.matches(tokens[idx - 1])
            } ?: -1
        } else {
            tokens.indexOfFirst { HEX_FLAG_REGEX.matches(it) }
        }
        val offset = if (hasStateCol) 3 else 2
        if (flagsIdx >= offset) {
            return tokens[flagsIdx - offset].toIntOrNull()?.takeIf { it > 0 }
        }
        return null
    }

    internal fun parseOutputPathDiagnostic(dumpText: String): OutputPathDiagnostic {
        val lines = dumpText.lines()
        val sections = mutableListOf<List<String>>()
        var current: MutableList<String>? = null
        var inHistory = false
        for (line in lines) {
            when {
                line.startsWith("Output thread ") -> {
                    current?.let { sections.add(it) }
                    current = mutableListOf(line)
                    inHistory = false
                }
                line.startsWith("- Output thread ") -> {
                    current?.let { sections.add(it) }
                    current = null
                    inHistory = true
                }
                !inHistory && current != null -> current.add(line)
            }
        }
        current?.let { sections.add(it) }

        val devices = LinkedHashSet<String>()
        val flags = LinkedHashSet<String>()
        var hasSpatializer = false
        var hasOffloadOrDirect = false
        var totalActiveTracks = 0

        for (sec in sections) {
            val activeCount = sec.firstNotNullOfOrNull { line ->
                ACTIVE_TRACKS_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
            } ?: 0
            if (activeCount <= 0) continue
            totalActiveTracks += activeCount

            val header = sec.firstOrNull().orEmpty()
            val secText = sec.joinToString("\n")
            when {
                header.contains("SPATIALIZER", ignoreCase = true) ||
                    secText.contains("AUDIO_OUTPUT_FLAG_SPATIALIZER", ignoreCase = true) -> {
                    hasSpatializer = true
                    flags.add("SPATIALIZER")
                }
                header.contains("OFFLOAD", ignoreCase = true) ||
                    secText.contains("AUDIO_OUTPUT_FLAG_COMPRESS_OFFLOAD", ignoreCase = true) -> {
                    hasOffloadOrDirect = true
                    flags.add("OFFLOAD")
                }
                header.contains("DIRECT", ignoreCase = true) ||
                    secText.contains("AUDIO_OUTPUT_FLAG_DIRECT", ignoreCase = true) -> {
                    hasOffloadOrDirect = true
                    flags.add("DIRECT")
                }
                secText.contains("AUDIO_OUTPUT_FLAG_DEEP_BUFFER", ignoreCase = true) -> {
                    flags.add("DEEP_BUFFER")
                }
            }

            sec.firstOrNull { it.contains("Output devices:") }?.let { devLine ->
                when {
                    devLine.contains("BLUETOOTH_A2DP") -> devices.add("蓝牙A2DP")
                    devLine.contains("BLE_HEADSET") || devLine.contains("BLE_SPEAKER") -> devices.add("BLE音频")
                    devLine.contains("SPEAKER") -> devices.add("扬声器")
                    devLine.contains("USB_") -> devices.add("USB音频")
                    devLine.contains("WIRED_HEAD") -> devices.add("有线耳机")
                    else -> {}
                }
            }
        }

        return OutputPathDiagnostic(
            activeDevices = devices.toList(),
            threadFlags = flags.toList(),
            hasSpatializerThread = hasSpatializer,
            hasOffloadOrDirectThread = hasOffloadOrDirect,
            activeTrackCount = totalActiveTracks
        )
    }

    @SuppressLint("PrivateApi")
    private fun readAudioFlingerDump(): String? {
        val pipe = ParcelFileDescriptor.createPipe()
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        return try {
            val serviceManagerCls = Class.forName("android.os.ServiceManager")
            val getService = serviceManagerCls.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, "media.audio_flinger") as? IBinder
                ?: return null

            binder.dumpAsync(writeEnd.fileDescriptor, emptyArray())
            runCatching { writeEnd.close() }

            BufferedReader(
                InputStreamReader(ParcelFileDescriptor.AutoCloseInputStream(readEnd))
            ).use { it.readText() }
        } finally {
            runCatching { writeEnd.close() }
            runCatching { readEnd.close() }
        }
    }

    /**
     * 查询所有活跃蓝牙 A2DP 音轨列表（已去重、附带客户端包名/应用名并按有声播放优先排序）。
     */
    @SuppressLint("PrivateApi")
    fun queryActiveTracks(context: Context): List<ActiveAudioTrack> {
        if (!hasDumpPermission(context)) return emptyList()
        return runCatching {
            val dumpText = readAudioFlingerDump() ?: return emptyList()
            parseAudioFlingerTracks(dumpText) { uid -> resolveUidAppInfo(context, uid) }
        }.getOrDefault(emptyList())
    }

    fun queryActiveSourceSampleRate(context: Context): Int? =
        selectPrimarySourceSampleRate(queryActiveTracks(context))

    /**
     * 自适应采样率目标：优先取播放中有声（isPlaying && isAudible）音轨里的最高采样率；
     * 若无有声播放音轨则返回 null，避免被静音/暂停的 44.1kHz 残留音轨拉低。
     */
    fun selectPrimarySourceSampleRate(tracks: List<ActiveAudioTrack>): Int? =
        tracks.filter { it.isPlaying && it.isAudible }
            .maxOfOrNull { it.sampleRateHz }

    internal fun parseAudioFlingerSampleRate(dumpText: String): Int? =
        selectPrimarySourceSampleRate(parseAudioFlingerTracks(dumpText))

    /**
     * 从 AudioFlinger dump 文本中提取所有蓝牙 A2DP 活跃音轨并去重排序。
     */
    internal fun parseAudioFlingerTracks(
        dumpText: String,
        uidResolver: (Int) -> Pair<String?, String?> = { null to null }
    ): List<ActiveAudioTrack> {
        if (BT_OUTPUT_DEVICES.none { dumpText.contains(it) }) return emptyList()
        if (!dumpText.contains("SRate")) return emptyList()

        val collected = mutableListOf<ActiveAudioTrack>()
        for (section in extractA2dpOutputThreadSections(dumpText)) {
            collected.addAll(parseTracksFromThreadSection(section, uidResolver))
        }

        // 按 (uid/包名, 采样率, 是否播放, 是否有声) 去重
        val deduped = LinkedHashMap<String, ActiveAudioTrack>()
        for (track in collected) {
            val appKey = track.packageName ?: track.uid?.toString().orEmpty()
            val key = "$appKey|${track.sampleRateHz}|${track.isPlaying}|${track.isAudible}"
            if (!deduped.containsKey(key)) {
                deduped[key] = track
            }
        }

        return deduped.values.sortedWith(
            compareByDescending<ActiveAudioTrack> { it.isPlaying && it.isAudible }
                .thenByDescending { it.isAudible }
                .thenByDescending { it.isPlaying }
                .thenByDescending { it.sampleRateHz }
        )
    }

    private fun resolveUidAppInfo(context: Context, uid: Int): Pair<String?, String?> {
        if (uid == Process.SYSTEM_UID) return "android" to "系统音频"
        if (uid == 1041) return "audioserver" to "音频服务"
        uidAppCache[uid]?.let { return it }

        val resolved = runCatching {
            val pm = context.packageManager
            val pkg = pm.getPackagesForUid(uid)?.firstOrNull()
            if (pkg != null) {
                val label = runCatching {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
                }.getOrNull()
                pkg to (label ?: pkg)
            } else {
                null to null
            }
        }.getOrDefault(null to null)

        if (resolved.first != null) {
            uidAppCache[uid] = resolved
        }
        return resolved
    }

    private fun extractA2dpOutputThreadSections(dumpText: String): List<String> {
        val lines = dumpText.lines()
        val hasThreadHeaders = lines.any { it.startsWith("Output thread ") || it.startsWith("- Output thread ") }
        if (!hasThreadHeaders) {
            return listOf(dumpText)
        }

        val sections = mutableListOf<String>()
        var currentLines: MutableList<String>? = null
        var insideHistoricalThread = false

        for (line in lines) {
            when {
                line.startsWith("Output thread ") -> {
                    currentLines?.let { sections.add(it.joinToString("\n")) }
                    currentLines = mutableListOf(line)
                    insideHistoricalThread = false
                }
                line.startsWith("- Output thread ") -> {
                    currentLines?.let { sections.add(it.joinToString("\n")) }
                    currentLines = null
                    insideHistoricalThread = true
                }
                !insideHistoricalThread && currentLines != null -> {
                    currentLines.add(line)
                }
            }
        }
        currentLines?.let { sections.add(it.joinToString("\n")) }

        return sections.filter { section ->
            section.lines().any { l ->
                l.contains("Output devices:") && BT_OUTPUT_DEVICES.any { l.contains(it) }
            }
        }
    }

    private fun parseTracksFromThreadSection(
        section: String,
        uidResolver: (Int) -> Pair<String?, String?>
    ): List<ActiveAudioTrack> {
        val lines = section.lines()
        val tracksHeaderIdx = lines.indexOfFirst { line ->
            val match = ACTIVE_TRACKS_REGEX.find(line)
            val count = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            count > 0
        }
        if (tracksHeaderIdx == -1) return emptyList()

        val endIdx = lines.withIndex()
            .firstOrNull { (idx, line) ->
                idx > tracksHeaderIdx && (line.contains("Effect Chains") || line.contains("WakeLock debug"))
            }?.index ?: lines.size

        val blockLines = lines.subList(tracksHeaderIdx + 1, endIdx)
        val colHeaderLine = blockLines.firstOrNull { it.contains("SRate") }
        val sRateColumnIdx = colHeaderLine?.let { header ->
            val endPos = header.indexOf("SRate") + "SRate".length
            if (endPos > 0) endPos else -1
        } ?: -1
        val hasGainCol = colHeaderLine?.contains("G db") == true
        val gDbColumnIdx = colHeaderLine?.takeIf { hasGainCol }?.let { header ->
            header.indexOf("G db") + "G db".length
        } ?: -1
        val hasStateCol = colHeaderLine?.contains(" S ") == true

        val tracks = mutableListOf<ActiveAudioTrack>()
        for (line in blockLines) {
            if (!ACTIVE_YES_REGEX.containsMatchIn(line)) continue
            val rate = extractSampleRateFromTrackLine(line, sRateColumnIdx) ?: continue
            val (stateCode, isPlaying, isAudible) = evaluateTrackActivity(line, hasStateCol, gDbColumnIdx)
            val uid = CLIENT_UID_REGEX.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val (pkgName, appName) = if (uid != null) uidResolver(uid) else (null to null)
            tracks.add(
                ActiveAudioTrack(
                    sampleRateHz = rate,
                    uid = uid,
                    packageName = pkgName,
                    appName = appName,
                    isPlaying = isPlaying,
                    isAudible = isAudible,
                    stateCode = stateCode
                )
            )
        }
        return tracks
    }

    private fun extractSampleRateFromTrackLine(line: String, sRateColumnIdx: Int): Int? {
        if (sRateColumnIdx > 0) {
            val winStart = maxOf(0, sRateColumnIdx - 10)
            val winEnd = minOf(line.length, sRateColumnIdx + 6)
            if (winStart < winEnd) {
                val candidate = line.substring(winStart, winEnd)
                    .trim()
                    .split(WHITESPACE_REGEX)
                    .mapNotNull { it.toIntOrNull() }
                    .firstOrNull { it in SUPPORTED_SAMPLE_RATES }
                if (candidate != null) return candidate
            }
        }

        val yesMatch = ACTIVE_YES_REGEX.find(line) ?: return null
        val afterYes = line.substring(yesMatch.range.last + 1)
        return afterYes.trim()
            .split(WHITESPACE_REGEX)
            .asReversed()
            .mapNotNull { it.toIntOrNull() }
            .firstOrNull { it in SUPPORTED_SAMPLE_RATES }
    }

    /**
     * 解析音轨状态位（A=播放, P/S/T/I=暂停/停止/结束/空闲）以及全局增益 G db 是否为 -inf（静音）。
     */
    private fun evaluateTrackActivity(
        line: String,
        hasStateCol: Boolean,
        gDbColumnIdx: Int
    ): Triple<String, Boolean, Boolean> {
        val tokens = line.trim().split(WHITESPACE_REGEX)
        val flagsIdx = if (hasStateCol) {
            (1 until tokens.size).firstOrNull { idx ->
                HEX_FLAG_REGEX.matches(tokens[idx]) && STATE_TOKEN_REGEX.matches(tokens[idx - 1])
            } ?: tokens.indexOfFirst { HEX_FLAG_REGEX.matches(it) }
        } else {
            tokens.indexOfFirst { HEX_FLAG_REGEX.matches(it) }
        }

        val stateCode = if (hasStateCol && flagsIdx > 0 && STATE_TOKEN_REGEX.matches(tokens[flagsIdx - 1])) {
            tokens[flagsIdx - 1]
        } else {
            ""
        }
        val isPlaying = when (stateCode) {
            "P", "S", "T", "I" -> false
            else -> true
        }

        val isAudible = if (gDbColumnIdx > 0) {
            val winStart = maxOf(0, gDbColumnIdx - 8)
            val winEnd = minOf(line.length, gDbColumnIdx + 3)
            val gainToken = if (winStart < winEnd) {
                line.substring(winStart, winEnd).trim().split(WHITESPACE_REGEX).lastOrNull()
            } else null
            val resolvedGain = if (gainToken == null && flagsIdx >= 0 && flagsIdx + 7 < tokens.size) {
                tokens[flagsIdx + 7]
            } else gainToken
            resolvedGain == null || !resolvedGain.equals("-inf", ignoreCase = true)
        } else {
            true
        }

        return Triple(stateCode, isPlaying, isAudible)
    }
}

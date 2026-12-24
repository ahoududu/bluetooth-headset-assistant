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
     * 查询所有活跃蓝牙 A2DP 音轨列表（已去重、附带客户端包名/应用名并按有声播放优先排序）。
     */
    @SuppressLint("PrivateApi")
    fun queryActiveTracks(context: Context): List<ActiveAudioTrack> {
        if (!hasDumpPermission(context)) return emptyList()
        return runCatching {
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            try {
                val serviceManagerCls = Class.forName("android.os.ServiceManager")
                val getService = serviceManagerCls.getMethod("getService", String::class.java)
                val binder = getService.invoke(null, "media.audio_flinger") as? IBinder
                    ?: return emptyList()

                binder.dumpAsync(writeEnd.fileDescriptor, emptyArray())
                runCatching { writeEnd.close() }

                val dumpText = BufferedReader(
                    InputStreamReader(ParcelFileDescriptor.AutoCloseInputStream(readEnd))
                ).use { it.readText() }

                parseAudioFlingerTracks(dumpText) { uid -> resolveUidAppInfo(context, uid) }
            } finally {
                runCatching { writeEnd.close() }
                runCatching { readEnd.close() }
            }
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

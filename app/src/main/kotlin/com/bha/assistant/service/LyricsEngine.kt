package com.bha.assistant.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class LrcLine(
    val timeMs: Long,
    val text: String
)

@Serializable
private data class LrcLibResponseDto(
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null
)

/**
 * 轻量化 LRC 歌词解析、时间轴同步匹配与在线歌词获取助手：
 * - 支持标准 `[mm:ss.xx]` / `[mm:ss.xxx]` / 多时间标签叠加行的精准解析与排序；
 * - 支持可选联网查询 `lrclib.net` 公共同步歌词（完全独立缓存，无网时安全静默降级）。
 */
object LyricsEngine {

    private val json = Json { ignoreUnknownKeys = true }
    private val TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val cache = LinkedHashMap<String, List<LrcLine>>()

    fun parseLrc(rawLrc: String?): List<LrcLine> {
        if (rawLrc.isNullOrBlank()) return emptyList()
        val parsed = mutableListOf<LrcLine>()
        for (rawLine in rawLrc.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val matches = TAG_REGEX.findAll(trimmed).toList()
            if (matches.isEmpty()) continue
            val content = TAG_REGEX.replace(trimmed, "").trim()
            if (content.isEmpty()) continue
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val msPart = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val timeMs = min * 60_000L + sec * 1000L + msPart
                parsed += LrcLine(timeMs = timeMs, text = content)
            }
        }
        return parsed.sortedBy { it.timeMs }
    }

    /**
     * 查找当前播放时间对应的激活歌词行下标（二分检索，O(log N)）。
     */
    fun findActiveLineIndex(lines: List<LrcLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        if (positionMs < lines.first().timeMs) return 0
        var lo = 0
        var hi = lines.lastIndex
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    suspend fun fetchSyncedLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L
    ): List<LrcLine> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isBlank()) return@withContext emptyList()
        val key = "$cleanTitle|$cleanArtist".lowercase()
        synchronized(cache) {
            cache[key]?.let { return@withContext it }
        }

        val fetched: List<LrcLine>? = runCatching {
            val encTitle = URLEncoder.encode(cleanTitle, "UTF-8")
            val encArtist = URLEncoder.encode(cleanArtist, "UTF-8")
            val urlBuilder = StringBuilder("https://lrclib.net/api/get?track_name=$encTitle&artist_name=$encArtist")
            if (album.isNotBlank()) {
                urlBuilder.append("&album_name=").append(URLEncoder.encode(album.trim(), "UTF-8"))
            }
            if (durationMs > 10_000L) {
                urlBuilder.append("&duration=").append(durationMs / 1000L)
            }
            val conn = (URL(urlBuilder.toString()).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 6_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "BluetoothHeadsetAssistant-Android")
            }
            try {
                val code = conn.responseCode
                when {
                    code == 404 -> emptyList()
                    code !in 200..299 -> null
                    else -> {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        val dto = json.decodeFromString<LrcLibResponseDto>(body)
                        parseLrc(dto.syncedLyrics)
                    }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

        val lines = fetched ?: emptyList()
        if (fetched != null) {
            synchronized(cache) {
                if (cache.size > 40) {
                    val firstKey = cache.keys.firstOrNull()
                    if (firstKey != null) cache.remove(firstKey)
                }
                cache[key] = lines
            }
        }
        lines
    }
}

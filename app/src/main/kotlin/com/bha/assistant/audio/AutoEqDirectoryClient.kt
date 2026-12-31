package com.bha.assistant.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class AutoEqRemoteEntry(
    val modelName: String,
    val sourceLabel: String,
    val rawDirectoryUrl: String,
    val paramEqFileUrl: String
)

/**
 * 开源 AutoEQ 耳机调音库在线直搜与 ParametricEQ.txt 抓取器（数据源：github.com/jaakkopasanen/AutoEq）。
 * - 解析 AutoEQ 仓库 `results/INDEX.md` 索引并本地内存缓存，支持按型号关键词即时检索；
 * - 选中型号后直接拼接并拉取对应 `<型号> ParametricEQ.txt` 交给 PeqEngine.parseAutoEqText() 解析应用。
 */
object AutoEqDirectoryClient {

    private const val INDEX_URL = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/INDEX.md"
    private const val RAW_BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
    private val LINK_REGEX = Regex("""\[([^\]]+)]\(([^)]+)\)""")

    @Volatile
    private var cachedIndex: List<AutoEqRemoteEntry>? = null

    internal fun parseIndexMarkdown(markdown: String): List<AutoEqRemoteEntry> {
        val entries = mutableListOf<AutoEqRemoteEntry>()
        for (line in markdown.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("- ") && !trimmed.startsWith("* ")) continue
            val m = LINK_REGEX.find(trimmed) ?: continue
            val modelName = m.groupValues[1].trim()
            val relPath = m.groupValues[2].trim().removePrefix("./")
            if (modelName.isBlank() || relPath.isBlank()) continue
            val cleanRel = relPath.trimEnd('/')
            val sourceLabel = cleanRel.substringBefore('/').ifBlank { "AutoEQ" }
            val fileName = "$modelName ParametricEQ.txt"
            val encodedRel = cleanRel.split('/').joinToString("/") { seg ->
                URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
            }
            val encodedFile = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
            entries += AutoEqRemoteEntry(
                modelName = modelName,
                sourceLabel = sourceLabel,
                rawDirectoryUrl = "$RAW_BASE$encodedRel/",
                paramEqFileUrl = "$RAW_BASE$encodedRel/$encodedFile"
            )
        }
        return entries
    }

    suspend fun searchModels(query: String, limit: Int = 25): Result<List<AutoEqRemoteEntry>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val index = cachedIndex ?: run {
                    val conn = (URL(INDEX_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 10_000
                        readTimeout = 15_000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "BluetoothHeadsetAssistant-Android")
                    }
                    val md = try {
                        val code = conn.responseCode
                        if (code !in 200..299) error("拉取 AutoEQ 索引失败 HTTP $code")
                        conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } finally {
                        conn.disconnect()
                    }
                    parseIndexMarkdown(md).also { cachedIndex = it }
                }

                val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (tokens.isEmpty()) {
                    index.take(limit)
                } else {
                    index.asSequence()
                        .filter { entry ->
                            val hay = "${entry.modelName} ${entry.sourceLabel}".lowercase()
                            tokens.all { hay.contains(it) }
                        }
                        .take(limit)
                        .toList()
                }
            }
        }

    suspend fun fetchAndParseEntry(entry: AutoEqRemoteEntry): Result<PeqProfile> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(entry.paramEqFileUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 12_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "BluetoothHeadsetAssistant-Android")
                }
                val rawText = try {
                    val code = conn.responseCode
                    if (code !in 200..299) error("下载曲线文件失败 HTTP $code")
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                PeqEngine.parseAutoEqText(
                    raw = rawText,
                    fallbackName = "${entry.modelName} (${entry.sourceLabel})"
                ).getOrThrow()
            }
        }
}

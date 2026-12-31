package com.bha.assistant.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * 轻量化 WebDAV 云同步客户端（支持 NAS / Alist / Nextcloud / 坚果云等标准 WebDAV 服务）。
 */
object WebDavSyncClient {

    internal fun resolveTargetUrl(baseUrl: String, remotePath: String): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        require(cleanBase.startsWith("http://", ignoreCase = true) ||
            cleanBase.startsWith("https://", ignoreCase = true)
        ) { "WebDAV 地址需以 http:// 或 https:// 开头" }
        val cleanPath = remotePath.trim().trimStart('/')
        return if (cleanPath.isEmpty()) cleanBase else "$cleanBase/$cleanPath"
    }

    private fun buildAuthHeader(username: String, password: String): String? {
        if (username.isBlank() && password.isBlank()) return null
        val token = Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
        return "Basic $token"
    }

    suspend fun uploadJson(
        baseUrl: String,
        remotePath: String,
        username: String,
        password: String,
        jsonBody: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = resolveTargetUrl(baseUrl, remotePath)
            val auth = buildAuthHeader(username, password)

            // 尝试确保父级目录存在（部分 WebDAV 需要先 MKCOL；忽略已存在/不支持的状态码）
            val parentUrl = targetUrl.substringBeforeLast('/', "")
            if (parentUrl.length > baseUrl.trim().trimEnd('/').length) {
                runCatching {
                    val mk = (URL("$parentUrl/").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8_000
                        readTimeout = 8_000
                        requestMethod = "MKCOL"
                        if (auth != null) setRequestProperty("Authorization", auth)
                    }
                    mk.responseCode
                    mk.disconnect()
                }
            }

            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                requestMethod = "PUT"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (auth != null) setRequestProperty("Authorization", auth)
            }
            try {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("WebDAV 上传失败 HTTP $code")
                }
                "已成功上传全量配置到 WebDAV ($code)"
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadJson(
        baseUrl: String,
        remotePath: String,
        username: String,
        password: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = resolveTargetUrl(baseUrl, remotePath)
            val auth = buildAuthHeader(username, password)
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json, text/plain, */*")
                if (auth != null) setRequestProperty("Authorization", auth)
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("WebDAV 下载失败 HTTP $code")
                }
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }
    }
}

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

            // 尝试确保父级目录存在（Android HttpURLConnection 拒绝 MKCOL，优先通过 http 原生 Socket 发送 MKCOL）
            val parentUrl = targetUrl.substringBeforeLast('/', "")
            if (parentUrl.length > baseUrl.trim().trimEnd('/').length) {
                runCatching { createWebDavCollectionIfHttp("$parentUrl/", auth) }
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

    private fun createWebDavCollectionIfHttp(dirUrl: String, authHeader: String?) {
        val u = URL(dirUrl)
        val rawSocket = if (u.protocol.equals("https", ignoreCase = true)) {
            val port = if (u.port > 0) u.port else 443
            javax.net.ssl.SSLSocketFactory.getDefault().createSocket(u.host, port)
        } else {
            val port = if (u.port > 0) u.port else 80
            java.net.Socket(u.host, port)
        }
        rawSocket.use { sock ->
            sock.soTimeout = 6_000
            val reqPath = (u.toURI().rawPath ?: u.path).ifBlank { "/" }
            val hostHeader = if (u.port > 0) "${u.host}:${u.port}" else u.host
            val req = buildString {
                append("MKCOL ").append(reqPath).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                if (!authHeader.isNullOrBlank()) {
                    append("Authorization: ").append(authHeader).append("\r\n")
                }
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(Charsets.US_ASCII)
            val out = sock.getOutputStream()
            out.write(req)
            out.flush()
            sock.getInputStream().read()
        }
    }
}

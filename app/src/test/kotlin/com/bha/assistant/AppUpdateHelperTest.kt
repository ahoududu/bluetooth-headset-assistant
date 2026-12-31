package com.bha.assistant

import com.bha.assistant.util.AppUpdateHelper
import com.bha.assistant.util.GitHubAssetDto
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class AppUpdateHelperTest {

    @Test
    fun compareSemVer_handlesTagsPrefixesAndPrereleaseCorrectly() {
        assertTrue(AppUpdateHelper.compareSemVer("v1.3.3", "1.3.2") > 0)
        assertTrue(AppUpdateHelper.compareSemVer("1.4.0", "v1.3.9") > 0)
        assertTrue(AppUpdateHelper.compareSemVer("v2.0.0", "1.9.9") > 0)
        assertEquals(0, AppUpdateHelper.compareSemVer("v1.3.2", "1.3.2"))
        assertTrue(AppUpdateHelper.compareSemVer("1.3.1", "1.3.2") < 0)
        assertTrue(AppUpdateHelper.compareSemVer("1.4.0", "1.4.0-rc1") > 0)
        assertTrue(AppUpdateHelper.compareSemVer("1.4.0-beta2", "1.4.0-beta1") > 0)
        assertTrue(AppUpdateHelper.compareSemVer("1.3.5+12", "1.3.4") > 0)
        assertTrue(AppUpdateHelper.compareSemVer("1.4.0-rc10", "1.4.0-rc2") > 0)
    }

    @Test
    fun selectBestApkAsset_skipsUnsignedAndMatchesBuildChannel() {
        val assets = listOf(
            GitHubAssetDto(
                name = "BluetoothHeadsetAssistant-v1.3.3-release-unsigned.apk",
                size = 3_800_000L,
                downloadUrl = "https://example.com/unsigned.apk"
            ),
            GitHubAssetDto(
                name = "BluetoothHeadsetAssistant-v1.3.3-debug.apk",
                size = 67_000_000L,
                downloadUrl = "https://example.com/debug.apk"
            )
        )

        val pickedDebug = AppUpdateHelper.selectBestApkAsset(assets, preferDebugApk = true)
        assertEquals("BluetoothHeadsetAssistant-v1.3.3-debug.apk", pickedDebug?.name)

        // 无已签名 release 包时，Release 模式也绝不选 unsigned 包，回退到已签名包
        val pickedReleaseFallback = AppUpdateHelper.selectBestApkAsset(assets, preferDebugApk = false)
        assertEquals("BluetoothHeadsetAssistant-v1.3.3-debug.apk", pickedReleaseFallback?.name)

        val withSignedRelease = assets + GitHubAssetDto(
            name = "BluetoothHeadsetAssistant-v1.3.3-release.apk",
            size = 4_000_000L,
            downloadUrl = "https://example.com/release.apk"
        )
        val pickedSignedRelease = AppUpdateHelper.selectBestApkAsset(withSignedRelease, preferDebugApk = false)
        assertEquals("BluetoothHeadsetAssistant-v1.3.3-release.apk", pickedSignedRelease?.name)

        // Debug 通道应优先选择匹配 debug.keystore 的 debug APK，避免与 bha-release.jks 签名冲突
        val pickedSignedForDebug = AppUpdateHelper.selectBestApkAsset(withSignedRelease, preferDebugApk = true)
        assertEquals("BluetoothHeadsetAssistant-v1.3.3-debug.apk", pickedSignedForDebug?.name)

        val onlyUnsigned = listOf(assets.first())
        assertNull(AppUpdateHelper.selectBestApkAsset(onlyUnsigned, preferDebugApk = false))
    }

    @Test
    fun parseContentRange_parsesValidAnd416Headers() {
        val parsed = AppUpdateHelper.parseContentRange("bytes 1024-4095/4096")
        assertEquals(1024L, parsed?.start)
        assertEquals(4095L, parsed?.end)
        assertEquals(4096L, parsed?.total)
        assertEquals(4096L, AppUpdateHelper.parseContentRangeTotal("bytes */4096"))
        assertNull(AppUpdateHelper.parseContentRange("invalid"))
    }

    @Test
    fun parseSha256SumsAndComputeFileSha256_matchesValidFileAndDetectsMismatch() {
        val tmpDir = Files.createTempDirectory("bha_sha_test").toFile()
        try {
            val f = File(tmpDir, "BluetoothHeadsetAssistant-v1.4.0-release.apk")
            f.writeBytes(buildFakeApkPayload(4096, seed = 9))
            val actualHash = AppUpdateHelper.computeFileSha256(f)
            assertEquals(64, actualHash.length)

            val sumsText = """
                0000000000000000000000000000000000000000000000000000000000000000  BluetoothHeadsetAssistant-v1.4.0-SHA256SUMS.txt
                $actualHash  BluetoothHeadsetAssistant-v1.4.0-release.apk
            """.trimIndent()

            val parsed = AppUpdateHelper.parseSha256SumsForFile(
                sumsText,
                "BluetoothHeadsetAssistant-v1.4.0-release.apk"
            )
            assertEquals(actualHash, parsed)
            assertNull(AppUpdateHelper.parseSha256SumsForFile(sumsText, "missing.apk"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun downloadWithResumeAndRetry_resumesViaRange206AfterInterruptedStreamsAnd503() = runTest {
        val payload = buildFakeApkPayload(150_000)
        val rangeHeaders = CopyOnWriteArrayList<String?>()
        val statuses = CopyOnWriteArrayList<String>()
        val reqCounter = AtomicInteger(0)

        val server = startLocalTestServer { headers ->
            val reqIdx = reqCounter.incrementAndGet()
            val range = headers["range"]
            rangeHeaders += range
            when (reqIdx) {
                // 第1次：仅发前 40,000 字节即强行中断连接
                1 -> ServerReply(
                    statusLine = "200 OK",
                    contentLength = payload.size.toLong(),
                    body = payload.copyOfRange(0, 40_000)
                )
                // 第2次：模拟 GitHub CDN 瞬时 503，要求自动重试且不丢已下 40KB
                2 -> ServerReply(
                    statusLine = "503 Service Unavailable",
                    body = ByteArray(0)
                )
                // 第3次：从 40,000 断点续传，再发 50,000 字节后再次中断
                3 -> {
                    val start = parseRangeStart(range)
                    ServerReply(
                        statusLine = "206 Partial Content",
                        contentLength = (payload.size - start).toLong(),
                        extraHeaders = mapOf("Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}"),
                        body = payload.copyOfRange(start, start + 50_000)
                    )
                }
                // 第4次：从 90,000 断点续传剩余全部字节并顺利完成
                else -> {
                    val start = parseRangeStart(range)
                    ServerReply(
                        statusLine = "206 Partial Content",
                        contentLength = (payload.size - start).toLong(),
                        extraHeaders = mapOf("Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}"),
                        body = payload.copyOfRange(start, payload.size)
                    )
                }
            }
        }

        val tmpDir = Files.createTempDirectory("bha_upd_resume").toFile()
        try {
            val target = File(tmpDir, "update.apk")
            var lastProgress = 0f
            val downloaded = AppUpdateHelper.downloadWithResumeAndRetry(
                downloadUrl = "http://127.0.0.1:${server.port}/app.apk",
                targetFile = target,
                expectedSizeBytes = payload.size.toLong(),
                retryDelaysMs = listOf(10L, 10L, 10L),
                minValidBytes = 10_000L,
                onProgress = { p -> lastProgress = p },
                onStatus = { statuses += it }
            )

            assertArrayEquals(payload, downloaded.readBytes())
            assertEquals(1f, lastProgress, 0.0001f)
            assertEquals(listOf(null, "bytes=40000-", "bytes=40000-", "bytes=90000-"), rangeHeaders)
            assertTrue(statuses.any { it.contains("断点续传") || it.contains("重试") })
        } finally {
            server.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun downloadWithResumeAndRetry_overwritesInsteadOfAppendingWhenServerIgnoresRangeWith200() = runTest {
        val payload = buildFakeApkPayload(60_000)
        val server = startLocalTestServer {
            // 即使收到 Range 也始终返回完整 200 OK
            ServerReply(
                statusLine = "200 OK",
                contentLength = payload.size.toLong(),
                body = payload
            )
        }

        val tmpDir = Files.createTempDirectory("bha_upd_200").toFile()
        try {
            val url = "http://127.0.0.1:${server.port}/full.apk"
            val target = File(tmpDir, "update.apk")
            val tmpFile = File(tmpDir, "update.apk.tmp")
            val metaFile = File(tmpDir, "update.apk.meta")
            // 预先写入同 URL 的 25KB 半截切片
            tmpFile.writeBytes(payload.copyOfRange(0, 25_000))
            metaFile.writeText("$url|${payload.size}", Charsets.UTF_8)

            val downloaded = AppUpdateHelper.downloadWithResumeAndRetry(
                downloadUrl = url,
                targetFile = target,
                expectedSizeBytes = payload.size.toLong(),
                retryDelaysMs = listOf(10L),
                minValidBytes = 10_000L
            )
            assertEquals(payload.size.toLong(), downloaded.length())
            assertArrayEquals(payload, downloaded.readBytes())
        } finally {
            server.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun downloadWithResumeAndRetry_preservesTmpAfterExhaustingRetriesAndClearsOnUrlChange() = runTest {
        val payloadA = buildFakeApkPayload(50_000, seed = 11)
        val payloadB = buildFakeApkPayload(55_000, seed = 77)
        val reqCount = AtomicInteger(0)
        val server = startLocalTestServer { headers ->
            val path = headers["_path"] ?: "/"
            val count = reqCount.incrementAndGet()
            if (path == "/a.apk") {
                if (count == 1) {
                    // 先传 20KB 后断流，随后连续失败耗尽零进度重试
                    ServerReply("200 OK", contentLength = payloadA.size.toLong(), body = payloadA.copyOfRange(0, 20_000))
                } else {
                    ServerReply("502 Bad Gateway", body = ByteArray(0))
                }
            } else {
                val start = parseRangeStart(headers["range"])
                assertEquals("切换 URL 后不得携带旧包 Range", 0, start)
                ServerReply("200 OK", contentLength = payloadB.size.toLong(), body = payloadB)
            }
        }

        val tmpDir = Files.createTempDirectory("bha_upd_preserve").toFile()
        try {
            val target = File(tmpDir, "update.apk")
            var threw = false
            try {
                AppUpdateHelper.downloadWithResumeAndRetry(
                    downloadUrl = "http://127.0.0.1:${server.port}/a.apk",
                    targetFile = target,
                    expectedSizeBytes = payloadA.size.toLong(),
                    retryDelaysMs = listOf(5L, 5L),
                    minValidBytes = 10_000L
                )
            } catch (_: Throwable) {
                threw = true
            }
            assertTrue(threw)
            val preservedTmp = File(tmpDir, "update.apk.tmp")
            assertTrue("失败后应保留已下载切片供下次续传", preservedTmp.isFile)
            assertEquals(20_000L, preservedTmp.length())

            // 切换到新版 URL /b.apk，应自动清空旧切片并完整下好 B
            val downloadedB = AppUpdateHelper.downloadWithResumeAndRetry(
                downloadUrl = "http://127.0.0.1:${server.port}/b.apk",
                targetFile = target,
                expectedSizeBytes = payloadB.size.toLong(),
                retryDelaysMs = listOf(5L),
                minValidBytes = 10_000L
            )
            assertArrayEquals(payloadB, downloadedB.readBytes())
        } finally {
            server.close()
            tmpDir.deleteRecursively()
        }
    }

    private fun buildFakeApkPayload(size: Int, seed: Int = 3): ByteArray {
        val data = ByteArray(size) { i -> ((i * 31 + seed) and 0xFF).toByte() }
        data[0] = 0x50 // 'P'
        data[1] = 0x4B // 'K'
        data[2] = 0x03
        data[3] = 0x04
        return data
    }

    private fun parseRangeStart(rangeHeader: String?): Int {
        if (rangeHeader.isNullOrBlank()) return 0
        val m = Regex("""bytes=(\d+)-""").find(rangeHeader) ?: return 0
        return m.groupValues[1].toInt()
    }

    private data class ServerReply(
        val statusLine: String,
        val contentLength: Long? = null,
        val extraHeaders: Map<String, String> = emptyMap(),
        val body: ByteArray
    )

    private class LocalTestServer(private val socket: ServerSocket, private val worker: Thread) {
        val port: Int = socket.localPort
        fun close() {
            runCatching { socket.close() }
            worker.join(1_000)
        }
    }

    private fun startLocalTestServer(handler: (Map<String, String>) -> ServerReply): LocalTestServer {
        val serverSocket = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            while (!serverSocket.isClosed) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val headers = linkedMapOf<String, String>()
                    val requestLine = reader.readLine() ?: return@use
                    val parts = requestLine.split(' ')
                    if (parts.size >= 2) headers["_path"] = parts[1]
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    val reply = handler(headers)
                    val out = sock.getOutputStream()
                    val sb = StringBuilder()
                    sb.append("HTTP/1.1 ").append(reply.statusLine).append("\r\n")
                    if (reply.contentLength != null) {
                        sb.append("Content-Length: ").append(reply.contentLength).append("\r\n")
                    } else {
                        sb.append("Content-Length: ").append(reply.body.size).append("\r\n")
                    }
                    reply.extraHeaders.forEach { (k, v) ->
                        sb.append(k).append(": ").append(v).append("\r\n")
                    }
                    sb.append("Connection: close\r\n\r\n")
                    out.write(sb.toString().toByteArray(Charsets.US_ASCII))
                    if (reply.body.isNotEmpty()) {
                        out.write(reply.body)
                    }
                    out.flush()
                }
            }
        }
        return LocalTestServer(serverSocket, worker)
    }
}

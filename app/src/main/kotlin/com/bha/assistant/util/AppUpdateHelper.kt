package com.bha.assistant.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.bha.assistant.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
    val hasNewerVersion: Boolean,
    val expectedSha256: String? = null
)

@Serializable
data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val downloadUrl: String = ""
)

@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val assets: List<GitHubAssetDto> = emptyList()
)

sealed interface ApkDownloadOutcome {
    data class ReadyToInstall(val file: File, val launchedInstaller: Boolean) : ApkDownloadOutcome
    data class PermissionRequired(val file: File) : ApkDownloadOutcome
    data class SignatureMismatch(
        val file: File,
        val installedDigestShort: String,
        val downloadedDigestShort: String
    ) : ApkDownloadOutcome
    data class ChecksumMismatch(
        val file: File,
        val expectedShort: String,
        val actualShort: String
    ) : ApkDownloadOutcome
}

/**
 * GitHub Releases 应用内自动检查更新、APK 下载及安装拉起助手（对标 FramePad 升级机制并适配 Debug/Release 签名包筛选）。
 */
object AppUpdateHelper {

    private const val REPO_LATEST_URL =
        "https://api.github.com/repos/ahoududu/bluetooth-headset-assistant/releases/latest"
    private const val DEFAULT_MIN_APK_BYTES = 100_000L
    private const val MAX_CONTINUATION_ATTEMPTS = 10
    private val DEFAULT_RETRY_DELAYS_MS = listOf(800L, 1_600L, 3_000L, 5_000L)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private class NonRetryableHttpException(val code: Int, message: String) : IOException(message)
    private class RetryableHttpException(val code: Int, message: String) : IOException(message)
    private class RangeNotSatisfiableException(val totalBytes: Long?) : IOException("HTTP 416")

    suspend fun checkLatestRelease(
        currentVersionName: String = BuildConfig.VERSION_NAME,
        preferDebugApk: Boolean = BuildConfig.DEBUG
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val body = executeWithMetadataRetries(maxAttempts = 2) {
                openConnectionFollowingRedirects(
                    urlStr = REPO_LATEST_URL,
                    accept = "application/vnd.github+json",
                    userAgent = "BluetoothHeadsetAssistant-Android/$currentVersionName",
                    readTimeoutMs = 15_000
                ) { conn ->
                    val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                conn.disconnect()
                throw t
            }
                    if (code !in 200..299) {
                        val errMsg = "GitHub API HTTP $code"
                        if (isRetryableHttpCode(code)) {
                            throw RetryableHttpException(code, errMsg)
                        } else {
                            throw NonRetryableHttpException(code, errMsg)
                        }
                    }
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            }

            val dto = json.decodeFromString<GitHubReleaseDto>(body)
            val remoteVer = dto.tagName.trim().removePrefix("v").removePrefix("V")
            val apkAsset = selectBestApkAsset(dto.assets, preferDebugApk = preferDebugApk)
                ?: error("当前 Release 暂未包含可直接安装的已签名 APK")

            val shaAsset = dto.assets.firstOrNull {
                it.name.contains("SHA256SUMS", ignoreCase = true) && it.downloadUrl.isNotBlank()
            }
            val expectedSha = if (shaAsset != null) {
                runCatching {
                    val sumText = executeWithMetadataRetries(maxAttempts = 2) {
                        openConnectionFollowingRedirects(
                            urlStr = shaAsset.downloadUrl,
                            accept = "text/plain, */*",
                            userAgent = "BluetoothHeadsetAssistant-Android/$currentVersionName",
                            readTimeoutMs = 10_000
                        ) { conn ->
                            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
                            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        }
                    }
                    parseSha256SumsForFile(sumText, apkAsset.name)
                }.getOrNull()
            } else null

            AppReleaseInfo(
                tagName = dto.tagName,
                versionName = remoteVer,
                releaseNotes = dto.body,
                apkDownloadUrl = apkAsset.downloadUrl,
                apkName = apkAsset.name,
                apkSizeBytes = apkAsset.size,
                htmlUrl = dto.htmlUrl,
                hasNewerVersion = compareSemVer(remoteVer, currentVersionName) > 0,
                expectedSha256 = expectedSha
            )
        }
    }

    internal fun selectBestApkAsset(
        assets: List<GitHubAssetDto>,
        preferDebugApk: Boolean
    ): GitHubAssetDto? {
        val installableApks = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) &&
                !it.name.contains("unsigned", ignoreCase = true) &&
                it.downloadUrl.isNotBlank()
        }
        if (installableApks.isEmpty()) return null
        val signedRelease = installableApks.firstOrNull { "release" in it.name.lowercase() }
            ?: installableApks.firstOrNull { "debug" !in it.name.lowercase() }
        val signedDebug = installableApks.firstOrNull { "debug" in it.name.lowercase() }
        return if (preferDebugApk) {
            signedDebug ?: signedRelease ?: installableApks.firstOrNull()
        } else {
            signedRelease ?: signedDebug ?: installableApks.firstOrNull()
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun getSavedResumeBytes(
        context: Context,
        downloadUrl: String,
        expectedSizeBytes: Long = 0L
    ): Long = runCatching {
        val updDir = File(context.cacheDir, "updates")
        val tmpFile = File(updDir, "bha-update.apk.tmp")
        val metaFile = File(updDir, "bha-update.apk.meta")
        if (!tmpFile.isFile || !metaFile.isFile) return@runCatching 0L
        val expectedMeta = "$downloadUrl|$expectedSizeBytes"
        if (metaFile.readText(Charsets.UTF_8) != expectedMeta) return@runCatching 0L
        tmpFile.length()
    }.getOrDefault(0L)

    internal fun parseSha256SumsForFile(rawSumsText: String, targetFileName: String): String? {
        for (line in rawSumsText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val m = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""").find(trimmed) ?: continue
            val hash = m.groupValues[1].lowercase()
            val fname = m.groupValues[2].trim().substringAfterLast('/')
            if (fname.equals(targetFileName, ignoreCase = true)) {
                return hash
            }
        }
        return null
    }

    internal fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun downloadAndInstallApk(
        context: Context,
        downloadUrl: String,
        expectedSizeBytes: Long = 0L,
        expectedSha256: String? = null,
        onStatus: ((String) -> Unit)? = null,
        onProgress: (Float) -> Unit
    ): Result<ApkDownloadOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val updDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updDir, "bha-update.apk")

            downloadWithResumeAndRetry(
                downloadUrl = downloadUrl,
                targetFile = apkFile,
                expectedSizeBytes = expectedSizeBytes,
                userAgent = "BluetoothHeadsetAssistant-Android/${BuildConfig.VERSION_NAME}",
                onProgress = onProgress,
                onStatus = onStatus
            )

            onProgress(1f)
            val cleanExpectedSha = expectedSha256?.trim()?.lowercase()?.takeIf { it.length == 64 }
            if (cleanExpectedSha != null) {
                onStatus?.invoke("正在校验安装包 SHA-256 完整性…")
                val actualSha = computeFileSha256(apkFile)
                if (!actualSha.equals(cleanExpectedSha, ignoreCase = true)) {
                    apkFile.delete()
                    return@runCatching ApkDownloadOutcome.ChecksumMismatch(
                        file = apkFile,
                        expectedShort = cleanExpectedSha.take(12),
                        actualShort = actualSha.take(12)
                    )
                }
            }
            val installedDigests = getInstalledSigningDigests(context)
            val apkDigests = getArchiveSigningDigests(context, apkFile)
            if (installedDigests.isNotEmpty() && apkDigests.isNotEmpty() &&
                installedDigests.intersect(apkDigests).isEmpty()
            ) {
                return@runCatching ApkDownloadOutcome.SignatureMismatch(
                    file = apkFile,
                    installedDigestShort = installedDigests.first().take(12),
                    downloadedDigestShort = apkDigests.first().take(12)
                )
            }
            if (!canInstallPackages(context)) {
                ApkDownloadOutcome.PermissionRequired(apkFile)
            } else {
                val launched = withContext(Dispatchers.Main) {
                    launchApkInstaller(context, apkFile)
                }
                ApkDownloadOutcome.ReadyToInstall(apkFile, launched)
            }
        }
    }

    internal suspend fun downloadWithResumeAndRetry(
        downloadUrl: String,
        targetFile: File,
        expectedSizeBytes: Long = 0L,
        userAgent: String = "BluetoothHeadsetAssistant-Android/${BuildConfig.VERSION_NAME}",
        retryDelaysMs: List<Long> = DEFAULT_RETRY_DELAYS_MS,
        maxContinuationAttempts: Int = MAX_CONTINUATION_ATTEMPTS,
        minValidBytes: Long = DEFAULT_MIN_APK_BYTES,
        requireZipMagic: Boolean = true,
        onProgress: (Float) -> Unit = {},
        onStatus: ((String) -> Unit)? = null
    ): File {
        val parentDir = targetFile.parentFile ?: File(".")
        parentDir.mkdirs()
        val tmpFile = File(parentDir, "${targetFile.name}.tmp")
        val metaFile = File(parentDir, "${targetFile.name}.meta")

        // 若目标 URL 或已知总大小发生变化，清理旧版本残余切片以免拼串
        val metaKey = "$downloadUrl|$expectedSizeBytes"
        val prevMeta = if (metaFile.isFile) runCatching { metaFile.readText(Charsets.UTF_8) }.getOrNull() else null
        if (prevMeta != metaKey) {
            tmpFile.delete()
            metaFile.writeText(metaKey, Charsets.UTF_8)
        } else if (!tmpFile.exists()) {
            metaFile.writeText(metaKey, Charsets.UTF_8)
        }

        var knownTotalBytes = expectedSizeBytes.takeIf { it > 0L } ?: -1L
        var consecutiveZeroProgressFailures = 0
        var totalAttempts = 0
        var lastError: Throwable? = null

        while (totalAttempts < maxContinuationAttempts) {
            coroutineContext.ensureActive()
            totalAttempts++
            val beforeBytes = if (tmpFile.isFile) tmpFile.length() else 0L
            if (knownTotalBytes > 0L && beforeBytes > knownTotalBytes) {
                tmpFile.delete()
            }
            val resumeOffset = if (tmpFile.isFile) tmpFile.length() else 0L
            if (resumeOffset > 0L) {
                val mbText = String.format(java.util.Locale.ROOT, "%.2f", resumeOffset / (1024f * 1024f))
                onStatus?.invoke("从已下载 $mbText MB 处断点续传...")
                if (knownTotalBytes > 0L) {
                    onProgress((resumeOffset.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 0.999f))
                }
            }

            try {
                if (knownTotalBytes > 0L && resumeOffset == knownTotalBytes && resumeOffset >= minValidBytes) {
                    break
                }
                val chunkResult = executeSingleRangeTransfer(
                    downloadUrl = downloadUrl,
                    tmpFile = tmpFile,
                    resumeOffset = resumeOffset,
                    knownTotalBytes = knownTotalBytes,
                    userAgent = userAgent,
                    onProgress = onProgress
                )
                if (chunkResult.totalBytes > 0L) {
                    knownTotalBytes = chunkResult.totalBytes
                }
                val finalLen = if (tmpFile.isFile) tmpFile.length() else 0L
                if (finalLen < minValidBytes) {
                    tmpFile.delete()
                    error("安装包大小异常（$finalLen 字节），下载可能未完成")
                }
                if (knownTotalBytes > 0L && finalLen < knownTotalBytes) {
                    throw IOException("下载提前结束（$finalLen / $knownTotalBytes 字节）")
                }
                if (requireZipMagic && !hasZipHeader(tmpFile)) {
                    tmpFile.delete()
                    error("下载文件不是有效的 APK 安装包")
                }

                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                metaFile.delete()
                onProgress(1f)
                return targetFile
            } catch (ce: CancellationException) {
                throw ce
            } catch (r416: RangeNotSatisfiableException) {
                val len = if (tmpFile.isFile) tmpFile.length() else 0L
                val totalFromServer = r416.totalBytes ?: knownTotalBytes.takeIf { it > 0L }
                if (totalFromServer != null && totalFromServer > 0L && len == totalFromServer && len >= minValidBytes) {
                    if (!requireZipMagic || hasZipHeader(tmpFile)) {
                        if (targetFile.exists()) targetFile.delete()
                        if (!tmpFile.renameTo(targetFile)) {
                            tmpFile.copyTo(targetFile, overwrite = true)
                            tmpFile.delete()
                        }
                        metaFile.delete()
                        onProgress(1f)
                        return targetFile
                    }
                }
                // 服务器拒绝该起始位置，清空切片从头重下
                tmpFile.delete()
                lastError = r416
                consecutiveZeroProgressFailures++
            } catch (nonRetryable: NonRetryableHttpException) {
                throw nonRetryable
            } catch (t: Throwable) {
                lastError = t
                val afterBytes = if (tmpFile.isFile) tmpFile.length() else 0L
                if (afterBytes > resumeOffset) {
                    // 只要本轮有真实进度推进，重置连续零进度计数，直接快速续传
                    consecutiveZeroProgressFailures = 0
                    val savedMb = String.format(java.util.Locale.ROOT, "%.2f", afterBytes / (1024f * 1024f))
                    onStatus?.invoke("连接中断，正从 $savedMb MB 处自动断点续传...")
                    delay(400L)
                    continue
                } else {
                    consecutiveZeroProgressFailures++
                }
            }

            if (consecutiveZeroProgressFailures > retryDelaysMs.size || totalAttempts >= maxContinuationAttempts) {
                break
            }
            val delayMs = retryDelaysMs.getOrElse(consecutiveZeroProgressFailures - 1) { retryDelaysMs.last() }
            val secText = String.format(java.util.Locale.ROOT, "%.1f", delayMs / 1000f)
            val savedBytes = if (tmpFile.isFile) tmpFile.length() else 0L
            val savedHint = if (savedBytes > 0L) {
                val savedMb = String.format(java.util.Locale.ROOT, "%.2f", savedBytes / (1024f * 1024f))
                "（已缓存 $savedMb MB）"
            } else {
                ""
            }
            onStatus?.invoke("网络波动，${secText}s 后自动第 $consecutiveZeroProgressFailures 次重试$savedHint...")
            delay(delayMs)
        }

        throw (lastError ?: IOException("下载失败，已达最大重试次数"))
    }

    private data class RangeTransferResult(val totalBytes: Long)

    private suspend fun executeSingleRangeTransfer(
        downloadUrl: String,
        tmpFile: File,
        resumeOffset: Long,
        knownTotalBytes: Long,
        userAgent: String,
        onProgress: (Float) -> Unit
    ): RangeTransferResult {
        val extraHeaders = if (resumeOffset > 0L) {
            mapOf("Range" to "bytes=$resumeOffset-")
        } else {
            emptyMap()
        }
        return openConnectionFollowingRedirects(
            urlStr = downloadUrl,
            accept = "application/octet-stream",
            userAgent = userAgent,
            readTimeoutMs = 30_000,
            extraHeaders = extraHeaders
        ) { conn ->
            val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                conn.disconnect()
                throw t
            }
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val contentRange = conn.getHeaderField("Content-Range")
                val parsedRange = parseContentRange(contentRange)
                if (parsedRange != null && parsedRange.start != resumeOffset) {
                    throw IOException("断点偏移不匹配：期望 $resumeOffset，实际 ${parsedRange.start}")
                }
                val contentLen = conn.contentLengthLong
                val totalBytes = parsedRange?.total
                    ?: knownTotalBytes.takeIf { it > 0L }
                    ?: if (contentLen > 0L) resumeOffset + contentLen else -1L
                copyStreamToFile(
                    conn = conn,
                    tmpFile = tmpFile,
                    append = true,
                    baseOffset = resumeOffset,
                    totalBytes = totalBytes,
                    onProgress = onProgress
                )
                RangeTransferResult(totalBytes)
            } else if (code in 200..299) {
                // 服务器不支持 Range 或从 0 下载，必须覆盖写入避免重复拼接
                val contentLen = conn.contentLengthLong
                val totalBytes = if (contentLen > 0L) contentLen else knownTotalBytes
                copyStreamToFile(
                    conn = conn,
                    tmpFile = tmpFile,
                    append = false,
                    baseOffset = 0L,
                    totalBytes = totalBytes,
                    onProgress = onProgress
                )
                RangeTransferResult(totalBytes)
            } else if (code == 416) {
                val parsed416Total = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                throw RangeNotSatisfiableException(parsed416Total)
            } else {
                val msg = "下载失败 HTTP $code"
                if (isRetryableHttpCode(code)) {
                    throw RetryableHttpException(code, msg)
                } else {
                    throw NonRetryableHttpException(code, msg)
                }
            }
        }
    }

    private suspend fun copyStreamToFile(
        conn: HttpURLConnection,
        tmpFile: File,
        append: Boolean,
        baseOffset: Long,
        totalBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        conn.inputStream.use { input ->
            FileOutputStream(tmpFile, append).use { output ->
                val buf = ByteArray(16 * 1024)
                var copied = baseOffset
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    output.write(buf, 0, n)
                    copied += n
                    if (totalBytes > 0L) {
                        onProgress((copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.999f))
                    }
                }
                output.flush()
                if (totalBytes > 0L && copied < totalBytes) {
                    throw IOException("流提前中断（$copied / $totalBytes 字节）")
                }
            }
        }
    }

    internal data class ParsedContentRange(val start: Long, val end: Long, val total: Long?)

    internal fun parseContentRange(header: String?): ParsedContentRange? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
            .find(header.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalStr = match.groupValues[3]
        val total = if (totalStr == "*") null else totalStr.toLongOrNull()
        return ParsedContentRange(start, end, total)
    }

    internal fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""bytes\s+(?:\d+-\d+|\*)/(\d+)""", RegexOption.IGNORE_CASE)
            .find(header.trim()) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    private fun hasZipHeader(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < 4L) return@runCatching false
        file.inputStream().use { ins ->
            val magic = ByteArray(2)
            ins.read(magic) == 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
        }
    }.getOrDefault(false)

    private fun isRetryableHttpCode(code: Int): Boolean =
        code == 408 || code == 429 || code in 500..599

    private suspend fun <T> executeWithMetadataRetries(
        maxAttempts: Int,
        block: () -> T
    ): T {
        var attempt = 0
        var lastErr: Throwable? = null
        while (attempt < maxAttempts) {
            coroutineContext.ensureActive()
            attempt++
            try {
                return block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (nr: NonRetryableHttpException) {
                throw nr
            } catch (t: Throwable) {
                lastErr = t
                if (attempt < maxAttempts) {
                    delay(600L * attempt)
                }
            }
        }
        throw (lastErr ?: IOException("请求失败"))
    }

    private fun getInstalledSigningDigests(context: Context): Set<String> = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
        extractSha256Digests(info)
    }.getOrDefault(emptySet())

    private fun getArchiveSigningDigests(context: Context, apkFile: File): Set<String> = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        } ?: return emptySet()
        extractSha256Digests(info)
    }.getOrDefault(emptySet())

    private fun extractSha256Digests(info: PackageInfo): Set<String> {
        val signingInfo = info.signingInfo ?: return emptySet()
        val rawSigs = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return rawSigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun launchApkInstaller(context: Context, apkFile: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private inline fun <T> openConnectionFollowingRedirects(
        urlStr: String,
        accept: String,
        userAgent: String,
        readTimeoutMs: Int,
        extraHeaders: Map<String, String> = emptyMap(),
        block: (HttpURLConnection) -> T
    ): T {
        var currentUrl = urlStr
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", userAgent)
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                conn.disconnect()
                throw t
            }
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error("重定向地址为空")
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return try {
                    block(conn)
                } finally {
                    conn.disconnect()
                }
            }
        }
        error("HTTP 重定向次数过多")
    }

    internal fun compareSemVer(remote: String, local: String): Int {
        val cleanR = remote.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val cleanL = local.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val rMain = cleanR.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val lMain = cleanL.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rMain.size, lMain.size)
        for (i in 0 until maxLen) {
            val r = rMain.getOrElse(i) { 0 }
            val l = lMain.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        val rPre = cleanR.substringAfter('-', "")
        val lPre = cleanL.substringAfter('-', "")
        if (rPre.isEmpty() && lPre.isEmpty()) return 0
        if (rPre.isEmpty()) return 1
        if (lPre.isEmpty()) return -1
        val rSegs = rPre.split('.')
        val lSegs = lPre.split('.')
        for (i in 0 until maxOf(rSegs.size, lSegs.size)) {
            val rs = rSegs.getOrNull(i) ?: return -1
            val ls = lSegs.getOrNull(i) ?: return 1
            val rNum = rs.toIntOrNull()
            val lNum = ls.toIntOrNull()
            val cmp = when {
                rNum != null && lNum != null -> rNum.compareTo(lNum)
                rNum != null -> -1 // SemVer: numeric identifiers have lower precedence than non-numeric
                lNum != null -> 1
                else -> compareAlnumSegments(rs, ls)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun compareAlnumSegments(a: String, b: String): Int {
        val aPrefix = a.takeWhile { !it.isDigit() }
        val bPrefix = b.takeWhile { !it.isDigit() }
        val aNum = a.drop(aPrefix.length).toIntOrNull()
        val bNum = b.drop(bPrefix.length).toIntOrNull()
        if (aPrefix == bPrefix && aNum != null && bNum != null &&
            aPrefix.length + aNum.toString().length == a.length &&
            bPrefix.length + bNum.toString().length == b.length
        ) {
            return aNum.compareTo(bNum)
        }
        return a.compareTo(b)
    }
}

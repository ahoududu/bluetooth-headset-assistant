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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
    val hasNewerVersion: Boolean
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
}

/**
 * GitHub Releases 应用内自动检查更新、APK 下载及安装拉起助手（对标 FramePad 升级机制并适配 Debug/Release 签名包筛选）。
 */
object AppUpdateHelper {

    private const val REPO_LATEST_URL =
        "https://api.github.com/repos/ahoududu/bluetooth-headset-assistant/releases/latest"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun checkLatestRelease(
        currentVersionName: String = BuildConfig.VERSION_NAME,
        preferDebugApk: Boolean = BuildConfig.DEBUG
    ): Result<AppReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val body = openConnectionFollowingRedirects(
                urlStr = REPO_LATEST_URL,
                accept = "application/vnd.github+json",
                userAgent = "BluetoothHeadsetAssistant-Android/$currentVersionName",
                readTimeoutMs = 15_000
            ) { conn ->
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("GitHub API HTTP $code")
                }
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            }

            val dto = json.decodeFromString<GitHubReleaseDto>(body)
            val remoteVer = dto.tagName.trim().removePrefix("v").removePrefix("V")
            val apkAsset = selectBestApkAsset(dto.assets, preferDebugApk = preferDebugApk)
                ?: error("当前 Release 暂未包含可直接安装的已签名 APK")

            AppReleaseInfo(
                tagName = dto.tagName,
                versionName = remoteVer,
                releaseNotes = dto.body,
                apkDownloadUrl = apkAsset.downloadUrl,
                apkName = apkAsset.name,
                apkSizeBytes = apkAsset.size,
                htmlUrl = dto.htmlUrl,
                hasNewerVersion = compareSemVer(remoteVer, currentVersionName) > 0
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

    suspend fun downloadAndInstallApk(
        context: Context,
        downloadUrl: String,
        onProgress: (Float) -> Unit
    ): Result<ApkDownloadOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val updDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updDir, "bha-update.apk")
            val tmpFile = File(updDir, "bha-update.apk.tmp")

            try {
                openConnectionFollowingRedirects(
                    urlStr = downloadUrl,
                    accept = "application/octet-stream",
                    userAgent = "BluetoothHeadsetAssistant-Android/${BuildConfig.VERSION_NAME}",
                    readTimeoutMs = 60_000
                ) { conn ->
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        error("下载失败 HTTP $code")
                    }
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buf = ByteArray(16 * 1024)
                            var copied = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                copied += n
                                if (total > 0L) {
                                    onProgress((copied.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }
                if (tmpFile.length() < 100_000L) {
                    error("安装包大小异常，下载可能未完成")
                }
                if (!tmpFile.renameTo(apkFile)) {
                    tmpFile.copyTo(apkFile, overwrite = true)
                    tmpFile.delete()
                }
            } catch (t: Throwable) {
                tmpFile.delete()
                throw t
            }

            onProgress(1f)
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
            }
            val code = conn.responseCode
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

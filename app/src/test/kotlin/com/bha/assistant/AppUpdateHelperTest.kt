package com.bha.assistant

import com.bha.assistant.util.AppUpdateHelper
import com.bha.assistant.util.GitHubAssetDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}

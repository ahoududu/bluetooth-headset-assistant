package com.bha.assistant

import com.bha.assistant.audio.AbxStatsHelper
import com.bha.assistant.audio.PeqEngine
import com.bha.assistant.bluetooth.BleRssiMonitor
import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.service.SmartScenePolicy
import com.bha.assistant.sync.WebRemoteHtmlBuilder
import com.bha.assistant.util.QrCodeGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AdvancedExtensionsTest {

    @Test
    fun adaptiveLoudness_boostsLowVolumeAndZeroesOutAtHighVolume() {
        val boostSubAt20 = PeqEngine.evaluateAdaptiveLoudnessAt(45.0, volumePercent = 20, intensity = 0.8f)
        val boostMidAt20 = PeqEngine.evaluateAdaptiveLoudnessAt(1000.0, volumePercent = 20, intensity = 0.8f)
        val boostHighAt20 = PeqEngine.evaluateAdaptiveLoudnessAt(12000.0, volumePercent = 20, intensity = 0.8f)
        val boostSubAt85 = PeqEngine.evaluateAdaptiveLoudnessAt(45.0, volumePercent = 85, intensity = 0.8f)

        assertTrue("低音量下 45Hz 应明显抬升: $boostSubAt20", boostSubAt20 > 3.0f)
        assertEquals("1kHz 中频基准不应抬升", 0f, boostMidAt20, 0.001f)
        assertTrue("低音量下 12kHz 空气感应适度抬升: $boostHighAt20", boostHighAt20 > 1.5f)
        assertEquals("85% 高音量应完全归零还原平直", 0f, boostSubAt85, 0.001f)

        val settings = AudioFxSettings(adaptiveLoudnessEnabled = true, adaptiveLoudnessIntensity = 0.8f)
        val (l20, _) = PeqEngine.evaluateCompositeBodeCurve(settings, listOf(45.0, 1000.0, 12000.0), mediaVolumePercent = 20)
        val (l90, _) = PeqEngine.evaluateCompositeBodeCurve(settings, listOf(45.0, 1000.0, 12000.0), mediaVolumePercent = 90)
        assertTrue(l20[0] > l90[0] + 2.5f)
        assertTrue(abs(l90[0]) < 0.01f)
    }

    @Test
    fun smartScenePolicy_detectsNightHoursAndWifiTransitionsAccurately() {
        assertTrue(SmartScenePolicy.isNightHour(23))
        assertTrue(SmartScenePolicy.isNightHour(2))
        assertFalse(SmartScenePolicy.isNightHour(10))
        assertFalse(SmartScenePolicy.isNightHour(22))

        assertEquals(
            SmartScenePolicy.ContextAction.SWITCH_WIFI_HIRES,
            SmartScenePolicy.evaluateWifiTransition(
                wifiSwitchEnabled = true,
                isConnectedBluetooth = true,
                isWifiNow = true,
                lastAppliedWifiState = null
            )
        )
        assertEquals(
            SmartScenePolicy.ContextAction.NONE,
            SmartScenePolicy.evaluateWifiTransition(
                wifiSwitchEnabled = true,
                isConnectedBluetooth = true,
                isWifiNow = true,
                lastAppliedWifiState = true
            )
        )
        assertEquals(
            SmartScenePolicy.ContextAction.SWITCH_OUTDOOR_STABLE,
            SmartScenePolicy.evaluateWifiTransition(
                wifiSwitchEnabled = true,
                isConnectedBluetooth = true,
                isWifiNow = false,
                lastAppliedWifiState = true
            )
        )
    }

    @Test
    fun abxStatsHelper_computesExactBinomialSignificance() {
        val pPerfect10 = AbxStatsHelper.computeOneSidedPValue(10, 10)
        val p9of10 = AbxStatsHelper.computeOneSidedPValue(10, 9)
        val p5of10 = AbxStatsHelper.computeOneSidedPValue(10, 5)

        assertTrue("10/10 显著性 p 值应极小: $pPerfect10", pPerfect10 < 0.002)
        assertTrue("9/10 应显著 < 0.05: $p9of10", p9of10 < 0.02)
        assertTrue("5/10 应接近随机 >= 0.5: $p5of10", p5of10 >= 0.5)
        assertTrue(AbxStatsHelper.formatConclusion(10, 9).contains("显著"))
    }

    @Test
    fun qrCodeGeneratorAndWebRemote_produceValidFinderPatternsAndHtml() {
        val url = "http://192.168.135.160:49188/"
        val matrix = QrCodeGenerator.encodeMatrix(url)
        assertTrue(matrix.size >= 25)
        assertEquals(matrix.size, matrix[0].size)
        // 验证左上角 7x7 Finder Pattern 边角结构
        assertTrue(matrix[0][0])
        assertFalse(matrix[1][1])
        assertTrue(matrix[3][3])

        val html = WebRemoteHtmlBuilder.buildHtml("SM-T510", "1.4.0")
        assertTrue(html.contains("/api/remote/command"))
        assertTrue(html.contains("/api/audiofx/autoeq"))
        assertTrue(html.contains("SM-T510"))
    }

    @Test
    fun bleRssiAndAgslShaderStyles_areConsistent() {
        assertTrue(BleRssiMonitor.classifySignalDbm(-52).contains("极佳"))
        assertTrue(BleRssiMonitor.classifySignalDbm(-86).contains("微弱"))
        assertEquals(VisualizerWidgetType.AGSL_LIQUID_NEBULA, WidgetVisualizerStyle.AGSL_LIQUID_NEBULA.toWidgetType())
        assertEquals(VisualizerWidgetType.AGSL_HOLOGRAPHIC_AURORA, WidgetVisualizerStyle.AGSL_HOLOGRAPHIC_AURORA.toWidgetType())
    }
}

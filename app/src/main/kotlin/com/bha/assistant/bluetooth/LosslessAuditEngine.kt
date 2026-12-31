package com.bha.assistant.bluetooth

import com.bha.assistant.data.model.AudioFxSettings
import com.bha.assistant.data.model.BluetoothAudioSnapshot

enum class AuditItemStatus(val label: String) {
    PASS("正常/达标"),
    WARN("建议优化"),
    INFO("提示")
}

data class LosslessAuditCheckItem(
    val title: String,
    val status: AuditItemStatus,
    val summary: String,
    val suggestion: String
)

data class LosslessAuditReport(
    val scorePercent: Int,
    val headline: String,
    val detectedPlayerName: String?,
    val playerAdvice: String,
    val checks: List<LosslessAuditCheckItem>
)

/**
 * 全链路无损 / SRC 一键体检引擎：
 * 基于 AudioFlinger 音轨、蓝牙生效编解码器、系统 Spatializer 开关、AudioFX 状态与手机音量步进
 * 综合评估当前音频链路是否存在 SRC 重采样或有损瓶颈，并给出对应播放器的无损设置建议。
 */
object LosslessAuditEngine {

    fun audit(
        snapshot: BluetoothAudioSnapshot,
        audioFx: AudioFxSettings
    ): LosslessAuditReport {
        val checks = mutableListOf<LosslessAuditCheckItem>()
        var score = 100

        val activeCodec = snapshot.activeCodec
        val audibleTrack = snapshot.sourceTracks.firstOrNull { it.isPlaying && it.isAudible }
            ?: snapshot.sourceTracks.firstOrNull()
        val outputRateHz = activeCodec?.let { CodecTranslator.sampleRateMaskToHz(it.sampleRate) }

        // 1. SRC 采样率对齐检查
        when {
            !snapshot.hasDumpPermission -> {
                score -= 10
                checks += LosslessAuditCheckItem(
                    title = "音源 vs 蓝牙输出 SRC 匹配",
                    status = AuditItemStatus.WARN,
                    summary = "尚未授予 ADB DUMP 权限，无法读取底层 AudioFlinger 音轨采样率",
                    suggestion = "可通过无线 ADB 执行 pm grant com.bha.assistant android.permission.DUMP 开启全链路 SRC 探测。"
                )
            }
            snapshot.sourceSampleRateHz == null -> {
                checks += LosslessAuditCheckItem(
                    title = "音源 vs 蓝牙输出 SRC 匹配",
                    status = AuditItemStatus.INFO,
                    summary = "当前无正在发声的活跃音轨",
                    suggestion = "请先开始播放音乐后再执行一次体检，即可核对真实音源采样率。"
                )
            }
            outputRateHz != null && snapshot.sourceSampleRateHz == outputRateHz -> {
                checks += LosslessAuditCheckItem(
                    title = "音源 vs 蓝牙输出 SRC 匹配",
                    status = AuditItemStatus.PASS,
                    summary = "源码匹配（${snapshot.sourceSampleRateHz} Hz → ${outputRateHz} Hz），无蓝牙端 SRC 重采样",
                    suggestion = "保持「自适应音源采样率」开启或维持当前匹配采样率即可。"
                )
            }
            outputRateHz != null -> {
                score -= 18
                checks += LosslessAuditCheckItem(
                    title = "音源 vs 蓝牙输出 SRC 匹配",
                    status = AuditItemStatus.WARN,
                    summary = "检测到 SRC 重采样：音源 ${snapshot.sourceSampleRateHz} Hz → 蓝牙输出 ${outputRateHz} Hz",
                    suggestion = "建议开启「自适应音源采样率」或手动将蓝牙采样率对齐到 ${snapshot.sourceSampleRateHz} Hz。"
                )
            }
        }

        // 2. 蓝牙编码传输带宽与规格
        if (activeCodec == null) {
            score -= 20
            checks += LosslessAuditCheckItem(
                title = "蓝牙编码带宽与位深",
                status = AuditItemStatus.WARN,
                summary = "未读取到生效的蓝牙编解码器",
                suggestion = "确认耳机已连接 A2DP 并完成 Android 13/14+ 伴侣设备授权。"
            )
        } else {
            val cname = activeCodec.codecName
            val bits = CodecTranslator.bitsPerSampleName(activeCodec.bitsPerSample)
            val br = activeCodec.bitrateLabel ?: "自动"
            val isHiRes = CodecTranslator.isLdac(cname) ||
                CodecTranslator.isLhdc(cname) ||
                cname.contains("aptX HD", ignoreCase = true) ||
                cname.contains("aptX Adaptive", ignoreCase = true) ||
                cname.contains("aptX Lossless", ignoreCase = true)
            if (isHiRes) {
                checks += LosslessAuditCheckItem(
                    title = "蓝牙编码带宽与位深",
                    status = AuditItemStatus.PASS,
                    summary = "$cname · $bits · $br",
                    suggestion = if (CodecTranslator.isLdac(cname) && br.contains("330")) {
                        "当前处于 LDAC 330kbps 稳连低码率，信号允许时可尝试切换 660/990kbps。"
                    } else {
                        "已运行在高解析高清蓝牙编码通道。"
                    }
                )
            } else {
                score -= 25
                checks += LosslessAuditCheckItem(
                    title = "蓝牙编码带宽与位深",
                    status = AuditItemStatus.WARN,
                    summary = "$cname ($bits · $br) 属于传统有损或语音侧编码",
                    suggestion = "若耳机支持，请在上方切换为 LDAC / LHDC / aptX HD。"
                )
            }
        }

        // 3. 系统空间音频重采样检查
        if (snapshot.spatializerStatus.isEnabled) {
            score -= 12
            checks += LosslessAuditCheckItem(
                title = "系统空间音频（Spatializer）",
                status = AuditItemStatus.WARN,
                summary = "系统空间音频已开启（${snapshot.spatializerStatus.immersiveLevelLabel}），通常会混音为 48 kHz",
                suggestion = "若追求 Hi-Res 源码直出，建议在系统声音设置中关闭空间音频；追剧沉浸场景可保留。"
            )
        } else {
            checks += LosslessAuditCheckItem(
                title = "系统空间音频（Spatializer）",
                status = AuditItemStatus.PASS,
                summary = "系统空间音频未介入，音频不经过额外虚拟化重采样",
                suggestion = "保持关闭有利于高解析立体声还原。"
            )
        }

        // 4. AudioFX / PEQ 数字信号处理状态
        val dspActive = !audioFx.abBypassPreview && (
            audioFx.eqEnabled ||
                audioFx.peqEnabled ||
                audioFx.earCalibration.enabled ||
                audioFx.adaptiveLoudnessEnabled ||
                audioFx.crossfeedEnabled ||
                audioFx.bassBoostEnabled ||
                audioFx.loudnessEnabled
            )
        if (dspActive) {
            checks += LosslessAuditCheckItem(
                title = "AudioFX 数字调音链路",
                status = AuditItemStatus.INFO,
                summary = "当前已挂载 ${snapshot.audioFxEngineName}（调音生效中，非纯比特直通）",
                suggestion = "如希望验证原汁原味无染输出，可在调音台启用「A/B 原声直通」对比。"
            )
        } else {
            checks += LosslessAuditCheckItem(
                title = "AudioFX 数字调音链路",
                status = AuditItemStatus.PASS,
                summary = "AudioFX 未叠加任何增益与均衡器（纯直通状态）",
                suggestion = "无额外 DSP 截断或重量化干扰。"
            )
        }

        // 5. 音量数字衰减检查
        val dev = snapshot.device
        if (dev != null) {
            val isFixedVol = snapshot.avrcpAbsoluteVolumeHint.contains("固定电平")
            if (isFixedVol || dev.mediaVolumePercent >= 85) {
                checks += LosslessAuditCheckItem(
                    title = "手机音量与动态余量",
                    status = AuditItemStatus.PASS,
                    summary = "当前音量 ${dev.mediaVolumePercent}%（${snapshot.avrcpAbsoluteVolumeHint}）",
                    suggestion = "数字动态余量充足。"
                )
            } else {
                score -= 8
                checks += LosslessAuditCheckItem(
                    title = "手机音量与动态余量",
                    status = AuditItemStatus.INFO,
                    summary = "当前手机媒体音量 ${dev.mediaVolumePercent}%（若未生效 AVRCP 绝对音量会损失少量低位动态）",
                    suggestion = "如耳机支持独立音量键且未开启绝对音量，可将手机音量推高至 90%~100% 再用耳机调大小。"
                )
            }
        }

        // 6. 播放器专属建议
        val pkg = audibleTrack?.packageName ?: snapshot.activeForegroundApp
        val playerName = audibleTrack?.appName?.takeIf { it.isNotBlank() }
        val advice = resolvePlayerAdvice(pkg, playerName)

        val finalScore = score.coerceIn(25, 100)
        val headline = when {
            finalScore >= 92 -> "高解析无损链路优良（$finalScore 分）"
            finalScore >= 75 -> "高清可用，存在轻度重采样/调音介入（$finalScore 分）"
            else -> "存在显著编码或 SRC 瓶颈（$finalScore 分）"
        }

        return LosslessAuditReport(
            scorePercent = finalScore,
            headline = headline,
            detectedPlayerName = playerName ?: pkg,
            playerAdvice = advice,
            checks = checks
        )
    }

    internal fun resolvePlayerAdvice(packageName: String?, appName: String?): String {
        val pkg = packageName?.lowercase().orEmpty()
        return when {
            pkg.contains("qqmusic") ->
                "QQ音乐：建议在设置中开启「SQ/Hi-Res/臻品母带」并关闭「音效/环绕声/音量均衡」，避免 App 内置二次混音。"
            pkg.contains("netease.cloudmusic") ->
                "网易云音乐：建议选用「超清母带 / Hi-Res」并关闭「鲸云音效 / 音量平衡」；部分版本开启无缝播放会在 48k 重采样。"
            pkg.contains("apple.android.music") ->
                "Apple Music：建议在「音频质量」内为 Wi-Fi/移动网络开启「无损 / 高解析度无损」，若蓝牙未开启杜比全景声建议关闭「杜比全景声」以免强转 48k。"
            pkg.contains("maxmpz.audioplayer") ->
                "Poweramp：建议在「设置 → 音频 → 输出」启用 Hi-Res 输出或 AAudio，并将采样率跟随文件或设与蓝牙输出一致（禁用 DVC 与内置限幅冲突）。"
            pkg.contains("usbaudioplayerpro") ->
                "UAPP：建议关闭内部软件重采样并让系统音频以匹配蓝牙的目标采样率输出。"
            pkg.contains("kugou") || pkg.contains("kuwo") ->
                "酷狗/酷我音乐：建议关闭内置「蝰蛇音效」以防止动态压缩与强行 44.1/48k 重采样。"
            pkg.contains("spotify") ->
                "Spotify：最高为 320kbps Ogg，建议关闭「Audio Normalization（音量标准化）」避免压低峰值动态。"
            !appName.isNullOrBlank() ->
                "$appName：建议在播放器内关闭内置虚拟音效/音量均衡，选择高解析或 FLAC 无损音源，并与蓝牙输出采样率对齐。"
            else ->
                "通用无损建议：关闭播放器自带虚拟环绕/音量平衡，保持音源与蓝牙输出采样率一致。"
        }
    }
}

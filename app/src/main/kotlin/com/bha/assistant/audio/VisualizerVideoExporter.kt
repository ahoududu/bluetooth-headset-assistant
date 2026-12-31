package com.bha.assistant.audio

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.bha.assistant.data.model.BluetoothAudioSnapshot
import com.bha.assistant.data.model.VisualizerModuleConfig
import com.bha.assistant.data.model.VisualizerWidgetType
import com.bha.assistant.data.model.WidgetVisualizerInstanceConfig
import com.bha.assistant.data.model.WidgetVisualizerStyle
import com.bha.assistant.service.LrcLine
import com.bha.assistant.service.LyricsEngine
import com.bha.assistant.service.NowPlayingState
import com.bha.assistant.widget.WidgetVisualizerRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExportedVisualizerVideo(
    val uri: Uri,
    val displayName: String,
    val durationSec: Int,
    val frameCount: Int,
    val bytesSize: Long
)

/**
 * 纯特效无弹窗高清频谱 MV 短视频导出器（H.264 + MediaMuxer + MediaStore）：
 * - 全程离屏 Canvas -> MediaCodec InputSurface 渲染，不触发 MediaProjection 整机录屏授权弹窗、不录制通知栏；
 * - 自动叠加歌名/歌手与 LRC 动态歌词字幕，直接保存至系统相册 `Movies/BluetoothHeadsetAssistant`。
 */
object VisualizerVideoExporter {

    suspend fun exportMp4Clip(
        context: Context,
        module: VisualizerModuleConfig,
        snapshot: BluetoothAudioSnapshot,
        nowPlaying: NowPlayingState,
        lrcLines: List<LrcLine>,
        useDemoSignal: Boolean,
        durationSec: Int = 8,
        fps: Int = 30,
        widthPx: Int = 1280,
        heightPx: Int = 720,
        onProgress: (Float) -> Unit = {}
    ): Result<ExportedVisualizerVideo> = withContext(Dispatchers.Default) {
        runCatching {
            val safeDuration = durationSec.coerceIn(4, 15)
            val safeFps = fps.coerceIn(24, 60)
            val w = (widthPx / 16 * 16).coerceIn(640, 1280)
            val h = (heightPx / 16 * 16).coerceIn(360, 720)
            val totalFrames = safeDuration * safeFps

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
            val safeNameTag = module.title.replace(Regex("[^a-zA-Z0-9\\u4e00-\\u9fa5_-]"), "_").take(16)
            val displayName = "BHA_${safeNameTag}_$ts.mp4"
            val tempFile = File(context.cacheDir, "bha_export_$ts.mp4")

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, safeFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }

            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            var muxer: MediaMuxer? = null
            var surface: android.view.Surface? = null
            var muxerStarted = false
            var trackIndex = -1

            val smoothBars = FloatArray(48) { 0.04f }
            val caps = FloatArray(48) { 0.05f }
            val specHistory = ArrayDeque<List<Float>>()
            val envHistory = ArrayDeque<Float>()
            val bgPaint = Paint().apply { color = Color.parseColor("#04060A") }
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = h * 0.042f
                isFakeBoldText = true
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#CBD5E1")
                textSize = h * 0.026f
            }
            val lyricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#7DD3FC")
                textSize = h * 0.036f
                isFakeBoldText = true
            }
            val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#94070B12")
            }

            val instCfg = WidgetVisualizerInstanceConfig(
                style = WidgetVisualizerStyle.entries.firstOrNull { it.toWidgetType() == module.type }
                    ?: WidgetVisualizerStyle.SPECTRUM_PEAK,
                palette = module.palette,
                minimalMode = true,
                opacityPercent = 100,
                gainMultiplier = module.gainMultiplier,
                minFreqHz = module.minFreqHz,
                maxFreqHz = module.maxFreqHz,
                barCount = module.barCount.coerceIn(16, 96),
                cornerRadiusDp = module.cornerRadiusDp,
                barGapDp = module.barGapDp,
                glowIntensity = module.glowIntensity,
                showGrid = module.showGrid,
                showPeakHold = module.showPeakHold,
                showNowPlayingOverlay = false
            )

            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = encoder.createInputSurface()
                encoder.start()
                muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                val bufferInfo = MediaCodec.BufferInfo()
                val fixedBufferInfo = MediaCodec.BufferInfo()
                val frameDurationUs = 1_000_000L / safeFps
                var emittedVideoFrames = 0L
                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) encoder.signalEndOfInputStream()
                    while (true) {
                        val outIdx = encoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                                if (!endOfStream) break
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                check(!muxerStarted)
                                trackIndex = muxer.addTrack(encoder.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outIdx >= 0 -> {
                                val outBuf = encoder.getOutputBuffer(outIdx)
                                if (outBuf != null && bufferInfo.size > 0 &&
                                    (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted
                                ) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    fixedBufferInfo.set(
                                        bufferInfo.offset,
                                        bufferInfo.size,
                                        emittedVideoFrames * frameDurationUs,
                                        bufferInfo.flags
                                    )
                                    muxer.writeSampleData(trackIndex, outBuf, fixedBufferInfo)
                                    emittedVideoFrames++
                                }
                                encoder.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                            }
                        }
                    }
                }

                var demoPhase = 0f
                val baseMediaPosMs = nowPlaying.estimatedPositionMs()
                val renderW = (w * 0.55f).toInt().coerceIn(480, 640)
                val renderH = (renderW * h / w).coerceIn(270, 380)

                for (frameIdx in 0 until totalFrames) {
                    val liveHw = if (useDemoSignal) null else {
                        SharedVisualizerHub.readFrame(context, "video_export", maxAgeMs = 40L)
                            ?.takeUnless { it.isSilent }
                    }
                    val frame = liveHw ?: run {
                        demoPhase += (1.15f / safeFps)
                        AudioSpectrumMonitor.generateDemoFrame(demoPhase, waveformCount = 96)
                    }

                    val bars48 = AudioSpectrumMonitor.resampleBars(frame.fftBars128, 48)
                    for (i in 0 until 48) {
                        val t = bars48[i]
                        val a = if (t > smoothBars[i]) 0.42f else 0.16f
                        smoothBars[i] = smoothBars[i] * (1f - a) + t * a
                        caps[i] = maxOf(smoothBars[i], (caps[i] - 0.008f).coerceAtLeast(0f))
                    }
                    val barList = smoothBars.toList()
                    specHistory.addLast(barList)
                    if (specHistory.size > 120) specHistory.removeFirst()
                    envHistory.addLast(frame.peakLevel)
                    if (envHistory.size > 90) envHistory.removeFirst()

                    val bmp = WidgetVisualizerRenderer.render(
                        type = module.type,
                        palette = module.palette,
                        bars24 = barList,
                        peakCaps24 = caps.toList(),
                        waveform = frame.waveform,
                        spectrogramHistory = specHistory.toList(),
                        envelopeHistory = envHistory.toList(),
                        rmsLevel = frame.rmsLevel,
                        peakLevel = frame.peakLevel,
                        peakDbfs = frame.peakDbfs,
                        snapshot = snapshot,
                        isLive = true,
                        widthPx = renderW,
                        heightPx = renderH,
                        bgOpacityPercent = 100,
                        instanceConfig = instCfg,
                        nowPlaying = nowPlaying
                    )

                    val canvas = surface.lockCanvas(null)
                    try {
                        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
                        canvas.drawBitmap(bmp, null, Rect(0, 0, w, h), null)

                        // 叠加精致歌名 + LRC 歌词水印角标
                        if (nowPlaying.isActive && nowPlaying.title.isNotBlank()) {
                            val pad = w * 0.03f
                            val cardW = w * 0.48f
                            val cardH = h * 0.15f
                            val topY = h - pad - cardH
                            canvas.drawRoundRect(pad, topY, pad + cardW, topY + cardH, 18f, 18f, chipPaint)
                            canvas.drawText(nowPlaying.title.take(26), pad + 18f, topY + cardH * 0.44f, titlePaint)
                            val sub = listOfNotNull(
                                nowPlaying.artist.takeIf { it.isNotBlank() },
                                snapshot.activeCodec?.codecName
                            ).joinToString(" · ")
                            canvas.drawText(sub.take(36), pad + 18f, topY + cardH * 0.80f, subPaint)

                            val curMediaMs = baseMediaPosMs + (frameIdx * 1000L / safeFps)
                            val activeLrcIdx = LyricsEngine.findActiveLineIndex(lrcLines, curMediaMs)
                            val lyricStr = lrcLines.getOrNull(activeLrcIdx)?.text
                            if (!lyricStr.isNullOrBlank()) {
                                val lyW = lyricPaint.measureText(lyricStr)
                                val lx = ((w - lyW) * 0.5f).coerceAtLeast(pad)
                                val ly = h * 0.11f
                                canvas.drawRoundRect(lx - 18f, ly - h * 0.042f, lx + lyW + 18f, ly + 14f, 14f, 14f, chipPaint)
                                canvas.drawText(lyricStr, lx, ly, lyricPaint)
                            }
                        }
                    } finally {
                        surface.unlockCanvasAndPost(canvas)
                        bmp.recycle()
                    }

                    drainEncoder(false)
                    onProgress((frameIdx + 1).toFloat() / totalFrames.toFloat())
                    if (liveHw != null) {
                        kotlinx.coroutines.delay(frameDurationUs / 1000L)
                    }
                }
                drainEncoder(true)
            } finally {
                SharedVisualizerHub.release("video_export")
                runCatching { encoder.stop() }
                runCatching { encoder.release() }
                runCatching { if (muxerStarted) muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { surface?.release() }
            }

            try {
                // 写入系统 MediaStore (Movies/BluetoothHeadsetAssistant)
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/BluetoothHeadsetAssistant")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建相册视频文件")
                val bytesWritten = resolver.openOutputStream(uri)?.use { out ->
                    tempFile.inputStream().use { inp -> inp.copyTo(out) }
                } ?: 0L
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)

                ExportedVisualizerVideo(
                    uri = uri,
                    displayName = displayName,
                    durationSec = safeDuration,
                    frameCount = totalFrames,
                    bytesSize = bytesWritten
                )
            } finally {
                runCatching { if (tempFile.exists()) tempFile.delete() }
            }
        }
    }
}

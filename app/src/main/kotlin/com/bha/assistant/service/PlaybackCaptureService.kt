package com.bha.assistant.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.bha.assistant.MainActivity
import com.bha.assistant.R
import com.bha.assistant.audio.AudioSpectrumMonitor
import com.bha.assistant.audio.PlaybackCaptureEngine
import com.bha.assistant.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 专用于 AudioPlaybackCapture（内录播放音轨 + 真立体声频谱）的 mediaProjection 前台服务。
 * 与 CodecAutoSwitchService 解耦，确保 Android 14+/15+/16 (targetSdk = 36) 下仅在用户完成屏幕捕获授权后才启动。
 */
class PlaybackCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var captureJob: Job? = null
    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var audioRecord: AudioRecord? = null
    private val tearingDown = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            teardownAndStop(errorMessage = null)
            return START_NOT_STICKY
        }

        if (!PermissionHelper.hasRecordAudioPermission(this)) {
            PlaybackCaptureEngine.markError("缺少录音权限（RECORD_AUDIO），无法启动内录频谱")
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val requestedFft = normalizeFftSize(intent?.getIntExtra(EXTRA_FFT_SIZE, 2048) ?: 2048)

        if (resultCode == Int.MIN_VALUE || data == null) {
            PlaybackCaptureEngine.markError("内录授权结果无效，请重新授权")
            stopSelf()
            return START_NOT_STICKY
        }

        // 先停止旧会话，避免重复占用 MediaProjection / AudioRecord
        releaseCaptureResources()
        PlaybackCaptureEngine.markStarting(requestedFft)

        try {
            ensureNotificationChannel()
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } catch (t: Throwable) {
            teardownAndStop("无法启动内录前台服务：${t.localizedMessage ?: t.javaClass.simpleName}")
            return START_NOT_STICKY
        }

        val mgr = getSystemService(MediaProjectionManager::class.java)
        if (mgr == null) {
            teardownAndStop("系统不支持 MediaProjection 内录服务")
            return START_NOT_STICKY
        }

        val projection = try {
            mgr.getMediaProjection(resultCode, data)
        } catch (t: Throwable) {
            teardownAndStop("获取内录授权会话失败：${t.localizedMessage ?: t.javaClass.simpleName}")
            return START_NOT_STICKY
        }

        if (projection == null) {
            teardownAndStop("系统未返回有效的 MediaProjection 会话")
            return START_NOT_STICKY
        }

        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                teardownAndStop(errorMessage = null)
            }
        }
        projectionCallback = cb
        mediaProjection = projection
        try {
            projection.registerCallback(cb, Handler(Looper.getMainLooper()))
        } catch (t: Throwable) {
            teardownAndStop("注册内录状态回调失败：${t.localizedMessage ?: t.javaClass.simpleName}")
            return START_NOT_STICKY
        }

        startAudioCaptureLoop(projection, requestedFft)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCaptureLoop(projection: MediaProjection, fftSize: Int) {
        val playbackConfig = try {
            AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
        } catch (t: Throwable) {
            teardownAndStop("构建内录音频规则失败：${t.localizedMessage ?: t.javaClass.simpleName}")
            return
        }

        val (record, sampleRateHz) = createStereoAudioRecord(playbackConfig) ?: run {
            teardownAndStop("创建 AudioPlaybackCapture 录音器失败，请确认设备支持内录")
            return
        }
        tearingDown.set(false)
        audioRecord = record

        try {
            record.startRecording()
        } catch (t: Throwable) {
            runCatching { record.release() }
            audioRecord = null
            teardownAndStop("启动内录音频流失败：${t.localizedMessage ?: t.javaClass.simpleName}")
            return
        }

        PlaybackCaptureEngine.markActive(sampleRateHz = sampleRateHz, fftSize = fftSize, isStereo = true)

        captureJob = serviceScope.launch {
            val chunkFrames = 512
            val readBuf = ShortArray(chunkFrames * 2)
            val ringInterleaved = ShortArray(fftSize * 2)
            val ordered = ShortArray(fftSize * 2)
            var writeFrame = 0
            var lastPublishMs = 0L

            try {
                while (isActive && !tearingDown.get()) {
                    val readShorts = record.read(readBuf, 0, readBuf.size, AudioRecord.READ_BLOCKING)
                    if (!isActive || tearingDown.get()) break
                    if (readShorts < 0) {
                        if (readShorts == AudioRecord.ERROR_INVALID_OPERATION ||
                            readShorts == AudioRecord.ERROR_DEAD_OBJECT
                        ) {
                            teardownAndStop("内录音频流已中断（错误码 $readShorts）")
                            break
                        }
                        delay(16L)
                        continue
                    }
                    val framesRead = readShorts / 2
                    if (framesRead <= 0) {
                        delay(8L)
                        continue
                    }

                    // 写入环形立体声缓冲（保持最新 fftSize 帧连续不丢相位）
                    var i = 0
                    while (i < framesRead) {
                        val copyFrames = minOf(framesRead - i, fftSize - writeFrame)
                        System.arraycopy(
                            readBuf,
                            i * 2,
                            ringInterleaved,
                            writeFrame * 2,
                            copyFrames * 2
                        )
                        writeFrame = (writeFrame + copyFrames) % fftSize
                        i += copyFrames
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastPublishMs >= 10L) {
                        lastPublishMs = now
                        val tailFrames = fftSize - writeFrame
                        System.arraycopy(ringInterleaved, writeFrame * 2, ordered, 0, tailFrames * 2)
                        if (writeFrame > 0) {
                            System.arraycopy(ringInterleaved, 0, ordered, tailFrames * 2, writeFrame * 2)
                        }
                        val frame = AudioSpectrumMonitor.buildFrameFromStereoPcm(
                            interleavedStereo = ordered,
                            frameCount = fftSize,
                            fftSize = fftSize,
                            sampleRateHz = sampleRateHz
                        )
                        PlaybackCaptureEngine.publishFrame(frame)
                    }
                }
            } catch (_: Throwable) {
                if (isActive && !tearingDown.get()) {
                    teardownAndStop("内录读取异常，已停止")
                }
            } finally {
                runCatching {
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record.stop()
                    }
                }
                runCatching { record.release() }
                if (audioRecord === record) {
                    audioRecord = null
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createStereoAudioRecord(
        playbackConfig: AudioPlaybackCaptureConfiguration
    ): Pair<AudioRecord, Int>? {
        val candidateRates = intArrayOf(48_000, 44_100)
        for (rate in candidateRates) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) continue
            val bufferSizeBytes = maxOf(minBuf * 2, 8192)
            val record = runCatching {
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
                AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSizeBytes)
                    .setAudioPlaybackCaptureConfig(playbackConfig)
                    .build()
            }.getOrNull() ?: continue

            if (record.state == AudioRecord.STATE_INITIALIZED) {
                return record to rate
            }
            runCatching { record.release() }
        }
        return null
    }

    private fun normalizeFftSize(requested: Int): Int = when (requested) {
        1024 -> 1024
        4096 -> 4096
        else -> 2048
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "内录频谱采集",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "使用 AudioPlaybackCapture 获取播放音频实时立体声频谱"
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            201,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            202,
            Intent(this, PlaybackCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("内录频谱采集中（真立体声）")
            .setContentText("正在镜像媒体音频用于频谱展示，可兼容外放空间音效")
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止内录", stopIntent).build())
            .build()
    }

    private fun releaseCaptureResources() {
        tearingDown.set(true)
        val runningJob = captureJob
        captureJob = null
        runningJob?.cancel()

        val record = audioRecord
        audioRecord = null
        if (record != null) {
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            }
            if (runningJob == null || runningJob.isCompleted) {
                runCatching { record.release() }
            }
        }

        val proj = mediaProjection
        val cb = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (proj != null) {
            if (cb != null) {
                runCatching { proj.unregisterCallback(cb) }
            }
            runCatching { proj.stop() }
        }
    }

    private fun teardownAndStop(errorMessage: String?) {
        val wasAlreadyTearing = tearingDown.getAndSet(true)
        releaseCaptureResources()
        if (!wasAlreadyTearing || errorMessage == null) {
            if (errorMessage != null) {
                PlaybackCaptureEngine.markError(errorMessage)
            } else {
                PlaybackCaptureEngine.markIdle()
            }
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        releaseCaptureResources()
        if (PlaybackCaptureEngine.state.value.status != com.bha.assistant.audio.PlaybackCaptureStatus.ERROR) {
            PlaybackCaptureEngine.markIdle()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "playback_capture_spectrum"
        private const val NOTIFICATION_ID = 1008
        private const val ACTION_STOP = "com.bha.assistant.ACTION_STOP_PLAYBACK_CAPTURE"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_FFT_SIZE = "extra_fft_size"

        fun start(context: Context, resultCode: Int, data: Intent, fftSize: Int = 2048) {
            val intent = Intent(context, PlaybackCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_FFT_SIZE, fftSize)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PlaybackCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                PlaybackCaptureEngine.markIdle()
            }
        }
    }
}

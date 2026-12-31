package com.bha.assistant.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 从专辑封面提取的 7 色可视化主题调色板（RGB Int 值，兼容 Compose Color 与 Canvas ARGB）。
 */
data class AlbumColorPalette(
    val backgroundArgb: Int,
    val gridArgb: Int,
    val lowArgb: Int,
    val midArgb: Int,
    val highArgb: Int,
    val peakCapArgb: Int,
    val traceArgb: Int
)

data class NowPlayingState(
    val hasListenerPermission: Boolean = false,
    val isActive: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val appName: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val positionUpdatedElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val artwork: Bitmap? = null,
    val albumPalette: AlbumColorPalette? = null,
    val updatedAtMs: Long = 0L
) {
    fun estimatedPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!isPlaying || positionUpdatedElapsedMs <= 0L) {
            return positionMs.coerceAtLeast(0L)
        }
        val delta = ((nowElapsedMs - positionUpdatedElapsedMs).coerceAtLeast(0L) * playbackSpeed).toLong()
        val est = positionMs + delta
        return if (durationMs > 0L) est.coerceIn(0L, durationMs) else est.coerceAtLeast(0L)
    }

    fun progressFraction(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Float {
        if (durationMs <= 0L) return 0f
        return (estimatedPositionMs(nowElapsedMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}

object MediaSessionRepository {

    private val _state = MutableStateFlow(NowPlayingState())
    val state: StateFlow<NowPlayingState> = _state.asStateFlow()

    private val extractScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun isListenerEnabled(context: Context): Boolean = runCatching {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }.getOrDefault(false)

    fun openListenerSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    internal fun refreshPermissionFlag(context: Context) {
        val enabled = isListenerEnabled(context)
        val cur = _state.value
        if (cur.hasListenerPermission != enabled) {
            _state.value = if (!enabled) {
                NowPlayingState(hasListenerPermission = false)
            } else {
                cur.copy(hasListenerPermission = true)
            }
        }
    }

    internal fun updateFromController(
        context: Context,
        controller: MediaController?,
        listenerGranted: Boolean
    ) {
        if (!listenerGranted || controller == null) {
            _state.value = NowPlayingState(
                hasListenerPermission = listenerGranted,
                updatedAtMs = System.currentTimeMillis()
            )
            return
        }

        val metadata = controller.metadata
        val pb = controller.playbackState
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val artist = (metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: "").trim()
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val pkg = controller.packageName.orEmpty()
        val appName = resolveAppLabel(context, pkg)

        val pbState = pb?.state ?: PlaybackState.STATE_NONE
        val isPlaying = pbState == PlaybackState.STATE_PLAYING || pbState == PlaybackState.STATE_BUFFERING
        val posMs = pb?.position?.coerceAtLeast(0L) ?: 0L
        val speed = pb?.playbackSpeed?.takeIf { it > 0.05f } ?: 1f
        val art = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val prev = _state.value
        val sameTrack = prev.title == title && prev.artist == artist && prev.packageName == pkg
        val reusePalette = if (sameTrack && art == null) prev.albumPalette else null
        val safeThumb = art?.let { downscaleForUi(it) } ?: if (sameTrack) prev.artwork else null

        _state.value = NowPlayingState(
            hasListenerPermission = true,
            isActive = title.isNotBlank() || isPlaying,
            title = title.ifBlank { if (isPlaying) "正在播放媒体" else "" },
            artist = artist,
            album = album,
            packageName = pkg,
            appName = appName,
            isPlaying = isPlaying,
            positionMs = posMs,
            durationMs = durationMs,
            positionUpdatedElapsedMs = SystemClock.elapsedRealtime(),
            playbackSpeed = speed,
            artwork = safeThumb,
            albumPalette = reusePalette ?: prev.albumPalette,
            updatedAtMs = System.currentTimeMillis()
        )

        if (art != null) {
            extractScope.launch {
                val extracted = extractAlbumPaletteFromBitmap(art)
                val latest = _state.value
                if (latest.title == title.ifBlank { if (isPlaying) "正在播放媒体" else "" } &&
                    latest.packageName == pkg
                ) {
                    _state.value = latest.copy(albumPalette = extracted)
                }
            }
        }
    }

    private fun downscaleForUi(bmp: Bitmap): Bitmap = runCatching {
        val maxSide = max(bmp.width, bmp.height).coerceAtLeast(1)
        if (maxSide <= 160) return bmp
        val scale = 160f / maxSide
        Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }.getOrDefault(bmp)

    private fun resolveAppLabel(context: Context, pkg: String): String {
        if (pkg.isBlank()) return ""
        return runCatching {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, android.content.pm.PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        }.getOrDefault(pkg)
    }

    private fun extractAlbumPaletteFromBitmap(bmp: Bitmap): AlbumColorPalette {
        val sampleW = 24
        val sampleH = 24
        val scaled = Bitmap.createScaledBitmap(bmp, sampleW, sampleH, true)
        val pixels = IntArray(sampleW * sampleH)
        scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
        if (scaled !== bmp) scaled.recycle()
        return extractAlbumColorPalette(pixels)
    }

    /**
     * 纯 Kotlin 专辑封面主色提取器：按 15-bit RGB 量化分桶，并优先挑选高饱和度、适中亮度的视觉焦点色。
     */
    internal fun extractAlbumColorPalette(pixels: IntArray): AlbumColorPalette {
        val fallback = AlbumColorPalette(
            backgroundArgb = 0xFF0A111D.toInt(),
            gridArgb = 0xFF1D2C45.toInt(),
            lowArgb = 0xFF38BDF8.toInt(),
            midArgb = 0xFFE879F9.toInt(),
            highArgb = 0xFFFDE047.toInt(),
            peakCapArgb = 0xFFF8FAFC.toInt(),
            traceArgb = 0xFF67E8F9.toInt()
        )
        if (pixels.isEmpty()) return fallback

        val buckets = HashMap<Int, IntArray>(64)
        for (argb in pixels) {
            val a = (argb ushr 24) and 0xFF
            if (a < 128) continue
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            val entry = buckets.getOrPut(key) { IntArray(4) }
            entry[0] += r
            entry[1] += g
            entry[2] += b
            entry[3] += 1
        }
        if (buckets.isEmpty()) return fallback

        data class Swatch(val argb: Int, val hue: Float, val sat: Float, val valB: Float, val score: Float)
        val hsv = FloatArray(3)
        val swatches = buckets.values.map { sum ->
            val cnt = sum[3].coerceAtLeast(1)
            val r = (sum[0] / cnt).coerceIn(0, 255)
            val g = (sum[1] / cnt).coerceIn(0, 255)
            val b = (sum[2] / cnt).coerceIn(0, 255)
            val c = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            rgbToHsvPure(r, g, b, hsv)
            val sat = hsv[1]
            val valB = hsv[2]
            val lumaWeight = 1f - abs(valB - 0.62f)
            val score = cnt * (0.30f + sat * 2.4f) * lumaWeight.coerceIn(0.25f, 1f)
            Swatch(c, hsv[0], sat, valB, score)
        }.sortedByDescending { it.score }

        val primary = swatches.firstOrNull { it.sat >= 0.25f && it.valB >= 0.22f } ?: swatches.first()
        val secondary = swatches.firstOrNull { sw ->
            hueDistanceDeg(sw.hue, primary.hue) >= 28f && sw.sat >= 0.20f && sw.valB >= 0.22f
        } ?: swatches.getOrNull(1) ?: primary
        val tertiary = swatches.firstOrNull { sw ->
            hueDistanceDeg(sw.hue, primary.hue) >= 48f &&
                hueDistanceDeg(sw.hue, secondary.hue) >= 28f &&
                sw.valB >= 0.30f
        } ?: shiftLuminance(secondary.argb, 1.28f)

        val low = boostVisibility(primary.argb, minV = 0.56f)
        val mid = boostVisibility(secondary.argb, minV = 0.68f)
        val high = boostVisibility(tertiary.let { if (it is Swatch) it.argb else it as Int }, minV = 0.78f)
        val bg = darkenColor(low, 0.14f)
        val grid = darkenColor(mid, 0.28f)
        val peak = blendRgb(high, Color.WHITE, 0.62f)
        val trace = blendRgb(mid, Color.WHITE, 0.28f)

        return AlbumColorPalette(
            backgroundArgb = bg,
            gridArgb = grid,
            lowArgb = low,
            midArgb = mid,
            highArgb = high,
            peakCapArgb = peak,
            traceArgb = trace
        )
    }

    private fun hueDistanceDeg(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return min(d, 360f - d)
    }

    private fun rgbToHsvPure(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val cMax = max(rf, max(gf, bf))
        val cMin = min(rf, min(gf, bf))
        val delta = cMax - cMin
        val h = when {
            delta < 1e-5f -> 0f
            cMax == rf -> 60f * (((gf - bf) / delta) % 6f)
            cMax == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val s = if (cMax <= 1e-5f) 0f else delta / cMax
        out[0] = h
        out[1] = s
        out[2] = cMax
    }

    private fun boostVisibility(argb: Int, minV: Float): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val maxCh = max(r, max(g, b)).coerceAtLeast(1)
        val curV = maxCh / 255f
        if (curV >= minV) return argb
        val scale = (minV / curV).coerceAtMost(2.8f)
        val nr = (r * scale).toInt().coerceIn(0, 255)
        val ng = (g * scale).toInt().coerceIn(0, 255)
        val nb = (b * scale).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    private fun shiftLuminance(argb: Int, factor: Float): Int {
        val nr = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val ng = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val nb = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    private fun darkenColor(argb: Int, factor: Float): Int {
        val nr = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(8, 60)
        val ng = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(10, 64)
        val nb = ((argb and 0xFF) * factor).toInt().coerceIn(14, 72)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    private fun blendRgb(a: Int, b: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val ar = (a ushr 16) and 0xFF
        val ag = (a ushr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b ushr 16) and 0xFF
        val bg = (b ushr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }
}

/**
 * 可选通知监听服务：当用户手动授予「通知使用权」后，读取当前活跃 MediaSession 的歌名、歌手、进度与专辑封面。
 */
class MediaSessionMonitorService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var currentController: MediaController? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            MediaSessionRepository.updateFromController(
                applicationContext,
                currentController,
                listenerGranted = true
            )
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            MediaSessionRepository.updateFromController(
                applicationContext,
                currentController,
                listenerGranted = true
            )
        }

        override fun onSessionDestroyed() {
            refreshActiveController()
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindBestController(controllers.orEmpty())
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        runCatching {
            sessionManager = getSystemService(MediaSessionManager::class.java)
            val comp = ComponentName(this, MediaSessionMonitorService::class.java)
            sessionManager?.addOnActiveSessionsChangedListener(sessionsListener, comp)
            refreshActiveController()
        }
    }

    override fun onListenerDisconnected() {
        runCatching {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
            currentController?.unregisterCallback(controllerCallback)
        }
        currentController = null
        MediaSessionRepository.refreshPermissionFlag(applicationContext)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        runCatching {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
            currentController?.unregisterCallback(controllerCallback)
        }
        currentController = null
        super.onDestroy()
    }

    private fun refreshActiveController() {
        val comp = ComponentName(this, MediaSessionMonitorService::class.java)
        val list = runCatching { sessionManager?.getActiveSessions(comp).orEmpty() }.getOrDefault(emptyList())
        bindBestController(list)
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val best = controllers.firstOrNull { ctrl ->
            val st = ctrl.playbackState?.state
            st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        } ?: controllers.firstOrNull { ctrl ->
            ctrl.metadata != null
        } ?: controllers.firstOrNull()

        if (currentController?.sessionToken != best?.sessionToken) {
            runCatching { currentController?.unregisterCallback(controllerCallback) }
            currentController = best
            runCatching { best?.registerCallback(controllerCallback) }
        }
        MediaSessionRepository.updateFromController(
            applicationContext,
            best,
            listenerGranted = true
        )
    }
}

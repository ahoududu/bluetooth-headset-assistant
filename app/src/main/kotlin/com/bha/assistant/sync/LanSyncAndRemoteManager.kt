package com.bha.assistant.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.bha.assistant.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

@Serializable
data class LanPeerInfo(
    val id: String = "",
    val deviceName: String = "",
    val host: String = "",
    val port: Int = 0,
    val appVersion: String = "",
    val codecSummary: String = "",
    val activeEffectTitle: String = "",
    val isFullscreen: Boolean = false,
    val isSoloFullscreen: Boolean = false,
    val screensaverClockEnabled: Boolean = false,
    val demoPreview: Boolean = false
)

@Serializable
data class LanRemoteCommand(
    val action: String,
    val arg: String = ""
)

@Serializable
data class LanCommandResult(
    val ok: Boolean = true,
    val message: String = "",
    val peer: LanPeerInfo? = null
)

/**
 * 多设备局域网互传同步与手机遥控平板/盒子频谱服务：
 * - 基于内置 ServerSocket HTTP/1.1 微服务 + Android NsdManager (`_bha-remote._tcp.`) 实现局域网零配置发现；
 * - 支持全量配置一键推送/拉取，以及远程切换特效、配色、全屏独奏、时钟屏保、演示信号与蓝牙编码预设。
 */
class LanSyncAndRemoteManager(
    private val context: Context,
    private val statusProvider: () -> LanPeerInfo,
    private val exportFullConfig: suspend () -> String,
    private val importFullConfig: suspend (String) -> Result<String>,
    private val onRemoteAutoEq: suspend (String) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    private val exportPresetShare: suspend () -> String = { "" },
    private val onRemotePresetShare: suspend (String) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    private val onRemoteCommand: suspend (LanRemoteCommand) -> LanCommandResult
) {
    companion object {
        const val SERVICE_TYPE = "_bha-remote._tcp."
        const val PREFERRED_PORT = 49188

        const val CMD_NEXT_EFFECT = "NEXT_EFFECT"
        const val CMD_PREV_EFFECT = "PREV_EFFECT"
        const val CMD_CYCLE_PALETTE = "CYCLE_PALETTE"
        const val CMD_TOGGLE_FULLSCREEN = "TOGGLE_FULLSCREEN"
        const val CMD_TOGGLE_SOLO = "TOGGLE_SOLO"
        const val CMD_TOGGLE_CLOCK = "TOGGLE_CLOCK"
        const val CMD_TOGGLE_NOW_PLAYING = "TOGGLE_NOW_PLAYING"
        const val CMD_TOGGLE_MINIMAL = "TOGGLE_MINIMAL"
        const val CMD_TOGGLE_DEMO = "TOGGLE_DEMO"
        const val CMD_CODEC_HIRES = "CODEC_HIRES"
        const val CMD_CODEC_LOW_LATENCY = "CODEC_LOW_LATENCY"
        const val CMD_CODEC_SAFE_48K = "CODEC_SAFE_48K"
        const val CMD_TOGGLE_EQ = "TOGGLE_EQ"
        const val CMD_TOGGLE_AB = "TOGGLE_AB"
        const val CMD_VOL_UP = "VOL_UP"
        const val CMD_VOL_DOWN = "VOL_DOWN"
        const val CMD_MEDIA_PREV = "MEDIA_PREV"
        const val CMD_MEDIA_PLAY_PAUSE = "MEDIA_PLAY_PAUSE"
        const val CMD_MEDIA_NEXT = "MEDIA_NEXT"
        const val CMD_TOGGLE_CAROUSEL = "TOGGLE_CAROUSEL"
        const val CMD_APPLY_PRESET = "APPLY_PRESET"

        internal fun resolveLocalLanIp(): String {
            return runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching "127.0.0.1"
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (!addr.isLoopbackAddress && addr is Inet4Address && addr.isSiteLocalAddress) {
                            return@runCatching addr.hostAddress ?: "127.0.0.1"
                        }
                    }
                }
                "127.0.0.1"
            }.getOrDefault("127.0.0.1")
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? = context.getSystemService(NsdManager::class.java)

    private var serverSocket: ServerSocket? = null
    private var serverThread: Thread? = null
    private var regListener: NsdManager.RegistrationListener? = null
    private var discListener: NsdManager.DiscoveryListener? = null
    private var registeredServiceName: String? = null
    private val discoveredMap = ConcurrentHashMap<String, LanPeerInfo>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var isResolvingNsd = false

    private val _isServerRunning = MutableStateFlow(false)
    val isServerRunning: StateFlow<Boolean> = _isServerRunning.asStateFlow()

    private val _localEndpoint = MutableStateFlow<String?>(null)
    val localEndpoint: StateFlow<String?> = _localEndpoint.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<List<LanPeerInfo>>(emptyList())
    val discoveredPeers: StateFlow<List<LanPeerInfo>> = _discoveredPeers.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _syncEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val syncEvents: SharedFlow<String> = _syncEvents.asSharedFlow()

    @Synchronized
    fun startServer() {
        if (serverSocket != null && serverSocket?.isClosed == false) return
        val sock = runCatching { ServerSocket(PREFERRED_PORT) }.getOrNull()
            ?: runCatching { ServerSocket(0) }.getOrNull()
            ?: return
        serverSocket = sock
        val port = sock.localPort
        val localIp = resolveLocalLanIp()
        _isServerRunning.value = true
        _localEndpoint.value = "$localIp:$port"

        serverThread = thread(isDaemon = true, name = "bha-lan-http") {
            while (!sock.isClosed) {
                val client = try {
                    sock.accept()
                } catch (_: Throwable) {
                    break
                }
                scope.launch {
                    handleClient(client)
                }
            }
        }
        registerNsdService(port)
    }

    @Synchronized
    fun stopServer() {
        unregisterNsdService()
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverThread = null
        _isServerRunning.value = false
        _localEndpoint.value = null
    }

    fun startDiscovery() {
        val mgr = nsdManager ?: return
        stopDiscovery()
        discoveredMap.clear()
        _discoveredPeers.value = emptyList()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _isDiscovering.value = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("bha-remote")) return
                if (registeredServiceName != null && service.serviceName == registeredServiceName) return
                resolvePeerService(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                discoveredMap.remove(service.serviceName)
                _discoveredPeers.value = discoveredMap.values.toList()
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isDiscovering.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isDiscovering.value = false
                runCatching { mgr.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isDiscovering.value = false
            }
        }
        discListener = listener
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopDiscovery() {
        val mgr = nsdManager ?: return
        val listener = discListener ?: return
        discListener = null
        _isDiscovering.value = false
        runCatching { mgr.stopServiceDiscovery(listener) }
    }

    private fun registerNsdService(port: Int) {
        val mgr = nsdManager ?: return
        unregisterNsdService()
        val modelTag = Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "").take(12).ifBlank { "Device" }
        val info = NsdServiceInfo().apply {
            serviceName = "BHA-$modelTag-$port"
            serviceType = SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdInfo: NsdServiceInfo) {
                registeredServiceName = nsdInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {
                registeredServiceName = null
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        regListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun unregisterNsdService() {
        val mgr = nsdManager ?: return
        val listener = regListener ?: return
        regListener = null
        runCatching { mgr.unregisterService(listener) }
    }

    private fun resolvePeerService(service: NsdServiceInfo) {
        synchronized(resolveQueue) {
            resolveQueue.addLast(service)
            if (!isResolvingNsd) {
                drainNextResolveLocked()
            }
        }
    }

    private fun drainNextResolveLocked() {
        val mgr = nsdManager ?: run {
            resolveQueue.clear()
            isResolvingNsd = false
            return
        }
        val next = resolveQueue.removeFirstOrNull() ?: run {
            isResolvingNsd = false
            return
        }
        isResolvingNsd = true
        @Suppress("DEPRECATION")
        val ok = runCatching {
            mgr.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(resolveQueue) { drainNextResolveLocked() }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    val host = serviceInfo.host?.hostAddress
                    val port = serviceInfo.port
                    synchronized(resolveQueue) { drainNextResolveLocked() }
                    if (host.isNullOrBlank() || port <= 0) return
                    scope.launch {
                        val queried = queryPeerInfo(host, port).getOrNull()
                        val peer = queried?.copy(host = host, port = port) ?: LanPeerInfo(
                            id = "$host:$port",
                            deviceName = serviceInfo.serviceName,
                            host = host,
                            port = port,
                            appVersion = BuildConfig.VERSION_NAME
                        )
                        discoveredMap[serviceInfo.serviceName] = peer
                        _discoveredPeers.value = discoveredMap.values.toList()
                    }
                }
            })
        }.isSuccess
        if (!ok) {
            drainNextResolveLocked()
        }
    }

    suspend fun queryPeerInfo(host: String, port: Int): Result<LanPeerInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("http://$host:$port/api/info").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 5_000
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                json.decodeFromString<LanPeerInfo>(body).copy(host = host, port = port)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun pullConfigFromPeer(host: String, port: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("http://$host:$port/api/sync/export").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 10_000
                requestMethod = "GET"
            }
            val raw = try {
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
            importFullConfig(raw).getOrThrow()
        }
    }

    suspend fun pushConfigToPeer(host: String, port: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = exportFullConfig()
            val conn = (URL("http://$host:$port/api/sync/import").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 10_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val resp = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IOException("HTTP $code: $resp")
                "已推送本机配置到 $host:$port（$resp）"
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun pushPresetShareToPeer(host: String, port: Int, shareJson: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("http://$host:$port/api/preset/share").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 8_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                conn.outputStream.use { it.write(shareJson.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val resp = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IOException("HTTP $code: $resp")
                "已秒传到 $host:$port（$resp）"
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun pullPresetShareFromUrl(urlStr: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(urlStr.trim()).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 8_000
                requestMethod = "GET"
            }
            val raw = try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val txt = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IOException("HTTP $code: $txt")
                txt
            } finally {
                conn.disconnect()
            }
            onRemotePresetShare(raw).getOrThrow()
        }
    }

    suspend fun sendRemoteCommand(
        host: String,
        port: Int,
        command: LanRemoteCommand
    ): Result<LanCommandResult> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = json.encodeToString(command)
            val conn = (URL("http://$host:$port/api/remote/command").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 6_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val resp = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw IOException("HTTP $code: $resp")
                json.decodeFromString<LanCommandResult>(resp)
            } finally {
                conn.disconnect()
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 6_000
                val input = BufferedInputStream(sock.getInputStream())
                val headerBytes = ByteArrayOutputStream()
                var matchState = 0
                while (headerBytes.size() < 16 * 1024) {
                    val b = input.read()
                    if (b < 0) break
                    headerBytes.write(b)
                    matchState = when {
                        matchState == 0 && b == '\r'.code -> 1
                        matchState == 1 && b == '\n'.code -> 2
                        matchState == 2 && b == '\r'.code -> 3
                        matchState == 3 && b == '\n'.code -> 4
                        else -> 0
                    }
                    if (matchState == 4) break
                }
                val headerStr = headerBytes.toString(Charsets.UTF_8.name())
                val lines = headerStr.split("\r\n")
                val reqLine = lines.firstOrNull().orEmpty().split(' ')
                val method = reqLine.getOrNull(0).orEmpty()
                val path = reqLine.getOrNull(1).orEmpty().substringBefore('?')
                val hostHeader = lines.drop(1)
                    .firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    .orEmpty()
                val originHeader = lines.drop(1)
                    .firstOrNull { it.startsWith("Origin:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                val originOk = originHeader == null || run {
                    val originHost = runCatching { URL(originHeader).let { if (it.port > 0) "${it.host}:${it.port}" else it.host } }.getOrNull()
                    originHost != null && (originHost == hostHeader || originHost.substringBefore(':') == resolveLocalLanIp() || originHost.startsWith("127.0.0.1") || originHost.startsWith("localhost"))
                }
                val contentLength = lines.drop(1)
                    .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull()
                    ?.coerceIn(0, 2 * 1024 * 1024) ?: 0

                val bodyBytes = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                val bodyText = String(bodyBytes, 0, readTotal, Charsets.UTF_8)

                val (statusLine, contentType, respBody) = when {
                    method == "POST" && !originOk -> {
                        Triple("403 Forbidden", "text/plain; charset=utf-8", "Cross-origin request rejected")
                    }
                    method == "GET" && (path == "/" || path == "/index.html") -> {
                        val info = statusProvider()
                        Triple(
                            "200 OK",
                            "text/html; charset=utf-8",
                            WebRemoteHtmlBuilder.buildHtml(info.deviceName.ifBlank { Build.MODEL }, info.appVersion)
                        )
                    }
                    method == "GET" && path == "/api/info" -> {
                        val port = serverSocket?.localPort ?: PREFERRED_PORT
                        val info = statusProvider().copy(host = resolveLocalLanIp(), port = port)
                        Triple("200 OK", "application/json; charset=utf-8", json.encodeToString(info))
                    }
                    method == "GET" && path == "/api/sync/export" -> {
                        Triple("200 OK", "application/json; charset=utf-8", exportFullConfig())
                    }
                    method == "GET" && path == "/api/preset/share/latest" -> {
                        val share = exportPresetShare()
                        if (share.isNotBlank()) {
                            Triple("200 OK", "application/json; charset=utf-8", share)
                        } else {
                            Triple("404 Not Found", "text/plain; charset=utf-8", "暂无可分享组合")
                        }
                    }
                    method == "POST" && path == "/api/sync/import" -> {
                        val res = importFullConfig(bodyText)
                        if (res.isSuccess) {
                            val msg = res.getOrDefault("导入完成")
                            _syncEvents.tryEmit(msg)
                            Triple("200 OK", "text/plain; charset=utf-8", msg)
                        } else {
                            Triple("400 Bad Request", "text/plain; charset=utf-8", res.exceptionOrNull()?.localizedMessage ?: "同步格式错误")
                        }
                    }
                    method == "POST" && path == "/api/audiofx/autoeq" -> {
                        val res = onRemoteAutoEq(bodyText)
                        if (res.isSuccess) {
                            val msg = res.getOrDefault("已导入并启用 AutoEQ 曲线")
                            _syncEvents.tryEmit(msg)
                            Triple("200 OK", "text/plain; charset=utf-8", msg)
                        } else {
                            Triple("400 Bad Request", "text/plain; charset=utf-8", res.exceptionOrNull()?.localizedMessage ?: "AutoEQ 解析失败")
                        }
                    }
                    method == "POST" && path == "/api/preset/share" -> {
                        val res = onRemotePresetShare(bodyText)
                        if (res.isSuccess) {
                            val msg = res.getOrDefault("已接收并应用分享组合")
                            _syncEvents.tryEmit(msg)
                            Triple("200 OK", "text/plain; charset=utf-8", msg)
                        } else {
                            Triple("400 Bad Request", "text/plain; charset=utf-8", res.exceptionOrNull()?.localizedMessage ?: "组合解析失败")
                        }
                    }
                    method == "POST" && path == "/api/remote/command" -> {
                        val cmd = runCatching { json.decodeFromString<LanRemoteCommand>(bodyText) }.getOrNull()
                        if (cmd == null) {
                            Triple("400 Bad Request", "application/json; charset=utf-8", json.encodeToString(LanCommandResult(ok = false, message = "无效指令")))
                        } else {
                            val result = onRemoteCommand(cmd)
                            val updatedPeer = statusProvider().copy(
                                host = resolveLocalLanIp(),
                                port = serverSocket?.localPort ?: PREFERRED_PORT
                            )
                            Triple("200 OK", "application/json; charset=utf-8", json.encodeToString(result.copy(peer = updatedPeer)))
                        }
                    }
                    else -> Triple("404 Not Found", "application/json; charset=utf-8", "{\"error\":\"not_found\"}")
                }

                val bodyOut = respBody.toByteArray(Charsets.UTF_8)
                val headersOut = buildString {
                    append("HTTP/1.1 ").append(statusLine).append("\r\n")
                    append("Content-Type: ").append(contentType).append("\r\n")
                    append("Content-Length: ").append(bodyOut.size).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray(Charsets.US_ASCII)

                val out = sock.getOutputStream()
                out.write(headersOut)
                out.write(bodyOut)
                out.flush()
            }
        }
    }
}

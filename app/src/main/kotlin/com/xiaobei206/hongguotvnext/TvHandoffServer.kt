package com.xiaobei206.hongguotvnext

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.xiaobei206.hongguotvnext.cast.BoundedLineTooLongException
import com.xiaobei206.hongguotvnext.cast.RelayDeviceNames
import com.xiaobei206.hongguotvnext.cast.readBoundedUtf8Line
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class TvHandoffRequest(
    val transferId: String,
    val targetDeviceId: String,
    val seriesId: String,
    val episode: Int,
    val positionMs: Long,
    val seriesTitle: String = "",
    val senderName: String = "",
    val senderDeviceId: String = "",
    val senderDeviceType: String = "",
    val remoteHost: String = "",
)

data class TvHandoffDeviceInfoRequest(
    val transferId: String,
)

data class TvHandoffReply(
    val transferId: String,
    val accepted: Boolean,
    val message: String,
    val deviceId: String,
    val state: String = if (accepted) "playing" else "rejected",
    val displayName: String = "",
    val deviceType: String = "tv",
    val seriesId: String = "",
    val seriesTitle: String = "",
    val episode: Int = 0,
    val positionMs: Long = 0L,
)

data class TvHandoffDeviceInfoReply(
    val transferId: String,
    val accepted: Boolean,
    val deviceId: String,
    val displayName: String,
    val manufacturer: String,
    val model: String,
    val shortCode: String,
    val deviceType: String = "tv",
    val platform: String = "android-tv",
    val appName: String = "红果 TV Next",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val capabilities: List<String> = listOf("device_info", "play_ack_v2"),
)

class TvHandoffServer(context: Context) {
    companion object {
        const val SERVICE_TYPE = "_hongguotv._tcp."
        const val PROTOCOL_VERSION = TvHandoffProtocol.PROTOCOL_VERSION
        private const val TAG = "HongguoTVHandoff"
        private const val PREFS = "tv_handoff_identity"
        private const val LAST_HANDOFF_PHONE_HOST = "last_successful_phone_host"
        private const val LAST_HANDOFF_PHONE_AT = "last_successful_phone_at"
        private const val MAX_REQUEST_BYTES = TvHandoffProtocol.MAX_REQUEST_BYTES
        private const val MAX_CLIENT_THREADS = 6
        private const val MAX_CLIENT_QUEUE = 8

        /** Last phone whose handoff was accepted by this TV, if any. */
        fun lastHandoffPhoneHost(context: Context): String? =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(LAST_HANDOFF_PHONE_HOST, null)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        fun lastHandoffPhoneAt(context: Context): Long? =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(LAST_HANDOFF_PHONE_AT, 0L)
                .takeIf { it > 0L }
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    /** Serializes all NSD state transitions and listener callbacks. */
    private val nsdExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "hongguotv-handoff-nsd").apply { isDaemon = true }
    }

    /** Dedicated thread for blocking ServerSocket.accept(). */
    private val acceptExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "hongguotv-handoff-accept").apply { isDaemon = true }
    }

    /** Bounded worker pool for incoming LAN handoff sockets. */
    private val clientExecutor = ThreadPoolExecutor(
        MAX_CLIENT_THREADS,
        MAX_CLIENT_THREADS,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(MAX_CLIENT_QUEUE),
        { task -> Thread(task, "hongguotv-handoff-client").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    private val started = AtomicBoolean(false)
    private val recentTransferIds = LinkedHashMap<String, Long>(32, 0.75f, true)

    val deviceId: String = prefs.getString("device_id", null)?.takeIf { it.isNotBlank() }
        ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }

    val shortCode: String = prefs.getString("short_code", null)?.takeIf { it.length == 4 }
        ?: (1000 + kotlin.random.Random.nextInt(9000)).toString().also {
            prefs.edit().putString("short_code", it).apply()
        }

    /** Actual NSD service name, with the stable expected name as an early-start fallback. */
    val advertisedServiceName: String
        get() = activeServiceName.ifBlank { "hongguoTV-$shortCode" }

    val hardwareModel: String = RelayDeviceNames.currentTvModel()

    @Volatile
    var displayName: String = prefs.getString("display_name", null)?.takeIf { it.isNotBlank() }
        ?: defaultDisplayName()
        private set

    @Volatile
    var enabled: Boolean = prefs.getBoolean("enabled", true)
        private set

    @Volatile
    var listener: ((TvHandoffRequest, (TvHandoffReply) -> Unit) -> Unit)? = null

    @Volatile private var foreground = false
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var boundPortSnapshot = 0
    @Volatile private var nsdState = "idle"
    @Volatile private var activeServiceName = ""
    @Volatile private var lastNsdErrorCode: Int? = null

    private inline fun serverDebug(message: () -> String) {
        if (DebugCenter.isEnabled(DebugCategory.APP_DATA)) {
            DebugCenter.record(DebugCategory.APP_DATA, "接力服务: ${message()}")
        }
    }

    fun diagnosticSummary(): String =
        "enabled=$enabled, foreground=$foreground, port=$boundPortSnapshot, nsd_state=$nsdState, " +
            "service=${activeServiceName.ifBlank { "none" }}, last_nsd_error=${lastNsdErrorCode?.toString() ?: "none"}, " +
            "short_code=$shortCode, label=$displayName, self_fp=${DebugCenter.shortFingerprint(deviceId)}"

    // Accessed exclusively on nsdExecutor.
    private var available = false
    private var serverPort = 0
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var registrationInProgress = false
    private var unregistering = false
    private var reregisterNeeded = false
    private var stopping = false

    fun start() {
        if (!started.compareAndSet(false, true)) return
        acceptExecutor.execute {
            try {
                val server = ServerSocket()
                server.reuseAddress = true
                server.bind(InetSocketAddress(0))
                serverSocket = server
                if (!started.get()) {
                    runCatching { server.close() }
                    if (serverSocket === server) serverSocket = null
                    return@execute
                }
                val boundPort = server.localPort
                boundPortSnapshot = boundPort
                serverDebug { "tcp_bound port=$boundPort short_code=$shortCode label=$displayName" }
                runOnNsdThread {
                    serverPort = boundPort
                    if (available) registerServiceLocked()
                }
                while (!server.isClosed) {
                    val client = server.accept()
                    try {
                        clientExecutor.execute { handleClient(client) }
                    } catch (rejected: RejectedExecutionException) {
                        Log.w(TAG, "Too many concurrent handoff connections; rejecting socket")
                        serverDebug { "inbound_rejected reason=pool_full remote=${client.inetAddress?.hostAddress ?: "unknown"}" }
                        runCatching {
                            writeReply(
                                client,
                                TvHandoffReply(
                                    transferId = "",
                                    accepted = false,
                                    message = "电视当前接力请求过多，请稍后重试",
                                    deviceId = deviceId,
                                    state = "busy",
                                    displayName = displayName,
                                ),
                            )
                        }
                        runCatching { client.close() }
                    }
                }
            } catch (e: Exception) {
                val wasRunning = started.getAndSet(false)
                runCatching { serverSocket?.close() }
                serverSocket = null
                boundPortSnapshot = 0
                if (wasRunning) {
                    Log.e(TAG, "TCP receiver stopped", e)
                    serverDebug { "tcp_stopped error_types=${DebugCenter.errorTypeChain(e)}" }
                }
            }
        }
    }

    /** Persistent user preference. New installs default to enabled. */
    fun setEnabled(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean("enabled", value).apply()
        updateAvailability()
    }

    /** NSD advertisement is only active while the Activity is in the foreground. */
    fun setForeground(value: Boolean) {
        foreground = value
        updateAvailability()
    }

    private fun updateAvailability() {
        val shouldAdvertise = foreground && enabled
        runOnNsdThread {
            available = shouldAdvertise
            if (shouldAdvertise) {
                registerServiceLocked()
            } else {
                reregisterNeeded = false
                unregisterServiceLocked()
            }
        }
    }

    fun setDisplayName(value: String): Boolean {
        val clean = value.trim().replace(Regex("\\s+"), " ").take(40)
        if (clean.isBlank()) return false
        displayName = clean
        prefs.edit().putString("display_name", clean).apply()
        runOnNsdThread {
            if (!available) return@runOnNsdThread
            when {
                registrationInProgress -> reregisterNeeded = true
                registrationListener != null && !unregistering -> unregisterServiceLocked()
                registrationListener == null && !unregistering -> registerServiceLocked()
            }
        }
        return true
    }

    fun stop() {
        foreground = false
        started.set(false)
        runOnNsdThread {
            stopping = true
            available = false
            reregisterNeeded = false
            unregisterServiceLocked()
            if (registrationListener == null && !registrationInProgress && !unregistering) {
                nsdExecutor.shutdown()
            }
        }
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptExecutor.shutdownNow()
        clientExecutor.shutdownNow()
    }

    private fun runOnNsdThread(action: () -> Unit) {
        if (nsdExecutor.isShutdown) return
        runCatching { nsdExecutor.execute(action) }
    }

    private fun registerServiceLocked() {
        if (!available || serverPort <= 0 || registrationListener != null || registrationInProgress || unregistering) return
        registrationInProgress = true
        nsdState = "registering"
        val currentName = displayName
        serverDebug { "nsd_register_begin service=hongguoTV-$shortCode port=$serverPort label=$currentName" }
        val manufacturer = Build.MANUFACTURER.orEmpty().take(64)
        val model = hardwareModel.take(64)
        val service = NsdServiceInfo().apply {
            serviceName = "hongguoTV-$shortCode"
            serviceType = SERVICE_TYPE
            port = serverPort
            setAttribute("deviceid", deviceId)
            setAttribute("label", currentName)
            setAttribute("manufacturer", manufacturer)
            setAttribute("model", model)
            setAttribute("code", shortCode)
            setAttribute("devicetype", "tv")
            setAttribute("platform", "android-tv")
            setAttribute("app", "红果 TV Next")
            setAttribute("version", BuildConfig.VERSION_NAME)
            setAttribute("protocol", PROTOCOL_VERSION.toString())
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                lastNsdErrorCode = errorCode
                nsdState = "register_failed($errorCode)"
                activeServiceName = ""
                serverDebug { "nsd_register_failed service=${serviceInfo.serviceName} error_code=$errorCode" }
                runOnNsdThread {
                    if (registrationListener === this) {
                        registrationListener = null
                        registrationInProgress = false
                        unregistering = false
                        reregisterNeeded = false
                        if (stopping) nsdExecutor.shutdown()
                    }
                }
                Log.w(TAG, "NSD registration failed: $errorCode")
            }

            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                activeServiceName = serviceInfo.serviceName
                nsdState = "registered"
                Log.i(TAG, "Advertising ${serviceInfo.serviceName} as $currentName")
                serverDebug { "nsd_registered service=${serviceInfo.serviceName} port=$serverPort" }
                runOnNsdThread {
                    if (registrationListener !== this) return@runOnNsdThread
                    registrationInProgress = false
                    if (!available || reregisterNeeded) {
                        reregisterNeeded = false
                        unregisterServiceLocked()
                    }
                }
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                activeServiceName = ""
                nsdState = "unregistered"
                serverDebug { "nsd_unregistered service=${serviceInfo.serviceName}" }
                runOnNsdThread {
                    if (registrationListener === this || registrationListener == null) {
                        registrationListener = null
                        registrationInProgress = false
                        unregistering = false
                        reregisterNeeded = false
                        if (available) registerServiceLocked() else if (stopping) nsdExecutor.shutdown()
                    }
                }
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                lastNsdErrorCode = errorCode
                activeServiceName = ""
                nsdState = "unregister_failed($errorCode)"
                Log.w(TAG, "NSD unregistration failed: $errorCode")
                serverDebug { "nsd_unregister_failed service=${serviceInfo.serviceName} error_code=$errorCode" }
                runOnNsdThread {
                    if (registrationListener === this || registrationListener == null) {
                        registrationListener = null
                        registrationInProgress = false
                        unregistering = false
                        reregisterNeeded = false
                        if (stopping) nsdExecutor.shutdown()
                    }
                }
            }
        }
        registrationListener = registration
        try {
            nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, registration)
        } catch (e: Exception) {
            registrationListener = null
            registrationInProgress = false
            nsdState = "register_threw"
            if (stopping) nsdExecutor.shutdown()
            Log.w(TAG, "Unable to register NSD service", e)
            serverDebug { "nsd_register_threw error_types=${DebugCenter.errorTypeChain(e)}" }
        }
    }

    private fun unregisterServiceLocked() {
        val current = registrationListener ?: return
        if (registrationInProgress || unregistering) return
        unregistering = true
        nsdState = "unregistering"
        runCatching { nsd.unregisterService(current) }
            .onFailure {
                registrationListener = null
                unregistering = false
                activeServiceName = ""
                nsdState = "unregister_threw"
                Log.w(TAG, "Unable to unregister NSD service", it)
                serverDebug { "nsd_unregister_threw error_types=${DebugCenter.errorTypeChain(it)}" }
                if (stopping) nsdExecutor.shutdown()
            }
    }

    private fun handleClient(socket: Socket) {
        val startedAt = SystemClock.elapsedRealtime()
        socket.use { client ->
            val remoteHost = client.inetAddress?.hostAddress?.substringBefore('%')?.trim().orEmpty().ifBlank { "unknown" }
            try {
                client.soTimeout = 5_000
                val requestText = try {
                    readBoundedUtf8Line(client.getInputStream(), MAX_REQUEST_BYTES)
                } catch (_: BoundedLineTooLongException) {
                    serverDebug { "inbound_rejected reason=line_too_long remote=$remoteHost" }
                    writeReply(client, TvHandoffReply("", false, "播放任务超过允许大小", deviceId, displayName = displayName))
                    return
                } ?: run {
                    serverDebug { "inbound_empty_eof remote=$remoteHost" }
                    writeReply(client, TvHandoffReply("", false, "请求为空", deviceId, displayName = displayName))
                    return
                }

                // Side-effect-free device info query (for Android 6 empty TXT, iOS 15, and diagnostics).
                val infoRequest = TvHandoffProtocol.parseDeviceInfoRequest(requestText)
                if (infoRequest != null) {
                    val infoReply = TvHandoffDeviceInfoReply(
                        transferId = infoRequest.transferId,
                        accepted = enabled && foreground,
                        deviceId = deviceId,
                        displayName = displayName,
                        manufacturer = Build.MANUFACTURER.orEmpty().take(64),
                        model = hardwareModel.take(64),
                        shortCode = shortCode,
                    )
                    writeRawLine(client, TvHandoffProtocol.encodeDeviceInfoReply(infoReply))
                    serverDebug {
                        "device_info_replied remote=$remoteHost probe_fp=${DebugCenter.shortFingerprint(infoRequest.transferId)} accepted=${infoReply.accepted}"
                    }
                    return
                }

                val parsedRequest = parseRequest(requestText)
                if (parsedRequest == null) {
                    serverDebug { "inbound_rejected reason=invalid_protocol remote=$remoteHost bytes=${requestText.toByteArray(Charsets.UTF_8).size}" }
                    writeReply(
                        client,
                        TvHandoffReply("", false, "播放任务格式无效或协议版本不兼容", deviceId, displayName = displayName),
                    )
                    return
                }
                val request = parsedRequest.copy(remoteHost = remoteHost)
                val transferFp = DebugCenter.shortFingerprint(request.transferId)
                if (request.targetDeviceId.isNotBlank() && request.targetDeviceId != deviceId) {
                    serverDebug {
                        "inbound_rejected reason=target_mismatch remote=$remoteHost transfer_fp=$transferFp " +
                            "target_fp=${DebugCenter.shortFingerprint(request.targetDeviceId)} self_fp=${DebugCenter.shortFingerprint(deviceId)}"
                    }
                    writeReply(
                        client,
                        TvHandoffReply(request.transferId, false, "任务目标不是这台电视", deviceId, displayName = displayName),
                    )
                    return
                }
                val receiver = listener
                if (receiver == null) {
                    serverDebug { "inbound_rejected reason=no_foreground_listener remote=$remoteHost transfer_fp=$transferFp" }
                    writeReply(
                        client,
                        TvHandoffReply(
                            request.transferId,
                            false,
                            "请先在电视上打开红果 TV Next 并保持在前台运行",
                            deviceId,
                            displayName = displayName,
                        ),
                    )
                    return
                }
                if (!rememberTransferOnce(request.transferId)) {
                    serverDebug { "inbound_rejected reason=duplicate_transfer remote=$remoteHost transfer_fp=$transferFp" }
                    writeReply(
                        client,
                        TvHandoffReply(
                            request.transferId,
                            false,
                            "已忽略重复的接力任务",
                            deviceId,
                            displayName = displayName,
                        ),
                    )
                    return
                }
                serverDebug {
                    "inbound_received remote=$remoteHost transfer_fp=$transferFp sender=${request.senderName.ifBlank { "unknown" }} " +
                        "series=${request.seriesId} ep=${request.episode} pos_ms=${request.positionMs}"
                }
                client.soTimeout = 40_000

                val latch = CountDownLatch(1)
                val completed = AtomicBoolean(false)
                val result = java.util.concurrent.atomic.AtomicReference<TvHandoffReply?>(null)
                val callback: (TvHandoffReply) -> Unit = { reply ->
                    if (completed.compareAndSet(false, true)) {
                        result.set(reply)
                        latch.countDown()
                    }
                }
                receiver.invoke(request, callback)
                val finished = latch.await(37, TimeUnit.SECONDS)
                val rawResponse = if (finished) {
                    result.get() ?: TvHandoffReply(
                        request.transferId, false, "电视没有完成播放确认", deviceId,
                        state = "failed", displayName = displayName,
                    )
                } else {
                    TvHandoffReply(
                        request.transferId, false, "电视启动播放超时，请检查网络或重试", deviceId,
                        state = "timeout", displayName = displayName,
                    )
                }
                val response = rawResponse.copy(
                    displayName = rawResponse.displayName.ifBlank { displayName },
                    deviceType = rawResponse.deviceType.ifBlank { "tv" },
                    seriesId = rawResponse.seriesId.ifBlank { request.seriesId },
                    seriesTitle = rawResponse.seriesTitle.ifBlank { request.seriesTitle },
                    episode = if (rawResponse.episode > 0) rawResponse.episode else request.episode,
                    positionMs = if (rawResponse.positionMs > 0L) rawResponse.positionMs else request.positionMs,
                )
                writeReply(client, response)
                val elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                serverDebug {
                    "inbound_replied remote=$remoteHost transfer_fp=$transferFp " +
                        "finished=$finished accepted=${response.accepted} state=${response.state} " +
                        "elapsed_ms=$elapsedMs message=${response.message}"
                }
                if (response.accepted) {
                    val phoneHost = client.inetAddress?.hostAddress?.substringBefore('%')?.trim()
                    if (!phoneHost.isNullOrBlank()) {
                        prefs.edit()
                            .putString(LAST_HANDOFF_PHONE_HOST, phoneHost)
                            .putLong(LAST_HANDOFF_PHONE_AT, System.currentTimeMillis())
                            .apply()
                        Log.i(TAG, "remembered last successful handoff phone address=$phoneHost")
                    } else {
                        Log.w(TAG, "successful handoff had no usable remote phone address")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Handoff request failed", e)
                serverDebug { "inbound_failed remote=$remoteHost error_types=${DebugCenter.errorTypeChain(e)}" }
                runCatching {
                    writeReply(
                        client,
                        TvHandoffReply("", false, e.message ?: "电视接收请求失败", deviceId, state = "failed", displayName = displayName),
                    )
                }
            }
        }
    }

    @Synchronized
    private fun rememberTransferOnce(transferId: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val iterator = recentTransferIds.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value >= 60_000L) iterator.remove()
        }
        if (recentTransferIds.containsKey(transferId)) return false
        recentTransferIds[transferId] = now
        while (recentTransferIds.size > 32) {
            val oldest = recentTransferIds.keys.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            } else break
        }
        return true
    }

    private fun parseRequest(text: String): TvHandoffRequest? = TvHandoffProtocol.parseRequest(text)

    private fun writeReply(socket: Socket, reply: TvHandoffReply) {
        writeRawLine(socket, TvHandoffProtocol.encodeReply(reply))
    }

    private fun writeRawLine(socket: Socket, line: String) {
        socket.getOutputStream().write(line.toByteArray(Charsets.UTF_8))
        socket.getOutputStream().flush()
    }

    private fun defaultDisplayName(): String {
        val readable = RelayDeviceNames.currentTvDisplayName()
        return readable.ifBlank { "Android TV" }
            .also { prefs.edit().putString("display_name", it).apply() }
    }
}

/**
 * Unified cross-platform protocol v1 codec shared with kaixinguo-android and future beixiaoguo iOS 15.
 * All additive fields remain optional so older v1 peers interoperate seamlessly.
 */
object TvHandoffProtocol {
    const val PROTOCOL_VERSION = 1
    const val MAX_REQUEST_BYTES = 8_192
    const val MAX_POSITION_MS = 7L * 24L * 60L * 60L * 1000L

    fun parseDeviceInfoRequest(text: String): TvHandoffDeviceInfoRequest? {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES) return null
        return runCatching {
            val json = JSONObject(text)
            if (json.optInt("protocol") != PROTOCOL_VERSION || json.optString("type") != "device_info") {
                return null
            }
            val transferId = json.optString("transferId").trim()
            if (transferId.length !in 1..80) return null
            TvHandoffDeviceInfoRequest(transferId)
        }.getOrNull()
    }

    fun encodeDeviceInfoReply(reply: TvHandoffDeviceInfoReply): String = JSONObject()
        .put("protocol", PROTOCOL_VERSION)
        .put("type", "device_info_ack")
        .put("transferId", reply.transferId)
        .put("accepted", reply.accepted)
        .put("deviceId", reply.deviceId)
        .put("displayName", reply.displayName)
        .put("manufacturer", reply.manufacturer)
        .put("model", reply.model)
        .put("shortCode", reply.shortCode)
        .put("deviceType", reply.deviceType)
        .put("platform", reply.platform)
        .put("appName", reply.appName)
        .put("appVersion", reply.appVersion)
        .put("capabilities", JSONArray(reply.capabilities))
        .toString() + "\n"

    fun parseRequest(text: String): TvHandoffRequest? {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES) return null
        return runCatching {
            val json = JSONObject(text)
            if (json.optInt("protocol") != PROTOCOL_VERSION || json.optString("type") != "play") {
                return null
            }
            val transferId = json.optString("transferId").trim()
            val target = json.optString("targetDeviceId").trim()
            val seriesId = json.optString("seriesId").trim()
            val episode = json.optInt("episode")
            val position = json.optLong("positionMs", 0L)
            if (transferId.length !in 1..80 || seriesId.isBlank() || seriesId.length > 256) return null
            if (episode !in 1..100_000 || position !in 0L..MAX_POSITION_MS) return null
            TvHandoffRequest(
                transferId = transferId,
                targetDeviceId = target,
                seriesId = seriesId,
                episode = episode,
                positionMs = position,
                seriesTitle = cleanOptional(json.optString("seriesTitle"), 120),
                senderName = cleanOptional(json.optString("senderName"), 60),
                senderDeviceId = cleanOptional(json.optString("senderDeviceId"), 80),
                senderDeviceType = cleanOptional(json.optString("senderDeviceType"), 24),
            )
        }.getOrNull()
    }

    fun encodeReply(reply: TvHandoffReply): String = JSONObject()
        .put("protocol", PROTOCOL_VERSION)
        .put("type", "play_ack")
        .put("transferId", reply.transferId)
        .put("accepted", reply.accepted)
        .put("state", reply.state)
        .put("message", reply.message)
        .put("deviceId", reply.deviceId)
        .apply {
            if (reply.displayName.isNotBlank()) put("displayName", reply.displayName)
            if (reply.deviceType.isNotBlank()) put("deviceType", reply.deviceType)
            if (reply.seriesId.isNotBlank()) put("seriesId", reply.seriesId)
            if (reply.seriesTitle.isNotBlank()) put("seriesTitle", reply.seriesTitle)
            if (reply.episode > 0) put("episode", reply.episode)
            if (reply.positionMs > 0L) put("positionMs", reply.positionMs)
        }
        .toString() + "\n"

    private fun cleanOptional(raw: String, maxLength: Int): String =
        raw.replace('\r', ' ').replace('\n', ' ').trim().take(maxLength)
}

package com.xiaobei206.hongguotvnext

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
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
)

data class TvHandoffReply(
    val transferId: String,
    val accepted: Boolean,
    val message: String,
    val deviceId: String,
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
                        runCatching {
                            writeReply(client, TvHandoffReply("", false, "电视当前接力请求过多，请稍后重试", deviceId))
                        }
                        runCatching { client.close() }
                    }
                }
            } catch (e: Exception) {
                val wasRunning = started.getAndSet(false)
                runCatching { serverSocket?.close() }
                serverSocket = null
                if (wasRunning) Log.e(TAG, "TCP receiver stopped", e)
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
        val currentName = displayName
        val manufacturer = Build.MANUFACTURER.orEmpty().take(64)
        val model = Build.MODEL.orEmpty().take(64)
        val service = NsdServiceInfo().apply {
            serviceName = "hongguoTV-$shortCode"
            serviceType = SERVICE_TYPE
            port = serverPort
            setAttribute("deviceid", deviceId)
            setAttribute("label", currentName)
            setAttribute("manufacturer", manufacturer)
            setAttribute("model", model)
            setAttribute("code", shortCode)
            setAttribute("version", BuildConfig.VERSION_NAME)
            setAttribute("protocol", PROTOCOL_VERSION.toString())
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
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
                Log.i(TAG, "Advertising ${serviceInfo.serviceName} as $currentName")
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
                Log.w(TAG, "NSD unregistration failed: $errorCode")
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
            if (stopping) nsdExecutor.shutdown()
            Log.w(TAG, "Unable to register NSD service", e)
        }
    }

    private fun unregisterServiceLocked() {
        val current = registrationListener ?: return
        // If registration is still in flight, onServiceRegistered will immediately unregister once available == false.
        if (registrationInProgress || unregistering) return
        unregistering = true
        runCatching { nsd.unregisterService(current) }
            .onFailure {
                registrationListener = null
                unregistering = false
                Log.w(TAG, "Unable to unregister NSD service", it)
                if (stopping) nsdExecutor.shutdown()
            }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 5_000
                val requestText = readRequest(client) ?: run {
                    writeReply(client, TvHandoffReply("", false, "请求为空", deviceId))
                    return
                }
                val request = parseRequest(requestText)
                if (request == null) {
                    writeReply(client, TvHandoffReply("", false, "播放任务格式无效或协议版本不兼容", deviceId))
                    return
                }
                if (request.targetDeviceId.isNotBlank() && request.targetDeviceId != deviceId) {
                    writeReply(client, TvHandoffReply(request.transferId, false, "任务目标不是这台电视", deviceId))
                    return
                }
                val receiver = listener
                if (receiver == null) {
                    writeReply(client, TvHandoffReply(request.transferId, false, "请先在电视上打开 hongguoTV 并保持运行", deviceId))
                    return
                }
                if (!rememberTransferOnce(request.transferId)) {
                    writeReply(client, TvHandoffReply(request.transferId, false, "已忽略重复的接力任务", deviceId))
                    return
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
                val response = if (finished) {
                    result.get() ?: TvHandoffReply(request.transferId, false, "电视没有完成播放确认", deviceId)
                } else {
                    TvHandoffReply(request.transferId, false, "电视启动播放超时，请检查网络或重试", deviceId)
                }
                writeReply(client, response)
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
                runCatching { writeReply(client, TvHandoffReply("", false, e.message ?: "电视接收请求失败", deviceId)) }
            }
        }
    }

    @Synchronized
    private fun rememberTransferOnce(transferId: String): Boolean {
        val now = System.currentTimeMillis()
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

    private fun readRequest(socket: Socket): String? {
        val output = ByteArrayOutputStream()
        val input = socket.getInputStream()
        while (output.size() <= MAX_REQUEST_BYTES) {
            val next = input.read()
            if (next < 0 || next == 10) break
            if (next != 13) output.write(next)
        }
        if (output.size() > MAX_REQUEST_BYTES) return null
        return output.toByteArray().toString(Charsets.UTF_8).takeIf { it.isNotBlank() }
    }

    private fun parseRequest(text: String): TvHandoffRequest? = TvHandoffProtocol.parseRequest(text)

    private fun writeReply(socket: Socket, reply: TvHandoffReply) {
        socket.getOutputStream().write(TvHandoffProtocol.encodeReply(reply).toByteArray(Charsets.UTF_8))
        socket.getOutputStream().flush()
    }

    private fun defaultDisplayName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return listOf(manufacturer, model).filter { it.isNotBlank() }.distinct().joinToString(" ")
            .ifBlank { "Android TV" }
            .also { prefs.edit().putString("display_name", it).apply() }
    }
}

/**
 * Protocol codec split from Android sockets/NSD so the existing phone-to-TV
 * payload can be regression-tested without a device or network service.
 */
object TvHandoffProtocol {
    const val PROTOCOL_VERSION = 1
    const val MAX_REQUEST_BYTES = 8_192

    fun parseRequest(text: String): TvHandoffRequest? {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_REQUEST_BYTES) return null
        return runCatching {
            val json = JSONObject(text)
            if (json.optInt("protocol") != PROTOCOL_VERSION || json.optString("type") != "play") {
                return null
            }
            val transferId = json.optString("transferId")
            val target = json.optString("targetDeviceId")
            val seriesId = json.optString("seriesId")
            val episode = json.optInt("episode")
            val position = json.optLong("positionMs", 0L)
            if (transferId.length !in 1..64 || seriesId.isBlank() || seriesId.length > 256) return null
            if (episode !in 1..100_000 || position !in 0L..86_400_000L) return null
            TvHandoffRequest(transferId, target, seriesId, episode, position)
        }.getOrNull()
    }

    fun encodeReply(reply: TvHandoffReply): String = JSONObject()
        .put("protocol", PROTOCOL_VERSION)
        .put("transferId", reply.transferId)
        .put("accepted", reply.accepted)
        .put("message", reply.message)
        .put("deviceId", reply.deviceId)
        .toString() + "\n"
}

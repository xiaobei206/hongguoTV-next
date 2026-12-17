package com.xiaobei206.hongguotvnext.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.xiaobei206.hongguotvnext.DebugCategory
import com.xiaobei206.hongguotvnext.DebugCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.ArrayDeque
import java.util.Locale
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class TvDevice(
    val deviceId: String,
    val displayName: String,
    val manufacturer: String,
    val model: String,
    val shortCode: String,
    val serviceName: String,
    val host: String,
    val port: Int,
    val deviceType: String = "tv",
) {
    val key: String get() = "$deviceType:" + deviceId.ifBlank { serviceName }
    val detail: String
        get() = RelayDeviceNames.detail(
            displayName = displayName,
            manufacturer = manufacturer,
            model = model,
            shortCode = shortCode,
            isPhone = deviceType == "phone",
            host = host,
        )
}

data class TvHandoffPayload(
    val seriesId: String,
    val episode: Int,
    val positionMs: Long,
) {
    fun toJson(transferId: String, targetDeviceId: String) = JSONObject()
        .put("protocol", PROTOCOL_VERSION)
        .put("type", "play")
        .put("transferId", transferId)
        .put("targetDeviceId", targetDeviceId)
        .put("seriesId", seriesId)
        .put("episode", episode)
        .put("positionMs", positionMs.coerceAtLeast(0L))

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("series_id", seriesId)
            .putInt("episode", episode)
            .putLong("position_ms", positionMs.coerceAtLeast(0L))
            .apply()
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        private const val PREFS = "tv_handoff_recent"

        fun load(context: Context): TvHandoffPayload? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val id = prefs.getString("series_id", null)?.takeIf { it.isNotBlank() } ?: return null
            val episode = prefs.getInt("episode", 0)
            if (episode < 1) return null
            return TvHandoffPayload(id, episode, prefs.getLong("position_ms", 0L).coerceAtLeast(0L))
        }
    }
}

data class TvHandoffResponse(val accepted: Boolean, val message: String)

private inline fun handoffDebug(message: () -> String) {
    if (DebugCenter.isEnabled(DebugCategory.APP_DATA)) {
        DebugCenter.record(DebugCategory.APP_DATA, "接力: ${message()}")
    }
}

/** Service-name identity is the safe fallback on Android versions that return no mDNS TXT attributes. */
internal fun isSelfHandoffService(
    deviceType: String,
    resolvedDeviceId: String,
    serviceName: String,
    selfDeviceId: String?,
    selfServiceName: String?,
): Boolean {
    if (!selfDeviceId.isNullOrBlank() &&
        resolvedDeviceId.isNotBlank() &&
        resolvedDeviceId == selfDeviceId
    ) {
        return true
    }
    return deviceType == "tv" &&
        !selfServiceName.isNullOrBlank() &&
        serviceName.equals(selfServiceName, ignoreCase = true)
}

/** Preserve strict identity checks when available; transfer IDs are still checked independently. */
internal fun isExpectedHandoffResponder(
    expectedDeviceId: String,
    respondingDeviceId: String,
): Boolean =
    expectedDeviceId.isBlank() ||
        respondingDeviceId.isBlank() ||
        respondingDeviceId == expectedDeviceId

/**
 * Reads the stable identity from the phone's ordinary rejection reply to a non-play
 * probe. Existing receiver implementations reply with their device ID before they
 * ever dispatch a play task, so this remains compatible without a phone-side update.
 */
internal fun parseLegacyHandoffIdentityReply(line: String, expectedProbeId: String): String {
    val reply = JSONObject(line)
    if (reply.optInt("protocol", -1) != TvHandoffPayload.PROTOCOL_VERSION ||
        reply.optString("type") != "play_ack"
    ) {
        throw IOException("手机身份探测返回了不兼容的回执")
    }
    if (reply.optString("transferId") != expectedProbeId) {
        throw IOException("手机身份探测回执编号不匹配")
    }
    return reply.optString("deviceId").trim().takeIf { it.isNotBlank() }
        ?: throw IOException("手机身份探测回执未包含设备身份")
}

/** Latest outbound handoff result, persisted so diagnostics can inspect it after the chooser closes. */
data class TvHandoffResultRecord(
    val deviceName: String,
    val seriesId: String,
    val episode: Int,
    val success: Boolean,
    val outcomeUnknown: Boolean,
    val message: String,
    val completedAt: Long,
    val deviceType: String = "tv",
    val host: String = "",
    val port: Int = 0,
    val errorTypes: String = "",
) {
    fun diagnosticSummary(): String {
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(java.util.Date(completedAt))
        val status = when {
            success -> "成功"
            outcomeUnknown -> "结果未知"
            else -> "失败"
        }
        val endpoint = if (host.isNotBlank() && port > 0) "$host:$port" else host.ifBlank { "unknown" }
        val err = if (errorTypes.isNotBlank()) " · error_types=$errorTypes" else ""
        return "$time · $status · $deviceType/$deviceName ($endpoint) · $seriesId#$episode · $message$err"
    }

    companion object {
        private const val PREFS = "tv_handoff_result"

        fun save(
            context: Context,
            deviceName: String,
            payload: TvHandoffPayload,
            success: Boolean,
            outcomeUnknown: Boolean,
            message: String,
            deviceType: String = "tv",
            host: String = "",
            port: Int = 0,
            errorTypes: String = "",
        ): TvHandoffResultRecord {
            val fallbackName = if (deviceType == "phone") "手机" else "电视"
            val record = TvHandoffResultRecord(
                deviceName = deviceName.ifBlank { fallbackName },
                seriesId = payload.seriesId,
                episode = payload.episode,
                success = success,
                outcomeUnknown = outcomeUnknown,
                message = message.ifBlank { if (success) "目标设备已确认接收任务" else "交接失败" },
                completedAt = System.currentTimeMillis(),
                deviceType = deviceType.ifBlank { "tv" },
                host = host.trim(),
                port = port,
                errorTypes = errorTypes.trim(),
            )
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("device_name", record.deviceName)
                .putString("series_id", record.seriesId)
                .putInt("episode", record.episode)
                .putBoolean("success", record.success)
                .putBoolean("outcome_unknown", record.outcomeUnknown)
                .putString("message", record.message)
                .putLong("completed_at", record.completedAt)
                .putString("device_type", record.deviceType)
                .putString("host", record.host)
                .putInt("port", record.port)
                .putString("error_types", record.errorTypes)
                .apply()
            return record
        }

        fun load(context: Context): TvHandoffResultRecord? {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val seriesId = prefs.getString("series_id", null)?.takeIf { it.isNotBlank() } ?: return null
            val episode = prefs.getInt("episode", 0).takeIf { it > 0 } ?: return null
            val completedAt = prefs.getLong("completed_at", 0L).takeIf { it > 0L } ?: return null
            return TvHandoffResultRecord(
                deviceName = prefs.getString("device_name", "电视").orEmpty().ifBlank { "电视" },
                seriesId = seriesId,
                episode = episode,
                success = prefs.getBoolean("success", false),
                outcomeUnknown = prefs.getBoolean("outcome_unknown", false),
                message = prefs.getString("message", "").orEmpty(),
                completedAt = completedAt,
                deviceType = prefs.getString("device_type", "tv").orEmpty().ifBlank { "tv" },
                host = prefs.getString("host", "").orEmpty(),
                port = prefs.getInt("port", 0),
                errorTypes = prefs.getString("error_types", "").orEmpty(),
            )
        }
    }
}

class TvHandoffException(
    message: String,
    val outcomeUnknown: Boolean,
    cause: Throwable? = null,
) : Exception(message, cause)

class TvDiscovery(
    context: Context,
    private val selfDeviceId: String? = null,
    private val selfServiceName: String? = null,
) {
    companion object {
        const val SERVICE_TYPE = "_hongguotv._tcp."
        const val PHONE_SERVICE_TYPE = "_kaixinguo-handoff._tcp."
        private const val TAG = "KxgTvDiscovery"
        internal const val RESOLVE_TIMEOUT_MS = 4_000L
    }

    private data class PendingResolve(
        val key: String,
        val deviceType: String,
        val serviceInfo: NsdServiceInfo,
        val generation: Long,
    )

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val devices = ConcurrentHashMap<String, TvDevice>()
    private val resolveLock = Any()
    // Android 6–11 may permit only one resolveService request at a time.
    private val queuedOrResolving = HashSet<String>()
    private val discoveredKeys = HashSet<String>()
    private val resolveQueue = ArrayDeque<PendingResolve>()
    private var resolveInFlight = false
    private var activeCompletion: AtomicBoolean? = null
    private var activeTimeoutTask: Runnable? = null
    private val discoveryListeners = java.util.concurrent.CopyOnWriteArrayList<NsdManager.DiscoveryListener>()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var discoveryGeneration = 0L
    @Volatile private var onChanged: ((List<TvDevice>) -> Unit)? = null
    @Volatile private var onError: ((String) -> Unit)? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start(changed: (List<TvDevice>) -> Unit, failed: (String) -> Unit) {
        stop()
        val generation = discoveryGeneration
        devices.clear()
        onChanged = changed
        onError = failed
        handoffDebug { "discover_start gen=$generation self_fp=${DebugCenter.shortFingerprint(selfDeviceId)}" }
        acquireMulticastLock()
        startType(SERVICE_TYPE, "tv", generation)
        startType(PHONE_SERVICE_TYPE, "phone", generation)
    }

    private fun acquireMulticastLock() {
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifi == null) {
                handoffDebug { "multicast_lock=unavailable" }
                return
            }
            val lock = wifi.createMulticastLock(TAG).apply { setReferenceCounted(false) }
            multicastLock = lock
            lock.acquire()
            handoffDebug { "multicast_lock=acquired" }
        } catch (error: Exception) {
            multicastLock = null
            Log.w(TAG, "Unable to acquire multicast lock", error)
            handoffDebug { "multicast_lock=failed error_types=${DebugCenter.errorTypeChain(error)}" }
        }
    }

    private fun releaseMulticastLock() {
        val lock = multicastLock ?: return
        multicastLock = null
        runCatching { if (lock.isHeld) lock.release() }
        handoffDebug { "multicast_lock=released" }
    }

    private fun startType(expectedServiceType: String, deviceType: String, generation: Long) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                handoffDebug { "nsd_started type=$deviceType service_type=$serviceType gen=$generation" }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (generation != discoveryGeneration) return
                if (!serviceInfo.serviceType.trimEnd('.')
                        .equals(expectedServiceType.trimEnd('.'), ignoreCase = true)
                ) return
                val key = "$deviceType|${serviceInfo.serviceName}"
                var enqueued = false
                synchronized(resolveLock) {
                    if (generation != discoveryGeneration) return
                    discoveredKeys.add(key)
                    if (queuedOrResolving.add(key)) {
                        resolveQueue.addLast(PendingResolve(key, deviceType, serviceInfo, generation))
                        enqueued = true
                    }
                    pumpNextResolveLocked(generation)
                }
                handoffDebug { "nsd_found type=$deviceType name=${serviceInfo.serviceName} enqueued=$enqueued gen=$generation" }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (generation != discoveryGeneration) return
                val key = "$deviceType|${serviceInfo.serviceName}"
                synchronized(resolveLock) {
                    discoveredKeys.remove(key)
                    val iterator = resolveQueue.iterator()
                    while (iterator.hasNext()) {
                        if (iterator.next().key == key) {
                            iterator.remove()
                            queuedOrResolving.remove(key)
                        }
                    }
                    // Keep the in-flight slot until its callback/timeout arrives.
                    devices.entries.toList().forEach { entry ->
                        val device = entry.value
                        if (device.serviceName == serviceInfo.serviceName && device.deviceType == deviceType) {
                            devices.remove(entry.key, device)
                        }
                    }
                }
                handoffDebug { "nsd_lost type=$deviceType name=${serviceInfo.serviceName} gen=$generation" }
                if (generation == discoveryGeneration) publish(generation)
            }

            override fun onDiscoveryStopped(serviceType: String) {
                handoffDebug { "nsd_stopped type=$deviceType service_type=$serviceType gen=$generation" }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                handoffDebug { "nsd_start_failed type=$deviceType service_type=$serviceType error_code=$errorCode gen=$generation" }
                if (generation != discoveryGeneration) {
                    discoveryListeners.remove(this)
                    return
                }
                reportError(generation, "无法搜索${if (deviceType == "phone") "手机" else "电视"}（错误 $errorCode）")
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListeners.remove(this)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                handoffDebug { "nsd_stop_failed type=$deviceType service_type=$serviceType error_code=$errorCode gen=$generation" }
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListeners.remove(this)
            }
        }
        discoveryListeners += listener
        try {
            manager.discoverServices(expectedServiceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (error: Exception) {
            discoveryListeners.remove(listener)
            handoffDebug { "nsd_discover_threw type=$deviceType error_types=${DebugCenter.errorTypeChain(error)} gen=$generation" }
            if (generation == discoveryGeneration) reportError(generation, error.message ?: "无法启动局域网搜索")
        }
    }

    /** Called with resolveLock held; only one resolveService request is outstanding. */
    private fun pumpNextResolveLocked(generation: Long) {
        if (generation != discoveryGeneration || resolveInFlight) return
        while (resolveQueue.isNotEmpty()) {
            val pending = resolveQueue.removeFirst()
            if (pending.generation != discoveryGeneration || !discoveredKeys.contains(pending.key)) {
                queuedOrResolving.remove(pending.key)
                continue
            }
            resolveInFlight = true
            val completed = AtomicBoolean(false)
            activeCompletion = completed
            lateinit var timeoutTask: Runnable
            timeoutTask = Runnable {
                finishResolve(pending, completed, timeoutTask, info = null, timedOut = true)
            }
            activeTimeoutTask = timeoutTask
            mainHandler.postDelayed(timeoutTask, RESOLVE_TIMEOUT_MS)
            try {
                manager.resolveService(pending.serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        finishResolve(pending, completed, timeoutTask, info = null, errorCode = errorCode)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        finishResolve(pending, completed, timeoutTask, info = info)
                    }
                })
            } catch (error: Exception) {
                finishResolve(pending, completed, timeoutTask, info = null, failure = error)
            }
            return
        }
    }

    private fun finishResolve(
        pending: PendingResolve,
        completed: AtomicBoolean,
        timeoutTask: Runnable,
        info: NsdServiceInfo?,
        errorCode: Int? = null,
        failure: Throwable? = null,
        timedOut: Boolean = false,
    ) {
        if (!completed.compareAndSet(false, true)) return
        mainHandler.removeCallbacks(timeoutTask)
        var changed = false
        synchronized(resolveLock) {
            if (activeCompletion === completed) {
                activeCompletion = null
                activeTimeoutTask = null
                resolveInFlight = false
            }
            queuedOrResolving.remove(pending.key)
            if (pending.generation == discoveryGeneration) {
                if (info != null && discoveredKeys.contains(pending.key)) {
                    val device = toDevice(info, pending.deviceType)
                    if (device != null) {
                        devices[device.key] = device
                        changed = true
                        val txtCount = runCatching { info.attributes.size }.getOrDefault(-1)
                        handoffDebug {
                            "nsd_resolved type=${device.deviceType} name=${device.serviceName} " +
                                "host=${device.host} port=${device.port} label=${device.displayName} " +
                                "code=${device.shortCode.ifBlank { "none" }} " +
                                "device_fp=${DebugCenter.shortFingerprint(device.deviceId)} txt_count=$txtCount"
                        }
                    }
                } else if (info != null) {
                    handoffDebug { "nsd_resolve_discarded_lost type=${pending.deviceType} name=${pending.serviceInfo.serviceName}" }
                } else if (timedOut) {
                    Log.w(TAG, "Resolve timed out: ${pending.serviceInfo.serviceName}")
                    handoffDebug { "nsd_resolve_timeout type=${pending.deviceType} name=${pending.serviceInfo.serviceName} timeout_ms=$RESOLVE_TIMEOUT_MS" }
                } else if (failure != null) {
                    Log.w(TAG, "Unable to resolve ${pending.serviceInfo.serviceName}", failure)
                    handoffDebug { "nsd_resolve_threw type=${pending.deviceType} name=${pending.serviceInfo.serviceName} error_types=${DebugCenter.errorTypeChain(failure)}" }
                } else if (errorCode != null) {
                    Log.d(TAG, "Resolve failed: ${pending.serviceInfo.serviceName} ($errorCode)")
                    handoffDebug { "nsd_resolve_failed type=${pending.deviceType} name=${pending.serviceInfo.serviceName} error_code=$errorCode" }
                }
                pumpNextResolveLocked(pending.generation)
            }
        }
        if (changed && pending.generation == discoveryGeneration) publish(pending.generation)
    }

    private fun toDevice(info: NsdServiceInfo, deviceType: String): TvDevice? {
        val host = info.host?.hostAddress
        if (host.isNullOrBlank()) {
            handoffDebug { "nsd_resolve_discarded reason=missing_host type=$deviceType name=${info.serviceName}" }
            return null
        }
        if (info.port !in 1..65535) {
            handoffDebug { "nsd_resolve_discarded reason=invalid_port type=$deviceType name=${info.serviceName} port=${info.port}" }
            return null
        }
        // Keep identity genuinely absent if this Android build drops all mDNS TXT attributes.
        val deviceId = attribute(info, "deviceid")
        if (isSelfHandoffService(deviceType, deviceId, info.serviceName, selfDeviceId, selfServiceName)) {
            val txtCount = runCatching { info.attributes.size }.getOrDefault(-1)
            handoffDebug {
                "nsd_resolve_discarded reason=self_device type=$deviceType name=${info.serviceName} txt_count=$txtCount"
            }
            return null
        }
        return TvDevice(
            deviceId = deviceId,
            displayName = RelayDeviceNames.discoveredDisplayName(
                attribute(info, "label"), attribute(info, "manufacturer"),
                attribute(info, "model"), deviceType == "phone", info.serviceName,
            ),
            manufacturer = attribute(info, "manufacturer"),
            model = attribute(info, "model"),
            shortCode = attribute(info, "code"),
            serviceName = info.serviceName,
            host = host,
            port = info.port,
            deviceType = deviceType,
        )
    }

    fun stop() {
        val hadListeners = discoveryListeners.isNotEmpty() || multicastLock != null
        discoveryGeneration++
        if (hadListeners) handoffDebug { "discover_stop gen=$discoveryGeneration" }
        synchronized(resolveLock) {
            activeTimeoutTask?.let(mainHandler::removeCallbacks)
            activeTimeoutTask = null
            activeCompletion?.set(true)
            activeCompletion = null
            resolveInFlight = false
            resolveQueue.clear()
            queuedOrResolving.clear()
            discoveredKeys.clear()
        }
        val listeners = discoveryListeners.toList()
        discoveryListeners.clear()
        listeners.forEach { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
        releaseMulticastLock()
        onChanged = null
        onError = null
    }

    /** Compose callbacks are always delivered on main, and obsolete discovery generations are ignored. */
    private fun publish(generation: Long) {
        mainHandler.post {
            if (generation != discoveryGeneration) return@post
            val snapshot = devices.values.sortedBy {
                (if (it.deviceType == "phone") "0" else "1") + it.displayName.lowercase(Locale.ROOT)
            }
            onChanged?.invoke(snapshot)
        }
    }

    private fun reportError(generation: Long, message: String) {
        mainHandler.post {
            if (generation == discoveryGeneration) onError?.invoke(message)
        }
    }

    private fun attribute(info: NsdServiceInfo, key: String): String =
        runCatching { info.attributes[key]?.toString(Charsets.UTF_8).orEmpty() }.getOrDefault("").trim()
}

/** Bounded UTF-8 line reader for LAN responses; the limit is measured in bytes. */
internal class BoundedLineTooLongException(maxBytes: Int) : IOException("响应行超过 $maxBytes 字节")

internal fun readBoundedUtf8Line(input: InputStream, maxBytes: Int): String? {
    require(maxBytes > 0) { "maxBytes must be positive" }
    val output = ByteArrayOutputStream(minOf(maxBytes, 1024))
    while (true) {
        val next = input.read()
        if (next < 0) return if (output.size() == 0) null else output.toByteArray().toString(Charsets.UTF_8)
        if (next == 10) return output.toByteArray().toString(Charsets.UTF_8)
        if (next == 13) continue
        if (output.size() >= maxBytes) throw BoundedLineTooLongException(maxBytes)
        output.write(next)
    }
}

private fun resolvePhoneDeviceId(device: TvDevice, probeId: String): String {
    val socket = Socket()
    try {
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(device.host, device.port), 4_000)
        socket.soTimeout = 3_000
        val request = JSONObject()
            .put("protocol", TvHandoffPayload.PROTOCOL_VERSION)
            .put("type", "device_info")
            .put("transferId", probeId)
            .put("targetDeviceId", "")
            .toString() + "\n"
        socket.getOutputStream().write(request.toByteArray(Charsets.UTF_8))
        socket.getOutputStream().flush()
        val reply = readBoundedUtf8Line(socket.getInputStream(), 8_192)
            ?: throw IOException("手机身份探测没有收到回执")
        return parseLegacyHandoffIdentityReply(reply, probeId)
    } finally {
        runCatching { socket.close() }
    }
}

object TvHandoffClient {

    suspend fun send(device: TvDevice, payload: TvHandoffPayload): TvHandoffResponse =
        withContext(Dispatchers.IO) {
            val transferId = UUID.randomUUID().toString()
            val transferFp = DebugCenter.shortFingerprint(transferId)
            var targetDeviceId = device.deviceId.trim()
            var targetFp = DebugCenter.shortFingerprint(targetDeviceId)
            val peerLabel = if (device.deviceType == "phone") "手机" else "电视"
            val startedAt = SystemClock.elapsedRealtime()
            val socket = Socket()
            var requestSent = false
            handoffDebug {
                "send_start type=${device.deviceType} service=${device.serviceName} host=${device.host} " +
                    "port=${device.port} target_fp=$targetFp transfer_fp=$transferFp " +
                    "series=${payload.seriesId} ep=${payload.episode} pos_ms=${payload.positionMs}"
            }
            try {
                if (targetDeviceId.isBlank() && device.deviceType == "phone") {
                    val probeId = UUID.randomUUID().toString()
                    val probeStartedAt = SystemClock.elapsedRealtime()
                    handoffDebug {
                        "identity_probe_start type=phone service=${device.serviceName} host=${device.host} " +
                            "port=${device.port} probe_fp=${DebugCenter.shortFingerprint(probeId)}"
                    }
                    targetDeviceId = try {
                        resolvePhoneDeviceId(device, probeId)
                    } catch (error: Exception) {
                        handoffDebug {
                            "identity_probe_failed elapsed_ms=${(SystemClock.elapsedRealtime() - probeStartedAt).coerceAtLeast(0L)} " +
                                "error_types=${DebugCenter.errorTypeChain(error)} probe_fp=${DebugCenter.shortFingerprint(probeId)}"
                        }
                        throw TvHandoffException("无法读取手机接力身份，尚未发送播放任务", false, error)
                    }
                    targetFp = DebugCenter.shortFingerprint(targetDeviceId)
                    handoffDebug {
                        "identity_probe_done elapsed_ms=${(SystemClock.elapsedRealtime() - probeStartedAt).coerceAtLeast(0L)} " +
                            "target_fp=$targetFp probe_fp=${DebugCenter.shortFingerprint(probeId)}"
                    }
                }
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(device.host, device.port), 4_000)
                val connectMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                handoffDebug { "tcp_connected host=${device.host} port=${device.port} elapsed_ms=$connectMs transfer_fp=$transferFp" }
                socket.soTimeout = 42_000
                val body = payload.toJson(transferId, targetDeviceId).toString() + "\n"
                val encoded = body.toByteArray(Charsets.UTF_8)
                socket.getOutputStream().write(encoded)
                socket.getOutputStream().flush()
                requestSent = true
                handoffDebug { "payload_sent bytes=${encoded.size} transfer_fp=$transferFp" }

                val replyStartedAt = SystemClock.elapsedRealtime()
                val line = try {
                    readBoundedUtf8Line(socket.getInputStream(), 8_192)
                } catch (error: BoundedLineTooLongException) {
                    throw TvHandoffException("目标${peerLabel}返回的数据过长", true, error)
                } ?: throw TvHandoffException("目标${peerLabel}没有返回交接结果", true)
                val replyMs = (SystemClock.elapsedRealtime() - replyStartedAt).coerceAtLeast(0L)
                val reply = JSONObject(line)
                val transferMatch = reply.optString("transferId") == transferId
                val respondingDevice = reply.optString("deviceId")
                val deviceMatch = isExpectedHandoffResponder(targetDeviceId, respondingDevice)
                val accepted = reply.optBoolean("accepted", false)
                val message = reply.optString("message").ifBlank {
                    if (accepted) "目标${peerLabel}已接受接力任务" else "目标${peerLabel}无法播放该内容"
                }
                handoffDebug {
                    "reply_received reply_ms=$replyMs bytes=${line.toByteArray(Charsets.UTF_8).size} " +
                        "transfer_id_match=$transferMatch device_id_match=$deviceMatch " +
                        "resp_fp=${DebugCenter.shortFingerprint(respondingDevice)} accepted=$accepted " +
                        "transfer_fp=$transferFp message=$message"
                }
                if (!transferMatch) {
                    throw TvHandoffException("目标${peerLabel}返回的交接编号不匹配", true)
                }
                if (!deviceMatch) {
                    throw TvHandoffException("响应来自另一台设备，播放结果未知", true)
                }
                TvHandoffResponse(accepted = accepted, message = message)
            } catch (e: TvHandoffException) {
                val totalMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                handoffDebug {
                    "send_failed stage=${if (requestSent) "await_reply" else "connect_or_write"} " +
                        "elapsed_ms=$totalMs outcome_unknown=${e.outcomeUnknown} " +
                        "error_types=${DebugCenter.errorTypeChain(e.cause ?: e)} transfer_fp=$transferFp message=${e.message}"
                }
                throw e
            } catch (e: SocketTimeoutException) {
                val totalMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                handoffDebug {
                    "send_failed stage=${if (requestSent) "await_reply_timeout" else "connect_timeout"} " +
                        "elapsed_ms=$totalMs outcome_unknown=$requestSent " +
                        "error_types=${DebugCenter.errorTypeChain(e)} transfer_fp=$transferFp"
                }
                throw TvHandoffException(
                    if (requestSent) "目标${peerLabel}可能已经开始播放，但回执超时；请检查设备" else "连接${peerLabel}超时",
                    outcomeUnknown = requestSent,
                    cause = e,
                )
            } catch (e: Exception) {
                val totalMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                handoffDebug {
                    "send_failed stage=${if (requestSent) "await_reply" else "connect_or_write"} " +
                        "elapsed_ms=$totalMs outcome_unknown=$requestSent " +
                        "error_types=${DebugCenter.errorTypeChain(e)} transfer_fp=$transferFp"
                }
                throw TvHandoffException(
                    if (requestSent) "连接中断，目标${peerLabel}是否开始播放暂时无法确认" else (e.message ?: "无法连接$peerLabel"),
                    outcomeUnknown = requestSent,
                    cause = e,
                )
            } finally {
                runCatching { socket.close() }
            }
        }
}


/** Human-friendly peer names; the existing relay ID and short code remain unchanged. */
internal object RelayDeviceNames {
    private val modelNames = mapOf(
        "22041211AC" to "Redmi K50",
        "22011211C" to "Redmi K50 Pro",
        "21121210C" to "Redmi K50 Gaming",
        "22081212C" to "Redmi K50 Ultra",
        "23013RK75C" to "Redmi K60",
        "22127RK46C" to "Redmi K60 Pro",
        "22122RK93C" to "Redmi K60E",
        "23078RKD5C" to "Redmi K60 Ultra",
        "23113RKC6C" to "Redmi K70",
        "23117RK66C" to "Redmi K70 Pro",
        "2311DRK48C" to "Redmi K70E",
        "2407FRK8EC" to "Redmi K70 Ultra",
        "24117RK2CC" to "REDMI K80",
        "24122RKC7C" to "REDMI K80 Pro",
        "24127RK2CC" to "REDMI K80 Pro ALSC",
        "25060RK16C" to "REDMI K80 Ultra",
        "2510DRK44C" to "REDMI K90",
        "25102RKBEC" to "REDMI K90 Pro Max",
        "25102RK69C" to "REDMI K90 Pro Max ALSC",
        "2604FRK1EC" to "REDMI K90 Max",
    )

    private fun mappedModel(value: String): String? {
        val normalized = value.trim().uppercase(java.util.Locale.ROOT)
        return modelNames[normalized] ?: modelNames[normalized.substringAfterLast(' ').trim()]
    }

    private fun friendlyPhoneServiceName(serviceName: String): String {
        val clean = serviceName.trim()
        if (clean.isBlank()) return "未知设备"
        return when {
            clean.startsWith("kaixinguo-", ignoreCase = true) -> {
                val suffix = clean.substringAfter('-', "").trim()
                if (suffix.isNotEmpty()) "开心果 ($suffix)" else "开心果"
            }
            clean.startsWith("beixiaoguo-", ignoreCase = true) -> {
                val suffix = clean.substringAfter('-', "").trim()
                if (suffix.isNotEmpty()) "贝小果 ($suffix)" else "贝小果"
            }
            else -> clean
        }
    }

    fun discoveredDisplayName(label: String, manufacturer: String, model: String, isPhone: Boolean, serviceName: String): String {
        if (!isPhone) return label.trim().ifBlank { serviceName }
        val cleanLabel = label.trim()
        val generic = setOf(
            "", "开心果 Android", "贝小果 Android", "贝小果 iOS", "贝小果 iOS 16.1",
            "iPhone/iPad", "Android 手机", "手机", "Phone", "Android Phone",
        ).map { it.lowercase(Locale.ROOT) }.toSet()
        if (cleanLabel.isNotBlank() && cleanLabel.lowercase(Locale.ROOT) !in generic) return cleanLabel
        return mappedModel(model)
            ?: model.trim().takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) !in generic }
            ?: manufacturer.trim().takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) !in generic }
                ?.let { "$it 手机" }
            ?: friendlyPhoneServiceName(serviceName)
    }

    fun detail(
        displayName: String,
        manufacturer: String,
        model: String,
        shortCode: String,
        isPhone: Boolean,
        host: String = "",
    ): String {
        val code = shortCode.trim().takeIf { it.isNotEmpty() }?.let { "编号 $it" }
        val cleanHost = host.trim().takeIf { it.isNotEmpty() }
        if (isPhone) return code ?: cleanHost.orEmpty()
        return listOf(
            manufacturer.trim().takeIf { it.isNotEmpty() },
            model.trim().takeIf { it.isNotEmpty() && !it.equals(displayName, ignoreCase = true) },
            code,
            if (code == null) cleanHost else null,
        ).filterNotNull().joinToString(" · ")
    }
}

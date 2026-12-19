package com.xiaobei206.hongguotvnext.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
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
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun preferredNsdHostAddress(info: NsdServiceInfo): String? {
    val candidates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        runCatching { info.hostAddresses }.getOrNull().orEmpty()
    } else {
        @Suppress("DEPRECATION")
        listOfNotNull(info.host)
    }
    return selectPreferredNsdHostAddress(candidates)
}

internal fun selectPreferredNsdHostAddress(candidates: List<InetAddress>): String? {
    val selected = candidates.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        ?: candidates.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        ?: candidates.firstOrNull { !it.isLoopbackAddress }
        ?: candidates.firstOrNull()
        ?: return null
    val raw = selected.hostAddress?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (selected.isLinkLocalAddress) raw else raw.substringBefore('%')
}

internal fun hydrationFallbackLabel(
    initialDisplayName: String,
    initialServiceName: String,
    initialModel: String,
    initialInfoHydrated: Boolean,
    mergedModel: String,
): String {
    val initialWasFallbackServiceName = initialModel.isBlank() && !initialInfoHydrated &&
        (initialDisplayName == initialServiceName ||
            initialDisplayName.startsWith("开心果 (") ||
            initialDisplayName.startsWith("贝小果 ("))
    return if (initialWasFallbackServiceName && mergedModel.isNotBlank()) "" else initialDisplayName
}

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
    val platform: String = "",
    val appName: String = "",
    val infoHydrated: Boolean = false,
) {
    val key: String get() = "${normalizedDeviceType()}:" + deviceId.ifBlank { serviceName }
    val isTv: Boolean get() = normalizedDeviceType() == "tv"
    val kindLabel: String get() = RelayDeviceNames.deviceKindLabel(deviceType)
    val detail: String
        get() = RelayDeviceNames.detail(
            displayName = displayName,
            manufacturer = manufacturer,
            model = model,
            shortCode = shortCode,
            isPhone = !isTv,
            host = host,
            appName = appName,
        )

    private fun normalizedDeviceType(): String = when (deviceType.lowercase(Locale.ROOT)) {
        "tv" -> "tv"
        "tablet" -> "tablet"
        else -> "phone"
    }
}

/** Structured peer metadata obtained via TCP device_info (with legacy fallback). */
internal data class PeerDeviceInfo(
    val deviceId: String,
    val displayName: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val shortCode: String = "",
    val deviceType: String = "",
    val platform: String = "",
    val appName: String = "",
    val appVersion: String = "",
    val legacyReply: Boolean = false,
)

data class TvHandoffPayload(
    val seriesId: String,
    val episode: Int,
    val positionMs: Long,
    val seriesTitle: String = "",
    val senderName: String = "",
    val senderDeviceId: String = "",
    val senderDeviceType: String = "tv",
) {
    fun toJson(transferId: String, targetDeviceId: String): JSONObject = JSONObject()
        .put("protocol", PROTOCOL_VERSION)
        .put("type", "play")
        .put("transferId", transferId)
        .put("targetDeviceId", targetDeviceId)
        .put("seriesId", seriesId)
        .put("episode", episode)
        .put("positionMs", positionMs.coerceAtLeast(0L))
        .apply {
            if (seriesTitle.isNotBlank()) put("seriesTitle", seriesTitle.take(120))
            if (senderName.isNotBlank()) put("senderName", senderName.take(60))
            if (senderDeviceId.isNotBlank()) put("senderDeviceId", senderDeviceId.take(80))
            if (senderDeviceType.isNotBlank()) put("senderDeviceType", senderDeviceType.take(24))
            put("senderPlatform", "android-tv")
        }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("series_id", seriesId)
            .putString("series_title", seriesTitle)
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
            return TvHandoffPayload(
                seriesId = id,
                episode = episode,
                positionMs = prefs.getLong("position_ms", 0L).coerceAtLeast(0L),
                seriesTitle = prefs.getString("series_title", "").orEmpty(),
            )
        }
    }
}

data class TvHandoffResponse(
    val accepted: Boolean,
    val message: String,
    val state: String = if (accepted) "playing" else "rejected",
    val deviceId: String = "",
    val displayName: String = "",
    val deviceType: String = "",
    val seriesTitle: String = "",
    val episode: Int = 0,
    val positionMs: Long = 0L,
)

private inline fun handoffDebug(message: () -> String) {
    if (DebugCenter.isEnabled(DebugCategory.HANDOFF)) {
        DebugCenter.record(DebugCategory.HANDOFF, "接力: ${message()}")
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

internal fun parsePlayAckResponse(
    line: String,
    expectedTransferId: String,
    expectedDeviceId: String,
    fallbackDisplayName: String,
    fallbackDeviceType: String,
    payload: TvHandoffPayload,
    peerLabel: String,
): TvHandoffResponse {
    val reply = JSONObject(line)
    if (reply.optInt("protocol", -1) != TvHandoffPayload.PROTOCOL_VERSION) {
        throw TvHandoffException("目标${peerLabel}返回了不兼容的协议版本", true)
    }
    if (reply.optString("type").trim() != "play_ack") {
        throw TvHandoffException("目标${peerLabel}返回了非预期回执类型", true)
    }
    if (reply.optString("transferId") != expectedTransferId) {
        throw TvHandoffException("目标${peerLabel}返回的交接编号不匹配", true)
    }
    val respondingDevice = reply.optString("deviceId").trim()
    if (!isExpectedHandoffResponder(expectedDeviceId, respondingDevice)) {
        throw TvHandoffException("响应来自另一台设备，播放结果未知", true)
    }
    val rawState = reply.optString("state").trim().lowercase(Locale.ROOT)
    var accepted = reply.optBoolean("accepted", false)
    if (accepted && rawState != "playing") accepted = false
    val replyState = rawState.ifBlank { if (accepted) "playing" else "rejected" }
    val replyDisplayName = reply.optString("displayName").trim().ifBlank { fallbackDisplayName }
    val replyDeviceType = reply.optString("deviceType").trim().ifBlank { fallbackDeviceType }
    val replyTitle = reply.optString("seriesTitle").trim().ifBlank { payload.seriesTitle }
    val replyEpisode = reply.optInt("episode", 0).takeIf { it > 0 } ?: payload.episode
    val replyPositionMs = reply.optLong("positionMs", -1L).takeIf { it >= 0L } ?: payload.positionMs
    val message = reply.optString("message").trim().ifBlank {
        if (accepted) {
            val titlePart = replyTitle.takeIf { it.isNotBlank() }?.let { "《$it》" }.orEmpty()
            val posPart = if (replyPositionMs > 0L) " (${RelayDeviceNames.formatPositionMs(replyPositionMs)})" else ""
            "$replyDisplayName 已开始播放${titlePart}第 ${replyEpisode} 集$posPart"
        } else {
            "目标${peerLabel}无法播放该内容"
        }
    }
    return TvHandoffResponse(
        accepted = accepted,
        message = message,
        state = replyState,
        deviceId = respondingDevice.ifBlank { expectedDeviceId },
        displayName = replyDisplayName,
        deviceType = replyDeviceType,
        seriesTitle = replyTitle,
        episode = replyEpisode,
        positionMs = replyPositionMs,
    )
}

/**
 * Parses either a unified `device_info_ack` or a legacy rejection reply so new clients
 * interoperate with both updated and older receivers.
 */
internal fun parseDeviceInfoReply(line: String, expectedProbeId: String): PeerDeviceInfo {
    val reply = JSONObject(line)
    if (reply.optInt("protocol", -1) != TvHandoffPayload.PROTOCOL_VERSION) {
        throw IOException("设备信息探测返回了不兼容的协议版本")
    }
    val type = reply.optString("type").trim()
    val replyTransferId = reply.optString("transferId").trim()
    val deviceId = reply.optString("deviceId").trim()

    if (type == "device_info_ack") {
        if (replyTransferId != expectedProbeId) {
            throw IOException("设备信息探测回执编号不匹配")
        }
        if (deviceId.isBlank()) {
            throw IOException("设备信息探测回执未包含设备身份")
        }
        return PeerDeviceInfo(
            deviceId = deviceId,
            displayName = reply.optString("displayName").trim(),
            manufacturer = reply.optString("manufacturer").trim(),
            model = reply.optString("model").trim(),
            shortCode = reply.optString("shortCode").trim(),
            deviceType = reply.optString("deviceType").trim(),
            platform = reply.optString("platform").trim(),
            appName = reply.optString("appName").trim(),
            appVersion = reply.optString("appVersion").trim(),
            legacyReply = false,
        )
    }

    // Legacy phone receiver replies `play_ack` echoing transferId + deviceId.
    if (type == "play_ack") {
        if (replyTransferId != expectedProbeId) {
            throw IOException("手机身份探测回执编号不匹配")
        }
        if (deviceId.isBlank()) {
            throw IOException("手机身份探测回执未包含设备身份")
        }
        return PeerDeviceInfo(deviceId = deviceId, legacyReply = true)
    }

    // Legacy TV receiver replies without `type` and with empty `transferId`, but still returns `deviceId`.
    if (type.isEmpty() && replyTransferId.isEmpty() && deviceId.isNotBlank()) {
        return PeerDeviceInfo(deviceId = deviceId, deviceType = "tv", legacyReply = true)
    }

    throw IOException("设备身份探测返回了无法识别的回执")
}

/** Kept for compatibility with existing callers and regression tests. */
internal fun parseLegacyHandoffIdentityReply(line: String, expectedProbeId: String): String =
    parseDeviceInfoReply(line, expectedProbeId).deviceId

/** Latest outbound / inbound handoff result, persisted for UI echo and diagnostics. */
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
    val direction: String = "outbound",
    val seriesTitle: String = "",
    val positionMs: Long = 0L,
) {
    fun diagnosticSummary(): String {
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(java.util.Date(completedAt))
        val status = when {
            success -> "成功"
            outcomeUnknown -> "结果未知"
            else -> "失败"
        }
        val dir = if (direction == "inbound") "入站" else "出站"
        val endpoint = if (host.isNotBlank() && port > 0) "$host:$port" else host.ifBlank { "unknown" }
        val titlePart = seriesTitle.takeIf { it.isNotBlank() }?.let { "《$it》" }.orEmpty()
        val posPart = if (positionMs > 0L) " @${RelayDeviceNames.formatPositionMs(positionMs)}" else ""
        val err = if (errorTypes.isNotBlank()) " · error_types=$errorTypes" else ""
        return "$time · $dir$status · $deviceType/$deviceName ($endpoint) · $titlePart$seriesId#$episode$posPart · $message$err"
    }

    fun uiSummaryLine(): String {
        val dirLabel = if (direction == "inbound") "接收自" else "发送到"
        val status = when {
            success -> "成功"
            outcomeUnknown -> "待确认"
            else -> "失败"
        }
        val title = seriesTitle.ifBlank { "剧集 $seriesId" }
        val pos = if (positionMs > 0L) " · ${RelayDeviceNames.formatPositionMs(positionMs)}" else ""
        val time = java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US).format(java.util.Date(completedAt))
        return "$time · $dirLabel $deviceName（$status）· 《$title》第 $episode 集$pos"
    }

    companion object {
        private const val PREFS_OUTBOUND = "tv_handoff_result"
        private const val PREFS_INBOUND = "tv_handoff_inbound_result"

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
            direction: String = "outbound",
            seriesTitle: String = payload.seriesTitle,
        ): TvHandoffResultRecord {
            val fallbackName = RelayDeviceNames.deviceKindLabel(deviceType)
            val record = TvHandoffResultRecord(
                deviceName = deviceName.ifBlank { fallbackName },
                seriesId = payload.seriesId,
                episode = payload.episode,
                success = success,
                outcomeUnknown = outcomeUnknown,
                message = message.ifBlank { if (success) "目标设备已确认开始播放" else "交接失败" },
                completedAt = System.currentTimeMillis(),
                deviceType = deviceType.ifBlank { "tv" },
                host = host.trim(),
                port = port,
                errorTypes = errorTypes.trim(),
                direction = direction,
                seriesTitle = seriesTitle.trim(),
                positionMs = payload.positionMs.coerceAtLeast(0L),
            )
            val prefsName = if (direction == "inbound") PREFS_INBOUND else PREFS_OUTBOUND
            context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
                .putString("device_name", record.deviceName)
                .putString("series_id", record.seriesId)
                .putString("series_title", record.seriesTitle)
                .putInt("episode", record.episode)
                .putLong("position_ms", record.positionMs)
                .putBoolean("success", record.success)
                .putBoolean("outcome_unknown", record.outcomeUnknown)
                .putString("message", record.message)
                .putLong("completed_at", record.completedAt)
                .putString("device_type", record.deviceType)
                .putString("host", record.host)
                .putInt("port", record.port)
                .putString("error_types", record.errorTypes)
                .putString("direction", record.direction)
                .apply()
            return record
        }

        fun load(context: Context): TvHandoffResultRecord? = loadFrom(context, PREFS_OUTBOUND, "outbound")

        fun loadInbound(context: Context): TvHandoffResultRecord? = loadFrom(context, PREFS_INBOUND, "inbound")

        private fun loadFrom(context: Context, prefsName: String, defaultDirection: String): TvHandoffResultRecord? {
            val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            val seriesId = prefs.getString("series_id", null)?.takeIf { it.isNotBlank() } ?: return null
            val episode = prefs.getInt("episode", 0).takeIf { it > 0 } ?: return null
            val completedAt = prefs.getLong("completed_at", 0L).takeIf { it > 0L } ?: return null
            return TvHandoffResultRecord(
                deviceName = prefs.getString("device_name", "设备").orEmpty().ifBlank { "设备" },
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
                direction = prefs.getString("direction", defaultDirection).orEmpty().ifBlank { defaultDirection },
                seriesTitle = prefs.getString("series_title", "").orEmpty(),
                positionMs = prefs.getLong("position_ms", 0L).coerceAtLeast(0L),
            )
        }
    }
}

class TvHandoffException(
    message: String,
    val outcomeUnknown: Boolean,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Probes a peer's TCP `device_info` endpoint (side-effect free, bounded 2s connect / 2s read). */
internal fun queryPeerDeviceInfo(host: String, port: Int, probeId: String = UUID.randomUUID().toString()): PeerDeviceInfo {
    val socket = Socket()
    try {
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), 2_000)
        socket.soTimeout = 2_000
        val request = JSONObject()
            .put("protocol", TvHandoffPayload.PROTOCOL_VERSION)
            .put("type", "device_info")
            .put("transferId", probeId)
            .toString() + "\n"
        socket.getOutputStream().write(request.toByteArray(Charsets.UTF_8))
        socket.getOutputStream().flush()
        val reply = readBoundedUtf8Line(socket.getInputStream(), 8_192)
            ?: throw IOException("设备信息探测没有收到回执")
        return parseDeviceInfoReply(reply, probeId)
    } finally {
        runCatching { socket.close() }
    }
}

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

        /** Bounded daemon pool for fast TCP device_info hydration without blocking NSD resolve. */
        private val infoProbeExecutor = ThreadPoolExecutor(
            2,
            4,
            15L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(16),
            { task -> Thread(task, "hongguotv-device-info-probe").apply { isDaemon = true } },
            ThreadPoolExecutor.DiscardPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }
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
                    removeByServiceNameLocked(serviceInfo.serviceName, deviceType)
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
                @Suppress("DEPRECATION")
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
        var deviceToHydrate: TvDevice? = null
        synchronized(resolveLock) {
            if (activeCompletion === completed) {
                activeCompletion = null
                activeTimeoutTask = null
                resolveInFlight = false
            }
            queuedOrResolving.remove(pending.key)
            if (pending.generation == discoveryGeneration) {
                if (info != null && discoveredKeys.contains(pending.key)) {
                    val txtCount = runCatching { info.attributes.size }.getOrDefault(-1)
                    val device = toDevice(info, pending.deviceType, txtCount)
                    if (device != null) {
                        removeByServiceNameLocked(device.serviceName, pending.deviceType)
                        devices[device.key] = device
                        changed = true
                        if (shouldHydrateViaTcp(device, txtCount)) {
                            deviceToHydrate = device
                        }
                        handoffDebug {
                            "nsd_resolved type=${device.deviceType} name=${device.serviceName} " +
                                "host=${device.host} port=${device.port} label=${device.displayName} " +
                                "code=${device.shortCode.ifBlank { "none" }} " +
                                "device_fp=${DebugCenter.shortFingerprint(device.deviceId)} txt_count=$txtCount " +
                                "needs_info_probe=${deviceToHydrate != null}"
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
        deviceToHydrate?.let { target -> scheduleInfoHydration(pending, target) }
    }

    private fun shouldHydrateViaTcp(device: TvDevice, txtCount: Int): Boolean =
        txtCount <= 0 ||
            device.deviceId.isBlank() ||
            device.shortCode.isBlank() ||
            device.model.isBlank() ||
            device.appName.isBlank()

    private fun scheduleInfoHydration(pending: PendingResolve, initial: TvDevice) {
        infoProbeExecutor.execute {
            if (pending.generation != discoveryGeneration) return@execute
            val startedAt = SystemClock.elapsedRealtime()
            val probed = try {
                queryPeerDeviceInfo(initial.host, initial.port)
            } catch (error: Exception) {
                handoffDebug {
                    "discover_info_probe_failed service=${initial.serviceName} host=${initial.host} " +
                        "elapsed_ms=${(SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)} " +
                        "error_types=${DebugCenter.errorTypeChain(error)}"
                }
                return@execute
            }

            var updated = false
            synchronized(resolveLock) {
                if (pending.generation != discoveryGeneration || !discoveredKeys.contains(pending.key)) {
                    return@execute
                }
                val mergedType = probed.deviceType.ifBlank { initial.deviceType }
                val mergedId = probed.deviceId.ifBlank { initial.deviceId }
                if (isSelfHandoffService(mergedType, mergedId, initial.serviceName, selfDeviceId, selfServiceName)) {
                    removeByServiceNameLocked(initial.serviceName, pending.deviceType)
                    updated = true
                    handoffDebug {
                        "discover_info_probe_discarded_self service=${initial.serviceName} " +
                            "device_fp=${DebugCenter.shortFingerprint(mergedId)}"
                    }
                } else {
                    val mergedManufacturer = probed.manufacturer.ifBlank { initial.manufacturer }
                    val mergedModel = probed.model.ifBlank { initial.model }
                    val mergedShortCode = probed.shortCode.ifBlank { initial.shortCode }
                    val mergedPlatform = probed.platform.ifBlank { initial.platform }
                    val mergedAppName = probed.appName.ifBlank { initial.appName }
                    val fallbackLabel = hydrationFallbackLabel(
                        initialDisplayName = initial.displayName,
                        initialServiceName = initial.serviceName,
                        initialModel = initial.model,
                        initialInfoHydrated = initial.infoHydrated,
                        mergedModel = mergedModel,
                    )
                    val mergedDisplayName = RelayDeviceNames.discoveredDisplayName(
                        label = probed.displayName.ifBlank { fallbackLabel },
                        manufacturer = mergedManufacturer,
                        model = mergedModel,
                        isPhone = mergedType != "tv",
                        serviceName = initial.serviceName,
                    )
                    val enriched = initial.copy(
                        deviceId = mergedId,
                        displayName = mergedDisplayName,
                        manufacturer = mergedManufacturer,
                        model = mergedModel,
                        shortCode = mergedShortCode,
                        deviceType = mergedType,
                        platform = mergedPlatform,
                        appName = mergedAppName,
                        infoHydrated = true,
                    )
                    // Remove the old key (which may have been keyed by serviceName) before inserting by deviceId.
                    removeByServiceNameLocked(initial.serviceName, pending.deviceType)
                    devices[enriched.key] = enriched
                    updated = true
                    handoffDebug {
                        "discover_info_probe_ok service=${enriched.serviceName} host=${enriched.host} " +
                            "elapsed_ms=${(SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)} " +
                            "type=${enriched.deviceType} label=${enriched.displayName} app=${enriched.appName.ifBlank { "none" }} " +
                            "code=${enriched.shortCode.ifBlank { "none" }} legacy=${probed.legacyReply} " +
                            "device_fp=${DebugCenter.shortFingerprint(enriched.deviceId)}"
                    }
                }
            }
            if (updated && pending.generation == discoveryGeneration) publish(pending.generation)
        }
    }

    private fun removeByServiceNameLocked(serviceName: String, discoveredCategory: String) {
        devices.entries.toList().forEach { entry ->
            val dev = entry.value
            val sameCategory = if (discoveredCategory == "tv") dev.isTv else !dev.isTv
            if (dev.serviceName == serviceName && sameCategory) {
                if (devices[entry.key] === dev) devices.remove(entry.key)
            }
        }
    }

    private fun toDevice(info: NsdServiceInfo, discoveredType: String, txtCount: Int): TvDevice? {
        val host = preferredNsdHostAddress(info)
        if (host.isNullOrBlank()) {
            handoffDebug { "nsd_resolve_discarded reason=missing_host type=$discoveredType name=${info.serviceName}" }
            return null
        }
        if (info.port !in 1..65535) {
            handoffDebug { "nsd_resolve_discarded reason=invalid_port type=$discoveredType name=${info.serviceName} port=${info.port}" }
            return null
        }
        val deviceId = attribute(info, "deviceid")
        val txtDeviceType = attribute(info, "devicetype").ifBlank { discoveredType }
        if (isSelfHandoffService(txtDeviceType, deviceId, info.serviceName, selfDeviceId, selfServiceName)) {
            handoffDebug {
                "nsd_resolve_discarded reason=self_device type=$txtDeviceType name=${info.serviceName} txt_count=$txtCount"
            }
            return null
        }
        val label = attribute(info, "label")
        val manufacturer = attribute(info, "manufacturer")
        val model = attribute(info, "model")
        val appName = attribute(info, "app").ifBlank {
            RelayDeviceNames.inferAppNameFromService(info.serviceName, txtDeviceType)
        }
        return TvDevice(
            deviceId = deviceId,
            displayName = RelayDeviceNames.discoveredDisplayName(
                label = label,
                manufacturer = manufacturer,
                model = model,
                isPhone = txtDeviceType != "tv",
                serviceName = info.serviceName,
            ),
            manufacturer = manufacturer,
            model = model,
            shortCode = attribute(info, "code"),
            serviceName = info.serviceName,
            host = host,
            port = info.port,
            deviceType = txtDeviceType,
            platform = attribute(info, "platform"),
            appName = appName,
            infoHydrated = txtCount > 0 && deviceId.isNotBlank(),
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
                (if (!it.isTv) "0" else "1") + it.displayName.lowercase(Locale.ROOT)
            }
            onChanged?.invoke(snapshot)
        }
    }

    private fun reportError(generation: Long, message: String) {
        mainHandler.post {
            if (generation == discoveryGeneration) onError?.invoke(message)
        }
    }

    private fun attribute(info: NsdServiceInfo, key: String): String = runCatching {
        val raw = info.attributes[key]
            ?: info.attributes.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
        raw?.toString(Charsets.UTF_8).orEmpty()
    }.getOrDefault("").trim()
}

/** Bounded UTF-8 line reader for LAN responses; the limit is measured in bytes. */
internal class BoundedLineTooLongException(maxBytes: Int) : IOException("响应行超过 $maxBytes 字节")

/** Avoid handing off a position at/past EOF where the peer can immediately enter STATE_ENDED. */
internal fun clampHandoffPositionSeconds(positionSeconds: Double, durationSeconds: Double): Double {
    if (!positionSeconds.isFinite() || positionSeconds <= 0.0) return 0.0
    if (durationSeconds.isFinite() && durationSeconds > 2.0 && positionSeconds >= durationSeconds - 1.5) {
        return (durationSeconds - 2.0).coerceAtLeast(0.0)
    }
    return positionSeconds
}

internal fun sanitizeHandoffTransferId(raw: String): String =
    raw.filterNot { Character.isISOControl(it) }.trim().take(80)

internal fun readBoundedUtf8Line(input: InputStream, maxBytes: Int): String? {
    require(maxBytes > 0) { "maxBytes must be positive" }
    val buffered = if (input is java.io.BufferedInputStream) input
        else java.io.BufferedInputStream(input, 2048)
    val output = ByteArrayOutputStream(minOf(maxBytes, 1024))
    var totalRead = 0
    while (true) {
        val next = buffered.read()
        if (next < 0) return if (output.size() == 0) null else output.toByteArray().toString(Charsets.UTF_8)
        if (next == 10) return output.toByteArray().toString(Charsets.UTF_8)
        totalRead++
        if (totalRead > maxBytes) throw BoundedLineTooLongException(maxBytes)
        if (next != 13) output.write(next)
    }
}

object TvHandoffClient {

    suspend fun send(device: TvDevice, payload: TvHandoffPayload): TvHandoffResponse =
        withContext(Dispatchers.IO) {
            val transferId = UUID.randomUUID().toString()
            val transferFp = DebugCenter.shortFingerprint(transferId)
            var targetDeviceId = device.deviceId.trim()
            var targetDisplayName = device.displayName
            var targetDeviceType = device.deviceType
            var targetFp = DebugCenter.shortFingerprint(targetDeviceId)
            val peerLabel = device.kindLabel
            val startedAt = SystemClock.elapsedRealtime()
            val socket = Socket()
            var requestSent = false
            handoffDebug {
                "send_start type=${device.deviceType} service=${device.serviceName} host=${device.host} " +
                    "port=${device.port} target_fp=$targetFp transfer_fp=$transferFp " +
                    "series=${payload.seriesId} ep=${payload.episode} pos_ms=${payload.positionMs}"
            }
            try {
                if (targetDeviceId.isBlank()) {
                    val probeId = UUID.randomUUID().toString()
                    val probeStartedAt = SystemClock.elapsedRealtime()
                    handoffDebug {
                        "identity_probe_start type=${device.deviceType} service=${device.serviceName} host=${device.host} " +
                            "port=${device.port} probe_fp=${DebugCenter.shortFingerprint(probeId)}"
                    }
                    val probed = try {
                        queryPeerDeviceInfo(device.host, device.port, probeId)
                    } catch (error: Exception) {
                        handoffDebug {
                            "identity_probe_failed elapsed_ms=${(SystemClock.elapsedRealtime() - probeStartedAt).coerceAtLeast(0L)} " +
                                "error_types=${DebugCenter.errorTypeChain(error)} probe_fp=${DebugCenter.shortFingerprint(probeId)}"
                        }
                        if (!device.isTv) {
                            throw TvHandoffException("无法读取${peerLabel}接力身份，尚未发送播放任务", false, error)
                        } else {
                            null
                        }
                    }
                    if (probed != null) {
                        targetDeviceId = probed.deviceId
                        if (probed.displayName.isNotBlank()) targetDisplayName = probed.displayName
                        if (probed.deviceType.isNotBlank()) targetDeviceType = probed.deviceType
                        targetFp = DebugCenter.shortFingerprint(targetDeviceId)
                        handoffDebug {
                            "identity_probe_done elapsed_ms=${(SystemClock.elapsedRealtime() - probeStartedAt).coerceAtLeast(0L)} " +
                                "target_fp=$targetFp label=$targetDisplayName legacy=${probed.legacyReply} " +
                                "probe_fp=${DebugCenter.shortFingerprint(probeId)}"
                        }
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
                val parsed = parsePlayAckResponse(
                    line = line,
                    expectedTransferId = transferId,
                    expectedDeviceId = targetDeviceId,
                    fallbackDisplayName = targetDisplayName,
                    fallbackDeviceType = targetDeviceType,
                    payload = payload,
                    peerLabel = peerLabel,
                )
                handoffDebug {
                    "reply_received reply_ms=$replyMs bytes=${line.toByteArray(Charsets.UTF_8).size} " +
                        "resp_fp=${DebugCenter.shortFingerprint(parsed.deviceId)} accepted=${parsed.accepted} state=${parsed.state} " +
                        "transfer_fp=$transferFp message=${parsed.message}"
                }
                parsed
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

/** Human-friendly peer names shared across Android TV, Android phone, and future iOS 15 peers. */
internal object RelayDeviceNames {
    private val modelNames = mapOf(
        // Redmi K50 - K90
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
        // Apple iOS 15+ hardware identifiers (for beixiaoguo iOS interoperability)
        "IPHONE11,2" to "iPhone XS",
        "IPHONE11,4" to "iPhone XS Max",
        "IPHONE11,6" to "iPhone XS Max",
        "IPHONE11,8" to "iPhone XR",
        "IPHONE12,1" to "iPhone 11",
        "IPHONE12,3" to "iPhone 11 Pro",
        "IPHONE12,5" to "iPhone 11 Pro Max",
        "IPHONE12,8" to "iPhone SE (2nd)",
        "IPHONE13,1" to "iPhone 12 mini",
        "IPHONE13,2" to "iPhone 12",
        "IPHONE13,3" to "iPhone 12 Pro",
        "IPHONE13,4" to "iPhone 12 Pro Max",
        "IPHONE14,2" to "iPhone 13 Pro",
        "IPHONE14,3" to "iPhone 13 Pro Max",
        "IPHONE14,4" to "iPhone 13 mini",
        "IPHONE14,5" to "iPhone 13",
        "IPHONE14,6" to "iPhone SE (3rd)",
        "IPHONE14,7" to "iPhone 14",
        "IPHONE14,8" to "iPhone 14 Plus",
        "IPHONE15,2" to "iPhone 14 Pro",
        "IPHONE15,3" to "iPhone 14 Pro Max",
        "IPHONE15,4" to "iPhone 15",
        "IPHONE15,5" to "iPhone 15 Plus",
        "IPHONE16,1" to "iPhone 15 Pro",
        "IPHONE16,2" to "iPhone 15 Pro Max",
        "IPHONE17,1" to "iPhone 16 Pro",
        "IPHONE17,2" to "iPhone 16 Pro Max",
        "IPHONE17,3" to "iPhone 16",
        "IPHONE17,4" to "iPhone 16 Plus",
        "IPHONE17,5" to "iPhone 16e",
        "IPHONE18,1" to "iPhone 17 Pro",
        "IPHONE18,2" to "iPhone 17 Pro Max",
        "IPHONE18,3" to "iPhone 17",
        "IPHONE18,4" to "iPhone Air",
        "IPHONE18,5" to "iPhone 17e",
    )

    fun readableModelName(value: String): String? {
        val normalized = value.trim().uppercase(Locale.ROOT)
        if (normalized.isEmpty()) return null
        return modelNames[normalized] ?: modelNames[normalized.substringAfterLast(' ').trim()]
    }

    fun currentTvModel(): String {
        val market = firstNonBlankProperty(
            "ro.product.marketname",
            "ro.config.marketing_name",
            "ro.product.odm.marketname",
        )
        val rawModel = Build.MODEL.orEmpty().trim()
        return readableModelName(rawModel)
            ?: market.takeIf { it.isNotBlank() }
            ?: rawModel
    }

    fun currentTvDisplayName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = currentTvModel().trim()
        if (model.isBlank()) return manufacturer.ifBlank { "Android TV" }
        if (manufacturer.isBlank() || model.startsWith(manufacturer, ignoreCase = true)) return model
        return "$manufacturer $model"
    }

    fun deviceKindLabel(deviceType: String): String = when (deviceType.lowercase(Locale.ROOT)) {
        "tv" -> "电视"
        "tablet" -> "平板"
        else -> "手机"
    }

    fun inferAppNameFromService(serviceName: String, deviceType: String): String {
        val clean = serviceName.trim()
        return when {
            clean.startsWith("kaixinguo-", ignoreCase = true) -> "开心果"
            clean.startsWith("beixiaoguo-", ignoreCase = true) -> "贝小果"
            clean.startsWith("hongguotv-", ignoreCase = true) || deviceType == "tv" -> "红果 TV Next"
            else -> ""
        }
    }

    fun formatPositionMs(positionMs: Long): String {
        val totalSeconds = (positionMs.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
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

    fun discoveredDisplayName(
        label: String,
        manufacturer: String,
        model: String,
        isPhone: Boolean,
        serviceName: String,
    ): String {
        if (!isPhone) {
            val cleanLabel = label.trim()
            if (cleanLabel.isNotBlank()) return cleanLabel
            val cleanModel = readableModelName(model) ?: model.trim()
            if (cleanModel.isNotBlank()) {
                val cleanMfr = manufacturer.trim()
                return if (cleanMfr.isNotBlank() && !cleanModel.startsWith(cleanMfr, ignoreCase = true)) {
                    "$cleanMfr $cleanModel"
                } else {
                    cleanModel
                }
            }
            return serviceName
        }
        val cleanLabel = label.trim()
        val generic = setOf(
            "", "开心果 android", "贝小果 android", "贝小果 ios", "贝小果 ios 15", "贝小果 ios 16.1",
            "iphone/ipad", "iphone", "ipad", "android 手机", "手机", "phone", "android phone",
        )
        if (cleanLabel.isNotBlank() && cleanLabel.lowercase(Locale.ROOT) !in generic) {
            return readableModelName(cleanLabel) ?: cleanLabel
        }
        return readableModelName(model)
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
        appName: String = "",
    ): String {
        val code = shortCode.trim().takeIf { it.isNotEmpty() }?.let { "编号 $it" }
        val cleanHost = host.trim().takeIf { it.isNotEmpty() }
        val cleanApp = appName.trim().takeIf {
            it.isNotEmpty() && !displayName.startsWith(it, ignoreCase = true)
        }
        if (isPhone) {
            return listOfNotNull(cleanApp, code ?: cleanHost).joinToString(" · ")
        }
        return listOfNotNull(
            cleanApp,
            manufacturer.trim().takeIf { it.isNotEmpty() && !displayName.contains(it, ignoreCase = true) },
            model.trim().takeIf { it.isNotEmpty() && !displayName.contains(it, ignoreCase = true) },
            code,
            if (code == null) cleanHost else null,
        ).joinToString(" · ")
    }

    private fun firstNonBlankProperty(vararg keys: String): String {
        for (key in keys) {
            val value = systemProperty(key)
            if (value.isNotBlank()) return value
        }
        return ""
    }

    private fun systemProperty(key: String): String = runCatching {
        val properties = Class.forName("android.os.SystemProperties")
        val get = properties.getDeclaredMethod("get", String::class.java, String::class.java)
        (get.invoke(null, key, "") as? String).orEmpty().trim()
    }.getOrDefault("")
}

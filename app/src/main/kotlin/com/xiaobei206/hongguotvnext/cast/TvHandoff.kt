package com.xiaobei206.hongguotvnext.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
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
        get() = RelayDeviceNames.detail(displayName, manufacturer, model, shortCode, deviceType == "phone")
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

/** Latest TV handoff result, persisted so the user can verify it after the chooser closes. */
data class TvHandoffResultRecord(
    val deviceName: String,
    val seriesId: String,
    val episode: Int,
    val success: Boolean,
    val outcomeUnknown: Boolean,
    val message: String,
    val completedAt: Long,
) {
    companion object {
        private const val PREFS = "tv_handoff_result"

        fun save(
            context: Context,
            deviceName: String,
            payload: TvHandoffPayload,
            success: Boolean,
            outcomeUnknown: Boolean,
            message: String,
        ): TvHandoffResultRecord {
            val record = TvHandoffResultRecord(
                deviceName = deviceName.ifBlank { "电视" },
                seriesId = payload.seriesId,
                episode = payload.episode,
                success = success,
                outcomeUnknown = outcomeUnknown,
                message = message.ifBlank { if (success) "目标设备已确认接收任务" else "交接失败" },
                completedAt = System.currentTimeMillis(),
            )
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("device_name", record.deviceName)
                .putString("series_id", record.seriesId)
                .putInt("episode", record.episode)
                .putBoolean("success", record.success)
                .putBoolean("outcome_unknown", record.outcomeUnknown)
                .putString("message", record.message)
                .putLong("completed_at", record.completedAt)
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
            )
        }
    }
}

class TvHandoffException(
    message: String,
    val outcomeUnknown: Boolean,
    cause: Throwable? = null,
) : Exception(message, cause)

class TvDiscovery(context: Context) {
    companion object {
        const val SERVICE_TYPE = "_hongguotv._tcp."
        const val PHONE_SERVICE_TYPE = "_kaixinguo-handoff._tcp."
        private const val TAG = "KxgTvDiscovery"
        internal const val RESOLVE_TIMEOUT_MS = 4_000L
    }

    private val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val devices = ConcurrentHashMap<String, TvDevice>()
    // Keep service type in the key because Android phones and TVs can reuse a service instance name.
    private val resolving = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val discoveryListeners = java.util.concurrent.CopyOnWriteArrayList<NsdManager.DiscoveryListener>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val resolveTimeoutTasks = ConcurrentHashMap<String, Runnable>()
    private val resolveCompletions = ConcurrentHashMap<String, AtomicBoolean>()
    @Volatile private var discoveryGeneration = 0L
    @Volatile private var onChanged: ((List<TvDevice>) -> Unit)? = null
    @Volatile private var onError: ((String) -> Unit)? = null

    fun start(changed: (List<TvDevice>) -> Unit, failed: (String) -> Unit) {
        stop()
        val generation = discoveryGeneration
        devices.clear()
        resolving.clear()
        onChanged = changed
        onError = failed
        startType(SERVICE_TYPE, "tv", generation)
        startType(PHONE_SERVICE_TYPE, "phone", generation)
    }

    private fun startType(expectedServiceType: String, deviceType: String, generation: Long) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (generation != discoveryGeneration) return
                if (!serviceInfo.serviceType.trimEnd('.').equals(expectedServiceType.trimEnd('.'), ignoreCase = true)) return
                val resolveKey = "$deviceType|${serviceInfo.serviceName}"
                if (!resolving.add(resolveKey)) return
                val completed = AtomicBoolean(false)
                resolveCompletions[resolveKey] = completed
                lateinit var timeoutTask: Runnable
                timeoutTask = Runnable {
                    if (completed.compareAndSet(false, true)) {
                        resolveTimeoutTasks.remove(resolveKey, timeoutTask)
                        resolveCompletions.remove(resolveKey, completed)
                        if (generation == discoveryGeneration) {
                            resolving.remove(resolveKey)
                            Log.w(TAG, "Resolve timed out: ${serviceInfo.serviceName}")
                        }
                    }
                }
                resolveTimeoutTasks[resolveKey] = timeoutTask
                mainHandler.postDelayed(timeoutTask, RESOLVE_TIMEOUT_MS)
                try {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            if (!completed.compareAndSet(false, true)) return
                            mainHandler.removeCallbacks(timeoutTask)
                            resolveTimeoutTasks.remove(resolveKey, timeoutTask)
                            resolveCompletions.remove(resolveKey, completed)
                            if (generation != discoveryGeneration) return
                            resolving.remove(resolveKey)
                            Log.d(TAG, "Resolve failed: ${info.serviceName} ($errorCode)")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            if (!completed.compareAndSet(false, true)) return
                            mainHandler.removeCallbacks(timeoutTask)
                            resolveTimeoutTasks.remove(resolveKey, timeoutTask)
                            resolveCompletions.remove(resolveKey, completed)
                            if (generation != discoveryGeneration) return
                            resolving.remove(resolveKey)
                            val host = info.host?.hostAddress ?: return
                            val deviceId = attribute(info, "deviceid").ifBlank { info.serviceName }
                            val device = TvDevice(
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
                            devices[device.key] = device
                            publish()
                        }
                    })
                } catch (e: Exception) {
                    if (completed.compareAndSet(false, true)) {
                        mainHandler.removeCallbacks(timeoutTask)
                        resolveTimeoutTasks.remove(resolveKey, timeoutTask)
                        resolveCompletions.remove(resolveKey, completed)
                        if (generation == discoveryGeneration) {
                            resolving.remove(resolveKey)
                            Log.w(TAG, "Unable to resolve ${serviceInfo.serviceName}", e)
                        }
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (generation != discoveryGeneration) return
                val resolveKey = "$deviceType|${serviceInfo.serviceName}"
                resolveCompletions.remove(resolveKey)?.set(true)
                resolveTimeoutTasks.remove(resolveKey)?.let(mainHandler::removeCallbacks)
                devices.entries.removeIf { it.value.serviceName == serviceInfo.serviceName && it.value.deviceType == deviceType }
                resolving.remove(resolveKey)
                if (generation == discoveryGeneration) publish()
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (generation != discoveryGeneration) {
                    discoveryListeners.remove(this)
                    return
                }
                onError?.invoke("无法搜索${if (deviceType == "phone") "手机" else "电视"}（错误 $errorCode）")
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListeners.remove(this)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
                discoveryListeners.remove(this)
            }
        }
        discoveryListeners += listener
        try {
            manager.discoverServices(expectedServiceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            discoveryListeners.remove(listener)
            if (generation == discoveryGeneration) onError?.invoke(e.message ?: "无法启动局域网搜索")
        }
    }

    fun stop() {
        discoveryGeneration++
        resolveCompletions.values.forEach { it.set(true) }
        resolveCompletions.clear()
        resolveTimeoutTasks.values.forEach(mainHandler::removeCallbacks)
        resolveTimeoutTasks.clear()
        val listeners = discoveryListeners.toList()
        discoveryListeners.clear()
        listeners.forEach { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
        resolving.clear()
        onChanged = null
        onError = null
    }

    private fun publish() {
        onChanged?.invoke(devices.values.sortedBy { (if (it.deviceType == "phone") 0 else 1).toString() + it.displayName.lowercase() })
    }

    private fun attribute(info: NsdServiceInfo, key: String): String =
        runCatching { info.attributes[key]?.toString(Charsets.UTF_8).orEmpty() }.getOrDefault("").trim()
}

object TvHandoffClient {
    suspend fun send(device: TvDevice, payload: TvHandoffPayload): TvHandoffResponse =
        withContext(Dispatchers.IO) {
            val transferId = UUID.randomUUID().toString()
            val socket = Socket()
            var requestSent = false
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(device.host, device.port), 4_000)
                socket.soTimeout = 42_000
                val body = payload.toJson(transferId, device.deviceId).toString() + "\n"
                socket.getOutputStream().write(body.toByteArray(Charsets.UTF_8))
                socket.getOutputStream().flush()
                requestSent = true

                val line = socket.getInputStream().bufferedReader(Charsets.UTF_8).readLine()
                    ?: throw TvHandoffException("目标设备没有返回交接结果", true)
                if (line.length > 8_192) throw TvHandoffException("目标设备返回的数据过长", true)
                val reply = JSONObject(line)
                if (reply.optString("transferId") != transferId) {
                    throw TvHandoffException("目标设备返回的交接编号不匹配", true)
                }
                val respondingDevice = reply.optString("deviceId")
                if (respondingDevice.isNotBlank() && respondingDevice != device.deviceId) {
                    throw TvHandoffException("响应来自另一台设备，播放结果未知", true)
                }
                TvHandoffResponse(
                    accepted = reply.optBoolean("accepted", false),
                    message = reply.optString("message").ifBlank {
                        if (reply.optBoolean("accepted")) "目标设备已接受接力任务" else "目标设备无法播放该内容"
                    },
                )
            } catch (e: TvHandoffException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw TvHandoffException(
                    if (requestSent) "目标设备可能已经开始播放，但回执超时；请检查设备" else "连接目标设备超时",
                    outcomeUnknown = requestSent,
                    cause = e,
                )
            } catch (e: Exception) {
                throw TvHandoffException(
                    if (requestSent) "连接中断，目标设备是否开始播放暂时无法确认" else (e.message ?: "无法连接电视"),
                    outcomeUnknown = requestSent,
                    cause = e,
                )
            } finally {
                runCatching { socket.close() }
            }
        }
}


/** Human-friendly peer names; the existing relay ID and short code remain unchanged. */
private object RelayDeviceNames {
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

    fun discoveredDisplayName(label: String, manufacturer: String, model: String, isPhone: Boolean, serviceName: String): String {
        if (!isPhone) return label.trim().ifBlank { serviceName }
        val cleanLabel = label.trim()
        val generic = setOf("", "开心果 Android", "贝小果 Android", "贝小果 iOS", "贝小果 iOS 16.1", "iPhone/iPad", "Android 手机")
        if (cleanLabel !in generic) return cleanLabel
        return mappedModel(model)
            ?: model.trim().takeIf { it.isNotBlank() && it !in generic }
            ?: cleanLabel.takeIf { it.isNotBlank() }
            ?: manufacturer.trim().takeIf { it.isNotBlank() }?.let { "$it 手机" }
            ?: "手机"
    }

    fun detail(displayName: String, manufacturer: String, model: String, shortCode: String, isPhone: Boolean): String {
        val code = shortCode.trim().takeIf { it.isNotEmpty() }?.let { "编号 $it" }
        if (isPhone) return code.orEmpty()
        return listOf(
            manufacturer.trim().takeIf { it.isNotEmpty() },
            model.trim().takeIf { it.isNotEmpty() && !it.equals(displayName, ignoreCase = true) },
            code,
        ).filterNotNull().joinToString(" · ")
    }
}

package com.xiaobei206.hongguotvnext

import com.xiaobei206.hongguotvnext.cast.preferredNsdHostAddress
import com.xiaobei206.hongguotvnext.cast.readBoundedUtf8Line
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class DiagnosticSendResult(
    val found: Int,
    val delivered: Int,
    val failures: List<String>,
    val preferredHost: String? = null,
    val preferredMatched: Boolean = false,
    val scanDurationMs: Long = 0L,
    val attemptedServiceName: String? = null,
)

internal data class DiagnosticPhone(
    val serviceName: String,
    val host: String,
    val port: Int,
)

private data class PhoneDiscoveryResult(
    val phones: List<DiagnosticPhone>,
    val servicesFound: Int,
    val resolutionFailures: Int,
    val startFailure: String?,
    val elapsedMs: Long,
    val preferredMatched: Boolean,
    val stoppedEarly: Boolean = false,
)

object PhoneDiagnosticClient {
    private const val TAG = "HongguoTVDiagnosticTx"
    private const val SERVICE_TYPE = "_kaixinguo-diagnostic._tcp."
    private const val PROTOCOL_VERSION = 1
    private const val MAX_REPLY_CHARS = 8_192
    private const val BROWSE_WINDOW_MS = 6_500L
    private const val START_CALLBACK_TIMEOUT_MS = 2_000L
    private const val RESOLVE_GRACE_MS = 1_800L
        private const val RESOLVE_TIMEOUT_MS = 4_000L

    /** NSD discovery/resolve is a single shared lane on Android 6–11. */
    private val discoveryLock = Any()

    suspend fun sendToPreferredThenFallback(
        context: Context,
        report: String,
        logger: ((String) -> Unit)? = null,
    ): DiagnosticSendResult = withContext(Dispatchers.IO) {
        require(report.isNotBlank()) { "诊断内容为空" }
        val reportBytes = report.toByteArray(Charsets.UTF_8).size
        require(reportBytes <= 192 * 1024) { "诊断信息超过局域网投送限制" }

        val overallStarted = SystemClock.elapsedRealtime()
        val preferredHost = TvHandoffServer.lastHandoffPhoneHost(context)
        record(logger, "send start report_bytes=$reportBytes preferred_host=${preferredHost ?: "none"}")

        val appContext = context.applicationContext
        val firstScan = discover(
            appContext,
            preferredHost,
            stopEarlyOnPreferred = !preferredHost.isNullOrBlank(),
            logger = logger,
        )
        val failures = mutableListOf<String>()
        val attemptedKeys = LinkedHashSet<String>()
        val discoveredKeys = LinkedHashSet<String>()
        var delivered = 0
        var attemptedService: String? = null
        var preferredMatched = firstScan.preferredMatched
        firstScan.phones.forEach { discoveredKeys += "${it.serviceName}@${it.host}:${it.port}" }

        fun tryPhones(candidates: List<DiagnosticPhone>) {
            for (phone in candidates) {
                val key = "${phone.serviceName}@${phone.host}:${phone.port}"
                if (!attemptedKeys.add(key)) continue
                val isPreferred = preferredHost != null && sameDiagnosticHost(phone.host, preferredHost)
                attemptedService = phone.serviceName
                record(logger, "send attempt service=${phone.serviceName} host=${phone.host} port=${phone.port} preferred=$isPreferred")
                try {
                    sendOne(phone, report, logger)
                    delivered = 1
                    record(logger, "report accepted by service=${phone.serviceName} host=${phone.host}")
                    break
                } catch (e: Exception) {
                    val types = errorTypeChain(e)
                    failures += "${phone.serviceName}@${phone.host}:$types"
                    record(logger, "send failed service=${phone.serviceName} host=${phone.host} error_types=$types", warning = true)
                }
            }
        }

        tryPhones(firstScan.phones)
        var fallbackScan: PhoneDiscoveryResult? = null
        if (delivered == 0 && firstScan.stoppedEarly) {
            record(logger, "preferred phone failed after early stop; running full fallback scan")
            fallbackScan = discover(appContext, preferredHost = null, stopEarlyOnPreferred = false, logger = logger)
            fallbackScan.phones.forEach { discoveredKeys += "${it.serviceName}@${it.host}:${it.port}" }
            preferredMatched = preferredMatched || fallbackScan.preferredMatched
            tryPhones(fallbackScan.phones)
        }

        val firstFailure = firstScan.startFailure?.let { "NSD 启动/发现失败：$it" }
        val noServices = firstScan.servicesFound == 0
        val noPhones = discoveredKeys.isEmpty()
        if (noPhones) {
            val failure = firstFailure
                ?: if (noServices) {
                    "NSD 在 ${BROWSE_WINDOW_MS}ms 内未发现开心果诊断接收服务；请结合扫描事件检查接收端广播、网络隔离和局域网连通性"
                } else {
                    "发现 ${firstScan.servicesFound} 个服务，但没有解析出可连接地址；解析失败 ${firstScan.resolutionFailures} 次"
                }
            record(logger, "send stopped: $failure", warning = true)
            return@withContext DiagnosticSendResult(
                found = 0,
                delivered = 0,
                failures = listOf(failure),
                preferredHost = preferredHost,
                preferredMatched = false,
                scanDurationMs = SystemClock.elapsedRealtime() - overallStarted,
            )
        }

        val totalMs = SystemClock.elapsedRealtime() - overallStarted
        record(
            logger,
            "send complete duration_ms=$totalMs discovered=${discoveredKeys.size} delivered=$delivered " +
                "preferred_host=${preferredHost ?: "none"} preferred_matched=$preferredMatched " +
                "attempted_service=${attemptedService ?: "none"} fallback_failures=${failures.size}",
        )
        DiagnosticSendResult(
            found = discoveredKeys.size,
            delivered = delivered,
            failures = failures,
            preferredHost = preferredHost,
            preferredMatched = preferredMatched,
            scanDurationMs = totalMs,
            attemptedServiceName = attemptedService,
        )
    }

    private fun decrementPending(counter: AtomicInteger, amount: Int = 1) {
        if (amount <= 0) return
        while (true) {
            val current = counter.get()
            if (current <= 0 || counter.compareAndSet(current, (current - amount).coerceAtLeast(0))) return
        }
    }

    private fun discover(
        context: Context,
        preferredHost: String?,
        stopEarlyOnPreferred: Boolean,
        logger: ((String) -> Unit)?,
    ): PhoneDiscoveryResult = synchronized(discoveryLock) {
        discoverLocked(context, preferredHost, stopEarlyOnPreferred, logger)
    }

    private fun discoverLocked(
        context: Context,
        preferredHost: String?,
        stopEarlyOnPreferred: Boolean,
        logger: ((String) -> Unit)?,
    ): PhoneDiscoveryResult {
        val startedAt = SystemClock.elapsedRealtime()
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return PhoneDiscoveryResult(emptyList(), 0, 0, "NsdManager unavailable", 0L, false)
        val phones = ConcurrentHashMap<String, DiagnosticPhone>()
        val resolveLock = Any()
        val queuedOrResolving = HashSet<String>()
        val resolveQueue = ArrayDeque<NsdServiceInfo>()
        val discoveredNames = HashSet<String>()
        var resolveInFlight = false
        var preferredResolved = false
        var acceptingServices = true
        val pendingResolves = AtomicInteger(0)
        val resolveSignal = Semaphore(0)
        val discoveryStarted = CountDownLatch(1)
        val preferredFoundLatch = CountDownLatch(1)
        val startFailure = AtomicReference<String?>(null)
        val servicesFound = AtomicInteger(0)
        val resolutionFailures = AtomicInteger(0)
        lateinit var pumpNextResolveLocked: () -> Unit

        fun finishResolveLocked(name: String) {
            resolveInFlight = false
            queuedOrResolving.remove(name)
            decrementPending(pendingResolves)
            resolveSignal.release()
            if (acceptingServices && !preferredResolved) pumpNextResolveLocked()
        }

        pumpNextResolveLocked = {
            while (acceptingServices && !preferredResolved && !resolveInFlight && resolveQueue.isNotEmpty()) {
                val next = resolveQueue.removeFirst()
                if (!discoveredNames.contains(next.serviceName)) {
                    queuedOrResolving.remove(next.serviceName)
                    decrementPending(pendingResolves)
                    continue
                }
                resolveInFlight = true
                val completed = java.util.concurrent.atomic.AtomicBoolean(false)
                val timeoutThread = Thread({
                    try {
                        Thread.sleep(RESOLVE_TIMEOUT_MS)
                        if (completed.compareAndSet(false, true)) {
                            synchronized(resolveLock) {
                                resolutionFailures.incrementAndGet()
                                record(logger, "NSD resolve timeout name=${next.serviceName} timeout_ms=$RESOLVE_TIMEOUT_MS", warning = true)
                                finishResolveLocked(next.serviceName)
                            }
                        }
                    } catch (_: InterruptedException) {
                        // Resolved, timed out, or cancelled.
                    }
                }, "hongguotv-diag-resolve-timeout").apply { isDaemon = true }
                timeoutThread.start()
                try {
                    @Suppress("DEPRECATION")
                    manager.resolveService(next, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            if (!completed.compareAndSet(false, true)) return
                            timeoutThread.interrupt()
                            synchronized(resolveLock) {
                                resolutionFailures.incrementAndGet()
                                record(logger, "NSD resolve failed name=${info.serviceName} error_code=$errorCode", warning = true)
                                finishResolveLocked(next.serviceName)
                            }
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            if (!completed.compareAndSet(false, true)) return
                            timeoutThread.interrupt()
                            synchronized(resolveLock) {
                                if (!discoveredNames.contains(info.serviceName)) {
                                    finishResolveLocked(next.serviceName)
                                    return
                                }
                                val host = preferredNsdHostAddress(info)
                                if (host.isNullOrBlank() || info.port !in 1..65535) {
                                    resolutionFailures.incrementAndGet()
                                    record(logger, "NSD resolve invalid name=${info.serviceName} host_present=${!host.isNullOrBlank()} port=${info.port}", warning = true)
                                    finishResolveLocked(next.serviceName)
                                    return
                                }
                                phones[info.serviceName] = DiagnosticPhone(info.serviceName, host, info.port)
                                val preferred = preferredHost != null && sameDiagnosticHost(host, preferredHost)
                                record(logger, "NSD service resolved name=${info.serviceName} host=$host port=${info.port} preferred=$preferred")
                                if (preferred && stopEarlyOnPreferred) preferredResolved = true
                                finishResolveLocked(next.serviceName)
                                if (preferred && stopEarlyOnPreferred) preferredFoundLatch.countDown()
                            }
                        }
                    })
                } catch (e: Exception) {
                    if (completed.compareAndSet(false, true)) {
                        timeoutThread.interrupt()
                        synchronized(resolveLock) {
                            resolutionFailures.incrementAndGet()
                            record(logger, "NSD resolve threw name=${next.serviceName} error_types=${errorTypeChain(e)}", warning = true)
                            finishResolveLocked(next.serviceName)
                        }
                    }
                }
            }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                record(logger, "NSD discovery started type=$serviceType")
                discoveryStarted.countDown()
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.trimEnd('.').equals(SERVICE_TYPE.trimEnd('.'), true)) return
                synchronized(resolveLock) {
                    if (!acceptingServices) return
                    discoveredNames.add(serviceInfo.serviceName)
                    servicesFound.incrementAndGet()
                    record(logger, "NSD service found name=${serviceInfo.serviceName} type=${serviceInfo.serviceType}")
                    if (phones.containsKey(serviceInfo.serviceName) || !queuedOrResolving.add(serviceInfo.serviceName)) return
                    resolveQueue.addLast(serviceInfo)
                    pendingResolves.incrementAndGet()
                    pumpNextResolveLocked()
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(resolveLock) {
                    discoveredNames.remove(serviceInfo.serviceName)
                    phones.remove(serviceInfo.serviceName)
                    val iterator = resolveQueue.iterator()
                    while (iterator.hasNext()) {
                        if (iterator.next().serviceName == serviceInfo.serviceName) {
                            iterator.remove()
                            queuedOrResolving.remove(serviceInfo.serviceName)
                            decrementPending(pendingResolves)
                        }
                    }
                }
                record(logger, "NSD service lost name=${serviceInfo.serviceName}")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                record(logger, "NSD discovery stopped type=$serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                startFailure.set("error_code=$errorCode")
                record(logger, "NSD start failed type=$serviceType error_code=$errorCode", warning = true)
                discoveryStarted.countDown()
                preferredFoundLatch.countDown()
                runCatching { manager.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                record(logger, "NSD stop failed type=$serviceType error_code=$errorCode", warning = true)
                runCatching { manager.stopServiceDiscovery(this) }
            }
        }

        val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wifi?.createMulticastLock(TAG)?.apply { setReferenceCounted(false) }
        }.getOrNull()
        var multicastLockAcquired = false
        var discoveryRequested = false
        var stoppedEarly = false
        record(
            logger,
            "NSD scan begin window_ms=$BROWSE_WINDOW_MS resolve_grace_ms=$RESOLVE_GRACE_MS " +
                "preferred_host=${preferredHost ?: "none"} stop_early=$stopEarlyOnPreferred",
        )
        try {
            if (multicastLock != null) {
                multicastLock.acquire()
                multicastLockAcquired = true
                record(logger, "Wi-Fi multicast lock acquired for bounded NSD scan")
            } else {
                record(logger, "Wi-Fi multicast lock unavailable; proceeding with NSD scan", warning = true)
            }
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            discoveryRequested = true
            val gotStartCallback = discoveryStarted.await(START_CALLBACK_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!gotStartCallback) {
                record(logger, "NSD start callback not received within ${START_CALLBACK_TIMEOUT_MS}ms; keeping bounded scan open", warning = true)
            }
            if (startFailure.get() == null) {
                if (stopEarlyOnPreferred && !preferredHost.isNullOrBlank()) {
                    val wokeEarly = preferredFoundLatch.await(BROWSE_WINDOW_MS, TimeUnit.MILLISECONDS)
                    if (wokeEarly && startFailure.get() == null) {
                        synchronized(resolveLock) { stoppedEarly = preferredResolved }
                        if (stoppedEarly) record(logger, "preferred phone resolved; ending NSD scan early")
                    }
                } else {
                    Thread.sleep(BROWSE_WINDOW_MS)
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            startFailure.compareAndSet(null, "interrupted")
            record(logger, "NSD scan interrupted", warning = true)
        } catch (e: Exception) {
            val types = errorTypeChain(e)
            startFailure.compareAndSet(null, "error_types=$types")
            record(logger, "NSD scan threw error_types=$types", warning = true)
        } finally {
            synchronized(resolveLock) {
                acceptingServices = false
                if (resolveQueue.isNotEmpty()) {
                    val abandoned = resolveQueue.size
                    resolveQueue.clear()
                    repeat(abandoned) {
                        decrementPending(pendingResolves)
                    }
                }
            }
            if (discoveryRequested) {
                runCatching { manager.stopServiceDiscovery(listener) }
                    .onFailure { record(logger, "NSD stop threw error_types=${errorTypeChain(it)}", warning = true) }
            }
            if (!stoppedEarly) {
                resolveSignal.drainPermits()
                val deadline = SystemClock.elapsedRealtime() + RESOLVE_GRACE_MS
                while (pendingResolves.get() > 0) {
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0L) break
                    try {
                        resolveSignal.tryAcquire(remaining, TimeUnit.MILLISECONDS)
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
            synchronized(resolveLock) {
                preferredResolved = true
                val abandoned = resolveQueue.size
                resolveQueue.clear()
                repeat(abandoned) {
                    decrementPending(pendingResolves)
                }
            }
            if (multicastLockAcquired && multicastLock?.isHeld == true) {
                runCatching { multicastLock.release() }
                    .onFailure { record(logger, "Wi-Fi multicast lock release failed error_types=${errorTypeChain(it)}", warning = true) }
                record(logger, "Wi-Fi multicast lock released")
            }
        }

        val ordered = prioritizeDiagnosticPhones(phones.values.toList(), preferredHost)
        val preferredMatched = preferredHost != null && ordered.any { sameDiagnosticHost(it.host, preferredHost) }
        val elapsedMs = SystemClock.elapsedRealtime() - startedAt
        record(
            logger,
            "NSD scan complete duration_ms=$elapsedMs services_found=${servicesFound.get()} " +
                "resolved=${ordered.size} resolve_failures=${resolutionFailures.get()} pending=${pendingResolves.get()} " +
                "preferred_matched=$preferredMatched stopped_early=$stoppedEarly start_failure=${startFailure.get() ?: "none"}",
        )
        return PhoneDiscoveryResult(
            phones = ordered,
            servicesFound = servicesFound.get(),
            resolutionFailures = resolutionFailures.get(),
            startFailure = startFailure.get(),
            elapsedMs = elapsedMs,
            preferredMatched = preferredMatched,
            stoppedEarly = stoppedEarly,
        )
    }

    private fun sendOne(phone: DiagnosticPhone, report: String, logger: ((String) -> Unit)?) {
        val reportId = UUID.randomUUID().toString()
        val payload = JSONObject()
            .put("protocol", PROTOCOL_VERSION)
            .put("type", "diagnostic")
            .put("reportId", reportId)
            .put("sourceName", "hongguoTV")
            .put("sourceVersion", BuildConfig.VERSION_NAME)
            .put("createdAt", Instant.now().toString())
            .put("report", report)
        val encoded = (payload.toString() + "\n").toByteArray(Charsets.UTF_8)
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            record(logger, "TCP connect begin host=${phone.host} port=${phone.port}")
            socket.connect(InetSocketAddress(phone.host, phone.port), 3_000)
            socket.soTimeout = 6_000
            record(logger, "TCP connected host=${phone.host} port=${phone.port}")
            socket.getOutputStream().write(encoded)
            socket.getOutputStream().flush()
            record(logger, "diagnostic payload sent bytes=${encoded.size} waiting_for_ack=true")
            val line = readBoundedUtf8Line(socket.getInputStream(), MAX_REPLY_CHARS * 4)
                ?: throw IllegalStateException("手机没有返回接收回执")
            if (line.length > MAX_REPLY_CHARS) throw IllegalStateException("手机回执过长")
            val reply = JSONObject(line)
            if (reply.optInt("protocol") != PROTOCOL_VERSION ||
                reply.optString("type") != "diagnostic_ack" ||
                reply.optString("reportId") != reportId
            ) throw IllegalStateException("手机回执编号不匹配")
            if (!reply.optBoolean("accepted", false)) {
                throw IllegalStateException(reply.optString("message", "手机拒绝接收"))
            }
            record(logger, "diagnostic ACK verified accepted=true report_id_match=true")
        } catch (e: Exception) {
            record(logger, "TCP diagnostic send failed host=${phone.host} port=${phone.port} error_types=${errorTypeChain(e)}", warning = true)
            throw e
        } finally {
            runCatching { socket.close() }
        }
    }
}

internal fun normalizeDiagnosticHost(host: String): String =
    host.trim().removePrefix("[").removeSuffix("]")
        .substringBefore('%')
        .lowercase(Locale.ROOT)
        .removePrefix("::ffff:")

internal fun sameDiagnosticHost(first: String, second: String): Boolean =
    normalizeDiagnosticHost(first) == normalizeDiagnosticHost(second)

internal fun prioritizeDiagnosticPhones(
    phones: List<DiagnosticPhone>,
    preferredHost: String?,
): List<DiagnosticPhone> =
    phones.sortedWith(
        compareBy<DiagnosticPhone> { phone ->
            if (!preferredHost.isNullOrBlank() && sameDiagnosticHost(phone.host, preferredHost)) 0 else 1
        }.thenBy { it.serviceName }.thenBy { it.host }.thenBy { it.port },
    )

private fun record(logger: ((String) -> Unit)?, line: String, warning: Boolean = false) {
    if (warning) Log.w("HongguoTVDiagnosticTx", line) else Log.d("HongguoTVDiagnosticTx", line)
    logger?.invoke(line)
}

private fun errorTypeChain(error: Throwable): String {
    val types = mutableListOf<String>()
    var current: Throwable? = error
    while (current != null && types.size < 6) {
        types += current.javaClass.name
        val next = current.cause
        if (next === current) break
        current = next
    }
    return types.joinToString(" <- ")
}

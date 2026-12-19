package com.xiaobei206.hongguotvnext

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.xiaobei206.hongguotvnext.cast.TvDiscovery
import com.xiaobei206.hongguotvnext.cast.TvHandoffResultRecord
import com.xiaobei206.hongguotvnext.cast.isSelfHandoffService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * On-demand LAN handoff self-check:
 * 1. Captures TvHandoffServer registration state and recent inbound/outbound handoff records
 * 2. Runs a bounded Android 6–11 safe serial NSD scan for both phone and TV handoff services
 * 3. Runs a pure TCP connect probe (no play payload sent) to each resolved peer
 */
internal object HandoffSelfCheck {
    private const val TAG = "HongguoTVHandoffCheck"
    private const val BROWSE_WINDOW_MS = 4_000L
    private const val RESOLVE_TIMEOUT_MS = 3_000L
    private const val RESOLVE_GRACE_MS = 1_200L
    private const val TCP_PROBE_TIMEOUT_MS = 2_000
    private const val MAX_PROBED_PEERS = 6

    private val scanLock = Any()

    private data class PendingResolve(
        val key: String,
        val deviceType: String,
        val info: NsdServiceInfo,
    )

    private data class ResolvedPeer(
        val deviceType: String,
        val serviceName: String,
        val host: String,
        val port: Int,
        val label: String,
        val shortCode: String,
        val deviceFp: String,
        val txtCount: Int,
        val isSelf: Boolean,
    )

    suspend fun run(context: Context, server: TvHandoffServer?): String = withContext(Dispatchers.IO) {
        synchronized(scanLock) {
            runLocked(context.applicationContext, server)
        }
    }

    private fun runLocked(context: Context, server: TvHandoffServer?): String {
        val startedAt = SystemClock.elapsedRealtime()
        val selfDeviceId = server?.deviceId
        val selfServiceName = server?.advertisedServiceName
        val lastInboundPhoneHost = TvHandoffServer.lastHandoffPhoneHost(context)
        val lastOutbound = TvHandoffResultRecord.load(context)

        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wifi?.createMulticastLock(TAG)?.apply { setReferenceCounted(false) }
        }.getOrNull()

        val resolveLock = Any()
        val queuedOrResolving = HashSet<String>()
        val resolveQueue = ArrayDeque<PendingResolve>()
        val resolvedPeers = ConcurrentHashMap<String, ResolvedPeer>()
        val resolveErrors = java.util.concurrent.CopyOnWriteArrayList<String>()
        val foundCount = AtomicInteger(0)
        val pendingResolves = AtomicInteger(0)
        val resolveSignal = Semaphore(0)
        var resolveInFlight = false
        var accepting = true

        val phoneStartStatus = AtomicReference("waiting")
        val tvStartStatus = AtomicReference("waiting")
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        var multicastAcquired = false

        lateinit var pumpNextResolveLocked: () -> Unit

        fun finishResolveLocked(key: String) {
            resolveInFlight = false
            queuedOrResolving.remove(key)
            decrementPending(pendingResolves)
            resolveSignal.release()
            if (accepting) pumpNextResolveLocked()
        }

        pumpNextResolveLocked = {
            while (accepting && !resolveInFlight && resolveQueue.isNotEmpty()) {
                val next = resolveQueue.removeFirst()
                resolveInFlight = true
                val completed = AtomicBoolean(false)
                val timeoutThread = Thread({
                    try {
                        Thread.sleep(RESOLVE_TIMEOUT_MS)
                        if (completed.compareAndSet(false, true)) {
                            synchronized(resolveLock) {
                                resolveErrors += "${next.deviceType}/${next.info.serviceName}:timeout(${RESOLVE_TIMEOUT_MS}ms)"
                                finishResolveLocked(next.key)
                            }
                        }
                    } catch (_: InterruptedException) {
                        // Resolved before timeout.
                    }
                }, "hongguotv-handoff-check-timeout").apply { isDaemon = true }
                timeoutThread.start()

                try {
                    manager!!.resolveService(next.info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            if (!completed.compareAndSet(false, true)) return
                            timeoutThread.interrupt()
                            synchronized(resolveLock) {
                                resolveErrors += "${next.deviceType}/${info.serviceName}:error_code=$errorCode"
                                finishResolveLocked(next.key)
                            }
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            if (!completed.compareAndSet(false, true)) return
                            timeoutThread.interrupt()
                            val host = com.xiaobei206.hongguotvnext.cast.preferredNsdHostAddress(info).orEmpty()
                            val port = info.port
                            val rawDeviceId = attribute(info, "deviceid")
                            val label = attribute(info, "label").ifBlank { info.serviceName }
                            val code = attribute(info, "code")
                            val txtCount = runCatching { info.attributes.size }.getOrDefault(-1)
                            synchronized(resolveLock) {
                                if (host.isBlank() || port !in 1..65535) {
                                    resolveErrors += "${next.deviceType}/${info.serviceName}:invalid_endpoint(host_present=${host.isNotBlank()},port=$port)"
                                } else {
                                    resolvedPeers[next.key] = ResolvedPeer(
                                        deviceType = next.deviceType,
                                        serviceName = info.serviceName,
                                        host = host,
                                        port = port,
                                        label = label,
                                        shortCode = code,
                                        deviceFp = DebugCenter.shortFingerprint(rawDeviceId),
                                        txtCount = txtCount,
                                        isSelf = isSelfHandoffService(
                                            deviceType = next.deviceType,
                                            resolvedDeviceId = rawDeviceId,
                                            serviceName = info.serviceName,
                                            selfDeviceId = selfDeviceId,
                                            selfServiceName = selfServiceName,
                                        ),
                                    )
                                }
                                finishResolveLocked(next.key)
                            }
                        }
                    })
                } catch (e: Exception) {
                    if (completed.compareAndSet(false, true)) {
                        timeoutThread.interrupt()
                        resolveErrors += "${next.deviceType}/${next.info.serviceName}:threw(${DebugCenter.errorTypeChain(e)})"
                        resolveInFlight = false
                        queuedOrResolving.remove(next.key)
                        decrementPending(pendingResolves)
                        resolveSignal.release()
                    }
                }
            }
        }

        fun startDiscoveryType(serviceType: String, deviceType: String, statusRef: AtomicReference<String>) {
            val startedLatch = CountDownLatch(1)
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) {
                    statusRef.set("started")
                    startedLatch.countDown()
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (!serviceInfo.serviceType.trimEnd('.').equals(serviceType.trimEnd('.'), true)) return
                    val key = "$deviceType|${serviceInfo.serviceName}"
                    synchronized(resolveLock) {
                        if (!accepting) return
                        foundCount.incrementAndGet()
                        if (resolvedPeers.containsKey(key) || !queuedOrResolving.add(key)) return
                        resolveQueue.addLast(PendingResolve(key, deviceType, serviceInfo))
                        pendingResolves.incrementAndGet()
                        pumpNextResolveLocked()
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                override fun onDiscoveryStopped(type: String) = Unit

                override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                    statusRef.set("failed(error_code=$errorCode)")
                    startedLatch.countDown()
                    runCatching { manager?.stopServiceDiscovery(this) }
                }

                override fun onStopDiscoveryFailed(type: String, errorCode: Int) {
                    runCatching { manager?.stopServiceDiscovery(this) }
                }
            }
            listeners += listener
            try {
                manager!!.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                // Keep discovery startup bounded; callbacks may still update during the browse window.
                if (!startedLatch.await(250L, TimeUnit.MILLISECONDS)) {
                    statusRef.compareAndSet("waiting", "no_start_callback_within_250ms")
                }
            } catch (e: Exception) {
                statusRef.set("threw(${DebugCenter.errorTypeChain(e)})")
            }
        }

        if (manager != null) {
            try {
                if (multicastLock != null) {
                    runCatching {
                        multicastLock.acquire()
                        multicastAcquired = true
                    }
                }
                startDiscoveryType(TvDiscovery.PHONE_SERVICE_TYPE, "phone", phoneStartStatus)
                startDiscoveryType(TvDiscovery.SERVICE_TYPE, "tv", tvStartStatus)
                Thread.sleep(BROWSE_WINDOW_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                synchronized(resolveLock) {
                    accepting = false
                    while (resolveQueue.isNotEmpty()) {
                        val discarded = resolveQueue.removeFirst()
                        queuedOrResolving.remove(discarded.key)
                        decrementPending(pendingResolves)
                    }
                }
                listeners.forEach { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
                resolveSignal.drainPermits()
                val deadline = SystemClock.elapsedRealtime() + RESOLVE_GRACE_MS
                while (pendingResolves.get() > 0) {
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0L) break
                    try {
                        resolveSignal.tryAcquire(remaining, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
                if (multicastAcquired && multicastLock?.isHeld == true) {
                    runCatching { multicastLock.release() }
                }
            }
        } else {
            phoneStartStatus.set("NsdManager_unavailable")
            tvStartStatus.set("NsdManager_unavailable")
        }

        val orderedPeers = resolvedPeers.values.sortedWith(
            compareBy<ResolvedPeer>({ if (it.deviceType == "phone") 0 else 1 }, { it.isSelf }, { it.serviceName }),
        )
        val probeTargets = orderedPeers.filterNot { it.isSelf }.take(MAX_PROBED_PEERS)
        val probeResults = probeTcpPeers(probeTargets)
        val phones = orderedPeers.filter { it.deviceType == "phone" }
        val lastHostMatched = !lastInboundPhoneHost.isNullOrBlank() &&
            phones.any { sameDiagnosticHost(it.host, lastInboundPhoneHost) }
        val elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)

        val report = buildString {
            appendLine("自检耗时: ${elapsedMs}ms · multicast_lock=$multicastAcquired")
            appendLine("本机接力服务: ${server?.diagnosticSummary() ?: "未启动"}")
            appendLine("最近入站接力手机 IP: ${lastInboundPhoneHost ?: "无记录"}")
            appendLine("最近出站接力记录: ${lastOutbound?.diagnosticSummary() ?: "无记录"}")
            appendLine("mDNS 发现启动: phone(${TvDiscovery.PHONE_SERVICE_TYPE})=${phoneStartStatus.get()} · tv(${TvDiscovery.SERVICE_TYPE})=${tvStartStatus.get()}")
            appendLine("mDNS 统计: found=${foundCount.get()} · resolved=${orderedPeers.size} (phone=${phones.size}, tv=${orderedPeers.count { it.deviceType == "tv" }}) · resolve_errors=${resolveErrors.size}")
            if (!lastInboundPhoneHost.isNullOrBlank()) {
                appendLine(
                    if (lastHostMatched) "历史手机比对: 上次接力手机 $lastInboundPhoneHost 已在本次 mDNS 扫描中出现"
                    else "历史手机比对: 上次接力手机 $lastInboundPhoneHost 未出现在本次 mDNS 扫描中（手机 App 未在前台开启接力接收、IP 已变化或路由器隔离 mDNS）",
                )
            }
            if (orderedPeers.isEmpty()) {
                appendLine("已解析设备: 无")
            } else {
                appendLine("已解析设备与 TCP 连通性探测:")
                orderedPeers.forEach { peer ->
                    val probe = when {
                        peer.isSelf -> "self(skipped)"
                        probeResults.containsKey(peer) -> probeResults[peer]
                        else -> "not_probed(limit)"
                    }
                    val code = peer.shortCode.ifBlank { "none" }
                    appendLine(
                        "  - [${peer.deviceType}] ${peer.label} (service=${peer.serviceName}, code=$code, fp=${peer.deviceFp}, txt_count=${peer.txtCount}) " +
                            "-> ${peer.host}:${peer.port} · TCP=$probe",
                    )
                }
            }
            if (resolveErrors.isNotEmpty()) {
                appendLine("mDNS 解析异常: ${resolveErrors.joinToString("; ")}")
            }
            append("说明: TCP 探测仅发送无副作用的 device_info 查询并立即断开，不会向对端发送播放指令。")
        }.trim()

        DebugCenter.record(
            DebugCategory.HANDOFF,
            "接力自检完成: elapsed_ms=$elapsedMs phones=${phones.size} tvs=${orderedPeers.count { it.deviceType == "tv" }} " +
                "phone_nsd=${phoneStartStatus.get()} tv_nsd=${tvStartStatus.get()} " +
                "last_phone_matched=$lastHostMatched resolve_errors=${resolveErrors.size}",
        )
        return report
    }

    private fun decrementPending(counter: AtomicInteger) {
        // AtomicInteger.updateAndGet is not present on every Android 6/API 23 runtime.
        while (true) {
            val current = counter.get()
            if (current <= 0 || counter.compareAndSet(current, current - 1)) return
        }
    }

    private fun probeTcpPeers(peers: List<ResolvedPeer>): Map<ResolvedPeer, String> {
        if (peers.isEmpty()) return emptyMap()
        val executor = Executors.newFixedThreadPool(peers.size.coerceAtMost(MAX_PROBED_PEERS)) { task ->
            Thread(task, "hongguotv-handoff-check-tcp").apply { isDaemon = true }
        }
        return try {
            val tasks = peers.map { peer -> Callable { probeTcp(peer.host, peer.port) } }
            val futures = executor.invokeAll(tasks, TCP_PROBE_TIMEOUT_MS.toLong() + 500L, TimeUnit.MILLISECONDS)
            peers.zip(futures).associate { (peer, future) ->
                peer to when {
                    future.isCancelled -> "failed(timeout>${TCP_PROBE_TIMEOUT_MS}ms)"
                    else -> runCatching { future.get() }
                        .getOrElse { "failed(${DebugCenter.errorTypeChain(it)})" }
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            peers.associateWith { "cancelled(${DebugCenter.errorTypeChain(error)})" }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun probeTcp(host: String, port: Int): String {
        val started = SystemClock.elapsedRealtime()
        return try {
            val info = com.xiaobei206.hongguotvnext.cast.queryPeerDeviceInfo(host, port)
            val rtt = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
            if (info.legacyReply) {
                "reachable(${rtt}ms, device_info=legacy, fp=${DebugCenter.shortFingerprint(info.deviceId)})"
            } else {
                val label = info.displayName.ifBlank { info.model.ifBlank { "unknown" } }
                val app = info.appName.ifBlank { "unknown" }
                "reachable(${rtt}ms, device_info_ok, label=$label, app=$app, type=${info.deviceType.ifBlank { "?" }}, fp=${DebugCenter.shortFingerprint(info.deviceId)})"
            }
        } catch (e: Exception) {
            val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
            "failed(${elapsed}ms, ${DebugCenter.errorTypeChain(e)})"
        }
    }
    private fun attribute(info: NsdServiceInfo, key: String): String = runCatching {
        val raw = info.attributes[key]
            ?: info.attributes.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
        raw?.toString(Charsets.UTF_8).orEmpty()
    }.getOrDefault("").trim()
}

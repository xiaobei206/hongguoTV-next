@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.xiaobei206.hongguotvnext.playback

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import com.xiaobei206.hongguotvnext.model.PlaybackLabConfig
import com.xiaobei206.hongguotvnext.model.PlaybackLabStats
import java.util.BitSet
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

/** Zero-allocation count of already-set bits in [fromIndex, toIndex). */
internal fun countSetBitsInRange(bits: BitSet, fromIndex: Int, toIndex: Int): Int {
    if (fromIndex >= toIndex) return 0
    var total = 0
    var pos = bits.nextSetBit(fromIndex)
    while (pos >= 0 && pos < toIndex) {
        val runEnd = minOf(bits.nextClearBit(pos), toIndex)
        total += runEnd - pos
        if (runEnd >= toIndex) break
        pos = bits.nextSetBit(runEnd)
    }
    return total
}

/** Returns null when Android's memory callback is informational rather than a RAM trim request. */
@Suppress("DEPRECATION")
internal fun ramTrimTargetBytes(level: Int, allocatedBytes: Long): Long? = when (level) {
    ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
    ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> null
    ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
    ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> allocatedBytes.coerceAtLeast(0L) / 2L
    ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
    ComponentCallbacks2.TRIM_MEMORY_MODERATE -> allocatedBytes.coerceAtLeast(0L) / 4L
    ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> 0L
    else -> if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) 0L else null
}

/** Bounded memory-only raw-media cache. Data stays at original byte offsets and is decrypted only on playback. */
class PlaybackMediaCache(context: Context) : ComponentCallbacks2 {
    companion object {
        private const val MIB = 1024L * 1024L
        internal const val CHUNK_BYTES = 256 * 1024
        private const val BASE_CHUNK_OVERHEAD_BYTES = 4 * 1024
        private const val BITSET_OVERHEAD_BYTES = CHUNK_BYTES / 8
        private const val BUDGET_CHECK_STEP_BYTES = 1L * MIB
        internal const val HOT_WINDOW_BYTES = 4L * MIB
        private const val PHYSICAL_MEM_REFRESH_MS = 1_500L
        private const val MAX_CONTENT_LENGTH_ENTRIES = 32
        const val PRIORITY_ACTIVE_HOT = 10
        const val PRIORITY_PREFETCH_FIRST = 6
        const val PRIORITY_HEADER = 3
        const val PRIORITY_ACTIVE_COLD = 1

        internal fun prefetchPriority(index: Int): Int =
            (PRIORITY_PREFETCH_FIRST - index).coerceAtLeast(PRIORITY_HEADER + 1)
    }

    private data class ChunkKey(val uri: String, val index: Long)
    internal class RamChunk(priority: Int) {
        val bytes = ByteArray(CHUNK_BYTES)
        var contiguousStart = -1
        var contiguousEnd = 0
        var sparseValid: BitSet? = null
        var priority: Int = priority
        var validBytes = 0
        var allocatedBytes: Long = (CHUNK_BYTES + BASE_CHUNK_OVERHEAD_BYTES).toLong()

        fun isValidAt(offset: Int): Boolean {
            val bits = sparseValid
            return if (bits != null) bits.get(offset)
            else contiguousStart >= 0 && offset >= contiguousStart && offset < contiguousEnd
        }

        fun contiguousAvailableFrom(offset: Int): Int {
            val bits = sparseValid
            if (bits != null) {
                if (!bits.get(offset)) return 0
                return bits.nextClearBit(offset) - offset
            }
            if (contiguousStart < 0 || offset < contiguousStart || offset >= contiguousEnd) return 0
            return contiguousEnd - offset
        }

        /** Marks [from, to) valid and returns the number of newly valid bytes. */
        fun markValid(from: Int, to: Int): Int {
            require(from >= 0 && to >= from && to <= CHUNK_BYTES)
            if (from == to) return 0
            val bits = sparseValid
            if (bits != null) {
                val previous = countSetBitsInRange(bits, from, to)
                bits.set(from, to)
                val added = (to - from) - previous
                validBytes += added
                return added
            }
            if (contiguousStart < 0) {
                contiguousStart = from
                contiguousEnd = to
                val added = to - from
                validBytes += added
                return added
            }
            if (from <= contiguousEnd && to >= contiguousStart) {
                val newStart = minOf(contiguousStart, from)
                val newEnd = maxOf(contiguousEnd, to)
                val added = (newEnd - newStart) - (contiguousEnd - contiguousStart)
                contiguousStart = newStart
                contiguousEnd = newEnd
                validBytes += added
                return added
            }
            val promoted = BitSet(CHUNK_BYTES)
            promoted.set(contiguousStart, contiguousEnd)
            val previous = countSetBitsInRange(promoted, from, to)
            promoted.set(from, to)
            sparseValid = promoted
            val added = (to - from) - previous
            validBytes += added
            return added
        }
    }

    private val appContext = context.applicationContext
    private val memoryLock = Any()
    private val chunks = LinkedHashMap<ChunkKey, RamChunk>(32)
    // Bounded priority tiers avoid scanning the full cache when evicting.
    private val priorityBuckets = Array(11) { LinkedHashSet<ChunkKey>() }
    private val chunkKeysByUri = HashMap<String, HashSet<ChunkKey>>()
    private val activeBands = HashMap<String, Long>()
    private val contentLengths = object : LinkedHashMap<String, Long>(MAX_CONTENT_LENGTH_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > MAX_CONTENT_LENGTH_ENTRIES
    }
    private var allocatedBytes = 0L
    private var cachedBytes = 0L
    private var cachedEffectiveBudgetBytes = -1L
    private var bytesSinceBudgetCheck = BUDGET_CHECK_STEP_BYTES
    private var lastPhysicalCheckAtMs = -1L
    private var cachedPhysicalAvailableBytes = Long.MAX_VALUE
    @Volatile private var config = PlaybackLabConfig()
    private val hitBytes = AtomicLong()
    private val prefetchedBytes = AtomicLong()
    private val networkBytes = AtomicLong()

    init { appContext.registerComponentCallbacks(this) }

    fun configure(next: PlaybackLabConfig) {
        config = next.normalized()
        synchronized(memoryLock) {
            lastPhysicalCheckAtMs = -1L
            cachedEffectiveBudgetBytes = effectiveMemoryBudgetLocked()
            trimMemoryLocked(cachedEffectiveBudgetBytes)
            bytesSinceBudgetCheck = 0L
        }
    }

    fun shouldPrefetchMediaBody(): Boolean = config.mediaPrefetchEnabled && config.ramModeId != "off"

    fun availableMemoryBytes(): Long = synchronized(memoryLock) {
        (effectiveMemoryBudgetLocked() - allocatedBytes).coerceAtLeast(0L)
    }

    fun hasMemoryAt(uri: String, position: Long): Boolean = synchronized(memoryLock) {
        if (position < 0) return@synchronized false
        val key = ChunkKey(uri, position / CHUNK_BYTES)
        val chunk = chunks[key] ?: return@synchronized false
        touchChunkLocked(key, chunk)
        chunk.isValidAt((position % CHUNK_BYTES).toInt())
    }

    fun contiguousCachedBytes(uri: String, position: Long, maxBytes: Long): Long {
        if (maxBytes <= 0L || position < 0L) return 0L
        var copied = 0L
        synchronized(memoryLock) {
            var at = position
            while (copied < maxBytes) {
                val key = ChunkKey(uri, at / CHUNK_BYTES)
                val chunk = chunks[key] ?: break
                touchChunkLocked(key, chunk)
                val chunkOffset = (at % CHUNK_BYTES).toInt()
                val available = chunk.contiguousAvailableFrom(chunkOffset)
                val count = minOf(maxBytes - copied, available.toLong())
                if (count <= 0L) break
                copied += count
                at += count
            }
        }
        return copied
    }

    fun readMemory(uri: String, position: Long, target: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0 || position < 0) return 0
        var copied = 0
        synchronized(memoryLock) {
            var at = position
            while (copied < length) {
                val key = ChunkKey(uri, at / CHUNK_BYTES)
                val chunk = chunks[key] ?: break
                touchChunkLocked(key, chunk)
                val chunkOffset = (at % CHUNK_BYTES).toInt()
                val available = chunk.contiguousAvailableFrom(chunkOffset)
                val count = minOf(length - copied, available)
                if (count <= 0) break
                System.arraycopy(chunk.bytes, chunkOffset, target, offset + copied, count)
                copied += count
                at += count
            }
        }
        if (copied > 0) hitBytes.addAndGet(copied.toLong())
        return copied
    }

    /** Stores original source bytes at exact offsets; returns bytes actually retained. */
    fun storeMemory(uri: String, position: Long, source: ByteArray, offset: Int, length: Int, priority: Int): Int {
        if (length <= 0 || position < 0) return 0
        var copied = 0
        synchronized(memoryLock) {
            if (cachedEffectiveBudgetBytes < 0L || bytesSinceBudgetCheck >= BUDGET_CHECK_STEP_BYTES) {
                cachedEffectiveBudgetBytes = effectiveMemoryBudgetLocked()
                trimMemoryLocked(cachedEffectiveBudgetBytes)
                bytesSinceBudgetCheck = 0L
            }
            val budget = cachedEffectiveBudgetBytes
            var at = position
            while (copied < length) {
                val key = ChunkKey(uri, at / CHUNK_BYTES)
                val chunk = chunks[key]?.also { existing ->
                    val requested = priority.coerceIn(1, 10)
                    val next = maxOf(existing.priority, requested)
                    if (next != existing.priority) moveChunkPriorityLocked(key, existing, next)
                    else touchChunkLocked(key, existing)
                } ?: getOrCreateChunkLocked(key, priority, budget) ?: break
                val inChunk = (at % CHUNK_BYTES).toInt()
                val count = minOf(length - copied, CHUNK_BYTES - inChunk)
                val wasSparse = chunk.sparseValid != null
                System.arraycopy(source, offset + copied, chunk.bytes, inChunk, count)
                val added = chunk.markValid(inChunk, inChunk + count)
                if (!wasSparse && chunk.sparseValid != null) {
                    chunk.allocatedBytes += BITSET_OVERHEAD_BYTES.toLong()
                    allocatedBytes += BITSET_OVERHEAD_BYTES.toLong()
                }
                cachedBytes += added.toLong()
                copied += count
                at += count
            }
            bytesSinceBudgetCheck += copied.toLong()
        }
        return copied
    }

    private fun getOrCreateChunkLocked(key: ChunkKey, priority: Int, budget: Long): RamChunk? {
        val requestedPriority = priority.coerceIn(1, 10)
        chunks[key]?.let { existing ->
            val next = maxOf(existing.priority, requestedPriority)
            if (next != existing.priority) moveChunkPriorityLocked(key, existing, next)
            else touchChunkLocked(key, existing)
            return existing
        }
        val allocation = (CHUNK_BYTES + BASE_CHUNK_OVERHEAD_BYTES).toLong()
        if (allocation > budget) return null
        while (allocatedBytes + allocation > budget) {
            val minimumPriority = (1..10).firstOrNull { priorityBuckets[it].isNotEmpty() } ?: return null
            if (minimumPriority > requestedPriority) return null
            val victim = priorityBuckets[minimumPriority].firstOrNull() ?: return null
            removeChunkLocked(victim)
        }
        val created = RamChunk(requestedPriority)
        chunks[key] = created
        priorityBuckets[requestedPriority].add(key)
        chunkKeysByUri.getOrPut(key.uri) { HashSet() }.add(key)
        allocatedBytes += created.allocatedBytes
        return created
    }

    private fun touchChunkLocked(key: ChunkKey, chunk: RamChunk) {
        val bucket = priorityBuckets[chunk.priority.coerceIn(1, 10)]
        bucket.remove(key)
        bucket.add(key)
    }

    private fun moveChunkPriorityLocked(key: ChunkKey, chunk: RamChunk, priority: Int) {
        val next = priority.coerceIn(1, 10)
        if (next == chunk.priority) {
            touchChunkLocked(key, chunk)
            return
        }
        priorityBuckets[chunk.priority.coerceIn(1, 10)].remove(key)
        chunk.priority = next
        priorityBuckets[next].remove(key)
        priorityBuckets[next].add(key)
    }

    fun markActive(uri: String, position: Long) {
        if (position < 0L) return
        val band = position / HOT_WINDOW_BYTES
        synchronized(memoryLock) {
            if (activeBands[uri] == band) return
            activeBands[uri] = band
            val keys = chunkKeysByUri[uri] ?: return
            for (key in keys) {
                val chunk = chunks[key] ?: continue
                val chunkStart = key.index * CHUNK_BYTES
                val next = if (chunkStart + CHUNK_BYTES >= position - HOT_WINDOW_BYTES) {
                    PRIORITY_ACTIVE_HOT
                } else {
                    PRIORITY_ACTIVE_COLD
                }
                if (next != chunk.priority) moveChunkPriorityLocked(key, chunk, next)
            }
        }
    }

    fun releaseMemory(uri: String) {
        synchronized(memoryLock) {
            chunkKeysByUri[uri]?.toList().orEmpty().forEach(::removeChunkLocked)
            activeBands.remove(uri)
            contentLengths.remove(uri)
        }
    }

    private fun removeChunkLocked(key: ChunkKey) {
        val removed = chunks.remove(key) ?: return
        priorityBuckets[removed.priority.coerceIn(1, 10)].remove(key)
        chunkKeysByUri[key.uri]?.let { keys ->
            keys.remove(key)
            if (keys.isEmpty()) chunkKeysByUri.remove(key.uri)
        }
        allocatedBytes = (allocatedBytes - removed.allocatedBytes).coerceAtLeast(0L)
        cachedBytes = (cachedBytes - removed.validBytes).coerceAtLeast(0L)
    }

    private fun effectiveMemoryBudgetLocked(): Long {
        val target = config.ramTargetLimitMiB.toLong() * MIB
        if (target <= 0L) return 0L
        val runtime = Runtime.getRuntime()
        val maxHeap = runtime.maxMemory().coerceAtLeast(0L)
        val usedHeap = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val cacheHeap = allocatedBytes.coerceAtMost(usedHeap)
        val otherHeap = (usedHeap - cacheHeap).coerceAtLeast(0L)
        val heapReserve = maxOf(32L * MIB, maxHeap / 4L)
        val heapAvailable = (maxHeap - otherHeap - heapReserve).coerceAtLeast(0L)
        // Binder IPC to ActivityManager is throttled; heap calculations remain per-call.
        val now = SystemClock.elapsedRealtime()
        if (lastPhysicalCheckAtMs < 0L || now - lastPhysicalCheckAtMs >= PHYSICAL_MEM_REFRESH_MS) {
            lastPhysicalCheckAtMs = now
            cachedPhysicalAvailableBytes = queryPhysicalAvailableBytes(heapAvailable)
        }
        return minOf(target, heapAvailable, cachedPhysicalAvailableBytes)
    }

    private fun queryPhysicalAvailableBytes(fallback: Long): Long = runCatching {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return@runCatching fallback
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val physicalReserve = maxOf(96L * MIB, info.totalMem / 10L)
        (info.availMem - physicalReserve).coerceAtLeast(0L)
    }.getOrDefault(fallback)

    private fun trimMemoryLocked(targetAllocatedBytes: Long) {
        while (allocatedBytes > targetAllocatedBytes && chunks.isNotEmpty()) {
            val minimumPriority = (1..10).firstOrNull { priorityBuckets[it].isNotEmpty() } ?: return
            val victim = priorityBuckets[minimumPriority].firstOrNull() ?: return
            removeChunkLocked(victim)
        }
    }

    fun recordPrefetchedBytes(bytes: Long) { if (bytes > 0L) prefetchedBytes.addAndGet(bytes) }
    fun recordNetworkBytes(bytes: Long) { if (bytes > 0L) networkBytes.addAndGet(bytes) }
    fun recordContentLength(uri: String, size: Long) { if (size > 0L) synchronized(memoryLock) { contentLengths[uri] = size } }
    fun cachedContentLength(uri: String): Long? = synchronized(memoryLock) { contentLengths[uri] }
    fun noteNetworkTrouble() = Unit

    fun snapshot(): PlaybackLabStats {
        val values = synchronized(memoryLock) {
            longArrayOf(config.ramTargetLimitMiB.toLong() * MIB, effectiveMemoryBudgetLocked(), allocatedBytes, cachedBytes)
        }
        return PlaybackLabStats(
            memoryTargetBytes = values[0],
            memoryEffectiveBudgetBytes = values[1],
            memoryAllocatedBytes = values[2],
            memoryCachedBytes = values[3],
            memoryHitBytes = hitBytes.get(),
            prefetchedBytes = prefetchedBytes.get(),
            networkBytes = networkBytes.get(),
        )
    }

    override fun onTrimMemory(level: Int) {
        synchronized(memoryLock) {
            lastPhysicalCheckAtMs = -1L
            cachedEffectiveBudgetBytes = -1L
            bytesSinceBudgetCheck = BUDGET_CHECK_STEP_BYTES
            val target = ramTrimTargetBytes(level, allocatedBytes) ?: return
            trimMemoryLocked(target)
        }
    }

    override fun onLowMemory() {
        synchronized(memoryLock) {
            lastPhysicalCheckAtMs = -1L
            cachedEffectiveBudgetBytes = -1L
            bytesSinceBudgetCheck = BUDGET_CHECK_STEP_BYTES
            trimMemoryLocked(0L)
        }
    }
    override fun onConfigurationChanged(newConfig: Configuration) = Unit
}

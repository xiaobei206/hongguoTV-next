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

/** Bounded memory-only raw-media cache. Data stays at original byte offsets and is decrypted only on playback. */
class PlaybackMediaCache(context: Context) : ComponentCallbacks2 {
    companion object {
        private const val MIB = 1024L * 1024L
        private const val CHUNK_BYTES = 256 * 1024
        private const val CHUNK_OVERHEAD_BYTES = CHUNK_BYTES / 8
        private const val HOT_WINDOW_BYTES = 4L * MIB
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
    private class RamChunk(priority: Int) {
        val bytes = ByteArray(CHUNK_BYTES)
        val valid = BitSet(CHUNK_BYTES)
        var priority: Int = priority
        var validBytes = 0
        val allocatedBytes: Long = (CHUNK_BYTES + CHUNK_OVERHEAD_BYTES).toLong()
    }

    private val appContext = context.applicationContext
    private val memoryLock = Any()
    private val chunks = LinkedHashMap<ChunkKey, RamChunk>(32, 0.75f, true)
    private val activeBands = HashMap<String, Long>()
    private val contentLengths = object : LinkedHashMap<String, Long>(MAX_CONTENT_LENGTH_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > MAX_CONTENT_LENGTH_ENTRIES
    }
    private var allocatedBytes = 0L
    private var cachedBytes = 0L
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
            trimMemoryLocked(effectiveMemoryBudgetLocked())
        }
    }

    fun shouldPrefetchMediaBody(): Boolean = config.mediaPrefetchEnabled && config.ramModeId != "off"

    fun availableMemoryBytes(): Long = synchronized(memoryLock) {
        (effectiveMemoryBudgetLocked() - allocatedBytes).coerceAtLeast(0L)
    }

    fun hasMemoryAt(uri: String, position: Long): Boolean = synchronized(memoryLock) {
        if (position < 0) return@synchronized false
        chunks[ChunkKey(uri, position / CHUNK_BYTES)]?.valid?.get((position % CHUNK_BYTES).toInt()) == true
    }

    fun contiguousCachedBytes(uri: String, position: Long, maxBytes: Long): Long {
        if (maxBytes <= 0L || position < 0L) return 0L
        var copied = 0L
        synchronized(memoryLock) {
            var at = position
            while (copied < maxBytes) {
                val chunk = chunks[ChunkKey(uri, at / CHUNK_BYTES)] ?: break
                val chunkOffset = (at % CHUNK_BYTES).toInt()
                val nextGap = chunk.valid.nextClearBit(chunkOffset)
                val count = minOf(maxBytes - copied, (nextGap - chunkOffset).toLong())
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
                val chunk = chunks[ChunkKey(uri, at / CHUNK_BYTES)] ?: break
                val chunkOffset = (at % CHUNK_BYTES).toInt()
                val nextGap = chunk.valid.nextClearBit(chunkOffset)
                val count = minOf((length - copied).toLong(), (nextGap - chunkOffset).toLong()).toInt()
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
            val budget = effectiveMemoryBudgetLocked()
            trimMemoryLocked(budget)
            var at = position
            while (copied < length) {
                val key = ChunkKey(uri, at / CHUNK_BYTES)
                val chunk = getOrCreateChunkLocked(key, priority, budget) ?: break
                val inChunk = (at % CHUNK_BYTES).toInt()
                val count = minOf(length - copied, CHUNK_BYTES - inChunk)
                val previousValid = countSetBitsInRange(chunk.valid, inChunk, inChunk + count)
                System.arraycopy(source, offset + copied, chunk.bytes, inChunk, count)
                chunk.valid.set(inChunk, inChunk + count)
                val added = count - previousValid
                chunk.validBytes += added
                cachedBytes += added.toLong()
                chunk.priority = maxOf(chunk.priority, priority)
                copied += count
                at += count
            }
        }
        return copied
    }

    private fun getOrCreateChunkLocked(key: ChunkKey, priority: Int, budget: Long): RamChunk? {
        chunks[key]?.let { it.priority = maxOf(it.priority, priority); return it }
        val allocation = (CHUNK_BYTES + CHUNK_OVERHEAD_BYTES).toLong()
        if (allocation > budget) return null
        while (allocatedBytes + allocation > budget) {
            val minimumPriority = chunks.values.minOfOrNull { it.priority } ?: return null
            if (minimumPriority >= priority) return null
            val victim = chunks.entries.firstOrNull { it.value.priority == minimumPriority } ?: return null
            removeChunkLocked(victim.key)
        }
        return RamChunk(priority).also { chunks[key] = it; allocatedBytes += it.allocatedBytes }
    }

    fun markActive(uri: String, position: Long) {
        if (position < 0L) return
        val band = position / HOT_WINDOW_BYTES
        synchronized(memoryLock) {
            if (activeBands[uri] == band) return
            activeBands[uri] = band
            for ((key, chunk) in chunks) {
                if (key.uri != uri) continue
                val chunkStart = key.index * CHUNK_BYTES
                chunk.priority = if (chunkStart + CHUNK_BYTES >= position - HOT_WINDOW_BYTES) PRIORITY_ACTIVE_HOT else PRIORITY_ACTIVE_COLD
            }
        }
    }

    fun releaseMemory(uri: String) {
        synchronized(memoryLock) {
            chunks.keys.filter { it.uri == uri }.toList().forEach(::removeChunkLocked)
            activeBands.remove(uri)
            contentLengths.remove(uri)
        }
    }

    private fun removeChunkLocked(key: ChunkKey) {
        val removed = chunks.remove(key) ?: return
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
        val heapReserve = maxOf(64L * MIB, maxHeap / 4L)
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
            val minimumPriority = chunks.values.minOfOrNull { it.priority } ?: return
            val victim = chunks.entries.firstOrNull { it.value.priority == minimumPriority } ?: return
            removeChunkLocked(victim.key)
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
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        synchronized(memoryLock) {
            lastPhysicalCheckAtMs = -1L
            val target = if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) 0L else allocatedBytes / 2L
            trimMemoryLocked(target)
        }
    }

    override fun onLowMemory() {
        synchronized(memoryLock) {
            lastPhysicalCheckAtMs = -1L
            trimMemoryLocked(0L)
        }
    }
    override fun onConfigurationChanged(newConfig: Configuration) = Unit
}

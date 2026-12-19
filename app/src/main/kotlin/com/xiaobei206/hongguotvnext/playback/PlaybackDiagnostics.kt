@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.xiaobei206.hongguotvnext.playback

import android.media.MediaCodecList
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.Format
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.xiaobei206.hongguotvnext.DebugCenter
import com.xiaobei206.hongguotvnext.DebugCategory
import java.util.IdentityHashMap
import java.util.TreeMap

/** Network graphs are sampled from actual CDN HTTP transfers beneath CencDataSource. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
object PlaybackDiagnostics : TransferListener {
    data class Snapshot(
        val connectionSpeedBps: Long, val networkSamples: List<Long>,
        val networkBytesLast20Seconds: Long, val networkActive: Boolean,
        val videoCodec: String, val audioCodec: String, val decoderName: String,
        val decoderHardware: Boolean?, val width: Int, val height: Int,
        val frameRate: Float, val bitrate: Int, val droppedFrames: Long,
    ) {
        /** Concise diagnostic summary without dumping all 80 raw sample buckets. */
        fun compactSummary(): String {
            val nonZeroBuckets = networkSamples.count { it > 0L }
            val peakBucketBytes = networkSamples.maxOrNull() ?: 0L
            return "speedBps=$connectionSpeedBps, bytes20s=$networkBytesLast20Seconds, " +
                "activeBuckets=$nonZeroBuckets/${networkSamples.size}, peakBucketBytes=$peakBucketBytes, " +
                "networkActive=$networkActive, videoCodec=${videoCodec.ifBlank { "none" }}, " +
                "audioCodec=${audioCodec.ifBlank { "none" }}, " +
                "decoder=${decoderName.ifBlank { "none" }}(hw=$decoderHardware), " +
                "size=${width}x${height}, fps=$frameRate, bitrate=$bitrate, droppedFrames=$droppedFrames"
        }
    }

    fun compactSnapshotSummary(): String = snapshot().compactSummary()

    // 80 fixed columns at 250 ms each form a 20-second history.
    private const val BUCKET_MS = 250L
    private const val BUCKETS = 80
    private const val SPEED_HOLD_MS = 8_000L
    private val lock = Any()
    private val bytesByBucket = TreeMap<Long, Long>()
    private val activeTransferStats = IdentityHashMap<DataSource, LongArray>()
    private val debugEnabled: Boolean get() = DebugCenter.isEnabled(DebugCategory.PLAYBACK)
    @Volatile private var realtimeEnabled = false
    private fun shouldCollect(): Boolean = debugEnabled || realtimeEnabled
    private val emptySamples = emptyList<Long>()

    fun setDebugEnabled(enabled: Boolean) {
        // DebugCenter is authoritative; this call triggers immediate sampling cleanup on disable.
        if (!enabled && !shouldCollect()) clearSamplingData()
    }

    fun setRealtimeEnabled(enabled: Boolean) {
        realtimeEnabled = enabled
        if (!shouldCollect()) clearSamplingData()
    }
    private var activeTransfers = 0
    @Volatile private var bandwidthEstimateBps = 0L
    @Volatile private var bandwidthEstimateAt = 0L
    @Volatile private var lastValidSpeedBps = 0L
    @Volatile private var lastValidSpeedAt = 0L
    @Volatile private var videoCodec = ""
    @Volatile private var audioCodec = ""
    @Volatile private var decoderName = ""
    @Volatile private var decoderHardware: Boolean? = null
    @Volatile private var width = 0
    @Volatile private var height = 0
    @Volatile private var frameRate = 0f
    @Volatile private var bitrate = 0
    @Volatile private var droppedFrames = 0L

    /** Reset current-episode metadata and sampled data when a new media item starts. */
    fun resetMedia() {
        videoCodec = ""; audioCodec = ""; decoderName = ""; decoderHardware = null
        width = 0; height = 0; frameRate = 0f; bitrate = 0
        clearSamplingData()
    }

    private fun clearSamplingData() {
        droppedFrames = 0L
        bandwidthEstimateBps = 0L; bandwidthEstimateAt = 0L
        lastValidSpeedBps = 0L; lastValidSpeedAt = 0L
        synchronized(lock) { bytesByBucket.clear(); activeTransferStats.clear(); activeTransfers = 0 }
    }

    fun onBandwidthEstimate(bitsPerSecond: Long) {
        if (!shouldCollect()) return
        if (bitsPerSecond > 0) {
            bandwidthEstimateBps = bitsPerSecond
            bandwidthEstimateAt = SystemClock.elapsedRealtime()
        }
    }

    fun onVideoFormat(format: Format) {
        videoCodec = codecLabel(format)
        width = format.width.takeIf { it > 0 } ?: 0
        height = format.height.takeIf { it > 0 } ?: 0
        frameRate = format.frameRate.takeIf { it > 0f && it.isFinite() } ?: 0f
        bitrate = format.bitrate.takeIf { it > 0 } ?: 0
    }

    fun onAudioFormat(format: Format) { audioCodec = codecLabel(format) }
    fun onDecoderInitialized(name: String) {
        decoderName = name
        decoderHardware = isHardwareDecoder(name)
    }
    fun onDroppedVideoFrames(count: Int) {
        if (shouldCollect() && count > 0) droppedFrames += count.toLong()
    }

    /** Keep codec/track metadata through a reused decoder; reset only this episode's drop count. */
    fun onSeamlessItemTransition() {
        droppedFrames = 0L
    }

    fun snapshot(): Snapshot {
        if (!shouldCollect()) {
            return Snapshot(0L, emptySamples, 0L, false, videoCodec, audioCodec, decoderName, decoderHardware, width, height, frameRate, bitrate, 0L)
        }
        val now = SystemClock.elapsedRealtime()
        val bucket = now / BUCKET_MS
        val samples = synchronized(lock) {
            val oldest = bucket - BUCKETS + 1
            while (bytesByBucket.isNotEmpty() && bytesByBucket.firstKey() < oldest) bytesByBucket.pollFirstEntry()
            (0 until BUCKETS).map { bytesByBucket[bucket - BUCKETS + 1 + it] ?: 0L }
        }

        // Four 250 ms buckets make a rolling one-second throughput sample.
        // Keep the last useful estimate briefly through short-drama request gaps,
        // instead of flashing "—" whenever one sampling interval is idle.
        val recentBytes = samples.takeLast(4).sum()
        val measuredBps = recentBytes * 8L
        val estimateFresh = bandwidthEstimateAt > 0L && now - bandwidthEstimateAt < SPEED_HOLD_MS
        val hasRecentNetworkBytes = recentBytes > 0L
        val candidateSpeed = when {
            hasRecentNetworkBytes && estimateFresh -> maxOf(measuredBps, bandwidthEstimateBps)
            hasRecentNetworkBytes -> measuredBps
            estimateFresh && bandwidthEstimateBps > 0L -> bandwidthEstimateBps
            else -> 0L
        }
        // A bandwidth estimate is timestamped when Media3 produces it. Re-reading
        // the same estimate must not restart its 8-second hold window on every UI
        // frame; real received bytes, on the other hand, refresh the sample time.
        val candidateSampleAt = if (hasRecentNetworkBytes) now else bandwidthEstimateAt
        if (candidateSpeed > 0L && candidateSampleAt > lastValidSpeedAt) {
            lastValidSpeedBps = candidateSpeed
            lastValidSpeedAt = candidateSampleAt
        }
        val speed = if (lastValidSpeedBps > 0L && now - lastValidSpeedAt < SPEED_HOLD_MS) {
            lastValidSpeedBps
        } else {
            0L
        }

        val active: Boolean
        synchronized(lock) { active = activeTransfers > 0 }
        return Snapshot(
            speed, samples, samples.sum(), active, videoCodec, audioCodec, decoderName,
            decoderHardware, width, height, frameRate, bitrate, droppedFrames,
        )
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!shouldCollect()) return
        if (isNetwork) {
            synchronized(lock) {
                activeTransfers++
                if (activeTransferStats.size < 64) {
                    activeTransferStats[source] = longArrayOf(SystemClock.elapsedRealtime(), 0L, dataSpec.position)
                }
            }
        }
    }
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (!shouldCollect() || !isNetwork || bytesTransferred <= 0) return
        val bucket = SystemClock.elapsedRealtime() / BUCKET_MS
        synchronized(lock) {
            bytesByBucket[bucket] = (bytesByBucket[bucket] ?: 0L) + bytesTransferred
            activeTransferStats[source]?.let { it[1] += bytesTransferred.toLong() }
            val oldest = bucket - BUCKETS + 1
            while (bytesByBucket.isNotEmpty() && bytesByBucket.firstKey() < oldest) bytesByBucket.pollFirstEntry()
        }
    }
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!shouldCollect()) return
        if (isNetwork) {
            val stats = synchronized(lock) {
                activeTransfers = (activeTransfers - 1).coerceAtLeast(0)
                activeTransferStats.remove(source)
            }
            if (debugEnabled && stats != null && stats[1] > 0L) {
                val elapsed = (SystemClock.elapsedRealtime() - stats[0]).coerceAtLeast(0L)
                DebugCenter.recordVerbose(
                    DebugCategory.PLAYBACK,
                    "MEDIA_TRANSFER offset=${stats[2]} bytes=${stats[1]} elapsed_ms=$elapsed",
                )
            }
        }
    }

    private fun codecLabel(format: Format): String {
        format.codecs?.takeIf { it.isNotBlank() }?.let { return it }
        return format.sampleMimeType?.substringAfterLast('/')?.uppercase() ?: "未知"
    }

    @Suppress("DEPRECATION")
    private fun isHardwareDecoder(name: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == name }?.isHardwareAccelerated
                ?: legacyHardwareGuess(name)
        } else legacyHardwareGuess(name)
    } catch (_: Exception) { legacyHardwareGuess(name) }

    private fun legacyHardwareGuess(name: String): Boolean =
        !name.startsWith("OMX.google.", true) && !name.startsWith("c2.android.", true)
}

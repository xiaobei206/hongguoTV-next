@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.xiaobei206.hongguotvnext.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.xiaobei206.hongguotvnext.cenc.Layout
import com.xiaobei206.hongguotvnext.model.PlaybackLabConfig
import com.xiaobei206.hongguotvnext.model.PlaybackLabStats
import com.xiaobei206.hongguotvnext.model.Streams
import com.xiaobei206.hongguotvnext.model.playbackDebugLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

private val transientMediaQueryParameters = setOf(
    "token", "access_token", "refresh_token", "signature", "sign", "sig",
    "expires", "expire", "auth", "auth_key", "authorization", "credential",
    "security-token", "hdnea", "__gda__",
    "x-amz-signature", "x-amz-expires", "x-amz-credential", "x-amz-date", "x-amz-security-token",
    "x-oss-signature", "x-oss-expires", "x-oss-credential", "x-oss-date", "x-oss-security-token",
    "x-tos-signature", "x-tos-expires", "x-tos-credential", "x-tos-date", "x-tos-security-token",
    "x-goog-signature", "x-goog-expires", "x-goog-credential", "x-goog-date", "x-goog-security-token",
)

/** Signed CDN tokens rotate independently from the encrypted file. Network URLs stay untouched. */
internal fun canonicalMediaCacheKey(raw: String): String {
    val withoutFragment = raw.substringBefore('#')
    val queryAt = withoutFragment.indexOf('?')
    if (queryAt < 0) return withoutFragment
    val base = withoutFragment.substring(0, queryAt)
    val query = withoutFragment.substring(queryAt + 1)
    if (query.isEmpty()) return base
    val parts = query.split('&')
    fun queryName(component: String): String {
        val encodedName = component.substringBefore('=')
        return runCatching { URLDecoder.decode(encodedName, "UTF-8") }.getOrDefault(encodedName)
    }
    val retained = parts.filterNot { queryName(it).lowercase(Locale.ROOT) in transientMediaQueryParameters }
    if (retained.isEmpty()) return base
    // Kotlin's stable sort preserves the order of repeated values for the same parameter.
    val stable = retained.sortedBy { queryName(it).lowercase(Locale.ROOT) }
    if (stable == parts && withoutFragment == raw) return raw
    return "$base?${stable.joinToString("&")}"
}

private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Different CDN signatures reuse bytes only when both the canonical source set and content key match. */
internal fun streamCacheIdentityDigest(cacheId: String, canonicalSources: List<String>, key: ByteArray?): String {
    val fingerprint = key?.let(::sha256Hex) ?: "clear"
    val identity = cacheId + "|" + canonicalSources.joinToString("\u0000") + "|key=" + fingerprint
    return sha256Hex(identity.toByteArray(Charsets.UTF_8))
}

/**
 * StreamRegistry keeps the episodes' files the player may read, by the URI
 * it plays each at. It keeps the last few: the one playing, and one the
 * player may still read.
 */
class StreamRegistry(
    private val http: DataSource.Factory,
    private val mediaCache: PlaybackMediaCache,
) : Streams {
    private val streams = LinkedHashMap<String, StreamSource>(16, 0.75f, true)

    override fun register(sources: List<String>, key: ByteArray?): String =
        register(sources, key, UUID.randomUUID().toString())

    override fun register(sources: List<String>, key: ByteArray?, cacheId: String): String {
        require(sources.isNotEmpty()) { "没有可用的视频地址" }
        require(cacheId.isNotBlank()) { "缺少稳定的剧集缓存身份" }
        val canonicalSources = sources.map(::canonicalMediaCacheKey)
        val digest = streamCacheIdentityDigest(cacheId, canonicalSources, key)
        val uri = "$SCHEME://episode/$digest.mp4"
        synchronized(this) {
            val current = streams[uri]
            if (current != null && current.canReuseCanonical(canonicalSources, key)) {
                current.updateSources(sources)
            } else {
                if (current != null) {
                    current.releaseParsedLayout()
                    mediaCache.releaseMemory(uri)
                }
                streams[uri] = StreamSource(
                    initialSources = sources.toList(),
                    canonicalSources = canonicalSources,
                    key = key?.copyOf(),
                    http = http,
                    mediaCache = mediaCache,
                    cacheKey = uri,
                )
            }
            while (streams.size > 5) {
                val oldest = streams.keys.firstOrNull { it != uri } ?: break
                streams.remove(oldest)?.releaseParsedLayout()
                mediaCache.releaseMemory(oldest)
            }
        }
        return uri
    }

    override fun configure(config: PlaybackLabConfig) = mediaCache.configure(config)
    override fun shouldPrefetchMediaBody(): Boolean = mediaCache.shouldPrefetchMediaBody()
    override fun prefetchMedia(uri: String, maxBytes: Long, priority: Int): Long =
        get(uri)?.prefetchBody(maxBytes, priority) ?: 0L
    override fun releaseMemory(uri: String) {
        synchronized(this) { streams[uri] }?.releaseParsedLayout()
        mediaCache.releaseMemory(uri)
    }
    override fun noteNetworkTrouble() = mediaCache.noteNetworkTrouble()
    override fun stats(): PlaybackLabStats = mediaCache.snapshot()

    override fun prepare(uri: String) {
        val source = get(uri) ?: throw IOException("下一集预读地址已失效")
        source.prepare()
    }

    operator fun get(uri: String): StreamSource? = synchronized(this) { streams[uri] }

    companion object {
        const val SCHEME = "kaixinguo-stream"
    }
}

/** One episode's raw bytes and CENC layout, keyed by its local playback URI in RAM. */
class StreamSource(
    initialSources: List<String>,
    private val canonicalSources: List<String>,
    private val key: ByteArray?,
    private val http: DataSource.Factory,
    private val mediaCache: PlaybackMediaCache,
    private val cacheKey: String,
) {
    class File(val size: Long?, val layout: Layout?)

    @Volatile var sources: List<String> = initialSources.toList()
        private set
    @Volatile var good = 0
    @Volatile private var file: File? = null
    private val layoutGeneration = AtomicInteger(0)

    @Synchronized
    fun canReuseCanonical(nextCanonical: List<String>, nextKey: ByteArray?): Boolean {
        if (canonicalSources != nextCanonical) return false
        return when {
            key == null -> nextKey == null
            nextKey == null -> false
            else -> key.contentEquals(nextKey)
        }
    }

    @Synchronized
    fun updateSources(nextSources: List<String>) {
        if (nextSources.isEmpty()) return
        sources = nextSources.toList()
        good = good.coerceIn(0, sources.lastIndex)
    }

    /** Drops the large parsed CENC layout without waiting for a background prepare() to finish. */
    fun releaseParsedLayout() {
        layoutGeneration.incrementAndGet()
        file = null
    }

    fun hasMemoryAt(position: Long): Boolean = mediaCache.hasMemoryAt(cacheKey, position)
    fun readMemory(position: Long, target: ByteArray, offset: Int, length: Int): Int =
        mediaCache.readMemory(cacheKey, position, target, offset, length)
    fun storeMemory(position: Long, source: ByteArray, offset: Int, length: Int, priority: Int): Int =
        mediaCache.storeMemory(cacheKey, position, source, offset, length, priority)
    fun markActive(position: Long) = mediaCache.markActive(cacheKey, position)
    fun recordNetworkBytes(bytes: Long) = mediaCache.recordNetworkBytes(bytes)

    @Synchronized
    fun prepare(): File {
        file?.let { return it }
        val startGeneration = layoutGeneration.get()
        var last = IOException("没有视频地址")
        val sourceList = sources
        for ((i, source) in sourceList.withIndex()) {
            try {
                val (head, total) = read(source, 0, 64L shl 10)
                total?.let { mediaCache.recordContentLength(cacheKey, it) }
                val fetch = com.xiaobei206.hongguotvnext.cenc.Fetch { off, n ->
                    if (off >= 0L && n >= 0L && off <= head.size.toLong() && n <= head.size.toLong() - off) {
                        head.copyOfRange(off.toInt(), (off + n).toInt())
                    } else read(source, off, n).first
                }
                val layout = key?.let { k ->
                    if (total != null) Layout.open(total, k, fetch)
                    else {
                        playbackDebugLog { "stream: ${Uri.parse(source).host}: CDN 未提供总长度，改为按 MP4 box 尺寸扫描" }
                        Layout.openUnknownLength(k, fetch)
                    }
                }
                good = i
                val built = File(total, layout)
                if (layoutGeneration.get() == startGeneration) {
                    file = built
                    // releaseParsedLayout() is deliberately non-blocking. Recheck after publication
                    // so a concurrent release cannot be overwritten by this completed prepare().
                    if (layoutGeneration.get() != startGeneration) file = null
                }
                return built
            } catch (e: InterruptedIOException) {
                throw e
            } catch (e: IOException) {
                playbackDebugLog { "stream: ${Uri.parse(source).host}: $e" }
                last = e
            } catch (e: RuntimeException) {
                playbackDebugLog { "stream: ${Uri.parse(source).host}: $e" }
                last = IOException(e)
            }
        }
        throw last
    }

    /** Prefetch a bounded raw body prefix into RAM only. */
    fun prefetchBody(maxBytes: Long, priority: Int): Long {
        val fileInfo = prepare()
        val allowance = if (maxBytes > 0L) maxBytes else mediaCache.availableMemoryBytes()
        val count = (fileInfo.size?.let { minOf(it, allowance) } ?: allowance).coerceAtLeast(0L)
        if (count <= 0L) return 0L
        val alreadyCached = mediaCache.contiguousCachedBytes(cacheKey, 0L, count)
        if (alreadyCached >= count) return 0L
        val currentSources = sources
        val sourceIndex = clampStreamSourceIndex(good, currentSources.size) ?: return 0L
        val source = currentSources[sourceIndex]
        // Background prefetch is accounted by PlaybackMediaCache, not the foreground live graph.
        val ds = http.createDataSource()
        var offset = alreadyCached
        var retainedTotal = 0L
        try {
            ds.open(DataSpec.Builder().setUri(source).setPosition(offset).setLength(count - offset).build())
            val buffer = ByteArray(64 shl 10)
            while (offset < count) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("媒体预取已取消")
                val n = ds.read(buffer, 0, minOf(buffer.size.toLong(), count - offset).toInt())
                if (n == C.RESULT_END_OF_INPUT) break
                if (n <= 0) continue
                mediaCache.recordNetworkBytes(n.toLong())
                val retained = mediaCache.storeMemory(cacheKey, offset, buffer, 0, n, priority)
                offset += n
                retainedTotal += retained.toLong()
                if (retained < n) break
            }
            mediaCache.recordPrefetchedBytes(retainedTotal)
            return retainedTotal
        } catch (e: IOException) {
            if (e !is InterruptedIOException) mediaCache.noteNetworkTrouble()
            throw e
        } finally {
            runCatching { ds.close() }
        }
    }

    private fun read(source: String, offset: Long, count: Long): Pair<ByteArray, Long?> {
        if (count <= 0L) throw IOException("无效的视频读取长度")
        if (offset < 0L) throw IOException("无效的视频字节偏移")
        val ds = http.createDataSource()
        try {
            ds.open(DataSpec.Builder().setUri(source).setPosition(offset).setLength(count).build())
            val total = totalSize(ds.responseHeaders) ?: mediaCache.cachedContentLength(cacheKey)
            total?.let { mediaCache.recordContentLength(cacheKey, it) }
            val out = ByteArrayOutputStream(minOf(count, (1 shl 20).toLong()).toInt())
            val buf = ByteArray(32 shl 10)
            while (out.size().toLong() < count) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("文件结构读取已取消")
                val n = ds.read(buf, 0, minOf(buf.size.toLong(), count - out.size()).toInt())
                if (n == C.RESULT_END_OF_INPUT) break
                if (n > 0) {
                    mediaCache.recordNetworkBytes(n.toLong())
                    out.write(buf, 0, n)
                }
            }
            val bytes = out.toByteArray()
            if (bytes.isNotEmpty()) {
                mediaCache.storeMemory(cacheKey, offset, bytes, 0, bytes.size, priority = PlaybackMediaCache.PRIORITY_HEADER)
            }
            return bytes to total
        } catch (e: IOException) {
            if (e !is InterruptedIOException) mediaCache.noteNetworkTrouble()
            throw e
        } finally {
            runCatching { ds.close() }
        }
    }
}

internal fun clampStreamSourceIndex(index: Int, sourceCount: Int): Int? =
    if (sourceCount <= 0) null else index.coerceIn(0, sourceCount - 1)

/** The file's size, from the response to a range request, or to a request for the whole file. */
private val contentRangeRegex = Regex("""(?i)bytes\s+\d+-\d+/(\d+)""")

internal fun totalSize(headers: Map<String, List<String>>): Long? {
    val contentRange = headers.entries
        .firstOrNull { entry -> entry.key?.equals("Content-Range", ignoreCase = true) == true }
        ?.value?.firstOrNull()?.trim() ?: return null
    val match = contentRangeRegex.matchEntire(contentRange) ?: return null
    return match.groupValues[1].toLongOrNull()?.takeIf { it > 0L }
}

/** Unknown total length means upstream EOF is valid, even for a bounded player Range request. */
internal fun shouldRetryUnexpectedEof(fileSize: Long?): Boolean = fileSize != null

/**
 * CencDataSource reads an episode registered with [StreamRegistry]: each
 * range the player asks for comes from the CDN, decrypted in place as it
 * streams, so playback starts at once and can seek anywhere. It is the
 * Android counterpart of the iOS app's StreamLoader. A download that breaks
 * off goes on from where it stopped, from the other source when there is
 * one, twice at most.
 */
class CencDataSource(private val registry: StreamRegistry, private val http: DataSource.Factory) : BaseDataSource(true) {
    class Factory(private val registry: StreamRegistry, private val http: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = CencDataSource(registry, http)
    }

    private var spec: DataSpec? = null
    private var stream: StreamSource? = null
    private var layout: Layout? = null
    private var upstream: DataSource? = null
    private var fileSize: Long? = null
    private var position = 0L // where the next byte read belongs in the file
    private var end = 0L // past the last byte wanted
    private var source = 0
    private var tries = 0 // downloads of this range that broke off
    private var bytesSinceRetry = 0L
    private var lastActiveBand = -1L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.position < 0L) throw IOException("无效的视频字节偏移")
        if (dataSpec.length < 0L && dataSpec.length != C.LENGTH_UNSET.toLong()) {
            throw IOException("无效的视频读取长度")
        }
        spec = dataSpec
        transferInitializing(dataSpec)
        val s = registry[dataSpec.uri.toString()] ?: throw IOException("这一集的地址已经失效")
        val f = s.prepare()
        stream = s
        layout = f.layout
        fileSize = f.size
        position = dataSpec.position
        if (f.size != null && position > f.size) throw IOException("超出文件末尾")
        val requestedEnd = if (dataSpec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE
            else if (dataSpec.length > Long.MAX_VALUE - position) Long.MAX_VALUE
            else position + dataSpec.length
        end = f.size?.let { minOf(it, requestedEnd) } ?: requestedEnd
        source = clampStreamSourceIndex(s.good, s.sources.size) ?: throw IOException("没有可用的视频地址")
        tries = 0
        bytesSinceRetry = 0L
        lastActiveBand = -1L
        if (position < end && !s.hasMemoryAt(position)) connect()
        opened = true
        transferStarted(dataSpec)
        return if (f.size == null && dataSpec.length == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else end - position
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), end - position).toInt()
        val s = stream ?: throw IOException("播放资源已关闭")
        while (true) {
            val readPosition = position
            val cached = s.readMemory(readPosition, buffer, offset, want)
            if (cached > 0) {
                // A concurrent prefetch may fill bytes behind an open HTTP range. Close it so
                // a subsequent cache miss reconnects at the true current position.
                closeUpstream()
                layout?.decrypt(buffer, offset, cached, readPosition)
                position += cached
                markActiveIfBandChanged(s, position)
                bytesTransferred(cached)
                return cached
            }
            if (upstream == null) connect()
            val n = try {
                upstream!!.read(buffer, offset, want)
            } catch (e: IOException) {
                if (e is InterruptedIOException || !again()) throw e
                connect()
                continue
            }
            if (n == C.RESULT_END_OF_INPUT) {
                if (!shouldRetryUnexpectedEof(fileSize)) return C.RESULT_END_OF_INPUT
                if (!again()) throw IOException("视频下载中断")
                connect()
                continue
            }
            if (n > 0) {
                s.recordNetworkBytes(n.toLong())
                bytesSinceRetry += n.toLong()
                if (bytesSinceRetry >= 128L * 1024L) {
                    tries = 0
                    bytesSinceRetry = 0L
                }
                // Store the original bytes before in-place CENC decryption.
                markActiveIfBandChanged(s, readPosition)
                s.storeMemory(readPosition, buffer, offset, n, priority = PlaybackMediaCache.PRIORITY_ACTIVE_HOT)
                layout?.decrypt(buffer, offset, n, readPosition)
                position += n
                markActiveIfBandChanged(s, position)
                stream?.good = source
                bytesTransferred(n)
            }
            return n
        }
    }

    private fun markActiveIfBandChanged(s: StreamSource, pos: Long) {
        val band = pos / PlaybackMediaCache.HOT_WINDOW_BYTES
        if (band != lastActiveBand) {
            lastActiveBand = band
            s.markActive(pos)
        }
    }

    /** Asks for the rest of the range, from the other source when there is one. */
    private fun connect() {
        val s = stream!!
        while (true) {
            closeUpstream()
            val currentSources = s.sources
            val sourceIndex = clampStreamSourceIndex(source, currentSources.size)
                ?: throw IOException("没有可用的视频地址")
            source = sourceIndex
            val sourceUrl = currentSources[sourceIndex]
            val ds = http.createDataSource().apply { addTransferListener(PlaybackDiagnostics) }
            try {
                val request = DataSpec.Builder().setUri(sourceUrl).setPosition(position)
                if (fileSize != null || spec?.length != C.LENGTH_UNSET.toLong()) request.setLength(end - position)
                ds.open(request.build())
                upstream = ds
                return
            } catch (e: IOException) {
                runCatching { ds.close() }
                if (e is InterruptedIOException || !again()) throw e
            }
        }
    }

    /** Whether to try the range once more, switching sources if there is another. */
    private fun again(): Boolean {
        val s = stream ?: return false
        val currentSources = s.sources
        val sourceIndex = clampStreamSourceIndex(source, currentSources.size) ?: return false
        if (tries >= 2 || Thread.currentThread().isInterrupted) return false
        registry.noteNetworkTrouble()
        tries++
        bytesSinceRetry = 0L
        source = (sourceIndex + 1) % currentSources.size
        return true
    }

    private fun closeUpstream() {
        val ds = upstream ?: return
        upstream = null
        runCatching { ds.close() }
    }

    override fun getUri(): Uri? = spec?.uri

    override fun close() {
        spec = null
        try {
            closeUpstream()
        } finally {
            if (opened) {
                opened = false
                transferEnded()
            }
            stream = null
            layout = null
            fileSize = null
            lastActiveBand = -1L
        }
    }
}

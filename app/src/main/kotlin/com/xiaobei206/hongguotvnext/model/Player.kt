package com.xiaobei206.hongguotvnext.model

import com.xiaobei206.hongguotvnext.playback.PlaybackMediaCache

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.openhongguo.DanmakuOptions
import dev.openhongguo.Episode
import dev.openhongguo.Playback
import dev.openhongguo.PlaybackResult
import dev.openhongguo.Stream
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.xiaobei206.hongguotvnext.model.playbackDebugLog
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException

/** What the video is doing, as the player hears it. */
enum class TimeControl { PAUSED, WAITING, PLAYING }

/** VideoListener hears what the video does. */
interface VideoListener {
    fun statusChanged()
    fun transitionedTo(episodeId: String) {}

    /** The episode played to its end. */
    fun ended()

    /** The episode can't go on; `message` says why, in the viewer's words. */
    fun failed(message: String, decoderFailure: Boolean = false)

    /** The episode's picture, as width over height, once the video knows it. */
    fun aspectChanged(aspect: Float)
}

/** VideoItem is an episode as the video plays it, with what the lock screen shows. */
class VideoItem(
    val uri: String,
    val episodeId: String,
    val title: String,
    val subtitle: String,
    val artwork: ByteArray?,
    val artworkUri: String,
)

/**
 * Video is what shows the episodes: ExoPlayer in the app, a fake in the
 * tests. It belongs to the main thread.
 */
interface Video {
    val hasItem: Boolean

    /** Seconds into the episode; NaN without one. */
    val position: Double

    /** The episode's length in seconds; NaN until known. */
    val duration: Double

    /** Whether it plays, or waits to, rather than being paused. */
    val wantsToPlay: Boolean
    val status: TimeControl

    /** The speed it plays at, now and for the episodes after. */
    var speed: Float
    var listener: VideoListener?

    fun load(item: VideoItem, start: Double)
    fun enqueueNext(item: VideoItem) {}
    fun clearQueuedNext() {}
    fun clear()
    fun play()
    fun pause()
    fun seek(seconds: Double)
}

/** Streams makes an episode's file on the CDN playable, decrypting it with its key, and returns its URI. */
fun interface Streams {
    fun register(sources: List<String>, key: ByteArray?): String

    /** Stable series/episode/quality identity keeps rotating signed URLs reusable without cross-episode aliases. */
    fun register(sources: List<String>, key: ByteArray?, cacheId: String): String =
        register(sources, key)

    fun configure(config: PlaybackLabConfig) {}
    fun prepare(uri: String) {}
    fun shouldPrefetchMediaBody(): Boolean = false
    fun prefetchMedia(uri: String, maxBytes: Long, priority: Int): Long = 0L
    fun releaseMemory(uri: String) {}
    fun noteNetworkTrouble() {}
    fun stats(): PlaybackLabStats = PlaybackLabStats()
}

sealed interface PlayerState {
    data object Idle : PlayerState
    data object Resolving : PlayerState // finding the episode's file
    data object ResettingDevice : PlayerState // replacing the anonymous device
    data object Buffering : PlayerState // the video loads
    data object Playing : PlayerState
    data class Failed(val message: String, val diagnostic: PlaybackFailure? = null) : PlayerState
}

/** What a press and hold on the video has done to its speed. */
enum class DoubleSpeed {
    OFF,
    HELD, // until the finger lifts
    LOCKED, // until the viewer turns it off
}

/** When playback stops by itself: never, at the end of the episode playing, or some minutes from now. */
sealed interface Sleep {
    data object Off : Sleep
    data object EndOfEpisode : Sleep
    data class Minutes(val minutes: Int) : Sleep
}

/** Player is the episode the player shows, and the video that plays it. It belongs to the main thread. */
class Player internal constructor(
    private val app: AppModel,
    val video: Video,
    private val streams: Streams,
) {
    companion object {
        /** The speeds the speed menu offers. */
        val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f, 3f)

        /** The speed a press and hold on the video plays at. */
        const val DOUBLE_RATE = 2f
    }

    var seriesID by mutableStateOf<String?>(null)
        private set
    var number by mutableIntStateOf(0)
        private set
    var state by mutableStateOf<PlayerState>(PlayerState.Idle)
        private set

    /** Whether the player's screen shows. */
    var isPresented by mutableStateOf(false)

    /** Whether picture in picture shows the video, so leaving the screen keeps it playing. */
    var inPictureInPicture by mutableStateOf(false)

    /**
     * Whether the video is paused, rather than playing or waiting to. The
     * video only tells of changes, so this starts as the video does.
     */
    var paused by mutableStateOf(video.status == TimeControl.PAUSED)
        private set

    /**
     * The speed the viewer chose, from the speed menu or by locking double
     * speed on; the episodes after play at it too.
     */
    var speed by mutableFloatStateOf(1f)
        private set
    var doubleSpeed by mutableStateOf(DoubleSpeed.OFF)
        private set

    /** The speed before double speed, which it goes back to. */
    var baseRate by mutableFloatStateOf(1f)
        private set

    /** The definitions the episode comes in, as lines, best first: 1080, 720, …; and the one playing. */
    var qualities by mutableStateOf(emptyList<Int>())
        private set
    var quality by mutableIntStateOf(0)
        private set

    /** Codec and dimensions of the selected source, for diagnostics. */
    var selectedCodec by mutableStateOf("")
        private set
    var sourceWidth by mutableIntStateOf(0)
        private set
    var sourceHeight by mutableIntStateOf(0)
        private set
    var sourceBitrate by mutableStateOf(0L)
        private set
    private var decoderFallbackTried = false
    private var sameQualityCodecFallbackTried = false
    private var preferAvcForCurrentEpisode = false
    // A decoder fallback applies only to the current episode; it must never overwrite the viewer's saved preference.
    private var decoderFallbackQuality: Int? = null
    private var availableStreams: List<Stream> = emptyList()

    /** The definition the viewer picked, which later episodes keep to as near as they can; null for the best. */
    // Fresh installs prefer 1080p; a saved viewer choice from Session overrides this on startup.
    var preferredQuality by mutableStateOf<Int?>(1080)
        private set
    var sleep by mutableStateOf<Sleep>(Sleep.Off)
        private set

    /** When a sleep in minutes pauses the video. */
    var sleepAt by mutableStateOf<Instant?>(null)
        private set

    /** Whether the episode's picture is wider than it is tall: from its stream at first, then from the video itself. */
    var wide by mutableStateOf(false)
        private set

    /** Whether the viewer has left the app, the episode paused until they come back. */
    var away by mutableStateOf(false)
        private set
    private var playOnReturn by mutableStateOf(false) // it played as they left
    private var startPaused by mutableStateOf(false) // the episode starting shows without playing

    /** Whether comments fly over the video: on unless the viewer turned them off. */
    var showDanmaku by mutableStateOf(app.danmakuSupported)
        private set

    /** The comments on the episode starting or playing, as many as have come, in the order they came. */
    var danmaku by mutableStateOf(emptyList<Comment>())
        private set

    private var start = 0.0 // where to start, in seconds
    private var gen = 0 // tells this start from later ones
    private var pending = false // waits for the series to load
    private var initialEndRecovered = false // one recovery attempt for EOF before first playback
    private var episodeID = "" // the episode the video plays
    private val futures = LinkedHashMap<String, Future>(64, 0.75f, true)
    private var prefetchJob: Job? = null
    private var activeStreamUri: String? = null
    private var foregroundTargetEpisodeId: String? = null
    private var prewarmNeedsResume = false
    var prewarmStatus by mutableStateOf("待命")
        private set
    var prewarmEpisodes by mutableStateOf(emptyList<Int>())
        private set
    private data class PrefetchedStream(
        val result: PlaybackResult,
        val quality: Int?,
        val cacheId: String,
        val uri: String,
    )
    private data class QueuedEpisode(
        val seriesId: String,
        val number: Int,
        val episodeId: String,
        val uri: String,
        val playback: Playback,
        val availableStreams: List<Stream>,
        val qualities: List<Int>,
        val quality: Int,
        val codec: String,
        val width: Int,
        val height: Int,
        val bitrate: Long,
        val item: VideoItem,
    )
    private val prefetchedStreams = LinkedHashMap<String, PrefetchedStream>()
    private var queuedNext: QueuedEpisode? = null
    private var queueJob: Job? = null
    var queueStatus by mutableStateOf("默认方案")
        private set
    private var sleepJob: Job? = null
    private var ticker: Job? = null
    private var danmakuFor = "" // the episode whose comments are here, or on their way
    private var danmakuJob: Job? = null

    /** Future is an episode's playback model being resolved, shared by the start of the episode and the prefetch before it. */
    private class Future {
        lateinit var result: Deferred<Result<PlaybackResult>>
        var outcome: Result<PlaybackResult>? = null
    }

    init {
        streams.configure(app.playbackLab.config)
        video.listener = object : VideoListener {
            override fun statusChanged() = timeControlChanged()
            override fun ended() = this@Player.ended()
            override fun failed(message: String, decoderFailure: Boolean) = itemFailed(message, decoderFailure)
            override fun aspectChanged(aspect: Float) {
                if (episodeID.isNotEmpty()) wide = aspect > 1f
            }
            override fun transitionedTo(episodeId: String) = onQueuedTransition(episodeId)
        }
    }

    /** The series playing, once its page has loaded. */
    val page: SeriesPage? get() = seriesID?.let { app.seriesEntry(it) }

    // MARK: - Starting an episode

    /**
     * Opens the player on episode n of the series, from start seconds in;
     * `paused`, it shows the episode there without playing it.
     */
    fun play(seriesID: String, n: Int, start: Double = 0.0, paused: Boolean = false) {
        if (episodeID.isNotEmpty() && (seriesID != this.seriesID || n != number)) {
            progress(persist = true)
            app.history.persistNow()
        }
        clearQueuedNext()
        foregroundTargetEpisodeId = runCatching { app.seriesEntry(seriesID).episode(n)?.id }.getOrNull()
        prefetchJob?.cancel()
        prefetchJob = null
        if (seriesID != this.seriesID) clearPrefetchedStreams(exceptUri = activeStreamUri)
        gen++
        if (seriesID != this.seriesID || n != number) {
            decoderFallbackTried = false
            sameQualityCodecFallbackTried = false
            preferAvcForCurrentEpisode = false
            decoderFallbackQuality = null
            availableStreams = emptyList()
        }
        if (seriesID != this.seriesID) wide = false // another series may be shot the other way
        this.seriesID = seriesID
        number = n
        this.start = start
        startPaused = paused
        away = false // one asked for while away, as from the notification, plays there
        pending = false
        initialEndRecovered = false
        state = PlayerState.Resolving
        isPresented = true
        // In picture in picture the old episode stays in the window until the next replaces it.
        stopItem(keep = inPictureInPicture)
        val sp = app.seriesEntry(seriesID)
        if (sp.series == null) {
            pending = true // fillPending starts it
            if (!sp.loading) app.loadSeries(sp)
            return
        }
        startEpisode(sp)
    }

    /** Starts the episode that waited for its series, or says why it can't. */
    internal fun fillPending(sp: SeriesPage) {
        if (!pending || seriesID != sp.id) return
        pending = false
        if (sp.series == null) {
            state = PlayerState.Failed(friendly(sp.error))
            return
        }
        startEpisode(sp)
    }

    private fun startEpisode(sp: SeriesPage) {
        val ep = sp.episode(number)
        if (ep == null) {
            state = PlayerState.Failed("没有第 $number 集")
            return
        }
        foregroundTargetEpisodeId = ep.id
        if (!ep.playable) {
            state = PlayerState.Failed("这一集需要登录才能观看")
            return
        }
        if (sp.isBook) {
            state = PlayerState.Failed("这是小说或有声书，不能播放")
            return
        }
        state = PlayerState.Resolving
        sp.reveal(number)
        record(sp, number, start, 0.0, finished = false, persist = false)
        loadDanmaku(sp.id, ep.id)
        val gen = gen
        val start = start
        val paused = startPaused
        val f = resolve(ep)
        app.scope.launch {
            val result = f.result.await()
            if (this@Player.gen != gen) return@launch
            try {
                val item = makeItem(result.getOrThrow(), sp, ep)
                state = PlayerState.Buffering
                episodeID = ep.id
                video.load(item, start)
                video.speed = speed
                when {
                    paused -> {}
                    away -> playOnReturn = true // the viewer left while it was on its way
                    else -> video.play()
                }
                if (doubleSpeed == DoubleSpeed.HELD) video.speed = DOUBLE_RATE // a finger still down, from the episode before
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = PlayerState.Failed(friendly(e), PlaybackFailure.from(e, ep.id, SdkDiagnostics.snapshot()))
                futures.remove(ep.id) // try afresh next time
            }
        }
    }

    /** The episode's playback model, resolving it unless a prefetch did or is doing it. */
    private fun resolve(ep: Episode): Future {
        futures[ep.id]?.let { f ->
            val o = f.outcome ?: return f
            val r = o.getOrNull()
            if (r != null && !expired(r.playback)) return f
        }
        val f = Future()
        val id = ep.id
        f.result = app.scope.async {
            attempt { app.catalog.resolvePlayback(id) }.also { f.outcome = it }
        }
        futures.remove(id)
        futures[id] = f
        while (futures.size > 64) {
            val oldest = futures.keys.firstOrNull { it != episodeID && it != id } ?: break
            futures.remove(oldest)
        }
        return f
    }

    /**
     * The item that plays the stream of the model nearest the definition
     * the viewer picked, decrypting it with its key.
     */
    private fun makeItem(r: PlaybackResult, sp: SeriesPage, ep: Episode): VideoItem {
        val pb = r.playback
        val sourcesAvailable = playable(pb.streams)
        val preferredCodec = if (preferAvcForCurrentEpisode) "avc" else null
        val targetQuality = decoderFallbackQuality ?: preferredQuality
        val s = pickStream(sourcesAvailable, targetQuality, preferredCodec)
            ?: throw AppError("这一集没有可以播放的视频")
        availableStreams = sourcesAvailable
        if (s.hls || s.dash || pb.audioUrl.isNotEmpty()) throw AppError("暂不支持这种视频格式")
        var key: ByteArray? = null
        if (pb.protected || s.protected) {
            val k = r.contentKey ?: throw (r.contentKeyError ?: AppError("无法解密这一集"))
            key = hexBytes(k.key)
            if (key.size != 16) throw AppError("无法解密这一集")
        }
        val sources = mutableListOf(s.url.trim())
        if (s.backupUrl.isNotBlank() && s.backupUrl != s.url) sources += s.backupUrl.trim()
        val cacheId = "${sp.id}|${ep.id}|${lines(s)}|${s.codec}|${s.width}x${s.height}|${s.bitrate}"
        val oldWarm = prefetchedStreams.remove(ep.id)
        val warmed = oldWarm?.takeIf {
            it.result === r && it.quality == targetQuality && it.cacheId == cacheId
        }
        val uri = warmed?.uri ?: streams.register(sources, key, cacheId)
        // A fresh resolve may rotate signed URLs while StreamRegistry keeps the stable cache URI.
        if (oldWarm != null && oldWarm.uri != uri && oldWarm.uri != activeStreamUri) {
            streams.releaseMemory(oldWarm.uri)
        }
        activeStreamUri?.takeIf { it != uri }?.let(streams::releaseMemory)
        activeStreamUri = uri
        val qualityCodecs = sourcesAvailable
            .filter { lines(it) == lines(s) && !it.hls && !it.dash }
            .map { it.codec.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
        playbackDebugLog {
            "play: ${ep.id} ${s.definition} ${s.codec} quality_codecs=${qualityCodecs.joinToString(",")} " +
                "encrypted=${key != null} prefetched=${warmed != null}"
        }
        qualities = playable(pb.streams).map(::lines).toSortedSet().sortedDescending()
        quality = lines(s)
        selectedCodec = s.codec
        sourceWidth = s.width
        sourceHeight = s.height
        sourceBitrate = s.bitrate.toLong()
        if (s.width > 0 && s.height > 0) wide = s.width > s.height
        val series = sp.series
        val cover = series?.coverUrl.orEmpty()
        return VideoItem(uri, ep.id, series?.title.orEmpty(), "第 ${ep.number} 集", app.artwork(cover), cover)
    }

    /** Lets the episode go, as another starts; `keep` leaves it on screen, paused, until the next replaces it. */
    private fun stopItem(keep: Boolean = false) {
        video.pause()
        episodeID = "" // what the old item does no longer counts
        if (!keep) video.clear()
    }

    // MARK: - Moving between episodes

    /** Plays the episode d after the one playing, if there is one. */
    fun step(d: Int) {
        val sp = page ?: return
        if (d > 0) {
            app.following(sp, number)?.let { play(it.first, it.second) }
        } else if (sp.episode(number + d) != null) {
            play(sp.id, number + d)
        }
    }

    val hasNext: Boolean get() = page?.let { app.following(it, number) } != null

    val hasPrevious: Boolean get() = page?.episode(number - 1) != null

    // MARK: - Pausing and speed

    /** Pauses the video, or plays it on; from the start again if it had ended. */
    fun togglePause() {
        if (!video.hasItem) return
        if (video.wantsToPlay && video.status != TimeControl.PAUSED) {
            video.pause()
            return
        }
        val d = video.duration
        if (d.isFinite() && video.position >= d - 0.5) {
            video.seek(0.0)
            start = 0.0
            initialEndRecovered = false
            if (episodeID.isEmpty()) episodeID = page?.episode(number)?.id.orEmpty()
        }
        video.play()
    }

    /** Moves d seconds on through the episode, or back when d is negative. */
    fun skip(d: Double) {
        if (!video.hasItem) return
        var t = maxOf(0.0, video.position + d)
        val end = video.duration
        if (end.isFinite()) t = minOf(t, maxOf(0.0, end - 1))
        video.seek(t)
    }

    /** Plays at r from now on, for the episodes after too. */
    fun chooseSpeed(r: Float) {
        if (r != DOUBLE_RATE && doubleSpeed == DoubleSpeed.LOCKED) doubleSpeed = DoubleSpeed.OFF
        speed = r
        video.speed = r
    }

    /** Immediately switches the current episode to q, and remembers q for later episodes. */
    fun chooseQuality(q: Int) {
        val mustRestart = q != quality || decoderFallbackQuality != null
        preferredQuality = q
        decoderFallbackQuality = null
        decoderFallbackTried = false
        sameQualityCodecFallbackTried = false
        preferAvcForCurrentEpisode = false
        if (!mustRestart) return
        val id = seriesID ?: return
        if (state != PlayerState.Playing && state != PlayerState.Buffering) return
        val t = video.position
        play(id, number, if (t.isFinite()) t else 0.0)
    }

    /** Saves the cold-start/default definition only; it never starts or restarts playback. */
    fun setQualityPreference(q: Int?) {
        if (preferredQuality == q) return
        preferredQuality = q
        clearQueuedNext("清晰度偏好变更，等待重新预排")
        clearPrefetchedStreams(exceptUri = activeStreamUri)
        decoderFallbackQuality = null
        decoderFallbackTried = false
        sameQualityCodecFallbackTried = false
        preferAvcForCurrentEpisode = false
        val sp = page
        if (sp != null && state == PlayerState.Playing && !paused && isPresented) {
            prefetch(sp)
        } else if (app.playbackLab.config.prewarmEnabled) {
            prewarmNeedsResume = true
        }
    }

    fun chooseSleep(s: Sleep) {
        val wasEndOfEpisode = sleep == Sleep.EndOfEpisode
        sleep = s
        if (s == Sleep.EndOfEpisode) clearQueuedNext("定时播完本集停止，已取消队尾预排")
        sleepJob?.cancel()
        sleepJob = null
        sleepAt = null
        val m = (s as? Sleep.Minutes)?.minutes
        if (m != null) {
            sleepAt = Instant.now().plusSeconds(m * 60L)
            sleepJob = app.scope.launch {
                delay(m * 60_000L)
                video.pause()
                sleep = Sleep.Off
                sleepAt = null
            }
        }
        if (wasEndOfEpisode && s != Sleep.EndOfEpisode && state == PlayerState.Playing && !paused && isPresented) page?.let(::prefetch)
    }

    /** Tries the episode again, afresh, from where the viewer got to. */
    fun retry() {
        val id = seriesID ?: return
        var from = start
        val w = app.history.get(id)
        if (w != null && w.episode == number && !w.finished) from = maxOf(from, w.position - 3)
        play(id, number, from)
    }

    /** Replaces the anonymous device, then retries this episode from its saved position. */
    fun retryWithFreshDevice() {
        val id = seriesID ?: return
        val n = number
        val ep = page?.episode(n) ?: return
        var from = start
        val watch = app.history.get(id)
        if (watch != null && watch.episode == n && !watch.finished) from = maxOf(from, watch.position - 3)
        from = from.coerceAtLeast(0.0)

        clearQueuedNext("正在更换匿名设备，已暂停预排")
        prefetchJob?.cancel()
        prefetchJob = null
        queueJob?.cancel()
        queueJob = null
        val token = ++gen
        pending = false
        state = PlayerState.ResettingDevice
        stopItem()
        app.scope.launch {
            try {
                app.catalog.resetDevice()
                if (gen != token) return@launch
                invalidateAfterDeviceReset()
                play(id, n, from)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == token) {
                    state = PlayerState.Failed(friendly(e), PlaybackFailure.from(e, ep.id, SdkDiagnostics.snapshot()))
                }
            }
        }
    }

    /**
     * Pauses, as the viewer leaves the player, unless picture in picture
     * goes on showing it. An episode still on its way won't start.
     */
    fun leave() {
        isPresented = false
        if (inPictureInPicture) return
        progress(persist = true)
        app.history.persistNow()
        clearQueuedNext("离开播放器，已清除队尾预排")
        foregroundTargetEpisodeId = null
        prefetchJob?.cancel()
        prefetchJob = null
        danmakuJob?.cancel()
        danmakuJob = null
        danmakuFor = ""
        danmaku = emptyList()
        video.pause()
        if (state == PlayerState.Resolving || state == PlayerState.ResettingDevice) {
            gen++
            pending = false
            state = PlayerState.Idle
        }
    }

    // MARK: - Leaving the app

    /**
     * Whether the episode plays, or is on its way to, rather than paused:
     * what the viewer coming back to the app, or the next launch, goes on with.
     */
    val playing: Boolean
        get() = when {
            away -> playOnReturn
            state == PlayerState.Resolving -> !startPaused
            state == PlayerState.Buffering || state == PlayerState.Playing -> !paused
            else -> false
        }

    /**
     * Pauses the episode as the viewer leaves the app, noting where they got
     * to and whether it played, so that coming back plays it on.
     */
    fun leaveApp() {
        if (!isPresented || away) return
        playOnReturn = playing
        away = true
        video.pause()
        progress(persist = true)
        app.history.persistNow()
    }

    /** Plays the episode on as the viewer comes back to the app, if it played as they left. */
    fun returnToApp() {
        if (!away) return
        val play = playOnReturn
        away = false
        playOnReturn = false
        if (play && isPresented && video.hasItem && (state == PlayerState.Buffering || state == PlayerState.Playing)) video.play()
    }

    // MARK: - Double speed while held

    /** Starts a press and hold on the video: double speed until it ends, unless double speed is locked on already. */
    fun beginHold() {
        if (speed == DOUBLE_RATE) { // locked here, or picked from the speed menu
            doubleSpeed = DoubleSpeed.LOCKED
            return
        }
        doubleSpeed = DoubleSpeed.HELD
        baseRate = speed
        video.speed = DOUBLE_RATE
        video.play()
    }

    /**
     * Ends a press and hold. A swipe during it flips the lock: down while
     * held locks double speed on, for the episodes after too; up while
     * locked goes back to the speed before.
     */
    fun endHold(swiped: Boolean) {
        when {
            doubleSpeed == DoubleSpeed.HELD && swiped -> {
                doubleSpeed = DoubleSpeed.LOCKED
                chooseSpeed(DOUBLE_RATE)
            }
            (doubleSpeed == DoubleSpeed.HELD && !swiped) || (doubleSpeed == DoubleSpeed.LOCKED && swiped) -> {
                doubleSpeed = DoubleSpeed.OFF
                chooseSpeed(baseRate)
            }
        }
    }

    // MARK: - Comments over the video

    /** Shows the comments over the video, the episode's own, or hides them; the episodes after follow suit. */
    fun chooseDanmaku(on: Boolean) {
        val effective = on && app.danmakuSupported
        showDanmaku = effective
        if (!effective) {
            dropDanmaku()
            return
        }
        val sp = page ?: return
        sp.episode(number)?.let { loadDanmaku(sp.id, it.id) }
    }

    /**
     * Fetches the episode's comments unless they are here or on their way;
     * another episode's go. They come a stretch of the episode at a time,
     * and a stretch may have none with more to come after. A failure leaves
     * those that came, and the episode's next start tries afresh.
     */
    private fun loadDanmaku(seriesID: String, episode: String) {
        if (!app.danmakuSupported || !showDanmaku || episode == danmakuFor) return
        dropDanmaku()
        danmakuFor = episode
        danmakuJob = app.scope.launch {
            val seen = HashSet<String>()
            var cursor: String? = null
            repeat(100) { // short of a server that never says it is done
                val r = attempt { app.catalog.listDanmaku(seriesID, episode, DanmakuOptions(cursor = cursor)) }.getOrElse {
                    debugLog { "danmaku: $episode: $it" }
                    danmakuFor = ""
                    return@launch
                }
                val got = r.items.filter { seen.add(it.id) }.mapNotNull(::comment)
                if (got.isNotEmpty()) danmaku = danmaku + got
                val next = r.cursor
                if (!r.hasMore || next.isNullOrEmpty() || next == cursor) return@launch
                cursor = next
            }
        }
    }

    private fun dropDanmaku() {
        danmakuJob?.cancel()
        danmakuJob = null
        danmakuFor = ""
        danmaku = emptyList()
    }

    // MARK: - What the video does

    private fun timeControlChanged() {
        val status = video.status
        paused = status == TimeControl.PAUSED
        if (away && status != TimeControl.PAUSED) {
            away = false
            playOnReturn = false
        }
        tick(status == TimeControl.PLAYING)
        if (episodeID.isEmpty()) return
        val sp = page ?: return
        when (status) {
            TimeControl.PLAYING -> {
                val transitioned = state != PlayerState.Playing
                if (transitioned) {
                    state = PlayerState.Playing
                    start = 0.0 // Initial resume offset only matters until playback has actually started.
                }
                if (transitioned || prewarmNeedsResume) {
                    prewarmNeedsResume = false
                    prefetch(sp)
                }
            }
            TimeControl.WAITING -> if (state == PlayerState.Playing) {
                state = PlayerState.Buffering
                if (prefetchJob?.isActive == true) {
                    prefetchJob?.cancel()
                    prefetchJob = null
                    prewarmNeedsResume = true
                    prewarmStatus = "当前播放缓冲，预热暂缓"
                }
            }
            TimeControl.PAUSED -> {
                progress(persist = true)
                app.history.persistNow()
                if (prefetchJob?.isActive == true) {
                    prefetchJob?.cancel()
                    prefetchJob = null
                    prewarmNeedsResume = true
                    prewarmStatus = "播放已暂停，等待恢复"
                }
            }
        }
    }

    /** Records where the viewer is every 3 seconds while the video plays. */
    private fun tick(on: Boolean) {
        if (!on) {
            ticker?.cancel()
            ticker = null
            return
        }
        if (ticker != null) return
        ticker = app.scope.launch {
            while (isActive) {
                delay(3000)
                val queued = queuedNext
                if (queued != null && expired(queued.playback)) {
                    clearQueuedNext("预排链接临近过期，已清除队尾")
                    val sp = page
                    if (sp != null && state == PlayerState.Playing && !paused && isPresented &&
                        app.playbackLab.config.transitionMode == EpisodeTransitionMode.QUEUE
                    ) prefetch(sp)
                }
                progress(persist = false)
            }
        }
    }

    private fun itemFailed(message: String, decoderFailure: Boolean = false) {
        if (episodeID.isEmpty()) return
        playbackDebugLog { "player: $message" }

        // Some TV firmware exposes a working HEVC decoder at 720p but fails
        // at 1080p. Before reducing resolution, retry an AVC/H.264 stream at
        // the same definition when the playback response actually has one.
        if (decoderFailure && !sameQualityCodecFallbackTried && isHevcCodec(selectedCodec)) {
            val hasSameQualityAvc = availableStreams.any {
                lines(it) == quality && isAvcCodec(it.codec) && !it.hls && !it.dash
            }
            val id = seriesID
            if (hasSameQualityAvc && id != null) {
                sameQualityCodecFallbackTried = true
                preferAvcForCurrentEpisode = true
                val current = video.position
                val saved = app.history.get(id)
                    ?.takeIf { it.episode == number && !it.finished }?.position ?: start
                val resumeAt = if (current.isFinite() && (current > 0.0 || state == PlayerState.Playing)) current else saved
                playbackDebugLog {
                    "decoder failed at ${quality}p HEVC; retrying same-definition AVC/H.264 from ${resumeAt}s"
                }
                play(id, number, resumeAt.coerceAtLeast(0.0))
                return
            }
        }

        if (decoderFailure && !decoderFallbackTried) {
            val lower = qualities.filter { it < quality }.maxOrNull()
            val id = seriesID
            if (lower != null && id != null) {
                decoderFallbackTried = true
                val current = video.position
                val saved = app.history.get(id)?.takeIf { it.episode == number && !it.finished }?.position ?: start
                val resumeAt = if (current.isFinite() && (current > 0.0 || state == PlayerState.Playing)) current else saved
                decoderFallbackQuality = lower
                playbackDebugLog {
                    "decoder failed at ${quality}p; same-definition AVC fallback unavailable or already failed; " +
                        "retrying at ${lower}p from ${resumeAt}s"
                }
                play(id, number, resumeAt.coerceAtLeast(0.0))
                return
            }
        }
        clearQueuedNext("播放失败，已清除队尾预排")
        state = PlayerState.Failed(message)
        futures.remove(episodeID)
    }

    private fun clearPrefetchedStreams(exceptUri: String? = activeStreamUri) {
        val stale = prefetchedStreams.values.toList()
        prefetchedStreams.clear()
        val protectedUri = queuedNext?.uri
        stale.map { it.uri }.distinct().filter { it != exceptUri && it != protectedUri }.forEach(streams::releaseMemory)
        prewarmEpisodes = emptyList()
    }

    /** Invalidate anything resolved with the previous anonymous-device identity. */
    fun invalidateAfterDeviceReset() {
        clearQueuedNext("匿名设备已更换，已清理预排队列")
        prefetchJob?.cancel()
        prefetchJob = null
        futures.values.forEach { future ->
            if (future.outcome == null) future.result.cancel()
        }
        futures.clear()
        foregroundTargetEpisodeId = if (isPresented) episodeID.takeIf { it.isNotBlank() } else null
        val keepUri = if (isPresented) activeStreamUri else null
        clearPrefetchedStreams(exceptUri = keepUri)
        if (keepUri == null) {
            activeStreamUri?.let(streams::releaseMemory)
            activeStreamUri = null
        }
        prewarmNeedsResume = true
        prewarmStatus = "匿名设备已更换，已清理预热缓存"
    }

    fun refreshPrewarmSettings() {
        clearQueuedNext()
        prefetchJob?.cancel()
        prefetchJob = null
        prewarmEpisodes = emptyList()
        streams.configure(app.playbackLab.config)
        val sp = page
        if (!app.playbackLab.config.prewarmEnabled) {
            prewarmNeedsResume = false
            clearPrefetchedStreams(exceptUri = activeStreamUri)
            prewarmStatus = "自动预热已关闭"
        } else if (sp != null && state == PlayerState.Playing && !paused && isPresented) {
            prewarmNeedsResume = false
            prefetch(sp)
        } else {
            prewarmNeedsResume = true
            prewarmStatus = "设置已保存，等待播放稳定"
        }
    }

    private fun prefetch(sp: SeriesPage) {
        prefetchJob?.cancel()
        prefetchJob = null
        prewarmEpisodes = emptyList()
        val config = app.playbackLab.config.normalized()
        streams.configure(config)
        if (!config.prewarmEnabled) {
            clearQueuedNext("方案 A 未启用（自动预热已关闭）")
            prewarmStatus = "自动预热已关闭"
            return
        }
        if (config.transitionMode != EpisodeTransitionMode.QUEUE) clearQueuedNext("默认方案（单集播完切换）")
        val currentNumber = number
        val currentGen = gen
        prewarmStatus = "正在准备后续集播放资源"
        prefetchJob = app.scope.launch {
            val prepared = mutableListOf<Pair<Int, PrefetchedStream>>()
            var queueCandidateUri: String? = null
            try {
                for (offset in 1..config.resourceDepth) {
                    if (!prewarmStillValid(sp, currentNumber, currentGen)) break
                    var targetSp = sp
                    var next = sp.episode(currentNumber + offset)
                    if (next == null && offset == 1 && config.transitionMode == EpisodeTransitionMode.QUEUE) {
                        // Season metadata may arrive after the active episode starts; wait briefly before falling back.
                        var seasonWaitMs = 0
                        while (sp.series?.isMultiSeason == true && sp.seasons == null && seasonWaitMs < 8_000) {
                            if (!prewarmStillValid(sp, currentNumber, currentGen)) return@launch
                            delay(100)
                            seasonWaitMs += 100
                        }
                        val following = app.following(sp, currentNumber)
                        if (following != null && following.first != sp.id) {
                            targetSp = app.seriesPage(following.first)
                            var directoryWaitMs = 0
                            while (directoryWaitMs < 8_000 &&
                                (targetSp.series == null || targetSp.episode(following.second) == null)
                            ) {
                                if (!prewarmStillValid(sp, currentNumber, currentGen)) return@launch
                                delay(100)
                                directoryWaitMs += 100
                            }
                            next = targetSp.episode(following.second)
                            if (targetSp.series == null || next == null) {
                                prewarmStatus = "跨季下一集信息未及时就绪，将回退正常切集"
                                break
                            }
                        }
                    }
                    val nextEpisode = next ?: break
                    if (!nextEpisode.playable) continue
                    prewarmStatus = "正在准备第 " + nextEpisode.number + " 集的播放资源"
                    val result = try {
                        resolve(nextEpisode).result.await().getOrThrow()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        playbackDebugLog { "prewarm resolve failed: " + e.javaClass.simpleName }
                        continue
                    }
                    if (!prewarmStillValid(sp, currentNumber, currentGen) || expired(result.playback)) break
                    val playback = result.playback
                    val stream = pickStream(playback.streams, preferredQuality) ?: continue
                    if (stream.hls || stream.dash || playback.audioUrl.isNotEmpty()) continue
                    var key: ByteArray? = null
                    if (playback.protected || stream.protected) {
                        val contentKey = result.contentKey ?: continue
                        key = hexBytes(contentKey.key)
                        if (key.size != 16) continue
                    }
                    val cacheId = "${targetSp.id}|${nextEpisode.id}|${lines(stream)}|${stream.codec}|${stream.width}x${stream.height}|${stream.bitrate}"
                    // Refresh insertion-order LRU on a cache hit and validate the exact selected stream.
                    val existing = prefetchedStreams.remove(nextEpisode.id)
                    val warm = if (
                        existing != null && existing.result === result &&
                        existing.quality == preferredQuality && existing.cacheId == cacheId
                    ) {
                        existing
                    } else {
                        if (existing != null && existing.uri != activeStreamUri) streams.releaseMemory(existing.uri)
                        val sources = mutableListOf(stream.url.trim())
                        if (stream.backupUrl.isNotBlank() && stream.backupUrl != stream.url) sources += stream.backupUrl.trim()
                        val uri = streams.register(sources, key, cacheId)
                        try {
                            runInterruptible(Dispatchers.IO) { streams.prepare(uri) }
                        } catch (e: CancellationException) {
                            // play() records its target before cancelling this job; a matching episode is being promoted.
                            if (uri != activeStreamUri && nextEpisode.id != foregroundTargetEpisodeId) streams.releaseMemory(uri)
                            throw e
                        } catch (e: Exception) {
                            if (uri != activeStreamUri && nextEpisode.id != foregroundTargetEpisodeId) streams.releaseMemory(uri)
                            playbackDebugLog { "prewarm stream prepare failed: " + e.javaClass.simpleName }
                            continue
                        }
                        PrefetchedStream(result, preferredQuality, cacheId, uri)
                    }
                    prefetchedStreams[nextEpisode.id] = warm
                    prepared += nextEpisode.number to warm
                    if (offset == 1 && config.transitionMode == EpisodeTransitionMode.QUEUE) {
                        queueCandidateUri = warm.uri
                        armQueueForNextEpisode(sp, currentNumber, currentGen, targetSp, nextEpisode, warm)
                    }
                    prewarmEpisodes = prepared.map { it.first }
                    prewarmStatus = "已准备第 " + nextEpisode.number + " 集的链接、文件信息和 CENC 布局"
                    val protectedUris = prepared.mapTo(HashSet()) { it.second.uri }
                    queuedNext?.uri?.let { protectedUris.add(it) }
                    while (prefetchedStreams.size > (config.resourceDepth + 1).coerceAtLeast(2)) {
                        val oldestId = prefetchedStreams.entries.firstOrNull { it.value.uri !in protectedUris }?.key ?: break
                        val stale = prefetchedStreams.remove(oldestId)
                        if (stale != null && stale.uri != activeStreamUri) streams.releaseMemory(stale.uri)
                    }
                }
                if (!prewarmStillValid(sp, currentNumber, currentGen)) return@launch
                if (prepared.isEmpty()) {
                    prewarmStatus = "没有可预热的后续集"
                    return@launch
                }
                val shouldFetchBody = config.mediaPrefetchEnabled && streams.shouldPrefetchMediaBody()
                if (shouldFetchBody && config.prefetchTimingId == "near_end") {
                    prewarmStatus = "播放资源已准备，等待结束前 " + config.leadSeconds + " 秒预取正文"
                    while (prewarmStillValid(sp, currentNumber, currentGen) &&
                        !config.shouldStartBodyPrefetch(video.position, video.duration, video.speed)
                    ) delay(500L)
                    if (!prewarmStillValid(sp, currentNumber, currentGen)) return@launch
                }
                if (shouldFetchBody) {
                    for ((index, item) in prepared.withIndex()) {
                        if (!prewarmStillValid(sp, currentNumber, currentGen)) break
                        if (queuedNext?.uri == item.second.uri) continue
                        // At the near_end boundary, let Media3 own the next episode instead of racing RAM prefetch.
                        if (
                            config.transitionMode == EpisodeTransitionMode.QUEUE &&
                            config.prefetchTimingId == "near_end" &&
                            queueCandidateUri == item.second.uri
                        ) {
                            playbackDebugLog { "prewarm body skipped: next episode is owned by the Media3 queue" }
                            continue
                        }
                        val stats = streams.stats()
                        val free = (stats.memoryEffectiveBudgetBytes - stats.memoryAllocatedBytes).coerceAtLeast(0L)
                        // Give the next episode first claim on free RAM; later episodes may use only what remains.
                        val perEpisodeBudget = free
                        if (perEpisodeBudget <= 0L) {
                            prewarmStatus = "RAM 预算已用满，优先保留下一集"
                            break
                        }
                        prewarmStatus = "正在把第 " + item.first + " 集正文预取到 RAM"
                        try {
                            val retained = runInterruptible(Dispatchers.IO) {
                                streams.prefetchMedia(item.second.uri, perEpisodeBudget, priority = PlaybackMediaCache.prefetchPriority(index))
                            }
                            playbackDebugLog { "prewarm retained bytes=" + retained + "; flash cache disabled" }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            playbackDebugLog { "prewarm body failed: " + e.javaClass.simpleName }
                        }
                    }
                }
                if (gen == currentGen && seriesID == sp.id && number == currentNumber) {
                    val stats = streams.stats()
                    prewarmStatus = when {
                        !shouldFetchBody -> "已准备 " + prepared.size + " 集播放资源；视频正文不主动预取"
                        stats.memoryCachedBytes > 0L -> "已准备 " + prepared.size + " 集；RAM 正文已缓存 " + (stats.memoryCachedBytes / (1024L * 1024L)) + " MiB"
                        else -> "已准备 " + prepared.size + " 集资源；当前内存预算未允许保留正文"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == currentGen && seriesID == sp.id && number == currentNumber) prewarmStatus = "预热暂时失败，播放会按需读取"
                playbackDebugLog { "prewarm failure: " + e.javaClass.simpleName + ": " + e.message }
            }
        }
    }

    private fun prewarmStillValid(sp: SeriesPage, currentNumber: Int, currentGen: Int): Boolean =
        gen == currentGen && seriesID == sp.id && number == currentNumber &&
            state == PlayerState.Playing && !paused && isPresented &&
            app.playbackLab.config.prewarmEnabled

    // Queue scheduling survives pause/buffering; only identity, visibility or config changes invalidate it.
    private fun queueStillRelevant(sp: SeriesPage, currentNumber: Int, currentGen: Int): Boolean {
        val config = app.playbackLab.config.normalized()
        return gen == currentGen && seriesID == sp.id && number == currentNumber &&
            episodeID.isNotEmpty() && isPresented &&
            state != PlayerState.Idle && state != PlayerState.ResettingDevice &&
            state !is PlayerState.Failed &&
            config.prewarmEnabled && config.transitionMode == EpisodeTransitionMode.QUEUE
    }

    private fun defaultQueueStatus(): String = when {
        app.playbackLab.config.transitionMode != EpisodeTransitionMode.QUEUE -> "默认方案（单集播完切换）"
        !app.playbackLab.config.prewarmEnabled -> "方案 A 未启用（自动预热已关闭）"
        else -> "方案 A 待命（等待下一集就绪）"
    }

    private fun clearQueuedNext(reason: String? = null) {
        queueJob?.cancel()
        queueJob = null
        val old = queuedNext
        queuedNext = null
        video.clearQueuedNext()
        if (old != null) playbackDebugLog { "queue: cleared (${reason ?: "reset"})" }
        queueStatus = reason ?: defaultQueueStatus()
    }

    private fun buildQueuedEpisode(sp: SeriesPage, ep: Episode, warm: PrefetchedStream): QueuedEpisode? {
        val playback = warm.result.playback
        if (expired(playback) || warm.quality != preferredQuality) return null
        val candidates = playable(playback.streams)
        val stream = pickStream(candidates, preferredQuality) ?: return null
        if (stream.hls || stream.dash || playback.audioUrl.isNotEmpty()) return null
        val cacheId = "${sp.id}|${ep.id}|${lines(stream)}|${stream.codec}|${stream.width}x${stream.height}|${stream.bitrate}"
        if (cacheId != warm.cacheId) return null
        val cover = sp.series?.coverUrl.orEmpty()
        val item = VideoItem(uri = warm.uri, episodeId = ep.id, title = sp.series?.title.orEmpty(),
            subtitle = "第 ${ep.number} 集", artwork = app.artwork(cover), artworkUri = cover)
        return QueuedEpisode(
            seriesId = sp.id, number = ep.number, episodeId = ep.id, uri = warm.uri,
            playback = playback, availableStreams = candidates,
            qualities = candidates.map(::lines).toSortedSet().sortedDescending(),
            quality = lines(stream), codec = stream.codec, width = stream.width,
            height = stream.height, bitrate = stream.bitrate.toLong(), item = item,
        )
    }

    private fun armQueueForNextEpisode(
        currentSp: SeriesPage,
        currentNumber: Int,
        currentGen: Int,
        targetSp: SeriesPage,
        next: Episode,
        warm: PrefetchedStream,
    ) {
        val config = app.playbackLab.config.normalized()
        if (config.transitionMode != EpisodeTransitionMode.QUEUE) {
            clearQueuedNext("默认方案（单集播完切换）")
            return
        }
        if (sleep == Sleep.EndOfEpisode) {
            clearQueuedNext("定时播完本集停止，已暂缓队尾预排")
            return
        }
        queueJob?.cancel()
        queueStatus = "方案 A 待命（距片尾 ${config.effectiveQueueLeadSeconds()} 秒预排第 ${next.number} 集）"
        queueJob = app.scope.launch {
            while (
                queueStillRelevant(currentSp, currentNumber, currentGen) &&
                sleep != Sleep.EndOfEpisode &&
                !(
                    state == PlayerState.Playing && !paused && video.status == TimeControl.PLAYING &&
                        app.playbackLab.config.normalized().shouldEnqueueNext(
                            video.position, video.duration, video.speed,
                        )
                )
            ) delay(250L)
            if (!queueStillRelevant(currentSp, currentNumber, currentGen)) return@launch
            if (sleep == Sleep.EndOfEpisode) {
                clearQueuedNext("定时播完本集停止，已暂缓队尾预排")
                return@launch
            }
            val built = buildQueuedEpisode(targetSp, next, warm)
            if (built == null) {
                clearQueuedNext("下一集链接或清晰度不再适用，播完后重新解析")
                return@launch
            }
            queuedNext = built
            video.enqueueNext(built.item)
            queueStatus = "方案 A 已预排第 ${next.number} 集到队尾"
            playbackDebugLog { "queue: enqueued ${targetSp.id}#${next.number} (${next.id})" }
        }
    }

    private fun onQueuedTransition(episodeId: String) {
        val queued = queuedNext
        if (queued == null || queued.episodeId != episodeId) {
            playbackDebugLog { "queue: ignored unexpected transition to $episodeId" }
            return
        }
        queuedNext = null
        queueJob?.cancel()
        queueJob = null
        prefetchJob?.cancel()
        prefetchJob = null
        val previousPage = page
        if (previousPage != null && this.episodeID.isNotEmpty()) record(previousPage, number, 0.0, 0.0, finished = true, persist = false)
        val previousUri = activeStreamUri
        if (previousUri != null && previousUri != queued.uri) streams.releaseMemory(previousUri)
        prefetchedStreams.remove(queued.episodeId)

        val previousSeriesId = seriesID
        gen++
        seriesID = queued.seriesId
        number = queued.number
        episodeID = queued.episodeId
        foregroundTargetEpisodeId = queued.episodeId
        activeStreamUri = queued.uri
        if (previousSeriesId != queued.seriesId) clearPrefetchedStreams(exceptUri = queued.uri)
        start = 0.0
        startPaused = false
        pending = false
        initialEndRecovered = false
        away = false
        playOnReturn = false
        decoderFallbackTried = false
        sameQualityCodecFallbackTried = false
        preferAvcForCurrentEpisode = false
        decoderFallbackQuality = null
        availableStreams = queued.availableStreams
        qualities = queued.qualities
        quality = queued.quality
        selectedCodec = queued.codec
        sourceWidth = queued.width
        sourceHeight = queued.height
        sourceBitrate = queued.bitrate
        if (queued.width > 0 && queued.height > 0) wide = queued.width > queued.height
        else if (previousSeriesId != queued.seriesId) wide = false
        paused = !video.wantsToPlay || video.status == TimeControl.PAUSED
        state = if (video.status == TimeControl.WAITING || video.status == TimeControl.PAUSED) PlayerState.Buffering else PlayerState.Playing
        video.speed = if (doubleSpeed == DoubleSpeed.HELD) DOUBLE_RATE else speed

        val nextPage = app.seriesEntry(queued.seriesId)
        nextPage.reveal(queued.number)
        record(nextPage, queued.number, 0.0, 0.0, finished = false, persist = true)
        loadDanmaku(nextPage.id, queued.episodeId)
        queueStatus = "方案 A 已无缝切入第 ${queued.number} 集"
        playbackDebugLog { "queue: promoted ${queued.seriesId}#${queued.number} (${queued.episodeId})" }
        if (app.playbackLab.config.transitionMode == EpisodeTransitionMode.QUEUE &&
            state == PlayerState.Playing && !paused && isPresented
        ) {
            prewarmNeedsResume = false
            prefetch(nextPage)
        } else if (app.playbackLab.config.prewarmEnabled) {
            prewarmNeedsResume = true
        }
    }

    private fun progress(persist: Boolean = false) {
        if (episodeID.isEmpty() || !video.hasItem) return
        val sp = page ?: return
        val t = video.position
        if (!t.isFinite() || t <= 0) return
        val d = video.duration
        record(sp, number, t, if (d.isFinite()) d else 0.0, finished = false, persist = persist)
    }

    /** On to the next episode, or the next season's first, unless the sleep timer stops here. */
    internal fun ended() {
        val sp = page ?: return
        // A handoff/resume seek at EOF may produce STATE_ENDED before the first Playing state.
        if (state == PlayerState.Buffering && start > 0.0 && !initialEndRecovered) {
            val d = video.duration
            val fallback = if (d.isFinite() && d > 2.0) (d - 2.0).coerceAtLeast(0.0) else 0.0
            if (fallback < start) {
                initialEndRecovered = true
                start = fallback
                video.seek(fallback)
                video.play()
                return
            }
        }
        clearQueuedNext("本集结束，已清除队尾预排")
        episodeID = "" // the pause that follows the end is no progress
        record(sp, number, 0.0, 0.0, finished = true)
        if (sleep == Sleep.EndOfEpisode) {
            chooseSleep(Sleep.Off)
            if (state == PlayerState.Buffering) state = PlayerState.Idle
            return
        }
        val next = app.following(sp, number)
        if (next != null) {
            play(next.first, next.second)
        } else if (state == PlayerState.Buffering) {
            state = PlayerState.Idle
        }
    }

    private fun record(
        sp: SeriesPage,
        n: Int,
        position: Double,
        duration: Double,
        finished: Boolean,
        persist: Boolean = true,
    ) {
        val s = sp.series ?: return
        app.history.record(
            Watch(
                seriesID = sp.id, title = s.title, cover = s.coverUrl, episode = n, position = position,
                duration = duration, total = sp.episodes.size, finished = finished,
                watched = if (watchedEnough(position, duration, finished)) listOf(n) else emptyList(),
            ),
            persist = persist,
        )
    }
}

/**
 * The stream of a model to play: of the definitions up to q, the best, or
 * the lowest if all are above it; the best of all when q is null. Of
 * streams the same, the richest.
 */
fun pickStream(streams: List<Stream>, near: Int? = null, preferredCodec: String? = null): Stream? {
    val ok = playable(streams)
    // Preserve the original resolution/bitrate ordering unless a failed
    // decoder explicitly asks us to try another codec at the same quality.
    if (preferredCodec == null) {
        val order = compareBy<Stream>({ lines(it) }, { it.bitrate })
        if (near == null) return ok.maxWithOrNull(order)
        return ok.filter { lines(it) <= near }.maxWithOrNull(order) ?: ok.minByOrNull { lines(it) }
    }

    val order = compareBy<Stream>(
        { lines(it) },
        { if (codecMatchesPreference(it.codec, preferredCodec)) 1 else 0 },
        { it.bitrate },
    )
    if (near == null) return ok.maxWithOrNull(order)
    val withinLimit = ok.filter { lines(it) <= near }
    if (withinLimit.isNotEmpty()) return withinLimit.maxWithOrNull(order)
    val lowestDefinition = ok.minOfOrNull(::lines) ?: return null
    return ok.filter { lines(it) == lowestDefinition }
        .maxWithOrNull(compareBy<Stream>({ if (codecMatchesPreference(it.codec, preferredCodec)) 1 else 0 }, { it.bitrate }))
}

private fun codecMatchesPreference(codec: String, preferredCodec: String): Boolean =
    when (preferredCodec.lowercase()) {
        "avc", "h264" -> isAvcCodec(codec)
        "hevc", "h265" -> isHevcCodec(codec)
        else -> codec.contains(preferredCodec, ignoreCase = true)
    }

private fun isAvcCodec(codec: String): Boolean {
    val normalized = codec.lowercase().replace(".", "").replace("-", "").replace("_", "")
    return normalized.contains("h264") || normalized.contains("avc")
}

private fun isHevcCodec(codec: String): Boolean {
    val normalized = codec.lowercase().replace(".", "").replace("-", "").replace("_", "")
    return normalized.contains("hevc") || normalized.contains("h265") ||
        normalized.contains("hvc1") || normalized.contains("hev1")
}

/** The streams with somewhere to fetch them from. */
fun playable(streams: List<Stream>): List<Stream> = streams.filter { it.url.isNotBlank() }

/**
 * A stream's definition, as lines: 720 for "720p", a picture 720 wide and
 * 1280 tall included; from the short side of its picture when the label
 * doesn't say.
 */
fun lines(s: Stream): Int {
    val digits = s.definition.takeWhile { it in '0'..'9' }.toIntOrNull() ?: 0
    if (digits > 0) return digits
    val short = minOf(s.width, s.height)
    return if (short > 0) short else maxOf(s.width, s.height)
}

/**
 * Whether an episode counts as watched: played to its end, or nine tenths
 * of the way, since viewers often skip its last seconds for the next.
 */
fun watchedEnough(position: Double, duration: Double, finished: Boolean): Boolean =
    finished || (duration > 0 && position >= duration * 0.9)

/** Whether the model's CDN URLs expire within a minute. */
fun expired(pb: Playback): Boolean =
    pb.expiresAt > 0 && pb.expiresAt * 1000 < System.currentTimeMillis() + 60_000

fun hexBytes(s: String): ByteArray {
    val t = s.trim()
    if (t.length % 2 != 0) return ByteArray(0)
    return ByteArray(t.length / 2) { i ->
        val hi = Character.digit(t[2 * i], 16)
        val lo = Character.digit(t[2 * i + 1], 16)
        if (hi < 0 || lo < 0) return ByteArray(0)
        (hi * 16 + lo).toByte()
    }
}

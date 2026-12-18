@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.xiaobei206.hongguotvnext.playback

import android.content.Context
import android.os.Build
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.xiaobei206.hongguotvnext.model.TimeControl
import com.xiaobei206.hongguotvnext.model.Video
import com.xiaobei206.hongguotvnext.model.VideoItem
import com.xiaobei206.hongguotvnext.model.VideoListener
import com.xiaobei206.hongguotvnext.model.playbackDebugLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

/**
 * ExoVideo plays the episodes with ExoPlayer, reading each through
 * [CencDataSource]. It is made once, for the whole app: the player's
 * screen, picture in picture and the media session all show the same one.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class ExoVideo(context: Context, registry: StreamRegistry, http: DataSource.Factory) : Video {
    val exo: ExoPlayer = ExoPlayer.Builder(context)
        .setRenderersFactory(createRenderersFactory(context))
        .setMediaSourceFactory(ProgressiveMediaSource.Factory(CencDataSource.Factory(registry, http)))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    override var listener: VideoListener? = null
    override var status = TimeControl.PAUSED
        private set

    init {
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onBandwidthEstimate(eventTime: AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
                PlaybackDiagnostics.onBandwidthEstimate(bitrateEstimate)
            }
            override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                PlaybackDiagnostics.onVideoFormat(format)
            }
            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                PlaybackDiagnostics.onAudioFormat(format)
            }
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                PlaybackDiagnostics.onDecoderInitialized(decoderName)
            }
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                PlaybackDiagnostics.onDroppedVideoFrames(droppedFrames)
            }
        })
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                playbackDebugLog {
                    "播放器状态变化：${when (playbackState) {
                        Player.STATE_IDLE -> "IDLE"
                        Player.STATE_BUFFERING -> "BUFFERING"
                        Player.STATE_READY -> "READY"
                        Player.STATE_ENDED -> "ENDED"
                        else -> playbackState.toString()
                    }}"
                }
                if (playbackState == Player.STATE_ENDED && exo.mediaItemCount > 0 && exo.currentMediaItemIndex >= exo.mediaItemCount - 1) listener?.ended()
            }

            override fun onIsLoadingChanged(isLoading: Boolean) {
                playbackDebugLog { "播放器加载状态：$isLoading" }
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                playbackDebugLog { "媒体项目切换：id=${mediaItem?.mediaId.orEmpty()} reason=$reason" }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && mediaItem != null) {
                    val currentIndex = exo.currentMediaItemIndex
                    if (currentIndex > 0) exo.removeMediaItems(0, currentIndex)
                    PlaybackDiagnostics.onSeamlessItemTransition()
                    listener?.transitionedTo(mediaItem.mediaId)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackDebugLog { "exo: ${error.errorCodeName}: ${error.cause}" }
                listener?.failed(describe(error), isDecoderFailure(error))
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    listener?.aspectChanged(aspect)
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                val now = computeStatus()
                if (now != status) {
                    status = now
                    listener?.statusChanged()
                }
            }
        })
    }

    private fun computeStatus(): TimeControl = when {
        !exo.playWhenReady || exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED -> TimeControl.PAUSED
        exo.isPlaying -> TimeControl.PLAYING
        else -> TimeControl.WAITING
    }

    override val hasItem: Boolean get() = exo.currentMediaItem != null

    override val position: Double
        get() = if (hasItem) exo.currentPosition / 1000.0 else Double.NaN

    override val duration: Double
        get() = exo.duration.let { if (it == C.TIME_UNSET || it <= 0) Double.NaN else it / 1000.0 }

    override val wantsToPlay: Boolean get() = exo.playWhenReady

    override var speed: Float
        get() = exo.playbackParameters.speed
        set(value) = exo.setPlaybackSpeed(value)

    private fun buildMediaItem(item: VideoItem): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.subtitle)
            .setSubtitle(item.subtitle)
            .setDisplayTitle(item.title)
            .apply {
                if (item.artwork != null) {
                    setArtworkData(item.artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                } else if (item.artworkUri.isNotEmpty()) {
                    setArtworkUri(Uri.parse(item.artworkUri))
                }
            }
            .build()
        return MediaItem.Builder()
            .setUri(item.uri)
            .setMediaId(item.episodeId)
            .setMimeType(MimeTypes.VIDEO_MP4)
            .setMediaMetadata(meta)
            .build()
    }

    override fun enqueueNext(item: VideoItem) {
        if (exo.currentMediaItem == null) return
        var currentIndex = exo.currentMediaItemIndex
        if (currentIndex < 0) return
        if (currentIndex > 0) {
            exo.removeMediaItems(0, currentIndex)
            currentIndex = exo.currentMediaItemIndex
        }
        val nextIndex = currentIndex + 1
        if (exo.mediaItemCount > nextIndex) {
            val existing = exo.getMediaItemAt(nextIndex)
            val existingUri = existing.localConfiguration?.uri?.toString()
            if (existing.mediaId == item.episodeId && existingUri == item.uri) {
                if (exo.mediaItemCount > nextIndex + 1) exo.removeMediaItems(nextIndex + 1, exo.mediaItemCount)
                return
            }
            exo.removeMediaItems(nextIndex, exo.mediaItemCount)
        }
        exo.addMediaItem(buildMediaItem(item))
        playbackDebugLog { "方案 A 已将下集排入队列：episode=${item.episodeId}" }
    }

    override fun clearQueuedNext() {
        val currentIndex = exo.currentMediaItemIndex
        if (currentIndex < 0) return
        val nextIndex = currentIndex + 1
        if (exo.mediaItemCount > nextIndex) exo.removeMediaItems(nextIndex, exo.mediaItemCount)
    }

    override fun load(item: VideoItem, start: Double) {
        clearQueuedNext()
        PlaybackDiagnostics.resetMedia()
        exo.setMediaItem(buildMediaItem(item), (start * 1000).toLong().coerceAtLeast(0))
        exo.prepare()
    }

    override fun clear() {
        exo.stop()
        exo.clearMediaItems()
    }

    override fun play() {
        if (exo.playbackState == Player.STATE_IDLE && exo.currentMediaItem != null) exo.prepare()
        exo.play()
    }

    override fun pause() = exo.pause()

    override fun seek(seconds: Double) = exo.seekTo((seconds * 1000).toLong().coerceAtLeast(0))

    /** The video's picture, as width over height; 9:16 until it is known. Picture in picture follows it. */
    var aspect by mutableFloatStateOf(9f / 16f)
        private set
}


/**
 * Keep the Android 12 asynchronous MediaCodec queueing default everywhere except
 * the specifically diagnosed Huawei/Novatek NYHS-360A target.
 */
private fun createRenderersFactory(context: Context): DefaultRenderersFactory {
    val forceSynchronousQueueing = MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        device = Build.DEVICE,
        hardware = Build.HARDWARE,
        apiLevel = Build.VERSION.SDK_INT,
    )
    playbackDebugLog {
        "MediaCodec queueing policy: ${if (forceSynchronousQueueing) "forced_synchronous" else "platform_default"} " +
            "(manufacturer=${Build.MANUFACTURER}, model=${Build.MODEL}, device=${Build.DEVICE}, " +
            "hardware=${Build.HARDWARE}, api=${Build.VERSION.SDK_INT})"
    }
    return DefaultRenderersFactory(context).apply {
        if (forceSynchronousQueueing) {
            forceDisableMediaCodecAsynchronousQueueing()
        }
        // Preserve the existing decoder-initialization fallback behavior.
        setEnableDecoderFallback(true)
    }
}

/** Only actual codec failures are eligible for automatic quality reduction. */
private fun isDecoderFailure(e: PlaybackException): Boolean = e.errorCode in setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
)

/** Says why the video stopped, in the viewer's words. */
private fun describe(e: PlaybackException): String = when (e.errorCode) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    -> "这台设备解码不了这一集的视频（HEVC），可以在「⋯ › 清晰度」里换低一档试试"
    else -> "视频加载失败，请重试"
}

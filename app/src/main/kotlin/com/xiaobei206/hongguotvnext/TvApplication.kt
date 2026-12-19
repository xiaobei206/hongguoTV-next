package com.xiaobei206.hongguotvnext

import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.media3.datasource.DefaultHttpDataSource
import com.xiaobei206.hongguotvnext.covers.CoverStore
import com.xiaobei206.hongguotvnext.model.AppModel
import com.xiaobei206.hongguotvnext.model.SdkCatalog
import com.xiaobei206.hongguotvnext.model.SdkDiagnostics
import com.xiaobei206.hongguotvnext.model.debugLogger
import com.xiaobei206.hongguotvnext.model.playbackDebugLogger
import com.xiaobei206.hongguotvnext.playback.ExoVideo
import com.xiaobei206.hongguotvnext.playback.PlaybackMediaCache
import com.xiaobei206.hongguotvnext.playback.StreamRegistry
import dev.openhongguo.ClientOptions
import dev.openhongguo.OpenhongguoClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.io.File

@androidx.media3.common.util.UnstableApi
class TvApplication : Application() {
    var model: AppModel? = null
        private set
    lateinit var video: ExoVideo
        private set
    lateinit var covers: CoverStore
        private set
    private lateinit var appScope: CoroutineScope
    var startupError: String = ""
        private set
    var handoffServer: TvHandoffServer? = null
        private set

    override fun onCreate() {
        super.onCreate()
        val debug = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        DebugCenter.initialize(this)
        DebugCenter.onAppDataDebugEnabled = { SdkDiagnostics.initialize(this) }
        if (DebugCenter.isEnabled(DebugCategory.APP_DATA) || DebugCenter.isEnabled(DebugCategory.PLAYBACK)) {
            SdkDiagnostics.initialize(this)
        }
        debugLogger = { line ->
            if (DebugCenter.isEnabled(DebugCategory.APP_DATA)) {
                DebugCenter.record(DebugCategory.APP_DATA, line)
                if (debug) Log.d("HongguoTVNext", line)
            }
        }
        playbackDebugLogger = { line ->
            if (DebugCenter.isEnabled(DebugCategory.PLAYBACK)) {
                DebugCenter.record(DebugCategory.PLAYBACK, line)
                if (debug) Log.d("HongguoTVNext-Playback", line)
            }
        }

        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("hongguoTV-next/${BuildConfig.VERSION_NAME} AndroidTV")
        val mediaCache = PlaybackMediaCache(this)
        val streams = StreamRegistry(http, mediaCache)
        video = ExoVideo(this, streams, http)
        covers = CoverStore()
        appScope = MainScope()
        appScope.launch(Dispatchers.IO) {
            runCatching { File(cacheDir, "covers").deleteRecursively() }
            listOf("home.json", "home.json.tmp", "home.json.bak").forEach { name ->
                runCatching { File(cacheDir, name).delete() }
            }
        }

        try {
            val client = OpenhongguoClient.create(
                this,
                ClientOptions(
                    retryAttempts = 3,
                    deviceResets = 0,
                    logger = { line ->
                        val isPlaybackEndpoint = line.contains("/player/", ignoreCase = true) ||
                            line.contains("video_tab", ignoreCase = true) ||
                            line.contains("video_model", ignoreCase = true) ||
                            line.contains("video_detail", ignoreCase = true)
                        val playbackEvent = line.startsWith("playback ", ignoreCase = true) ||
                            line.startsWith("active playback profile", ignoreCase = true) ||
                            line.startsWith("catalog profile:", ignoreCase = true) ||
                            line.contains("VideoTab", ignoreCase = true) ||
                            line.contains("resolvePlayback", ignoreCase = true) ||
                            (line.startsWith("request transport_error", ignoreCase = true) && isPlaybackEndpoint) ||
                            isPlaybackEndpoint
                        val category = if (playbackEvent) DebugCategory.PLAYBACK else DebugCategory.APP_DATA
                        if (DebugCenter.isEnabled(category)) {
                            SdkDiagnostics.record(line)
                            DebugCenter.record(category, "SDK: $line")
                            if (debug) Log.d("HongguoTVNext-SDK", line)
                        }
                    },
                ),
            )
            model = AppModel(
                SdkCatalog(client), filesDir, cacheDir, appScope, video, streams,
                danmakuSupported = false,
            ).also {
                streams.configure(it.playbackLab.config)
            }
            handoffServer = TvHandoffServer(this).also { it.start() }
        } catch (e: Exception) {
            startupError = e.message ?: e.javaClass.simpleName
            DebugCenter.record(DebugCategory.APP_DATA, "SDK initialization failed: ${e.javaClass.simpleName}: ${e.message}")
            Log.e("HongguoTVNext", "SDK initialization failed", e)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::covers.isInitialized) covers.onTrimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::covers.isInitialized) covers.clearMemory()
    }

    override fun onTerminate() {
        handoffServer?.stop()
        model?.flush()
        if (::video.isInitialized) video.exo.release()
        super.onTerminate()
    }
}

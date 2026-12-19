package com.xiaobei206.hongguotvnext

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xiaobei206.hongguotvnext.model.AppModel
import com.xiaobei206.hongguotvnext.model.Card
import com.xiaobei206.hongguotvnext.model.Fav
import com.xiaobei206.hongguotvnext.model.PlayerState
import com.xiaobei206.hongguotvnext.model.Watch
import com.xiaobei206.hongguotvnext.model.dayLabel
import com.xiaobei206.hongguotvnext.model.todayKey
import com.xiaobei206.hongguotvnext.playback.MediaCodecQueueingPolicy
import com.xiaobei206.hongguotvnext.playback.VideoAspectMode
import com.xiaobei206.hongguotvnext.playback.VideoSurfaceMode
import com.xiaobei206.hongguotvnext.model.seasonLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

private val TvBackground = Color(0xFF0D131A)
private val TvPanel = Color(0xFF18212B)
private val TvPanelRaised = Color(0xFF24313D)
private val TvAccent = Color(0xFFC89452)
private val TvFocus = Color(0xFFF0B65A)
private val TvFocusBorder = Color(0xFFFFF3DD)
private val TvText = Color(0xFFF4F1E9)
private val TvMuted = Color(0xFFA7B0BA)

private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        Result.failure(error)
    }

/**
 * Expands a scroll container's own clipping viewport while preserving the size reported to its
 * parent. Pair it with equal inner content padding so first/last focused items can draw past the
 * original viewport edge without changing their ordinary layout positions or Adaptive grid tracks.
 */
internal fun Modifier.focusOverflowViewport(
    horizontalBleed: Dp,
    verticalBleed: Dp = 0.dp
): Modifier = layout { measurable, constraints ->
    val bleedX = horizontalBleed.roundToPx().coerceAtLeast(0)
    val bleedY = verticalBleed.roundToPx().coerceAtLeast(0)
    val boundedWidth = constraints.hasBoundedWidth
    val boundedHeight = constraints.hasBoundedHeight
    val parentWidth = constraints.maxWidth
    val expandedWidth = if (boundedWidth) parentWidth + bleedX * 2 else constraints.maxWidth
    val expandedMaxHeight = if (boundedHeight) constraints.maxHeight + bleedY * 2 else constraints.maxHeight
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = if (boundedWidth) expandedWidth else constraints.minWidth,
            maxWidth = expandedWidth,
            minHeight = 0,
            maxHeight = expandedMaxHeight
        )
    )
    val reportedWidth = if (boundedWidth) parentWidth else (placeable.width - bleedX * 2).coerceAtLeast(0)
    val reportedHeight = (placeable.height - bleedY * 2).coerceAtLeast(0)
    layout(
        reportedWidth.coerceIn(constraints.minWidth, constraints.maxWidth),
        reportedHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
    ) {
        placeable.place(-bleedX, -bleedY)
    }
}

private enum class TvTab(val title: String) {
    RECOMMEND("推荐"),
    RANK("排行榜"),
    NEW("新剧上线"),
    SEARCH("搜索"),
    FAVORITES("收藏"),
    HISTORY("历史记录"),
    DEVICE("设备接力"),
    DIAGNOSTICS("诊断"),
    SETTINGS("设置"),
}

private enum class TvScreen { BROWSE, DETAIL, PLAYER, DEVICE, DIAGNOSTICS, SETTINGS, PLAYBACK_LAB, CALIBRATE_INTERFACE, CALIBRATE_VIDEO }

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class MainActivity : ComponentActivity() {
    private val tvApp get() = application as TvApplication

    private var screen by mutableStateOf(TvScreen.BROWSE)
    private var tab by mutableStateOf(TvTab.RECOMMEND)
    private var detailId by mutableStateOf("")
    private var playerReturnScreen by mutableStateOf(TvScreen.BROWSE)
    private var handoffEnabled by mutableStateOf(true)
    private var handoffGeneration by mutableStateOf(0L)
    private var backgroundAbortedHandoffToken: Long? = null
    private var disabledAbortedHandoffToken: Long? = null
    private var handoffStopRecorded = false
    private var displayCalibration by mutableStateOf(DisplayCalibration())
    private var videoSurfaceMode by mutableStateOf(VideoSurfaceMode.AUTO)
    private var videoAspectMode by mutableStateOf(VideoAspectMode.AUTO)
    private val calibrationPreferences get() = getSharedPreferences("display_calibration", Context.MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        handoffEnabled = tvApp.handoffServer?.enabled ?: true
        displayCalibration = DisplayCalibration(
            interfaceScalePercent = calibrationPreferences.getInt("interface_scale_percent", 100),
            interfaceLeftExpandSteps = calibrationPreferences.getInt("interface_left_expand_steps", 0),
            interfaceRightExpandSteps = calibrationPreferences.getInt("interface_right_expand_steps", 0),
            interfaceTopExpandSteps = calibrationPreferences.getInt("interface_top_expand_steps", 0),
            interfaceBottomExpandSteps = calibrationPreferences.getInt("interface_bottom_expand_steps", 0),
            videoScalePercent = calibrationPreferences.getInt("video_scale_percent", 100),
            videoLeftExpandSteps = calibrationPreferences.getInt("video_left_expand_steps", 0),
            videoRightExpandSteps = calibrationPreferences.getInt("video_right_expand_steps", 0),
            videoTopExpandSteps = calibrationPreferences.getInt("video_top_expand_steps", 0),
            videoBottomExpandSteps = calibrationPreferences.getInt("video_bottom_expand_steps", 0),
        ).normalized()
        videoSurfaceMode = VideoSurfaceMode.fromId(
            calibrationPreferences.getString("video_surface_mode", VideoSurfaceMode.AUTO.id),
        )
        videoAspectMode = VideoAspectMode.fromId(
            calibrationPreferences.getString("video_aspect_mode", VideoAspectMode.AUTO.id),
        )
        syncVideoSurfaceKind()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = TvAccent,
                secondary = TvAccent,
                background = TvBackground,
                surface = TvPanel,
                onPrimary = TvBackground,
                onBackground = TvText,
                onSurface = TvText
            )) {
                val stateHolder = rememberSaveableStateHolder()
                val model = tvApp.model
                BackHandler(enabled = screen != TvScreen.BROWSE || tab != TvTab.RECOMMEND) {
                    goBack(model)
                }
                Surface(
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                    color = Color.Black,
                    contentColor = TvText
                ) {
                    val fixedScreen = screen == TvScreen.PLAYER ||
                        screen == TvScreen.SETTINGS ||
                        screen == TvScreen.PLAYBACK_LAB ||
                        screen == TvScreen.CALIBRATE_INTERFACE ||
                        screen == TvScreen.CALIBRATE_VIDEO
                    val rootModifier = if (
                        fixedScreen || displayCalibration.isDefault(CalibrationTarget.INTERFACE)
                    ) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.fillMaxSize().graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                            if (size.width <= 0f || size.height <= 0f) {
                                scaleX = 1f
                                scaleY = 1f
                                translationX = 0f
                                translationY = 0f
                            } else {
                                val bounds = displayCalibration.bounds(
                                    CalibrationTarget.INTERFACE, size.width, size.height
                                )
                                scaleX = (bounds.right - bounds.left) / size.width
                                scaleY = (bounds.bottom - bounds.top) / size.height
                                translationX = bounds.left
                                translationY = bounds.top
                            }
                        }
                    }
                    Box(rootModifier) {
                when (screen) {
                    TvScreen.BROWSE -> stateHolder.SaveableStateProvider("tv-browse") {
                        BrowseScreen(
                            model = model,
                            covers = tvApp.covers,
                            selectedTab = tab,
                            onTab = ::selectTab,
                            onOpenSeries = { id ->
                                detailId = id
                                screen = TvScreen.DETAIL
                            },
                            onPlay = { id, episode, position ->
                                model?.cancelBackgroundFeeds()
                                tvApp.covers.cancelPendingLoads()
                                model?.player?.play(id, episode, position)
                                playerReturnScreen = TvScreen.BROWSE
                                screen = TvScreen.PLAYER
                            },
                            onDevice = { screen = TvScreen.DEVICE },
                            onDiagnostics = { screen = TvScreen.DIAGNOSTICS },
                            onSettings = { screen = TvScreen.SETTINGS },
                            startupError = tvApp.startupError
                        )
                    }
                    TvScreen.DETAIL -> if (model != null) {
                        DetailScreen(
                            model = model,
                            seriesId = detailId,
                            covers = tvApp.covers,
                            onBack = { screen = TvScreen.BROWSE },
                            onSelectSeason = { seasonId -> detailId = seasonId },
                            onPlay = { id, episode, position ->
                                model.cancelBackgroundFeeds()
                                tvApp.covers.cancelPendingLoads()
                                model.player.play(id, episode, position)
                                playerReturnScreen = TvScreen.DETAIL
                                screen = TvScreen.PLAYER
                            }
                        )
                    } else StartupProblem(tvApp.startupError)
                    TvScreen.PLAYER -> if (model != null) {
                        TvPlayerScreen(
                            model = model,
                            exo = tvApp.video.exo,
                            onBack = { goBack(model) },
                            calibration = displayCalibration,
                            videoSurfaceMode = videoSurfaceMode,
                            videoAspectMode = videoAspectMode,
                            onVideoAspectModeChange = ::updateVideoAspectMode,
                            onSurfaceKindChanged = { tvApp.video.surfaceKind = it },
                            selfDeviceId = tvApp.handoffServer?.deviceId,
                            selfServiceName = tvApp.handoffServer?.advertisedServiceName,
                            selfDisplayName = tvApp.handoffServer?.displayName,
                        )
                    } else StartupProblem(tvApp.startupError)
                    TvScreen.DEVICE -> DeviceScreen(
                        server = tvApp.handoffServer,
                        enabled = handoffEnabled,
                        onEnabledChange = ::updateHandoffEnabled,
                        onBack = { screen = TvScreen.BROWSE }
                    )
                    TvScreen.DIAGNOSTICS -> DiagnosticsScreen(
                        model = model,
                        covers = tvApp.covers,
                        handoffServer = tvApp.handoffServer,
                        onBack = { screen = TvScreen.BROWSE }
                    )
                    TvScreen.SETTINGS -> SettingsScreen(
                        model = model,
                        handoffEnabled = handoffEnabled,
                        onHandoffEnabledChange = ::updateHandoffEnabled,
                        calibration = displayCalibration,
                        onCalibrationChange = ::updateDisplayCalibration,
                        videoSurfaceMode = videoSurfaceMode,
                        onVideoSurfaceModeChange = ::updateVideoSurfaceMode,
                        videoAspectMode = videoAspectMode,
                        onVideoAspectModeChange = ::updateVideoAspectMode,
                        onOpenInterfaceCalibration = { screen = TvScreen.CALIBRATE_INTERFACE },
                        onOpenVideoCalibration = { screen = TvScreen.CALIBRATE_VIDEO },
                        onOpenPlaybackLab = { screen = TvScreen.PLAYBACK_LAB },
                        onBack = { screen = TvScreen.BROWSE }
                    )
                    TvScreen.PLAYBACK_LAB -> if (model != null) {
                        TvPlaybackLabScreen(model) { screen = TvScreen.SETTINGS }
                    } else StartupProblem(tvApp.startupError)
                    TvScreen.CALIBRATE_INTERFACE -> DisplayCalibrationScreen(
                        target = CalibrationTarget.INTERFACE,
                        calibration = displayCalibration,
                        onCalibrationChange = ::updateDisplayCalibration,
                        onBack = { screen = TvScreen.SETTINGS }
                    )
                    TvScreen.CALIBRATE_VIDEO -> DisplayCalibrationScreen(
                        target = CalibrationTarget.VIDEO,
                        calibration = displayCalibration,
                        onCalibrationChange = ::updateDisplayCalibration,
                        onBack = { screen = TvScreen.SETTINGS }
                    )
                }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        // A direct destroy without onStop must also be reported as a lifecycle abort.
        if (!handoffStopRecorded) backgroundAbortedHandoffToken = handoffGeneration
        // Trigger the application-scoped handoff waiter to reply immediately instead of waiting for socket timeout.
        handoffGeneration++
        super.onDestroy()
    }

    private fun selectTab(next: TvTab) {
        when (next) {
            TvTab.DEVICE -> screen = TvScreen.DEVICE
            TvTab.DIAGNOSTICS -> screen = TvScreen.DIAGNOSTICS
            TvTab.SETTINGS -> screen = TvScreen.SETTINGS
            else -> {
                tab = next
                screen = TvScreen.BROWSE
            }
        }
    }

    private fun goBack(model: AppModel?) {
        when (screen) {
            TvScreen.PLAYER -> {
                model?.player?.leave()
                screen = playerReturnScreen
            }
            TvScreen.CALIBRATE_INTERFACE, TvScreen.CALIBRATE_VIDEO, TvScreen.PLAYBACK_LAB ->
                screen = TvScreen.SETTINGS
            TvScreen.DETAIL, TvScreen.DEVICE, TvScreen.DIAGNOSTICS, TvScreen.SETTINGS ->
                screen = TvScreen.BROWSE
            TvScreen.BROWSE -> if (tab != TvTab.RECOMMEND) tab = TvTab.RECOMMEND
        }
    }

    override fun onResume() {
        super.onResume()
        DebugCenter.record(DebugCategory.APP_DATA, "MainActivity resumed")
        if (DebugCenter.isEnabled(DebugCategory.UPDATE_INSTALL)) {
            val currentVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
            val updatePrefs = getSharedPreferences("update_diagnostic_session", Context.MODE_PRIVATE)
            val previousVersion = updatePrefs.getString("version_before_background", null)
            if (previousVersion != null) {
                val result = if (previousVersion == currentVersion) {
                    "返回前台；版本未变化（$currentVersion），可能已取消安装或仅浏览文件"
                } else {
                    "返回前台；检测到版本变化：$previousVersion -> $currentVersion"
                }
                DebugCenter.recordCritical(DebugCategory.UPDATE_INSTALL, result)
                updatePrefs.edit().remove("version_before_background").commit()
            } else {
                DebugCenter.record(DebugCategory.UPDATE_INSTALL, "应用返回前台；当前版本=$currentVersion")
            }
        }
    }

    override fun onPause() {
        DebugCenter.record(DebugCategory.APP_DATA, "MainActivity paused")
        if (DebugCenter.isEnabled(DebugCategory.UPDATE_INSTALL)) {
            getSharedPreferences("update_diagnostic_session", Context.MODE_PRIVATE)
                .edit().putString(
                    "version_before_background",
                    "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                ).commit()
            DebugCenter.recordCritical(
                DebugCategory.UPDATE_INSTALL,
                "应用进入后台；当前版本=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})；可能切换文件管理器或系统安装器",
            )
        }
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        handoffStopRecorded = false
        tvApp.handoffServer?.let { server ->
            server.updateListener(if (server.enabled) ::handleHandoffRequest else null)
            server.setForeground(true)
        }
        tvApp.model?.player?.returnToApp()
    }

    override fun onStop() {
        // Leaving the foreground is not a competing playback request; report the actual abort reason.
        backgroundAbortedHandoffToken = handoffGeneration
        handoffStopRecorded = true
        handoffGeneration++
        tvApp.handoffServer?.let { server ->
            server.updateListener(null)
            server.setForeground(false)
        }
        tvApp.model?.let { model ->
            model.player.leaveApp()
            model.history.persistNow()
            model.saveSession(model.session())
            model.flush(timeoutMs = 250L)
        }
        super.onStop()
    }

    private fun updateHandoffEnabled(value: Boolean) {
        handoffEnabled = value
        if (!value) {
            disabledAbortedHandoffToken = handoffGeneration
            handoffGeneration++
        }
        val server = tvApp.handoffServer ?: return
        server.updateListener(
            if (value && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ::handleHandoffRequest
            } else {
                null
            },
        )
        server.setEnabled(value)
    }

    private fun updateDisplayCalibration(next: DisplayCalibration) {
        val safe = next.normalized()
        displayCalibration = safe
        syncVideoSurfaceKind()
        calibrationPreferences.edit()
            .putInt("interface_scale_percent", safe.interfaceScalePercent)
            .putInt("interface_left_expand_steps", safe.interfaceLeftExpandSteps)
            .putInt("interface_right_expand_steps", safe.interfaceRightExpandSteps)
            .putInt("interface_top_expand_steps", safe.interfaceTopExpandSteps)
            .putInt("interface_bottom_expand_steps", safe.interfaceBottomExpandSteps)
            .putInt("video_scale_percent", safe.videoScalePercent)
            .putInt("video_left_expand_steps", safe.videoLeftExpandSteps)
            .putInt("video_right_expand_steps", safe.videoRightExpandSteps)
            .putInt("video_top_expand_steps", safe.videoTopExpandSteps)
            .putInt("video_bottom_expand_steps", safe.videoBottomExpandSteps)
            .apply()
    }

    private fun updateVideoSurfaceMode(next: VideoSurfaceMode) {
        videoSurfaceMode = next
        syncVideoSurfaceKind()
        calibrationPreferences.edit().putString("video_surface_mode", next.id).apply()
    }

    private fun syncVideoSurfaceKind() {
        val useSurfaceView = MediaCodecQueueingPolicy.shouldUseSurfaceView(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            device = Build.DEVICE,
            hardware = Build.HARDWARE,
            apiLevel = Build.VERSION.SDK_INT,
            videoCalibrationIsDefault = displayCalibration.isDefault(CalibrationTarget.VIDEO),
            surfaceMode = videoSurfaceMode,
        )
        tvApp.video.surfaceKind = if (useSurfaceView) "surface_view" else "texture_view"
    }

    private fun updateVideoAspectMode(next: VideoAspectMode) {
        videoAspectMode = next
        calibrationPreferences.edit().putString("video_aspect_mode", next.id).apply()
    }

    private fun handleHandoffRequest(
        request: TvHandoffRequest,
        reply: (TvHandoffReply) -> Unit
    ) {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val transferFp = DebugCenter.shortFingerprint(request.transferId)
        runOnUiThread {
            if (!handoffEnabled) {
                DebugCenter.record(DebugCategory.HANDOFF, "接力执行: aborted reason=handoff_disabled transfer_fp=$transferFp")
                reply(
                    TvHandoffReply(
                        request.transferId, false, "电视已关闭设备接力开关",
                        tvApp.handoffServer?.deviceId.orEmpty(), state = "rejected",
                    ),
                )
                return@runOnUiThread
            }
            if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                DebugCenter.record(DebugCategory.HANDOFF, "接力执行: aborted reason=activity_not_started transfer_fp=$transferFp")
                reply(
                    TvHandoffReply(
                        request.transferId, false, "电视页面已关闭，接力已中止",
                        tvApp.handoffServer?.deviceId.orEmpty(), state = "cancelled",
                    ),
                )
                return@runOnUiThread
            }
            val model = tvApp.model
            if (model == null) {
                DebugCenter.record(DebugCategory.HANDOFF, "接力执行: aborted reason=model_uninitialized transfer_fp=$transferFp")
                reply(TvHandoffReply(
                    request.transferId, false, "电视应用模型尚未初始化",
                    tvApp.handoffServer?.deviceId.orEmpty()
                ))
                return@runOnUiThread
            }

            val handoffToken = ++handoffGeneration
            DebugCenter.record(
                DebugCategory.HANDOFF,
                "接力执行: start handoff_seq=$handoffToken transfer_fp=$transferFp series=${request.seriesId} ep=${request.episode} pos_ms=${request.positionMs}",
            )
            detailId = request.seriesId
            playerReturnScreen = TvScreen.BROWSE
            model.cancelBackgroundFeeds()
            tvApp.covers.cancelPendingLoads()
            model.player.play(request.seriesId, request.episode, request.positionMs / 1000.0)
            screen = TvScreen.PLAYER

            // Application-scoped playback work survives Activity teardown, so the TCP peer always receives a reply.
            model.scope.launch {
                var replied = false
                fun sendOnce(value: TvHandoffReply) {
                    if (replied) return
                    replied = true
                    runCatching { reply(value) }
                }
                val server = tvApp.handoffServer
                try {
                    val observed = withTimeoutOrNull(34_000L) {
                        snapshotFlow {
                            Triple(
                                model.player.state,
                                model.player.isPresented,
                                handoffGeneration == handoffToken &&
                                    model.player.seriesID == request.seriesId &&
                                    model.player.number == request.episode,
                            )
                        }.first { (playerState, presented, sameTask) ->
                            !sameTask || !presented || playerState == PlayerState.Idle ||
                                playerState == PlayerState.Playing || playerState is PlayerState.Failed
                        }
                    }
                    val state = observed?.first
                    val sameTarget = handoffGeneration == handoffToken &&
                        model.player.seriesID == request.seriesId &&
                        model.player.number == request.episode
                    val current = sameTarget && model.player.isPresented
                    val resolvedTitle = model.player.page?.series?.title?.takeIf { it.isNotBlank() }
                        ?: request.seriesTitle.ifBlank { model.history.get(request.seriesId)?.title.orEmpty() }
                    val selfName = server?.displayName.orEmpty().ifBlank { "电视" }
                    val titlePart = resolvedTitle.takeIf { it.isNotBlank() }?.let { "《$it》" }.orEmpty()
                    val posPart = if (request.positionMs > 0L) {
                        " (${com.xiaobei206.hongguotvnext.cast.RelayDeviceNames.formatPositionMs(request.positionMs)})"
                    } else ""

                    val result = when {
                        !sameTarget -> {
                            val message = when {
                                disabledAbortedHandoffToken == handoffToken -> "电视已关闭设备接力开关"
                                backgroundAbortedHandoffToken == handoffToken -> "电视已退到后台，接力已中止"
                                else -> "电视播放任务已被其他操作替代"
                            }
                            TvHandoffReply(
                                request.transferId, false, message, server?.deviceId.orEmpty(),
                                state = "cancelled", displayName = selfName,
                            )
                        }
                        !current || state == PlayerState.Idle -> {
                            if (screen == TvScreen.PLAYER) screen = playerReturnScreen
                            TvHandoffReply(
                                request.transferId, false, "电视已取消当前播放任务", server?.deviceId.orEmpty(),
                                state = "cancelled", displayName = selfName,
                            )
                        }
                        state == PlayerState.Playing -> TvHandoffReply(
                            transferId = request.transferId,
                            accepted = true,
                            message = "$selfName 已开始播放${titlePart}第 ${request.episode} 集$posPart",
                            deviceId = server?.deviceId.orEmpty(),
                            state = "playing",
                            displayName = selfName,
                            deviceType = "tv",
                            seriesId = request.seriesId,
                            seriesTitle = resolvedTitle,
                            episode = request.episode,
                            positionMs = request.positionMs,
                        )
                        state is PlayerState.Failed -> {
                            model.player.leave()
                            if (screen == TvScreen.PLAYER) screen = playerReturnScreen
                            TvHandoffReply(
                                request.transferId, false, state.message, server?.deviceId.orEmpty(),
                                state = "failed", displayName = selfName,
                            )
                        }
                        else -> {
                            model.player.leave()
                            if (screen == TvScreen.PLAYER) screen = playerReturnScreen
                            TvHandoffReply(
                                request.transferId, false, "电视加载视频超时", server?.deviceId.orEmpty(),
                                state = "timeout", displayName = selfName,
                            )
                        }
                    }
                    val elapsedMs = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                    DebugCenter.record(
                        DebugCategory.HANDOFF,
                        "接力执行: done handoff_seq=$handoffToken transfer_fp=$transferFp accepted=${result.accepted} " +
                            "elapsed_ms=$elapsedMs player_state=${state?.javaClass?.simpleName ?: "timeout"} message=${result.message}",
                    )
                    com.xiaobei206.hongguotvnext.cast.TvHandoffResultRecord.save(
                        context = applicationContext,
                        deviceName = request.senderName.ifBlank { request.remoteHost.ifBlank { "手机" } },
                        payload = com.xiaobei206.hongguotvnext.cast.TvHandoffPayload(
                            seriesId = request.seriesId,
                            episode = request.episode,
                            positionMs = request.positionMs,
                            seriesTitle = resolvedTitle,
                        ),
                        success = result.accepted,
                        outcomeUnknown = false,
                        message = result.message,
                        deviceType = request.senderDeviceType.ifBlank { "phone" },
                        host = request.remoteHost,
                        direction = "inbound",
                        seriesTitle = resolvedTitle,
                    )
                    sendOnce(result)
                    val senderPrefix = request.senderName.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
                    Toast.makeText(
                        applicationContext,
                        if (result.accepted) "已接收${senderPrefix}接力：${titlePart}第 ${request.episode} 集$posPart"
                        else "接力失败：${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    sendOnce(
                        TvHandoffReply(request.transferId, false, "电视接力等待已取消", server?.deviceId.orEmpty())
                    )
                    throw cancelled
                } catch (error: Exception) {
                    if (handoffGeneration == handoffToken &&
                        model.player.seriesID == request.seriesId &&
                        model.player.number == request.episode &&
                        screen == TvScreen.PLAYER
                    ) {
                        model.player.leave()
                        screen = playerReturnScreen
                    }
                    sendOnce(
                        TvHandoffReply(
                            request.transferId, false,
                            error.message ?: "电视确认播放结果时发生错误",
                            server?.deviceId.orEmpty()
                        )
                    )
                } finally {
                    if (!replied) {
                        sendOnce(
                            TvHandoffReply(
                                request.transferId, false, "电视页面已关闭，接力已中止",
                                tvApp.handoffServer?.deviceId.orEmpty()
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseScreen(
    model: AppModel?,
    covers: com.xiaobei206.hongguotvnext.covers.CoverStore?,
    selectedTab: TvTab,
    onTab: (TvTab) -> Unit,
    onOpenSeries: (String) -> Unit,
    onPlay: (String, Int, Double) -> Unit,
    onDevice: () -> Unit,
    onDiagnostics: () -> Unit,
    onSettings: () -> Unit,
    startupError: String
) {
    var searchText by rememberSaveable { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    val tabs = TvTab.entries
    Row(
        Modifier.fillMaxSize().background(TvBackground).padding(24.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        val navigationListState = rememberLazyListState()
        val navigationScope = rememberCoroutineScope()
        Column(Modifier.width(190.dp).fillMaxHeight()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.tv_brand_mark),
                    contentDescription = "红果 TV",
                    modifier = Modifier.size(68.dp),
                    contentScale = ContentScale.Fit
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("红果", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = TvText)
                        Text("TV", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = TvAccent)
                    }
                    Text("影视 · 发现 · 畅快观看", fontSize = 10.sp, color = TvMuted, maxLines = 1)
                    Text("NEXT · v${BuildConfig.VERSION_NAME}", fontSize = 10.sp, color = TvMuted)
                }
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                state = navigationListState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                itemsIndexed(tabs, key = { _, item -> item.name }) { index, item ->
                    NavigationItem(
                        title = item.title,
                        selected = selectedTab == item,
                        onClick = {
                            when (item) {
                                TvTab.DEVICE -> onDevice()
                                TvTab.DIAGNOSTICS -> onDiagnostics()
                                TvTab.SETTINGS -> onSettings()
                                else -> onTab(item)
                            }
                        },
                        onFocused = {
                            navigationScope.launch {
                                navigationListState.animateScrollToItem(index)
                            }
                        },
                    )
                }
            }
        }

        if (model == null) {
            StartupProblem(startupError)
        } else {
            val feed = remember(
                selectedTab, submittedQuery, model.rankContent, model.rankBoard, model.newDate
            ) {
                when (selectedTab) {
                    TvTab.RECOMMEND -> model.home
                    TvTab.RANK -> model.rankFeed
                    TvTab.NEW -> model.newFeed
                    TvTab.SEARCH -> submittedQuery.trim().takeIf { it.isNotEmpty() }?.let(model::searchFeed)
                    else -> null
                }
            }
            val localCards = when (selectedTab) {
                TvTab.FAVORITES -> model.favorites.cards
                TvTab.HISTORY -> model.history.list.map(::watchCard)
                else -> emptyList()
            }
            val hotCards = if (selectedTab == TvTab.SEARCH && submittedQuery.isBlank()) {
                model.hot?.boards.orEmpty().flatMap { board ->
                    board.items.map { item ->
                        Card(
                            id = item.seriesId,
                            title = item.title,
                            cover = item.coverUrl,
                            sub = item.searchScore.ifEmpty { item.heat },
                            rank = item.position,
                            episodes = item.episodeCount
                        )
                    }
                }
            } else emptyList()
            val cards = if (selectedTab == TvTab.SEARCH && submittedQuery.isBlank()) hotCards else feed?.cards ?: localCards
            val gridStates = mapOf(
                TvTab.RECOMMEND to androidx.compose.runtime.key("grid-recommend") { rememberLazyGridState() },
                TvTab.RANK to androidx.compose.runtime.key("grid-rank") { rememberLazyGridState() },
                TvTab.NEW to androidx.compose.runtime.key("grid-new") { rememberLazyGridState() },
                TvTab.SEARCH to androidx.compose.runtime.key("grid-search") { rememberLazyGridState() },
                TvTab.FAVORITES to androidx.compose.runtime.key("grid-favorites") { rememberLazyGridState() },
                TvTab.HISTORY to androidx.compose.runtime.key("grid-history") { rememberLazyGridState() },
            )
            val gridState = gridStates[selectedTab] ?: rememberLazyGridState()
            val scope = rememberCoroutineScope()

            LaunchedEffect(selectedTab) {
                if (selectedTab == TvTab.SEARCH) model.loadHot()
            }
            LaunchedEffect(feed) {
                if (feed == null) return@LaunchedEffect
                if (feed.wantsMore) feed.loadMore()
                snapshotFlow { feed.cards.size to feed.loading }
                    .distinctUntilChanged()
                    .collect { (size, loading) ->
                        // Show the arriving page immediately; top up to around two screens asynchronously.
                        if (size < 24 && feed.more && !loading) feed.loadMore()
                    }
            }
            LaunchedEffect(feed, gridState) {
                if (feed == null) return@LaunchedEffect
                snapshotFlow {
                    val info = gridState.layoutInfo
                    (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to feed.cards.size
                }.distinctUntilChanged().collect { (lastVisible, size) ->
                    if (size > 0 && lastVisible >= size - 7 && feed.more && !feed.loading) {
                        feed.loadMore()
                    }
                }
            }

            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(selectedTab.title, fontSize = 31.sp, fontWeight = FontWeight.Bold)
                        Text(
                            when (selectedTab) {
                                TvTab.RECOMMEND -> "每次启动在线获取 · 仅存内存"
                                TvTab.RANK -> "榜单独立加载与续页"
                                TvTab.NEW -> "新剧按日期筛选"
                                TvTab.SEARCH -> "输入片名后按确认键搜索"
                                TvTab.FAVORITES -> "已收藏的剧集"
                                TvTab.HISTORY -> "最近观看记录"
                                else -> ""
                            },
                            fontSize = 13.sp,
                            color = TvMuted
                        )
                    }
                    Text(
                        when {
                            feed?.loading == true -> "正在加载…"
                            feed?.error != null -> "加载遇到问题"
                            selectedTab == TvTab.SEARCH && submittedQuery.isBlank() && model.hot != null ->
                                "${model.hot?.boards?.sumOf { it.items.size } ?: 0} 条热搜"
                            else -> if (cards.isNotEmpty()) "${cards.size} 部" else ""
                        },
                        color = TvMuted,
                        fontSize = 14.sp
                    )
                }

                if (selectedTab == TvTab.SEARCH) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("搜索影视名称") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            submittedQuery = searchText.trim()
                        })
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvActionButton("搜索", onClick = { submittedQuery = searchText.trim() }, enabled = searchText.isNotBlank(), prominent = true)
                        TvActionButton("清除", onClick = { searchText = ""; submittedQuery = "" })
                    }
                    if (submittedQuery.isBlank() && hotCards.isEmpty()) {
                        Text(
                            when {
                                model.hotLoading -> "正在获取热门搜索…"
                                model.hotError != null -> "热门搜索加载失败：${model.hotError?.message ?: "未知错误"}"
                                model.hot != null -> "暂时没有热门搜索内容"
                                else -> "正在获取热门搜索…"
                            },
                            color = TvMuted,
                            fontSize = 17.sp
                        )
                    }
                }

                if (selectedTab == TvTab.RANK) {
                    FilterRow {
                        model.chartContents.forEach { content ->
                            FilterChip(
                                content.name,
                                model.currentRankContent == content.id,
                                { model.rankContent = content.id; model.rankBoard = "" }
                            )
                        }
                    }
                    FilterRow {
                        model.rankBoards.forEach { board ->
                            FilterChip(
                                board.name,
                                model.boardIsOn(board),
                                { model.rankBoard = board.id }
                            )
                        }
                    }
                }
                if (selectedTab == TvTab.NEW && model.newDates.isNotEmpty()) {
                    FilterRow {
                        model.newDates.forEach { date ->
                            FilterChip(
                                dayLabel(date, todayKey()),
                                model.dayIsOn(date),
                                { model.chooseDay(date) }
                            )
                        }
                    }
                }

                if (
                    selectedTab == TvTab.SEARCH &&
                    submittedQuery.isBlank() &&
                    model.hot?.boards?.any { it.items.isNotEmpty() } == true
                ) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize().focusOverflowViewport(horizontalBleed = 16.dp),
                        contentPadding = PaddingValues(start = 16.dp, bottom = 30.dp, end = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(15.dp)
                    ) {
                        model.hot!!.boards.filter { it.items.isNotEmpty() }.forEachIndexed { boardIndex, board ->
                            item(
                                key = "hot-board-$boardIndex",
                                span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
                            ) {
                                Text(
                                    board.name,
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TvText
                                )
                            }
                            items(
                                board.items,
                                key = { hot -> "hot-$boardIndex-${hot.seriesId}-${hot.position}" }
                            ) { hot ->
                                CatalogCardView(
                                    card = Card(
                                        id = hot.seriesId,
                                        title = hot.title,
                                        cover = hot.coverUrl,
                                        sub = hot.searchScore.ifEmpty { hot.heat },
                                        rank = hot.position,
                                        episodes = hot.episodeCount
                                    ),
                                    covers = covers,
                                    onClick = { onOpenSeries(hot.seriesId) }
                                )
                            }
                        }
                    }
                } else if (cards.isEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            when {
                                selectedTab == TvTab.SEARCH && submittedQuery.isBlank() && model.hotLoading -> "正在获取热门搜索…"
                                selectedTab == TvTab.SEARCH && submittedQuery.isBlank() && model.hotError != null -> "热门搜索加载失败：${model.hotError?.message ?: "未知错误"}"
                                selectedTab == TvTab.SEARCH && submittedQuery.isBlank() -> "暂无热门搜索"
                                feed?.loading == true -> "正在获取第一批内容…"
                                feed?.error != null -> "加载失败：${feed.error?.message ?: "未知错误"}"
                                selectedTab == TvTab.FAVORITES -> "还没有收藏剧集"
                                selectedTab == TvTab.HISTORY -> "还没有观看记录"
                                else -> "暂无内容"
                            },
                            color = TvMuted,
                            fontSize = 21.sp
                        )
                        if (feed?.error != null) {
                            TvActionButton("重试", onClick = { feed.retry() }, prominent = true)
                        } else if (selectedTab == TvTab.SEARCH && submittedQuery.isBlank() && model.hotError != null) {
                            TvActionButton("重新加载热搜", onClick = { model.loadHot(force = true) }, prominent = true)
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        state = gridState,
                        modifier = Modifier.fillMaxSize().focusOverflowViewport(horizontalBleed = 16.dp),
                        contentPadding = PaddingValues(start = 16.dp, bottom = 30.dp, end = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(15.dp)
                    ) {
                        items(cards, key = { it.id }) { card ->
                            CatalogCardView(
                                card = card,
                                covers = covers,
                                onClick = { onOpenSeries(card.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun watchCard(watch: Watch): Card = Card(
    id = watch.seriesID,
    title = watch.title.ifBlank { watch.seriesID },
    cover = watch.cover,
    sub = if (watch.finished) "已看完" else "第 ${watch.episode} 集 · ${formatPosition(watch.position)}",
    episodes = watch.total
)

private fun formatPosition(seconds: Double): String {
    if (!seconds.isFinite() || seconds < 0) return "进度未知"
    val total = seconds.toLong()
    return "${total / 60} 分 ${total % 60} 秒"
}

@Composable
private fun NavigationItem(title: String, selected: Boolean, onClick: () -> Unit, onFocused: () -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier.fillMaxWidth().height(46.dp)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clickable(onClick = onClick)
            .focusable(),
        contentAlignment = Alignment.CenterStart
    ) {
        // Scale only the button surface. The label is a sibling layer and is measured/drawn
        // at its final 18sp size, so it does not inherit the 1.08x surface transform.
        Surface(
            modifier = Modifier.fillMaxSize().graphicsLayer {
                if (focused) {
                    scaleX = 1.0588f
                    scaleY = 1.0588f
                }
            }.shadow(if (focused) 5.dp else 0.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp)),
            color = when {
                focused -> TvFocus
                selected -> TvPanelRaised
                else -> TvPanel
            },
            shape = RoundedCornerShape(10.dp),
            border = if (focused) BorderStroke(1.dp, TvFocusBorder) else null,
            shadowElevation = 0.dp
        ) {}
        Text(
            title,
            modifier = Modifier.padding(horizontal = if (focused) 6.dp else 14.dp),
            color = if (focused) Color(0xFF18212B) else TvText,
            fontSize = if (focused) 18.sp else 17.sp,
            fontWeight = if (focused) FontWeight.Medium
                else if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun FilterRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .focusOverflowViewport(horizontalBleed = 10.dp, verticalBleed = 3.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier.height(40.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .focusable(),
        contentAlignment = Alignment.Center
    ) {
        // Keep the enlarged focus surface independent from the text layer.
        Surface(
            modifier = Modifier.matchParentSize().graphicsLayer {
                if (focused) {
                    scaleX = 1.0667f
                    scaleY = 1.0667f
                }
            }.shadow(if (focused) 4.dp else 0.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp),
            color = when {
                focused -> TvFocus
                selected -> TvPanelRaised
                else -> TvPanel
            },
            border = if (focused) BorderStroke(1.dp, TvFocusBorder) else null,
            shadowElevation = 0.dp
        ) {}
        Box(Modifier.padding(horizontal = 15.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (focused) Color(0xFF18212B) else TvText,
                fontSize = if (focused) 16.sp else 15.sp,
                fontWeight = if (focused) FontWeight.Medium
                    else if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun TvActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier.height(44.dp).widthIn(min = 88.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .focusable(enabled = enabled),
        contentAlignment = Alignment.Center
    ) {
        // The button surface grows visually; its layout and hit target stay unchanged.
        Surface(
            modifier = Modifier.matchParentSize().graphicsLayer {
                if (focused) {
                    scaleX = 1.0667f
                    scaleY = 1.0667f
                }
            }.shadow(if (focused) 5.dp else 0.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp)),
            color = when {
                !enabled -> Color(0xFF202831)
                focused -> TvFocus
                prominent -> TvPanelRaised
                else -> TvPanel
            },
            shape = RoundedCornerShape(10.dp),
            border = if (focused) BorderStroke(1.dp, TvFocusBorder) else BorderStroke(1.dp, TvPanelRaised),
            shadowElevation = 0.dp
        ) {}
        Box(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = when {
                    !enabled -> TvMuted
                    focused -> Color(0xFF18212B)
                    else -> TvText
                },
                fontSize = if (focused) 16.sp else 15.sp,
                fontWeight = if (focused) FontWeight.Medium else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CatalogCardView(
    card: Card,
    covers: com.xiaobei206.hongguotvnext.covers.CoverStore?,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bitmap by produceState(
        initialValue = if (covers != null) covers.cached(card.cover) else null,
        key1 = covers,
        key2 = card.cover
    ) {
        if (covers != null && card.cover.isNotBlank()) {
            value = runCatchingNonCancellation { covers.image(card.cover) }.getOrNull()
        }
    }

    Box(
        modifier = Modifier.fillMaxWidth()
            .zIndex(if (focused) 1f else 0f)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .focusable()
    ) {
        // Scale the surface independently; keep poster text sharply rendered.
        Surface(
            modifier = Modifier.matchParentSize().graphicsLayer {
                if (focused) {
                    scaleX = 1.125f
                    scaleY = 1.125f
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
            }.shadow(if (focused) 7.dp else 0.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp)),
            color = if (focused) TvPanelRaised else TvPanel,
            shape = RoundedCornerShape(12.dp),
            border = if (focused) BorderStroke(2.dp, TvFocus) else null,
            shadowElevation = 0.dp
        ) {}

        Column(Modifier.padding(8.dp)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                    .graphicsLayer {
                        if (focused) {
                            scaleX = 1.125f
                            scaleY = 1.125f
                            transformOrigin = TransformOrigin(0.5f, 0f)
                        }
                    }
                    .background(Color(0xFF273447), RoundedCornerShape(8.dp))
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = card.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("红果 TV", color = TvMuted, fontSize = 14.sp)
                    }
                }
                if (card.rank > 0) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                        color = TvAccent,
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            "#${card.rank}",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            color = TvBackground,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                card.title.ifBlank { "未命名剧集" },
                modifier = Modifier.offset(y = if (focused) 27.dp else 0.dp),
                maxLines = 2,
                fontSize = if (focused) 18.sp else 16.sp,
                fontWeight = if (focused) FontWeight.Medium else FontWeight.SemiBold,
                color = TvText
            )
            if (card.sub.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    card.sub,
                    modifier = Modifier.offset(y = if (focused) 27.dp else 0.dp),
                    maxLines = 1,
                    fontSize = if (focused) 14.sp else 13.sp,
                    color = TvMuted
                )
            }
        }
    }
}

@Composable
private fun DetailScreen(
    model: AppModel,
    seriesId: String,
    covers: com.xiaobei206.hongguotvnext.covers.CoverStore,
    onBack: () -> Unit,
    onSelectSeason: (String) -> Unit,
    onPlay: (String, Int, Double) -> Unit
) {
    val page = remember(model, seriesId) { model.seriesEntry(seriesId) }
    LaunchedEffect(model, seriesId) { model.seriesPage(seriesId) }
    val series = page.series
    val title = series?.title ?: model.history.get(seriesId)?.title?.ifBlank { null } ?: "影视详情"
    val cover = series?.coverUrl.orEmpty().ifBlank { model.history.get(seriesId)?.cover.orEmpty() }
    val bitmap by produceState(initialValue = covers.cached(cover), key1 = cover) {
        if (cover.isNotBlank()) value = runCatchingNonCancellation { covers.image(cover) }.getOrNull()
    }
    var focusedEpisode by rememberSaveable(seriesId) { mutableIntStateOf(-1) }
    val continueFocusRequester = remember(seriesId) { FocusRequester() }
    val episodeGridState = rememberLazyGridState()
    val episodeFocusRequesters = remember(seriesId) { mutableStateMapOf<Int, FocusRequester>() }
    val detailScope = rememberCoroutineScope()
    var episodeEntryPending by remember(seriesId) { mutableStateOf(false) }

    fun focusPreferredEpisode() {
        if (episodeEntryPending) return
        val episodes = page.episodes
        if (episodes.isEmpty()) return
        episodeEntryPending = true
        val savedEpisode = model.history.get(seriesId)?.episode
        val targetEpisode = savedEpisode?.takeIf { target -> episodes.any { it.number == target } }
            ?: episodes.first().number
        val targetIndex = episodes.indexOfFirst { it.number == targetEpisode }.coerceAtLeast(0)
        focusedEpisode = targetEpisode
        detailScope.launch {
            try {
                episodeGridState.scrollToItem(targetIndex)
                val targetRequester = withTimeoutOrNull(1_500L) {
                    snapshotFlow { episodeFocusRequesters[targetEpisode] }.first { it != null }
                }
                targetRequester?.let { requester -> runCatching { requester.requestFocus() } }
            } finally {
                episodeEntryPending = false
            }
        }
    }

    // Keep the adjacent 收藏 button reachable. Right from that action row enters the episode area
    // at the remembered episode, or episode 1 when no usable history exists for this season.
    val episodeEntryModifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
            focusPreferredEpisode()
            true
        } else false
    }

    LaunchedEffect(seriesId, page.episodes.isNotEmpty()) {
        if (page.episodes.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        runCatching { continueFocusRequester.requestFocus() }
    }

    Row(
        Modifier.fillMaxSize().background(TvBackground).padding(28.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        Column(Modifier.width(320.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap!!.asImageBitmap(), contentDescription = title,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentScale = ContentScale.Fit
                )
            } else {
                Box(
                    Modifier.fillMaxWidth().weight(1f).background(TvPanel, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) { Text("封面加载中", color = TvMuted) }
            }
            Text(title, fontSize = 23.sp, fontWeight = FontWeight.Bold, color = TvText)
            Text("共 ${series?.episodeCount ?: page.episodes.size} 集", color = TvMuted, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvActionButton(
                    model.resumePoint(page).label,
                    enabled = page.episodes.isNotEmpty(),
                    prominent = true,
                    modifier = Modifier.focusRequester(continueFocusRequester),
                    onClick = {
                        val resume = model.resumePoint(page)
                        onPlay(resume.seriesID, resume.number, resume.start)
                    }
                )
                TvActionButton(
                    if (model.favorites.has(seriesId)) "取消收藏" else "收藏",
                    modifier = episodeEntryModifier,
                    onClick = {
                        model.favorites.toggle(Fav(seriesId, title, cover, series?.episodeCount ?: page.episodes.size))
                    }
                )
            }
            TvActionButton("返回列表", modifier = episodeEntryModifier, onClick = onBack)
        }

        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val seasons = page.seasons.orEmpty()
            if (seasons.size > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("同系列", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TvText)
                    Text("${seasons.size} 季", color = TvMuted, fontSize = 14.sp)
                }
                // The row shows only a few seasons at once. Choose the scale anchor from the
                // currently visible window, not only the first/last item in the full data set:
                // any card at the right viewport edge must grow inward when focus scrolls it in.
                val seasonRowState = rememberLazyListState()
                val visibleSeasonEdges by remember(seasonRowState) {
                    androidx.compose.runtime.derivedStateOf {
                        val visible = seasonRowState.layoutInfo.visibleItemsInfo
                        visible.firstOrNull()?.index to visible.lastOrNull()?.index
                    }
                }
                LazyRow(
                    state = seasonRowState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 14.dp, top = 10.dp, end = 28.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(seasons, key = { _, season -> season.seriesId }) { index, season ->
                        val selected = season.seriesId == seriesId
                        val focusTransformOrigin = when (index) {
                            visibleSeasonEdges.first -> TransformOrigin(0f, 0.5f)
                            visibleSeasonEdges.second -> TransformOrigin(1f, 0.5f)
                            else -> TransformOrigin(0.5f, 0.5f)
                        }
                        var focused by remember(season.seriesId) { mutableStateOf(false) }
                        Box(
                            modifier = Modifier.width(220.dp).height(72.dp)
                                .zIndex(if (focused) 1f else 0f)
                                .onFocusChanged { focused = it.isFocused }
                                .clickable(enabled = season.episodeCount > 0) {
                                    if (!selected) onSelectSeason(season.seriesId)
                                }
                                .focusable(enabled = season.episodeCount > 0),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.matchParentSize().graphicsLayer {
                                    if (focused) {
                                        scaleX = 1.0625f
                                        scaleY = 1.0625f
                                        transformOrigin = focusTransformOrigin
                                    }
                                }.shadow(if (focused) 5.dp else 0.dp, RoundedCornerShape(10.dp))
                                    .clip(RoundedCornerShape(10.dp)),
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    focused -> TvFocus
                                    selected -> TvPanelRaised
                                    else -> TvPanel
                                },
                                border = if (focused) BorderStroke(1.dp, TvFocusBorder) else null,
                                shadowElevation = 0.dp
                            ) {}
                            Column(
                                Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        seasonLabel(season),
                                        modifier = Modifier.weight(1f).padding(end = 6.dp),
                                        fontSize = if (focused) 17.sp else 16.sp,
                                        fontWeight = if (focused) FontWeight.Medium else FontWeight.Bold,
                                        color = if (focused) Color(0xFF18212B) else TvText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        if (season.episodeCount > 0) "共${season.episodeCount}集" else "未更新",
                                        fontSize = if (focused) 12.sp else 11.sp,
                                        fontWeight = if (focused) FontWeight.Medium else FontWeight.SemiBold,
                                        color = if (focused) Color(0xFF26313B) else TvMuted,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    season.title,
                                    fontSize = if (focused) 13.sp else 12.sp,
                                    fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal,
                                    color = if (focused) Color(0xFF26313B) else TvMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else if (series?.isMultiSeason == true && page.seasons == null) {
                Text("正在获取同系列季信息…", fontSize = 14.sp, color = TvMuted)
            }
            Text("选集", fontSize = 31.sp, fontWeight = FontWeight.Bold, color = TvText)
            when {
                page.loading && page.episodes.isEmpty() -> Text("正在加载详情和选集…", color = TvMuted)
                page.error != null && page.episodes.isEmpty() -> Text("加载失败：${page.error?.message ?: "未知错误"}", color = TvMuted)
                page.episodes.isEmpty() -> Text("暂无可用选集", color = TvMuted)
                else -> LazyVerticalGrid(
                    state = episodeGridState,
                    columns = GridCells.Adaptive(minSize = 88.dp),
                    // Keep the Adaptive grid's original track width while moving its clipping viewport
                    // 12dp beyond both outer edges; matching contentPadding cancels the expansion.
                    modifier = Modifier.fillMaxSize().focusOverflowViewport(horizontalBleed = 12.dp),
                    contentPadding = PaddingValues(start = 12.dp, top = 10.dp, end = 12.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(page.episodes, key = { it.id }) { episode ->
                        var focused by remember { mutableStateOf(false) }
                        val episodeFocusRequester = remember(seriesId, episode.id) { FocusRequester() }
                        DisposableEffect(seriesId, episode.number, episodeFocusRequester) {
                            episodeFocusRequesters[episode.number] = episodeFocusRequester
                            onDispose {
                                if (episodeFocusRequesters[episode.number] === episodeFocusRequester) {
                                    episodeFocusRequesters.remove(episode.number)
                                }
                            }
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth().height(58.dp)
                                .zIndex(if (focused) 1f else 0f)
                                .focusRequester(episodeFocusRequester)
                                .onFocusChanged { focused = it.isFocused }
                                .clickable {
                                    focusedEpisode = episode.number
                                    if (episode.playable) onPlay(seriesId, episode.number, 0.0)
                                }
                                .focusable(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.matchParentSize().graphicsLayer {
                                    if (focused) {
                                        scaleX = 1.0556f
                                        scaleY = 1.0556f
                                    }
                                }.shadow(if (focused) 5.dp else 0.dp, RoundedCornerShape(10.dp))
                                    .clip(RoundedCornerShape(10.dp)),
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    focused -> TvFocus
                                    focusedEpisode == episode.number -> TvPanelRaised
                                    else -> TvPanel
                                },
                                border = if (focused) BorderStroke(1.dp, TvFocusBorder) else null,
                                shadowElevation = 0.dp
                            ) {}
                            Text(
                                episode.number.toString(),
                                color = if (focused) Color(0xFF18212B) else TvText,
                                fontSize = if (focused) 19.sp else 18.sp,
                                fontWeight = if (focused) FontWeight.Medium else FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HandoffToggleRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    controlEnabled: Boolean = true
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .zIndex(if (focused) 1f else 0f)
            .graphicsLayer {
                if (focused) {
                    scaleX = 1.025f
                    scaleY = 1.025f
                }
            }
            .shadow(if (focused) 5.dp else 0.dp, shape)
            .toggleable(
                value = enabled,
                enabled = controlEnabled,
                role = Role.Switch,
                onValueChange = onEnabledChange,
            ),
        color = if (focused) TvFocus else TvPanel,
        shape = shape,
        border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused) TvFocusBorder else TvPanelRaised),
        shadowElevation = 0.dp
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "设备接力（手机投屏）",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (focused) Color(0xFF18212B) else TvText
                )
                Text(
                    if (enabled) "已开启：应用在前台时，手机可以发现电视并发送播放任务。"
                    else "已关闭：停止广播接力服务，也不接收接力任务。",
                    color = if (focused) Color(0xFF26313B) else TvMuted,
                    fontSize = 14.sp
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    Modifier.size(width = 54.dp, height = 30.dp)
                        .background(
                            when {
                                !controlEnabled -> Color(0xFF394450)
                                focused && enabled -> Color(0xFF27674E)
                                enabled -> Color(0xFF65D6A5)
                                else -> Color(0xFF465361)
                            },
                            CircleShape,
                        )
                        .padding(3.dp),
                    contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(
                        Modifier.size(22.dp)
                            .background(if (focused) Color(0xFF17202A) else TvText, CircleShape)
                    )
                }
                Text(
                    if (enabled) "已开启" else "已关闭",
                    color = if (focused) Color(0xFF18212B) else if (enabled) Color(0xFF65D6A5) else TvMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun DeviceScreen(
    server: TvHandoffServer?,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var localIps by remember(server) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(server) {
        localIps = withContext(Dispatchers.IO) { server?.localIpv4Addresses().orEmpty() }
    }
    val webPortText = when {
        server == null -> "未启动"
        server.isWebListening -> "${TvHandoffServer.WEB_HANDOFF_PORT}（监听中）"
        else -> "${TvHandoffServer.WEB_HANDOFF_PORT}（未监听）"
    }
    var name by remember(server?.displayName) { mutableStateOf(server?.displayName.orEmpty()) }
    val lastOutbound = remember(context) { com.xiaobei206.hongguotvnext.cast.TvHandoffResultRecord.load(context) }
    val lastInbound = remember(context) { com.xiaobei206.hongguotvnext.cast.TvHandoffResultRecord.loadInbound(context) }

    Column(
        Modifier.fillMaxSize().background(TvBackground).verticalScroll(rememberScrollState()).padding(36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("设备接力", fontSize = 34.sp, fontWeight = FontWeight.Bold)
        Text("支持手机原生接力与贝小果网页直连。网页只发送剧集信息，电视自己解析并播放；不经 N1 转发视频。", color = TvMuted, fontSize = 18.sp)
        HandoffToggleRow(enabled, onEnabledChange, controlEnabled = server != null)
        Text(
            "设备编号：${server?.shortCode ?: "—"}  ·  设备型号：${server?.hardwareModel?.ifBlank { Build.MODEL } ?: Build.MODEL}",
            fontSize = 17.sp,
            color = TvText,
        )
        Text(
            "网页直连端口：$webPortText  ·  电视 IP：${localIps.joinToString(" / ").ifBlank { "请检查 Wi-Fi" }}",
            fontSize = 17.sp,
            color = TvText,
        )
        Text("网页接力时，请在贝小果页面填写上面的电视 IP、端口和设备编号。此页面必须保持前台运行。", color = TvMuted, fontSize = 15.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("电视显示名称") }, singleLine = true
            )
            TvActionButton(
                "保存名称",
                enabled = server != null,
                prominent = true,
                onClick = {
                    val ok = server?.setDisplayName(name) == true
                    Toast.makeText(
                        context,
                        if (ok) "名称已保存" else "无法保存名称",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            )
        }

        if (lastOutbound != null || lastInbound != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = TvPanel,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, TvPanelRaised),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("最近接力回显", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = TvText)
                    lastOutbound?.let { rec ->
                        Text(rec.uiSummaryLine(), fontSize = 15.sp, color = TvText)
                        if (rec.message.isNotBlank()) Text("回执：${rec.message}", fontSize = 13.sp, color = TvMuted)
                    }
                    lastInbound?.let { rec ->
                        Text(rec.uiSummaryLine(), fontSize = 15.sp, color = TvText)
                        if (rec.message.isNotBlank()) Text("回执：${rec.message}", fontSize = 13.sp, color = TvMuted)
                    }
                }
            }
        }

        TvActionButton("返回", onClick = onBack)
        Text("启用状态会保存；默认开启。为避免后台占用，只有应用在前台时才广播发现。", color = TvMuted, fontSize = 15.sp)
    }
}
@Composable
private fun SettingsScreen(
    model: AppModel?,
    handoffEnabled: Boolean,
    onHandoffEnabledChange: (Boolean) -> Unit,
    calibration: DisplayCalibration,
    onCalibrationChange: (DisplayCalibration) -> Unit,
    videoSurfaceMode: VideoSurfaceMode,
    onVideoSurfaceModeChange: (VideoSurfaceMode) -> Unit,
    videoAspectMode: VideoAspectMode,
    onVideoAspectModeChange: (VideoAspectMode) -> Unit,
    onOpenInterfaceCalibration: () -> Unit,
    onOpenVideoCalibration: () -> Unit,
    onOpenPlaybackLab: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var downloadedUpdate by remember(context) { mutableStateOf<File?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableIntStateOf(0) }
    var updateStatus by remember { mutableStateOf("尚未检查更新") }
    var installerFallbackRequired by remember { mutableStateOf(false) }
    var exportedInstallLocation by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(context) {
        val (verifiedApk, fallbackRequired) = withContext(Dispatchers.IO) {
            val apk = AppUpdateManager.loadVerifiedUpdateApk(context)
            apk to (apk != null && AppUpdateManager.isFallbackRequired(context))
        }
        if (downloadedUpdate == null) {
            downloadedUpdate = verifiedApk
            installerFallbackRequired = fallbackRequired
        }
    }

    val documentExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(AppUpdateManager.APK_MIME_TYPE),
    ) { destination ->
        val file = downloadedUpdate
        if (destination == null) {
            updateStatus = "已取消导出；原始校验通过的 APK 仍保留在应用内"
        } else if (file != null) {
            updateBusy = true
            scope.launch {
                try {
                    val result = runCatchingNonCancellation {
                        withContext(Dispatchers.IO) {
                            AppUpdateManager.copyToDocumentUri(context, file, destination)
                        }
                    }
                    result.onSuccess { location ->
                        exportedInstallLocation = location
                        installerFallbackRequired = true
                        updateStatus = "安装包已导出到系统文件选择器指定的位置；可通过电视卫士、可信文件管理器或局域网 ADB 覆盖安装"
                    }.onFailure { error ->
                        val fallback = runCatchingNonCancellation {
                            withContext(Dispatchers.IO) {
                                AppUpdateManager.copyToExternalCache(context, file)
                            }
                        }
                        fallback.onSuccess { location ->
                            exportedInstallLocation = location
                            installerFallbackRequired = true
                            updateStatus = "系统文件选择器写入失败（${error.javaClass.simpleName}）；安装包已复制到备用目录：$location"
                        }.onFailure { fallbackError ->
                            updateStatus = "导出失败：${error.message ?: error.javaClass.simpleName}；备用目录也失败：${fallbackError.message ?: fallbackError.javaClass.simpleName}"
                        }
                    }
                    updateBusy = false
                } finally {
                    updateBusy = false
                }
            }
        }
    }

    val installStatusReceiver = remember {
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != AppUpdateManager.ACTION_INSTALL_UI_STATUS) return
                updateStatus = intent.getStringExtra(AppUpdateManager.EXTRA_INSTALL_STATUS_MESSAGE)
                    ?: "系统安装状态已更新"
                installerFallbackRequired = intent.getBooleanExtra(
                    AppUpdateManager.EXTRA_INSTALL_FALLBACK_REQUIRED,
                    false,
                )
            }
        }
    }
    DisposableEffect(context, installStatusReceiver) {
        ContextCompat.registerReceiver(
            context,
            installStatusReceiver,
            IntentFilter(AppUpdateManager.ACTION_INSTALL_UI_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            runCatching { context.unregisterReceiver(installStatusReceiver) }
        }
    }

    fun exportToExternalCache(file: File, originalError: Throwable?) {
        if (updateBusy) return
        updateBusy = true
        scope.launch {
            try {
                val result = runCatchingNonCancellation {
                    withContext(Dispatchers.IO) { AppUpdateManager.copyToExternalCache(context, file) }
                }
                result.onSuccess { location ->
                    exportedInstallLocation = location
                    installerFallbackRequired = true
                    updateStatus = "未找到可用的系统文件选择器${originalError?.let { "（${it.javaClass.simpleName}）" } ?: ""}；安装包已复制到备用目录：$location"
                }.onFailure { error ->
                    updateStatus = "安装包导出失败：${error.message ?: error.javaClass.simpleName}"
                }
                updateBusy = false
            } finally {
                updateBusy = false
            }
        }
    }

    fun launchDocumentExport(file: File) {
        try {
            documentExportLauncher.launch(file.name)
        } catch (error: Exception) {
            exportToExternalCache(file, error)
        }
    }

    fun exportToLegacyDownloads(file: File) {
        if (updateBusy) return
        updateBusy = true
        updateStatus = "正在导出已校验 APK 到公共 Download…"
        scope.launch {
            var handedOff = false
            try {
                val result = runCatchingNonCancellation {
                    withContext(Dispatchers.IO) { AppUpdateManager.exportToLegacyDownloads(context, file) }
                }
                result.onSuccess { location ->
                    exportedInstallLocation = location
                    installerFallbackRequired = true
                    updateStatus = "已导出到 $location；若电视自带文件管理器隐藏 APK，请尝试电视卫士、可信文件管理器或局域网 ADB"
                }.onFailure { error ->
                    updateBusy = false
                    handedOff = true
                    updateStatus = "公共 Download 写入失败（${error.javaClass.simpleName}），改用系统文件选择器…"
                    launchDocumentExport(file)
                }
            } finally {
                if (!handedOff) updateBusy = false
            }
        }
    }

    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val file = downloadedUpdate
        if (file == null) {
            updateStatus = "更新安装包已不可用，请重新下载"
        } else if (granted) {
            exportToLegacyDownloads(file)
        } else {
            updateStatus = "未授予公共存储权限，改用系统文件选择器…"
            launchDocumentExport(file)
        }
    }

    fun exportDownloadedUpdate() {
        val file = downloadedUpdate ?: return
        if (updateBusy) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            updateBusy = true
            updateStatus = "正在将已校验 APK 导出到公共 Download…"
            scope.launch {
                var handedOff = false
                try {
                    val result = runCatchingNonCancellation {
                        withContext(Dispatchers.IO) { AppUpdateManager.exportToDownloads(context, file) }
                    }
                    result.onSuccess { location ->
                        exportedInstallLocation = location
                        installerFallbackRequired = true
                        updateStatus = "已导出到 $location；若电视自带文件管理器隐藏 APK，请尝试电视卫士、可信文件管理器或局域网 ADB"
                    }.onFailure { error ->
                        updateBusy = false
                        handedOff = true
                        updateStatus = "公共 Download 导出失败（${error.javaClass.simpleName}），正在改用系统文件选择器…"
                        launchDocumentExport(file)
                    }
                } finally {
                    if (!handedOff) updateBusy = false
                }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                legacyStoragePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } catch (error: Exception) {
                launchDocumentExport(file)
            }
        } else {
            exportToLegacyDownloads(file)
        }
    }

    fun checkForUpdates() {
        if (updateBusy) return
        updateBusy = true
        updateStatus = "正在查询 GitHub 最新正式版…"
        scope.launch {
            try {
                val currentDownloadedUpdate = downloadedUpdate
                val result = runCatchingNonCancellation {
                    runInterruptible(Dispatchers.IO) {
                        val info = AppUpdateManager.checkLatest(context, BuildConfig.VERSION_NAME)
                        val retainedApk = currentDownloadedUpdate ?: AppUpdateManager.loadVerifiedUpdateApk(context)
                        info to retainedApk
                    }
                }
                result.onSuccess { (info, retainedApk) ->
                    updateInfo = info.takeIf { it.updateAvailable }
                    downloadedUpdate = retainedApk?.takeIf {
                        info.updateAvailable && it.name == "hongguoTV-next-v${info.version}-universal-release-signed.apk"
                    }
                    installerFallbackRequired = downloadedUpdate != null && AppUpdateManager.isFallbackRequired(context)
                    exportedInstallLocation = null
                    updateProgress = if (downloadedUpdate != null) 100 else 0
                    updateStatus = when {
                        !info.updateAvailable -> "当前已是最新正式版 v${BuildConfig.VERSION_NAME}"
                        downloadedUpdate != null -> "发现新版本 v${info.version}；之前已下载的安装包已复核 SHA-256，可直接安装或导出"
                        else -> "发现新版本 v${info.version}；查看下方更新操作"
                    }
                }.onFailure { error ->
                    updateInfo = null
                    updateStatus = "检查失败：${error.message ?: error.javaClass.simpleName}"
                }
                updateBusy = false
            } finally {
                updateBusy = false
            }
        }
    }

    fun downloadUpdate() {
        val info = updateInfo ?: return
        if (updateBusy || downloadedUpdate != null) return
        updateBusy = true
        updateProgress = 0
        updateStatus = "准备下载 v${info.version}…"
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        scope.launch {
            try {
                val result: Result<File> = try {
                    Result.success(
                        runInterruptible(Dispatchers.IO) {
                            AppUpdateManager.downloadAndVerify(context, info) { progress ->
                                scope.launch {
                                    if (!finished.get()) {
                                        updateProgress = progress
                                        updateStatus = "正在下载 v${info.version} · $progress%"
                                    }
                                }
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    finished.set(true)
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                finished.set(true)
                result.onSuccess { file ->
                    downloadedUpdate = file
                    installerFallbackRequired = AppUpdateManager.isFallbackRequired(context)
                    exportedInstallLocation = null
                    updateProgress = 100
                    updateStatus = "下载完成，SHA-256 校验通过；将按系统兼容顺序启动安装器"
                }.onFailure { error ->
                    updateStatus = "下载失败：${error.message ?: error.javaClass.simpleName}"
                }
                updateBusy = false
            } finally {
                updateBusy = false
            }
        }
    }

    fun installDownloadedUpdate() {
        val file = downloadedUpdate ?: return
        if (updateBusy) return
        updateBusy = true
        updateStatus = "正在准备系统安装入口…"
        scope.launch {
            try {
                val result = runCatchingNonCancellation {
                    withContext(Dispatchers.IO) {
                        AppUpdateManager.startInstaller(context.applicationContext, file)
                    }
                }
                result.onSuccess { launchResult ->
                    updateStatus = when (launchResult) {
                        UpdateInstallResult.INSTALLER_OPENED ->
                            "已提交系统安装界面；请在电视上核对应用并确认安装"
                        UpdateInstallResult.INSTALL_PERMISSION_SETTINGS_OPENED ->
                            "已打开本应用的未知来源安装授权；允许后返回设置，再点击安装更新"
                        UpdateInstallResult.SESSION_SUBMITTED ->
                            "已提交 PackageInstaller 安装会话，等待系统确认或状态回调；若 60 秒内没有回调，将提供导出安装包"
                        UpdateInstallResult.FALLBACK_REQUIRED -> {
                            installerFallbackRequired = true
                            "系统安装入口均未成功；已保留 SHA-256 校验通过的 APK，请使用下方导出功能"
                        }
                    }
                }.onFailure { error ->
                    installerFallbackRequired = true
                    updateStatus = "无法启动系统安装器：${error.message ?: error.javaClass.simpleName}；已保留可导出的校验通过 APK"
                }
                updateBusy = false
            } finally {
                updateBusy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(TvBackground).verticalScroll(rememberScrollState()).padding(34.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("设置", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                Text("选择要调整的项目；画面校准会进入全屏高对比测试图。", color = TvMuted, fontSize = 17.sp)
            }
            SettingsActionRow(
                title = "返回主页",
                description = "离开设置",
                onClick = onBack,
                modifier = Modifier.width(220.dp)
            )
        }

        HandoffToggleRow(
            enabled = handoffEnabled,
            onEnabledChange = onHandoffEnabledChange
        )

        Text("默认播放清晰度", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TvText)
        val defaultQuality = model?.player?.preferredQuality
        SettingsActionRow(
            title = if (defaultQuality == 1080) "✓ 1080P 优先" else "1080P 优先",
            description = "新开始的剧集优先选择不高于 1080P 的最高可用流；不打断当前播放，没有 1080P 时自动选较低清晰度",
            onClick = { model?.player?.setQualityPreference(1080) }
        )
        SettingsActionRow(
            title = if (defaultQuality == 720) "✓ 720P 优先" else "720P 优先",
            description = "后续新开始的剧集优先选 720P；不改变当前正在播放的视频",
            onClick = { model?.player?.setQualityPreference(720) }
        )
        SettingsActionRow(
            title = if (defaultQuality == null) "✓ 自动（最高）" else "自动（最高）",
            description = "后续新开始的剧集不限制分辨率，优先选择资源列表中最高可用清晰度",
            onClick = { model?.player?.setQualityPreference(null) }
        )

        SettingsActionRow(
            title = "播放实验室",
            description = "调整预热、RAM 正文缓存和切集加速；所有方案均不写视频闪存",
            onClick = onOpenPlaybackLab
        )
        SettingsActionRow(
            title = "界面尺寸与边界",
            description = "先等比例缩放，再分别扩展上、下、左、右边界",
            onClick = onOpenInterfaceCalibration
        )
        SettingsActionRow(
            title = "视频画面尺寸与边界",
            description = "只调整视频画面；播放控制和诊断浮层不跟着变形",
            onClick = onOpenVideoCalibration
        )
        SettingsActionRow(
            title = "视频渲染表面：${videoSurfaceMode.title}",
            description = "默认 100% 画面走 SurfaceView 硬件直出，降低老电视 GPU/CPU 负担；若个别固件黑屏或闪烁可切强制 TextureView",
            onClick = {
                val next = if (videoSurfaceMode == VideoSurfaceMode.AUTO) VideoSurfaceMode.FORCE_TEXTURE else VideoSurfaceMode.AUTO
                onVideoSurfaceModeChange(next)
            },
        )
        SettingsActionRow(
            title = "默认画面比例：${videoAspectMode.buttonLabel}",
            description = "自动按片源比例显示；若老电视把竖屏拉宽成方块，可锁定 9:16；也可在播放控制栏快速切换",
            onClick = { onVideoAspectModeChange(videoAspectMode.next()) },
        )

        SettingsActionRow(
            title = "检查应用更新",
            description = if (updateBusy && updateInfo == null) "正在连接 GitHub，读取最新正式版本…" else
                "手动检查 GitHub 正式版；不会自动下载或安装",
            onClick = ::checkForUpdates
        )
        val localApk = downloadedUpdate
        val pendingVersion = updateInfo?.version
            ?: localApk?.let { AppUpdateManager.extractReleaseApkVersion(it.name) }
        if (pendingVersion != null) {
            SettingsActionRow(
                title = when {
                    updateBusy -> "正在处理 v${pendingVersion} · $updateProgress%"
                    localApk != null -> "安装更新 v${pendingVersion}"
                    else -> "下载更新 v${pendingVersion}"
                },
                description = when {
                    updateBusy -> updateStatus
                    localApk != null -> "本地已有通过 SHA-256 校验的安装包；点击后由 Android 安装器确认"
                    else -> "下载正式签名 Universal APK，并校验 SHA-256"
                },
                onClick = {
                    when {
                        updateBusy -> Unit
                        localApk != null -> installDownloadedUpdate()
                        else -> downloadUpdate()
                    }
                }
            )
            if (localApk != null && installerFallbackRequired) {
                SettingsActionRow(
                    title = if (exportedInstallLocation == null) "导出已校验安装包" else "重新导出安装包",
                    description = when {
                        updateBusy -> updateStatus
                        exportedInstallLocation != null -> "上次导出位置：$exportedInstallLocation"
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> "优先保存至公共 Download；失败后使用系统文件选择器"
                        else -> "通过系统文件选择器选择公共存储位置；文件选择器不可用时保存到外部缓存"
                    },
                    onClick = { if (!updateBusy) exportDownloadedUpdate() }
                )
                if (exportedInstallLocation != null) {
                    Text(
                        "安装包位置：$exportedInstallLocation\n若电视自带文件管理器隐藏 .apk 文件，可尝试电视卫士/安装包管理、可信第三方文件管理器，或使用同一局域网电脑执行 adb install -r 覆盖安装。不要先卸载旧版本。",
                        color = TvMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
                Text(
                    "逐级安装失败原因可在「诊断中心」开启「更新与安装」DEBUG 后查看。",
                    color = TvMuted,
                    fontSize = 12.sp,
                )
            }
            updateInfo?.releaseNotes?.takeIf { it.isNotBlank() }?.let { notes ->
                Text(
                    notes.take(320),
                    color = TvMuted,
                    fontSize = 13.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (updateStatus != "尚未检查更新") {
            Text(updateStatus, color = TvAccent, fontSize = 14.sp)
        }

        SettingsActionRow(
            title = "恢复所有画面设置默认",
            description = "界面和视频都恢复到 100%，四条边扩展值清零",
            onClick = {
                onCalibrationChange(DisplayCalibration())
            }
        )

        Spacer(Modifier.height(4.dp))
        Text(
            "界面：${calibration.interfaceScalePercent}%  ·  视频：${calibration.videoScalePercent}%  ·  设置自动保存在本机",
            fontSize = 15.sp,
            color = TvMuted
        )
        Text("版本：${BuildConfig.VERSION_NAME}  ·  应用 ID：${BuildConfig.APPLICATION_ID}", fontSize = 13.sp, color = TvMuted)
        Text("更新仅由用户手动检查、下载并确认安装；没有后台自动更新。", fontSize = 12.sp, color = TvMuted)
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    description: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    focusedColor: Color = TvFocus,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier.height(78.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .focusable(),
        contentAlignment = Alignment.CenterStart
    ) {
        // Enlarge only the card surface, not its labels or the click/focus bounds.
        Surface(
            modifier = Modifier.matchParentSize().graphicsLayer {
                if (focused) {
                    scaleX = 1.0476f
                    scaleY = 1.0476f
                }
            }.shadow(if (focused) 5.dp else 0.dp, RoundedCornerShape(10.dp))
                .clip(RoundedCornerShape(10.dp)),
            color = if (focused) focusedColor else TvPanel,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, if (focused) TvAccent else TvPanelRaised),
            shadowElevation = 0.dp
        ) {}
        Row(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    title,
                    color = if (focused) Color(0xFF18212B) else TvText,
                    fontSize = if (focused) 22.sp else 21.sp,
                    fontWeight = if (focused) FontWeight.Medium else FontWeight.ExtraBold
                )
                Text(
                    description,
                    color = if (focused) Color(0xFF26313B) else TvMuted,
                    fontSize = if (focused) 16.sp else 15.sp,
                    fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal
                )
            }
            Text(
                "›",
                color = if (focused) Color(0xFF18212B) else TvAccent,
                fontSize = if (focused) 36.sp else 34.sp,
                fontWeight = if (focused) FontWeight.Medium else FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun StartupProblem(message: String) {
    Column(
        Modifier.fillMaxSize().background(TvBackground).padding(36.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("红果 TV Next", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = TvAccent)
        Spacer(Modifier.height(14.dp))
        Text("核心服务尚未就绪", fontSize = 25.sp, color = TvText)
        Spacer(Modifier.height(10.dp))
        Text(message.ifBlank { "应用正在初始化，或者 SDK 初始化失败。请查看 Logcat 中 HongguoTVNext 标签。" }, color = TvMuted, fontSize = 18.sp)
    }
}

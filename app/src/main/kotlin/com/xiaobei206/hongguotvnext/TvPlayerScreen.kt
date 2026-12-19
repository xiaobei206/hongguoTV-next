package com.xiaobei206.hongguotvnext

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.LayoutInflater
import android.view.WindowManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.xiaobei206.hongguotvnext.model.AppModel
import com.xiaobei206.hongguotvnext.cast.TvDevice
import com.xiaobei206.hongguotvnext.cast.TvDiscovery
import com.xiaobei206.hongguotvnext.cast.TvHandoffClient
import com.xiaobei206.hongguotvnext.cast.clampHandoffPositionSeconds
import com.xiaobei206.hongguotvnext.cast.TvHandoffException
import com.xiaobei206.hongguotvnext.cast.TvHandoffPayload
import com.xiaobei206.hongguotvnext.cast.TvHandoffResultRecord
import com.xiaobei206.hongguotvnext.model.Player
import com.xiaobei206.hongguotvnext.model.PlayerState
import com.xiaobei206.hongguotvnext.model.TimeControl
import com.xiaobei206.hongguotvnext.playback.PlaybackDiagnostics
import com.xiaobei206.hongguotvnext.playback.MediaCodecQueueingPolicy
import com.xiaobei206.hongguotvnext.playback.VideoAspectMode
import com.xiaobei206.hongguotvnext.playback.VideoSurfaceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private val PlayerHudAccent = Color(0xFFF0B65A)
private val PlayerHudPanel = Color(0xE60D131A)
private val PlayerHudControl = Color(0xFF202B36)
private val PlayerHudControlBorder = Color(0xFF485563)
private val PlayerHudText = Color(0xFFF4F1E9)
private val PlayerHudMuted = Color(0xFFA7B0BA)

/**
 * TV-first player controls:
 * - restore the v0.1.10 scene-based HUD timeout policy
 * - all playback actions, including diagnostics, share one horizontal focus group
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
@Composable
internal fun TvPlayerScreen(
    model: AppModel,
    exo: ExoPlayer,
    onBack: () -> Unit,
    calibration: DisplayCalibration,
    videoSurfaceMode: VideoSurfaceMode = VideoSurfaceMode.AUTO,
    videoAspectMode: VideoAspectMode = VideoAspectMode.AUTO,
    onVideoAspectModeChange: (VideoAspectMode) -> Unit = {},
    onSurfaceKindChanged: (String) -> Unit = {},
    selfDeviceId: String? = null,
    selfServiceName: String? = null,
    selfDisplayName: String? = null,
) {
    val player = model.player
    val context = LocalContext.current
    val applicationContext = context.applicationContext
    val relayDiscovery = remember(context, selfDeviceId, selfServiceName) {
        TvDiscovery(context, selfDeviceId, selfServiceName)
    }
    val rootFocus = remember { FocusRequester() }
    val pauseFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    var menuVisible by remember { mutableStateOf(true) }
    var controlsFocused by remember { mutableStateOf(false) }
    var preserveInitialPauseFocusTimeout by remember { mutableStateOf(false) }
    var episodeKeyHeld by remember { mutableStateOf(false) }
    var hideDelayMs by remember { mutableLongStateOf(650L) }
    var timerKey by remember { mutableLongStateOf(0L) }
    var backArmedUntil by remember { mutableLongStateOf(0L) }
    var lastBackHandledAt by remember { mutableLongStateOf(0L) }
    var hint by remember { mutableStateOf<String?>(null) }
    var hintKey by remember { mutableLongStateOf(0L) }
    var diagnosticsVisible by remember { mutableStateOf(false) }
    var relayDialogVisible by remember { mutableStateOf(false) }
    var relayDevices by remember { mutableStateOf(emptyList<TvDevice>()) }
    var relayErrors by remember { mutableStateOf(emptyList<String>()) }
    var relaySendingDevice by remember { mutableStateOf<String?>(null) }
    var relaySendError by remember { mutableStateOf<String?>(null) }
    var relayScanNonce by remember { mutableLongStateOf(0L) }
    var relayEchoBanner by remember { mutableStateOf<String?>(null) }
    var relayEchoKey by remember { mutableLongStateOf(0L) }
    var positionTick by remember { mutableLongStateOf(0L) }
    val positionTickForUi = positionTick
    val failure = player.state as? PlayerState.Failed

    fun showMenu(timeoutMs: Long, focusControls: Boolean = false) {
        menuVisible = true
        hideDelayMs = timeoutMs
        controlsFocused = focusControls
        timerKey++
    }

    fun renewControlsTimeout() {
        menuVisible = true
        controlsFocused = true
        hideDelayMs = 5_000L
        timerKey++
    }

    fun showSeekHint(text: String) {
        hint = text
        hintKey++
    }

    fun handleBack() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackHandledAt < 180L) return
        lastBackHandledAt = now
        if (menuVisible) {
            menuVisible = false
            controlsFocused = false
            backArmedUntil = now + 2_000L
            runCatching { rootFocus.requestFocus() }
        } else if (now <= backArmedUntil) {
            backArmedUntil = 0L
            onBack()
        } else {
            backArmedUntil = now + 2_000L
            Toast.makeText(context, "再按一次返回退出播放", Toast.LENGTH_SHORT).show()
        }
    }

    BackHandler {
        handleBack()
    }

    LaunchedEffect(failure, relayDialogVisible) {
        if (failure == null || relayDialogVisible) return@LaunchedEffect
        menuVisible = false
        controlsFocused = false
        preserveInitialPauseFocusTimeout = false
        withFrameMillis { }
        runCatching { retryFocus.requestFocus() }
    }

    // Never steal focus from the relay chooser; focus the HUD only when it owns the screen.
    LaunchedEffect(menuVisible, controlsFocused, failure, relayDialogVisible) {
        if (failure != null || relayDialogVisible) return@LaunchedEffect
        withFrameMillis { }
        if (menuVisible && controlsFocused) {
            runCatching { pauseFocus.requestFocus() }
        } else {
            runCatching { rootFocus.requestFocus() }
        }
    }

    // A manual or automatic episode change opens the menu on a predictable control.
    LaunchedEffect(player.seriesID, player.number) {
        if (player.state !is PlayerState.Failed && !relayDialogVisible) showMenu(500L)
    }

    LaunchedEffect(menuVisible, controlsFocused, timerKey, failure, relayDialogVisible) {
        if (!menuVisible || failure != null || relayDialogVisible) return@LaunchedEffect
        delay(hideDelayMs)
        menuVisible = false
        controlsFocused = false
        preserveInitialPauseFocusTimeout = false
        runCatching { rootFocus.requestFocus() }
    }

    LaunchedEffect(hintKey) {
        if (hint == null) return@LaunchedEffect
        delay(800L)
        hint = null
    }

    LaunchedEffect(relayEchoKey) {
        if (relayEchoBanner == null) return@LaunchedEffect
        delay(4_500L)
        relayEchoBanner = null
    }

    DisposableEffect(diagnosticsVisible) {
        PlaybackDiagnostics.setRealtimeEnabled(diagnosticsVisible)
        onDispose { PlaybackDiagnostics.setRealtimeEnabled(false) }
    }

    // Keep the TV display awake while the player intends to play, including resolution and buffering.
    // Releasing is delayed so short state gaps between automatically chained episodes do not trigger
    // the TV's screensaver at an episode boundary.
    val activelyPlaying = shouldKeepPlaybackScreenOn(player.away, player.playing)
    var keepScreenOn by remember { mutableStateOf(activelyPlaying) }
    LaunchedEffect(activelyPlaying) {
        if (activelyPlaying) {
            keepScreenOn = true
        } else {
            delay(2_000L)
            keepScreenOn = false
        }
    }
    DisposableEffect(context, keepScreenOn) {
        val window = context.findActivity()?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // The HUD's position ticker stops when it is hidden. Stats keeps its own isolated state.
    LaunchedEffect(menuVisible, player.seriesID, player.number) {
        while (menuVisible) {
            positionTick++
            delay(250L)
        }
    }

    DisposableEffect(relayDialogVisible, relayDiscovery, relayScanNonce) {
        if (relayDialogVisible) {
            relayDevices = emptyList()
            relayErrors = emptyList()
            relaySendError = null
            DebugCenter.record(DebugCategory.HANDOFF, "接力弹窗: opened series=${player.seriesID.orEmpty()} ep=${player.number}")
            relayDiscovery.start(
                changed = { found ->
                    relayDevices = found
                    val hasPhone = found.any { !it.isTv }
                    val hasTv = found.any { it.isTv }
                    relayErrors = relayErrors.filterNot { msg ->
                        (hasPhone && msg.contains("手机")) || (hasTv && msg.contains("电视"))
                    }
                    DebugCenter.record(
                        DebugCategory.HANDOFF,
                        "接力弹窗: devices_updated total=${found.size} mobile=${found.count { !it.isTv }} tvs=${found.count { it.isTv }}",
                    )
                },
                failed = { error ->
                    if (error !in relayErrors) relayErrors = relayErrors + error
                    DebugCenter.record(DebugCategory.HANDOFF, "接力弹窗: discovery_error=$error")
                },
            )
        } else {
            relayDiscovery.stop()
        }
        onDispose {
            if (relayDialogVisible) {
                DebugCenter.record(DebugCategory.HANDOFF, "接力弹窗: closed")
            }
            relayDiscovery.stop()
        }
    }
    if (relayDialogVisible) {
        AlertDialog(
            onDismissRequest = { if (relaySendingDevice == null) relayDialogVisible = false },
            title = { Text("接力到设备") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("选择附近已开启接力接收的手机/平板，或另一台红果 TV。只传剧集、集数和进度。")
                    relayErrors.forEach { err ->
                        Text(err, color = MaterialTheme.colorScheme.error)
                    }
                    relaySendError?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error)
                    }
                    if (relayDevices.isEmpty() && relayErrors.isEmpty()) Text("正在搜索局域网设备并读取机型…")
                    relayDevices.forEach { device ->
                        val icon = when (device.deviceType.lowercase(Locale.ROOT)) {
                            "tv" -> "📺"
                            "tablet" -> "📲"
                            else -> "📱"
                        }
                        val label = if (device.detail.isNotBlank()) {
                            "$icon ${device.displayName}（${device.detail}）"
                        } else {
                            "$icon ${device.displayName}"
                        }
                        PlayerControlButton(
                            label = label,
                            enabled = relaySendingDevice == null,
                            modifier = Modifier.fillMaxWidth(),
                            onFocused = {},
                            onClick = {
                                if (relaySendingDevice != null) return@PlayerControlButton
                                val seriesId = player.seriesID
                                if (seriesId.isNullOrBlank() || player.number < 1) {
                                    Toast.makeText(context, "当前没有可接力的剧集", Toast.LENGTH_SHORT).show()
                                } else {
                                    relaySendingDevice = device.key
                                    relaySendError = null
                                    val episodeAtSend = player.number
                                    val rawSeconds = player.video.position
                                        .takeIf { it.isFinite() && it > 0.0 }
                                        ?: model.history.get(seriesId)
                                            ?.takeIf { it.episode == episodeAtSend && !it.finished }
                                            ?.position
                                            ?.takeIf { it.isFinite() && it > 0.0 }
                                        ?: 0.0
                                    val seconds = clampHandoffPositionSeconds(rawSeconds, player.video.duration)
                                    val seriesTitle = player.page?.series?.title.orEmpty()
                                        .ifBlank { model.history.get(seriesId)?.title.orEmpty() }
                                    val isSameEpisode = {
                                        player.isPresented && player.seriesID == seriesId && player.number == episodeAtSend
                                    }
                                    val payload = TvHandoffPayload(
                                        seriesId = seriesId,
                                        episode = episodeAtSend,
                                        positionMs = (seconds * 1000.0).toLong(),
                                        seriesTitle = seriesTitle,
                                        senderName = selfDisplayName.orEmpty(),
                                        senderDeviceId = selfDeviceId.orEmpty(),
                                        senderDeviceType = "tv",
                                    )
                                    val resumeOnFailure = player.video.wantsToPlay && !player.paused
                                    player.video.pause()
                                    DebugCenter.record(
                                        DebugCategory.HANDOFF,
                                        "接力弹窗: user_selected type=${device.deviceType} label=${device.displayName} host=${device.host} port=${device.port}",
                                    )
                                    model.scope.launch {
                                        try {
                                            val result = TvHandoffClient.send(device, payload)
                                            val peerName = result.displayName.ifBlank { device.displayName }
                                            val confirmedTitle = result.seriesTitle.ifBlank { seriesTitle }
                                            TvHandoffResultRecord.save(
                                                context = applicationContext,
                                                deviceName = peerName,
                                                payload = payload.copy(seriesTitle = confirmedTitle),
                                                success = result.accepted,
                                                outcomeUnknown = false,
                                                message = result.message,
                                                deviceType = result.deviceType.ifBlank { device.deviceType },
                                                host = device.host,
                                                port = device.port,
                                                direction = "outbound",
                                                seriesTitle = confirmedTitle,
                                            )
                                            if (result.accepted) {
                                                val titleText = confirmedTitle.takeIf { it.isNotBlank() }?.let { "《$it》" }.orEmpty()
                                                val posText = if (result.positionMs > 0L) {
                                                    " (${com.xiaobei206.hongguotvnext.cast.RelayDeviceNames.formatPositionMs(result.positionMs)})"
                                                } else ""
                                                val echoText = "✓ 已接力到 $peerName · ${titleText}第 ${result.episode} 集$posText"
                                                relayEchoBanner = echoText
                                                relayEchoKey++
                                                Toast.makeText(applicationContext, result.message, Toast.LENGTH_LONG).show()
                                                relayDialogVisible = false
                                            } else {
                                                if (resumeOnFailure && isSameEpisode()) player.video.play()
                                                relaySendError = result.message
                                                Toast.makeText(applicationContext, result.message, Toast.LENGTH_LONG).show()
                                            }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (error: Exception) {
                                            val outcomeUnknown = (error as? TvHandoffException)?.outcomeUnknown ?: false
                                            val errorTypes = DebugCenter.errorTypeChain(error.cause ?: error)
                                            val message = error.message ?: "设备接力失败"
                                            TvHandoffResultRecord.save(
                                                context = applicationContext,
                                                deviceName = device.displayName,
                                                payload = payload,
                                                success = false,
                                                outcomeUnknown = outcomeUnknown,
                                                message = message,
                                                deviceType = device.deviceType,
                                                host = device.host,
                                                port = device.port,
                                                errorTypes = errorTypes,
                                                direction = "outbound",
                                                seriesTitle = seriesTitle,
                                            )
                                            if (!outcomeUnknown && resumeOnFailure && isSameEpisode()) player.video.play()
                                            relaySendError = message
                                            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                                        } finally {
                                            relaySendingDevice = null
                                        }
                                    }
                                }
                            },
                        )
                    }
                    if (relaySendingDevice != null) Text("正在等待目标设备确认开始播放…")
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayerControlButton(
                        label = "重新搜索",
                        enabled = relaySendingDevice == null,
                        onFocused = {},
                        onClick = { relayScanNonce++ },
                    )
                    PlayerControlButton(
                        label = "关闭",
                        enabled = relaySendingDevice == null,
                        onFocused = {},
                        onClick = { if (relaySendingDevice == null) relayDialogVisible = false },
                    )
                }
            },
        )
    }
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            .focusRequester(rootFocus)
            .onFocusChanged { if (it.isFocused && menuVisible) controlsFocused = false }
            .focusable()
            .onPreviewKeyEvent { event ->
                if (relayDialogVisible) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyUp && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                    episodeKeyHeld = false
                    return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (event.key == Key.Escape) {
                    handleBack()
                    return@onPreviewKeyEvent true
                }
                if (failure != null) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Menu -> {
                        if (menuVisible) {
                            menuVisible = false
                            controlsFocused = false
                            runCatching { rootFocus.requestFocus() }
                        } else {
                            showMenu(5_000L, focusControls = true)
                        }
                        true
                    }
                    Key.MediaPlayPause -> {
                        player.togglePause()
                        showMenu(3_000L)
                        true
                    }
                    Key.MediaPlay -> {
                        if (player.paused) player.togglePause()
                        showMenu(3_000L)
                        true
                    }
                    Key.MediaPause -> {
                        if (!player.paused) player.togglePause()
                        showMenu(3_000L)
                        true
                    }
                    Key.MediaFastForward -> {
                        player.skip(10.0)
                        showSeekHint("+10s")
                        true
                    }
                    Key.MediaRewind -> {
                        player.skip(-10.0)
                        showSeekHint("−10s")
                        true
                    }
                    Key.MediaPrevious -> {
                        if (player.hasPrevious) player.step(-1) else showSeekHint("已经是第一集")
                        true
                    }
                    Key.MediaNext -> {
                        if (player.hasNext) player.step(1) else showSeekHint("已经是最后一集")
                        true
                    }
                    Key.DirectionLeft -> {
                        if (menuVisible && controlsFocused) false
                        else {
                            player.skip(-10.0)
                            showSeekHint("−10s")
                            if (menuVisible) {
                                hideDelayMs = 3_000L
                                timerKey++
                            }
                            true
                        }
                    }
                    Key.DirectionRight -> {
                        if (menuVisible && controlsFocused) false
                        else {
                            player.skip(10.0)
                            showSeekHint("+10s")
                            if (menuVisible) {
                                hideDelayMs = 3_000L
                                timerKey++
                            }
                            true
                        }
                    }
                    Key.DirectionUp -> {
                        if (episodeKeyHeld) true
                        else {
                            episodeKeyHeld = true
                            if (menuVisible && !controlsFocused) {
                                showMenu(5_000L, focusControls = true)
                                true
                            } else if (menuVisible && controlsFocused) {
                                false
                            } else if (player.hasPrevious) {
                                player.step(-1)
                                true
                            } else {
                                showSeekHint("已经是第一集")
                                true
                            }
                        }
                    }
                    Key.DirectionDown -> {
                        if (episodeKeyHeld) true
                        else {
                            episodeKeyHeld = true
                            if (menuVisible && !controlsFocused) {
                                showMenu(5_000L, focusControls = true)
                                true
                            } else if (menuVisible && controlsFocused) {
                                false
                            } else if (player.hasNext) {
                                player.step(1)
                                true
                            } else {
                                showSeekHint("已经是最后一集")
                                true
                            }
                        }
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                        if (!menuVisible) {
                            preserveInitialPauseFocusTimeout = true
                            showMenu(3_000L, focusControls = true)
                            true
                        } else if (!controlsFocused) {
                            player.togglePause()
                            showMenu(5_000L, focusControls = true)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
    ) {
        val useSurfaceView = MediaCodecQueueingPolicy.shouldUseSurfaceView(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            device = Build.DEVICE,
            hardware = Build.HARDWARE,
            apiLevel = Build.VERSION.SDK_INT,
            videoCalibrationIsDefault = calibration.isDefault(CalibrationTarget.VIDEO),
            surfaceMode = videoSurfaceMode,
        )
        LaunchedEffect(useSurfaceView) {
            onSurfaceKindChanged(if (useSurfaceView) "surface_view" else "texture_view")
        }
        val videoViewportModifier = if (calibration.isDefault(CalibrationTarget.VIDEO)) {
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
                    val bounds = calibration.bounds(CalibrationTarget.VIDEO, size.width, size.height)
                    scaleX = (bounds.right - bounds.left) / size.width
                    scaleY = (bounds.bottom - bounds.top) / size.height
                    translationX = bounds.left
                    translationY = bounds.top
                }
            }
        }
        val targetAspectRatio = videoAspectMode.targetRatio
        Box(videoViewportModifier, contentAlignment = Alignment.Center) {
            androidx.compose.runtime.key(useSurfaceView) {
                AndroidView(
                    factory = { viewContext ->
                        val playerViewLayout = if (useSurfaceView) {
                            R.layout.tv_player_view_surface
                        } else {
                            R.layout.tv_player_view_texture
                        }
                        (LayoutInflater.from(viewContext)
                            .inflate(playerViewLayout, null, false) as PlayerView).apply {
                            useController = false
                            resizeMode = if (targetAspectRatio == null) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_FILL
                            }
                            this.player = exo
                            this.keepScreenOn = keepScreenOn
                            setKeepContentOnPlayerReset(true)
                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            isFocusable = false
                            isFocusableInTouchMode = false
                        }
                    },
                    update = { view ->
                        if (view.player !== exo) view.player = exo
                        if (view.keepScreenOn != keepScreenOn) view.keepScreenOn = keepScreenOn
                        val desiredResize = if (targetAspectRatio == null) {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                        } else {
                            AspectRatioFrameLayout.RESIZE_MODE_FILL
                        }
                        if (view.resizeMode != desiredResize) view.resizeMode = desiredResize
                    },
                    onRelease = { view ->
                        view.keepScreenOn = false
                        view.player = null
                    },
                    modifier = if (targetAspectRatio == null) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.fitAspectRatio(targetAspectRatio)
                    },
                )
            }
        }

        // Keep the video surface full-screen. Only the playback controls,
        // diagnostic panel, and status overlays use the interface calibration.
        val overlayModifier = if (calibration.isDefault(CalibrationTarget.INTERFACE)) {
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
                    val bounds = calibration.bounds(CalibrationTarget.INTERFACE, size.width, size.height)
                    scaleX = (bounds.right - bounds.left) / size.width
                    scaleY = (bounds.bottom - bounds.top) / size.height
                    translationX = bounds.left
                    translationY = bounds.top
                }
            }
        }
        Box(overlayModifier) {
        // This is an informational overlay, intentionally independent of the
        // controls HUD: it stays visible until toggled off, like Stats for nerds.
        if (diagnosticsVisible) {
            StatsForNerds(
                modifier = Modifier.align(Alignment.TopStart).padding(24.dp).width(390.dp),
                player = player,
                exo = exo
            )
        }

        hint?.let {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                color = Color(0xD9000000),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    it,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    color = Color.White,
                    fontSize = 25.sp
                )
            }
        }

        relayEchoBanner?.let { banner ->
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp, start = 28.dp, end = 28.dp),
                color = Color(0xF015202B),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(2.dp, PlayerHudAccent),
            ) {
                Text(
                    banner,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    color = PlayerHudText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (failure != null) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(28.dp).fillMaxWidth(),
                color = Color(0xF01A202B),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("播放失败", color = PlayerHudText, fontSize = 24.sp)
                    Text(failure.message, color = PlayerHudMuted, fontSize = 18.sp)
                    Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlayerControlButton(
                            label = "重新尝试",
                            modifier = Modifier.focusRequester(retryFocus),
                            primary = true,
                            onFocused = {},
                            onClick = { player.retry() }
                        )
                        if (failure.diagnostic?.canRefreshDevice == true) {
                            PlayerControlButton(
                                label = "刷新匿名设备并重试",
                                onFocused = {},
                                onClick = { player.retryWithFreshDevice() }
                            )
                        }
                        PlayerControlButton(
                            label = "接力到设备",
                            onFocused = {},
                            onClick = { relayDialogVisible = true }
                        )
                        PlayerControlButton(
                            label = "退出播放",
                            onFocused = {},
                            onClick = onBack
                        )
                    }
                }
            }
        }

        // No controls are composed at all while hidden or while the failure dialog owns focus.
        if (menuVisible && failure == null) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 28.dp, end = 28.dp, bottom = 24.dp),
                color = PlayerHudPanel,
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                player.page?.series?.title.orEmpty().ifBlank { "红果 TV 播放器" },
                                color = PlayerHudText,
                                fontSize = 19.sp
                            )
                            Text(
                                "第 ${player.number} 集  ·  ${positionTickForUi.let { player.video.position.toTimeLabel() }} / ${player.video.duration.toTimeLabel()}  ·  ${if (player.video.status == TimeControl.PLAYING) "播放中" else if (player.video.status == TimeControl.WAITING) "缓冲中" else "已暂停"}",
                                color = PlayerHudMuted,
                                fontSize = 13.sp
                            )
                        }

                    }

                    Row(
                        Modifier.fillMaxWidth().focusGroup()
                            .focusOverflowViewport(horizontalBleed = 12.dp, verticalBleed = 4.dp)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlayerControlButton(
                            label = if (player.video.wantsToPlay && player.video.status != TimeControl.PAUSED) "暂停" else "播放",
                            modifier = Modifier.focusRequester(pauseFocus),
                            primary = true,
                            onFocused = {
                                if (preserveInitialPauseFocusTimeout) {
                                    preserveInitialPauseFocusTimeout = false
                                } else {
                                    renewControlsTimeout()
                                }
                            },
                            onClick = { player.togglePause(); renewControlsTimeout() }
                        )
                        PlayerControlButton(
                            label = "后退 10 秒",
                            onFocused = { renewControlsTimeout() },
                            onClick = { player.skip(-10.0); showSeekHint("−10s"); renewControlsTimeout() }
                        )
                        PlayerControlButton(
                            label = "快进 10 秒",
                            onFocused = { renewControlsTimeout() },
                            onClick = { player.skip(10.0); showSeekHint("+10s"); renewControlsTimeout() }
                        )
                        PlayerControlButton(
                            label = "上一集",
                            onFocused = { renewControlsTimeout() },
                            onClick = { player.step(-1); renewControlsTimeout() }
                        )
                        PlayerControlButton(
                            label = "下一集",
                            onFocused = { renewControlsTimeout() },
                            onClick = { player.step(1); renewControlsTimeout() }
                        )
                        PlayerControlButton(
                            label = if (player.speed == 1f) "倍速" else "${player.speed}×",
                            onFocused = { renewControlsTimeout() },
                            onClick = {
                                val speeds = Player.speeds
                                val index = speeds.indexOf(player.speed).coerceAtLeast(-1)
                                player.chooseSpeed(speeds[(index + 1) % speeds.size])
                                renewControlsTimeout()
                            }
                        )
                        if (player.qualities.isNotEmpty()) {
                            PlayerControlButton(
                                label = if (player.quality > 0) "${player.quality}P" else "清晰度",
                                onFocused = { renewControlsTimeout() },
                                onClick = {
                                    val qualities = player.qualities
                                    if (qualities.size <= 1) {
                                        showSeekHint(if (player.quality > 0) "本集仅有 ${player.quality}P" else "本集仅有一个清晰度")
                                    } else {
                                        val current = qualities.indexOf(player.quality).coerceAtLeast(-1)
                                        player.chooseQuality(qualities[(current + 1) % qualities.size])
                                    }
                                    renewControlsTimeout()
                                }
                            )
                        }
                        PlayerControlButton(
                            label = videoAspectMode.buttonLabel,
                            onFocused = { renewControlsTimeout() },
                            onClick = {
                                val next = videoAspectMode.next()
                                onVideoAspectModeChange(next)
                                showSeekHint(next.buttonLabel)
                                renewControlsTimeout()
                            }
                        )
                        PlayerControlButton(
                            label = if (diagnosticsVisible) "关闭诊断" else "播放诊断",
                            onFocused = { renewControlsTimeout() },
                            onClick = {
                                val next = !diagnosticsVisible
                                diagnosticsVisible = next
                                PlaybackDiagnostics.setRealtimeEnabled(next)
                                renewControlsTimeout()
                            }
                        )
                        PlayerControlButton(
                            label = "接力到设备",
                            onFocused = { renewControlsTimeout() },
                            onClick = {
                                menuVisible = false
                                controlsFocused = false
                                timerKey++
                                relayDialogVisible = true
                            }
                        )
                        PlayerControlButton(
                            label = "退出播放",
                            onFocused = { renewControlsTimeout() },
                            onClick = onBack
                        )
                    }
                }
            }
        }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun shouldKeepPlaybackScreenOn(away: Boolean, playing: Boolean): Boolean =
    !away && playing

private fun Modifier.fitAspectRatio(targetRatio: Float): Modifier = layout { measurable, constraints ->
    val maxW = constraints.maxWidth
    val maxH = constraints.maxHeight
    if (maxW <= 0 || maxH <= 0 || !targetRatio.isFinite() || targetRatio <= 0f) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val containerRatio = maxW.toFloat() / maxH.toFloat()
    val width: Int
    val height: Int
    if (containerRatio > targetRatio) {
        height = maxH
        width = (maxH * targetRatio).toInt().coerceIn(1, maxW)
    } else {
        width = maxW
        height = (maxW / targetRatio).toInt().coerceIn(1, maxH)
    }
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height) { placeable.place(0, 0) }
}

@Composable
private fun PlayerControlButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .widthIn(min = 88.dp)
            .height(46.dp)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused && enabled) onFocused()
            }
            .clickable(enabled = enabled, onClick = onClick)
            .focusable(enabled = enabled),
        contentAlignment = Alignment.Center
    ) {
        // Keep the player button's enlarged surface separate from its text layer.
        Surface(
            modifier = Modifier.matchParentSize().graphicsLayer {
                if (focused && enabled) {
                    scaleX = 1.0667f
                    scaleY = 1.0667f
                }
            }.shadow(if (focused && enabled) 5.dp else 0.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp)),
            color = when {
                !enabled -> Color(0xFF2B343E)
                focused -> PlayerHudAccent
                primary -> Color(0xFF3C3024)
                else -> PlayerHudControl
            },
            shape = RoundedCornerShape(12.dp),
            border = if (focused && enabled) BorderStroke(1.dp, Color(0xFFFFD99A)) else BorderStroke(1.dp, PlayerHudControlBorder),
            shadowElevation = 0.dp
        ) {}
        Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                color = when {
                    !enabled -> PlayerHudMuted
                    focused -> Color(0xFF171A1E)
                    primary -> Color(0xFFF2CE9B)
                    else -> PlayerHudText
                },
                fontSize = if (focused && enabled) 16.sp else 15.sp,
                fontWeight = if (focused && enabled) FontWeight.Medium
                    else if (primary) FontWeight.ExtraBold else FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private data class PlaybackStatsSample(
    val speedBps: Long = 0L,
    val networkBytes: Long = 0L,
    val bufferSeconds: Float = 0f,
)

private const val STATS_SAMPLE_INTERVAL_MS = 500L
private const val STATS_SAMPLE_COUNT = 40

/** Live Stats for nerds panel, matching the three graph rows used by 开心果. */
@Composable
private fun StatsForNerds(
    modifier: Modifier = Modifier,
    player: Player,
    exo: ExoPlayer
) {
    var currentSnapshot by remember(player.seriesID, player.number) {
        mutableStateOf(PlaybackDiagnostics.snapshot())
    }
    var bufferSeconds by remember(player.seriesID, player.number) { mutableFloatStateOf(0f) }
    val graphHistory = remember(player.seriesID, player.number) {
        mutableStateOf(List(STATS_SAMPLE_COUNT) { PlaybackStatsSample() })
    }
    val sweepPosition = remember(player.seriesID, player.number) { mutableFloatStateOf(0f) }
    val readSweep = remember(sweepPosition) { { sweepPosition.floatValue } }

    LaunchedEffect(player.seriesID, player.number) {
        var sampleIndex = 0
        var smoothedGraphSpeedBps = 0.0
        while (true) {
            val nextSnapshot = PlaybackDiagnostics.snapshot()
            currentSnapshot = nextSnapshot
            val current = exo.currentPosition
            val buffered = exo.bufferedPosition
            bufferSeconds = if (buffered >= current && buffered >= 0L) {
                ((buffered - current) / 1000f).coerceAtLeast(0f)
            } else {
                0f
            }

            // Connection Speed is a rolling estimate; CDN requests arrive in bursts.
            // Smooth the trace and fade to baseline when the estimate expires.
            val reportedSpeed = nextSnapshot.connectionSpeedBps.toDouble()
            smoothedGraphSpeedBps = when {
                reportedSpeed > 0.0 -> if (smoothedGraphSpeedBps <= 0.0) {
                    reportedSpeed
                } else {
                    smoothedGraphSpeedBps * 0.62 + reportedSpeed * 0.38
                }
                else -> smoothedGraphSpeedBps * 0.78
            }
            if (smoothedGraphSpeedBps < 25_000.0) smoothedGraphSpeedBps = 0.0
            val sample = PlaybackStatsSample(
                speedBps = smoothedGraphSpeedBps.toLong(),
                networkBytes = nextSnapshot.networkSamples.takeLast(2).sum(),
                bufferSeconds = bufferSeconds,
            )
            graphHistory.value = graphHistory.value.toMutableList().also { it[sampleIndex] = sample }

            val frameStart = withFrameMillis { it }
            var elapsed = 0L
            while (elapsed < STATS_SAMPLE_INTERVAL_MS) {
                val frame = withFrameMillis { it }
                elapsed = (frame - frameStart).coerceAtLeast(0L)
                sweepPosition.floatValue = sampleIndex +
                    (elapsed.toFloat() / STATS_SAMPLE_INTERVAL_MS).coerceIn(0f, 1f)
            }
            sampleIndex = (sampleIndex + 1) % STATS_SAMPLE_COUNT
            if (sampleIndex == 0) sweepPosition.floatValue = 0f
        }
    }

    val width = currentSnapshot.width.takeIf { it > 0 } ?: player.sourceWidth
    val height = currentSnapshot.height.takeIf { it > 0 } ?: player.sourceHeight
    val currentRes = if (width > 0 && height > 0) "$width×$height" else if (player.quality > 0) "${player.quality}P" else "—"
    val optimal = player.qualities.maxOrNull()?.let { "${it}P" } ?: "—"
    val fpsNumber = if (currentSnapshot.frameRate > 0f) String.format(Locale.ROOT, "%.0f", currentSnapshot.frameRate) else ""
    val fps = if (fpsNumber.isNotEmpty()) "  ${fpsNumber}fps" else ""
    val videoCodec = currentSnapshot.videoCodec.ifBlank { player.selectedCodec.ifBlank { "—" } }
    val audioCodec = currentSnapshot.audioCodec
    val codecs = if (audioCodec.isNotBlank()) "$videoCodec · $audioCodec" else videoCodec
    val decoderKind = when (currentSnapshot.decoderHardware) {
        true -> "硬件解码"
        false -> "软件解码"
        null -> "等待解码器"
    }
    val decoder = currentSnapshot.decoderName.takeIf { it.isNotBlank() }?.let { "${decoderKind} · $it" } ?: decoderKind
    val speed = if (currentSnapshot.connectionSpeedBps > 0) {
        String.format(Locale.ROOT, "%.1f Mbps", currentSnapshot.connectionSpeedBps / 1_000_000.0)
    } else {
        "等待数据"
    }
    val netKb = currentSnapshot.networkBytesLast20Seconds / 1024.0
    val net = if (netKb >= 1024.0) {
        String.format(Locale.ROOT, "%.1f MB/20s", netKb / 1024.0)
    } else {
        String.format(Locale.ROOT, "%.0f KB/20s", netKb)
    }
    val buffer = String.format(Locale.ROOT, "%.1f s", bufferSeconds)

    Column(
        modifier.widthIn(max = 370.dp).fillMaxWidth(0.96f)
            .clip(RoundedCornerShape(2.dp))
            .background(Color(0xE8101010))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text("Stats for nerds", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        StatsTextRow("Current / Optimal Res", "$currentRes$fps / $optimal")
        StatsTextRow("Codecs", codecs)
        StatsTextRow("Decoder", decoder)
        StatsGraphRow("Connection Speed", speed, graphHistory.value, StatsGraphKind.SPEED, readSweep)
        StatsGraphRow("Network Activity", net, graphHistory.value, StatsGraphKind.NETWORK, readSweep)
        StatsGraphRow("Buffer Health", buffer, graphHistory.value, StatsGraphKind.BUFFER, readSweep)
        StatsTextRow("Dropped Frames", currentSnapshot.droppedFrames.toString())
    }
}

@Composable
private fun StatsTextRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White.copy(alpha = 0.83f), fontSize = 9.sp, modifier = Modifier.width(112.dp), maxLines = 1)
        Text(value, color = Color.White, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

private enum class StatsGraphKind { SPEED, NETWORK, BUFFER }

/** These thresholds apply to the aggregated 500 ms display slot. */
private fun statsNetworkActivityColor(bytes: Long): Color = when {
    bytes <= 0L -> Color(0xFF262626)
    bytes < 20L * 1024L -> Color(0xFFF44336)
    bytes < 40L * 1024L -> Color(0xFFFF7043)
    bytes < 80L * 1024L -> Color(0xFFFFEE58)
    bytes < 160L * 1024L -> Color(0xFFD4E157)
    else -> Color(0xFF9CCC65)
}

private fun statsBufferHealthColor(seconds: Float): Color = when {
    seconds <= 0f -> Color(0xFF262626)
    seconds < 15f -> Color(0xFFFFEE58)
    seconds < 30f -> Color(0xFFD4E157)
    seconds < 60f -> Color(0xFF26A69A)
    seconds < 90f -> Color(0xFF2196F3)
    else -> Color.White
}

/**
 * The three diagnostics use distinct visual encodings: a continuous throughput
 * trace, spaced network activity peaks, and a filled buffer-health curve.
 * History has fixed columns; the black sweep cursor only overlays the live edge.
 */
@Composable
private fun StatsGraphRow(
    label: String,
    value: String,
    samples: List<PlaybackStatsSample>,
    kind: StatsGraphKind,
    sweepPosition: () -> Float,
) {
    val reusablePath = remember { androidx.compose.ui.graphics.Path() }
    val speedRatios = remember(samples, kind) {
        if (kind != StatsGraphKind.SPEED) FloatArray(0) else {
            val maxSpeedBps = 80_000_000.0
            val floorSpeedBps = 100_000.0
            val maxLog = kotlin.math.ln(1.0 + maxSpeedBps / floorSpeedBps)
            FloatArray(samples.size) { index ->
                val speedBps = samples[index].speedBps
                if (speedBps <= 0L) 0f else {
                    (kotlin.math.ln(1.0 + speedBps.toDouble() / floorSpeedBps) / maxLog)
                        .toFloat().coerceIn(0f, 1f)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White.copy(alpha = 0.83f), fontSize = 9.sp, modifier = Modifier.width(112.dp), maxLines = 1)
        Canvas(
            Modifier.weight(1f).height(14.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(1.dp))
        ) {
            drawRect(Color(0xFF181818))
            drawLine(
                Color(0xFF343434),
                Offset(0f, size.height - 0.5.dp.toPx()),
                Offset(size.width, size.height - 0.5.dp.toPx()),
                strokeWidth = 0.7.dp.toPx(),
            )

            val count = samples.size.coerceAtLeast(1)
            val slot = size.width / count
            val gap = 0.8.dp.toPx()

            when (kind) {
                StatsGraphKind.SPEED -> {
                    // A single blue hue; brightness (not hue or bars) carries the
                    // speed history. Keep a dim continuous baseline while idle.
                    val baselineY = size.height - 0.65.dp.toPx()
                    val curveHeight = (size.height - 1.4.dp.toPx()).coerceAtLeast(1f)
                    val speedBlue = Color(0xFF42A5F5)
                    drawLine(
                        speedBlue.copy(alpha = 0.18f),
                        Offset(0f, baselineY),
                        Offset(size.width, baselineY),
                        strokeWidth = 0.8.dp.toPx(),
                    )

                    // Catmull-Rom-style cubic segments round off abrupt sample changes.
                    // The entire time series is drawn, including zero/idle samples.
                    for (index in 0 until speedRatios.lastIndex) {
                        val previous = (index - 1).coerceAtLeast(0)
                        val nextAfter = (index + 2).coerceAtMost(speedRatios.lastIndex)
                        val x0 = (previous.toFloat() + 0.5f) * slot
                        val y0 = baselineY - speedRatios[previous] * curveHeight
                        val x1 = (index.toFloat() + 0.5f) * slot
                        val y1 = baselineY - speedRatios[index] * curveHeight
                        val x2 = ((index + 1).toFloat() + 0.5f) * slot
                        val y2 = baselineY - speedRatios[index + 1] * curveHeight
                        val x3 = (nextAfter.toFloat() + 0.5f) * slot
                        val y3 = baselineY - speedRatios[nextAfter] * curveHeight
                        val dx = x2 - x1
                        val control1Y = (y1 + (y2 - y0) / 6f).coerceIn(0f, size.height)
                        val control2Y = (y2 - (y3 - y1) / 6f).coerceIn(0f, size.height)
                        reusablePath.reset()
                        reusablePath.moveTo(x1, y1)
                        reusablePath.cubicTo(
                            x1 + dx / 3f, control1Y,
                            x2 - dx / 3f, control2Y,
                            x2, y2,
                        )
                        val intensity = ((speedRatios[index] + speedRatios[index + 1]) / 2f).coerceIn(0f, 1f)
                        drawPath(
                            reusablePath,
                            speedBlue.copy(alpha = 0.08f + intensity * 0.12f),
                            style = Stroke(
                                width = (2.6f + intensity * 1.0f).dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                        drawPath(
                            reusablePath,
                            speedBlue.copy(alpha = 0.32f + intensity * 0.68f),
                            style = Stroke(
                                width = (1.15f + intensity * 0.45f).dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }

                StatsGraphKind.NETWORK -> {
                    // A fixed 2 MiB / 500 ms reference scale prevents typical
                    // CDN bursts from saturating every column. Square-root scaling
                    // makes smaller real transfers visible without capping them.
                    val maxBytesPerSlot = 2L * 1024L * 1024L
                    val barWidth = (slot * 0.62f).coerceAtLeast(1.dp.toPx()).coerceAtMost(slot)
                    samples.forEachIndexed { index, sample ->
                        val bytes = sample.networkBytes
                        if (bytes > 0L) {
                            val normalized = (bytes.toDouble() / maxBytesPerSlot).coerceIn(0.0, 1.0)
                            val ratio = kotlin.math.sqrt(normalized).toFloat()
                            val barHeight = (size.height * ratio).coerceAtLeast(0.65.dp.toPx()).coerceAtMost(size.height)
                            val x = index * slot + (slot - barWidth) / 2f
                            drawRect(
                                statsNetworkActivityColor(bytes),
                                Offset(x, size.height - barHeight),
                                Size((barWidth - gap * 0.15f).coerceAtLeast(0.8.dp.toPx()), barHeight),
                            )
                        }
                    }
                }

                StatsGraphKind.BUFFER -> {
                    val maxSeconds = 90f
                    for (index in 1 until samples.size) {
                        val previous = samples[index - 1].bufferSeconds.coerceIn(0f, maxSeconds)
                        val current = samples[index].bufferSeconds.coerceIn(0f, maxSeconds)
                        if (previous <= 0f && current <= 0f) continue

                        val x1 = (index - 1 + 0.5f) * slot
                        val x2 = (index + 0.5f) * slot
                        val y1 = size.height - previous / maxSeconds * size.height
                        val y2 = size.height - current / maxSeconds * size.height
                        val color = statsBufferHealthColor(maxOf(previous, current))
                        reusablePath.reset()
                        reusablePath.moveTo(x1, size.height)
                        reusablePath.lineTo(x1, y1)
                        reusablePath.lineTo(x2, y2)
                        reusablePath.lineTo(x2, size.height)
                        reusablePath.close()
                        drawPath(reusablePath, color.copy(alpha = 0.16f))
                        drawLine(color, Offset(x1, y1), Offset(x2, y2), strokeWidth = 1.7.dp.toPx())
                    }
                }
            }

            val cursor = (sweepPosition() % count.toFloat()).coerceIn(0f, count.toFloat())
            val cursorWidth = 1.3.dp.toPx()
            val cursorX = (cursor / count) * size.width
            val safeCursorX = cursorX.coerceIn(0f, (size.width - cursorWidth).coerceAtLeast(0f))
            drawRect(Color(0xFF080808), Offset(safeCursorX, 0f), Size(cursorWidth, size.height))
            drawLine(
                Color.White.copy(alpha = 0.32f),
                Offset((safeCursorX + cursorWidth).coerceAtMost(size.width), 0f),
                Offset((safeCursorX + cursorWidth).coerceAtMost(size.width), size.height),
                strokeWidth = 0.6.dp.toPx(),
            )
        }
        Text(value, color = Color.White, fontSize = 9.sp, modifier = Modifier.width(62.dp).padding(start = 4.dp), textAlign = TextAlign.End, maxLines = 1)
    }
}


private fun Double.toTimeLabel(): String {
    if (!isFinite() || this < 0.0) return "—"
    val seconds = toLong()
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

package com.xiaobei206.hongguotvnext

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.xiaobei206.hongguotvnext.cast.TvHandoffResultRecord
import com.xiaobei206.hongguotvnext.covers.CoverStore
import com.xiaobei206.hongguotvnext.model.AppModel
import com.xiaobei206.hongguotvnext.model.SdkDiagnostics
import com.xiaobei206.hongguotvnext.playback.PlaybackDiagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val DiagnosticFocus = Color(0xFFF0B65A)
private val DiagnosticFocusBorder = Color(0xFFFFF3DD)

/** Keeps manual scan results alive in memory across DiagnosticsScreen navigation within the same process. */
private object DiagnosticSessionCache {
    @Volatile var installCheckSummary: String = ""
    @Volatile var codecCapabilitySummary: String = ""
    @Volatile var handoffSelfCheckSummary: String = ""
}

@Composable
fun DiagnosticsScreen(
    model: AppModel?,
    covers: CoverStore?,
    handoffServer: TvHandoffServer? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var appDataEnabled by remember { mutableStateOf(DebugCenter.isEnabled(DebugCategory.APP_DATA)) }
    var playbackEnabled by remember { mutableStateOf(DebugCenter.isEnabled(DebugCategory.PLAYBACK)) }
    var handoffEnabled by remember { mutableStateOf(DebugCenter.isEnabled(DebugCategory.HANDOFF)) }
    var updateInstallEnabled by remember { mutableStateOf(DebugCenter.isEnabled(DebugCategory.UPDATE_INSTALL)) }
    var verbosity by remember { mutableStateOf(DebugCenter.verbosity()) }
    var selectedFilter by remember { mutableStateOf<DebugCategory?>(null) }
    var logLines by remember { mutableStateOf(emptyList<String>()) }
    var categoryCounts by remember { mutableStateOf(emptyMap<DebugCategory, Int>()) }
    var storageBytes by remember { mutableLongStateOf(0L) }
    var transferState by remember { mutableStateOf("诊断报告尚未发送") }
    var installCheckSummary by remember { mutableStateOf(DiagnosticSessionCache.installCheckSummary) }
    var codecCapabilitySummary by remember { mutableStateOf(DiagnosticSessionCache.codecCapabilitySummary) }
    var handoffSelfCheckSummary by remember { mutableStateOf(DiagnosticSessionCache.handoffSelfCheckSummary) }
    var handoffCheckBusy by remember { mutableStateOf(false) }
    var sendingReport by remember { mutableStateOf(false) }
    var resetStatus by remember { mutableStateOf("尚未手动更换匿名设备") }
    var clearConfirmOpen by remember { mutableStateOf(false) }
    var resetConfirmOpen by remember { mutableStateOf(false) }
    var resetInProgress by remember { mutableStateOf(false) }
    var logPanelFocused by remember { mutableStateOf(false) }
    val logListState = rememberLazyListState()
    val firstCategoryFocusRequester = remember { FocusRequester() }

    val enabledCategories = buildSet {
        if (appDataEnabled) add(DebugCategory.APP_DATA)
        if (playbackEnabled) add(DebugCategory.PLAYBACK)
        if (handoffEnabled) add(DebugCategory.HANDOFF)
        if (updateInstallEnabled) add(DebugCategory.UPDATE_INSTALL)
    }
    val visibleLogs = remember(logLines, selectedFilter) {
        selectedFilter?.let { category -> logLines.filter { it.contains("[${category.title}]") } } ?: logLines
    }
    val displayedLogs = remember(visibleLogs) { visibleLogs.takeLast(700) }

    fun refreshLogs() {
        scope.launch {
            val overview = withContext(Dispatchers.IO) { DebugCenter.readOverview() }
            logLines = overview.lines
            categoryCounts = overview.counts
            storageBytes = overview.storageBytes
        }
    }

    fun syncFlagsFromCenter() {
        appDataEnabled = DebugCenter.isEnabled(DebugCategory.APP_DATA)
        playbackEnabled = DebugCenter.isEnabled(DebugCategory.PLAYBACK)
        handoffEnabled = DebugCenter.isEnabled(DebugCategory.HANDOFF)
        updateInstallEnabled = DebugCenter.isEnabled(DebugCategory.UPDATE_INSTALL)
        verbosity = DebugCenter.verbosity()
        PlaybackDiagnostics.setDebugEnabled(playbackEnabled)
        if (!appDataEnabled && !playbackEnabled) SdkDiagnostics.clear()
    }

    fun buildSnapshot(): String = buildDeviceSnapshot(
        context = context,
        model = model,
        covers = covers,
        handoffServer = handoffServer,
        installCheckSummary = installCheckSummary,
        resetStatus = resetStatus,
        categories = enabledCategories,
    )

    fun makeReport(snapshot: String, selected: Set<DebugCategory>): String {
        val enriched = buildString {
            append(snapshot.trim())
            if (handoffSelfCheckSummary.isNotBlank()) {
                append("\n\n===== 接力与局域网自检 =====\n")
                append(handoffSelfCheckSummary.trim())
            }
            if (installCheckSummary.isNotBlank() && DebugCategory.UPDATE_INSTALL !in selected) {
                append("\n\n===== 更新安装专项检测 =====\n")
                append(installCheckSummary.trim())
            }
            if (codecCapabilitySummary.isNotBlank()) {
                append("\n\n===== 芯片解码器能力扫描 =====\n")
                append(codecCapabilitySummary.trim())
            }
        }
        return DebugCenter.buildReport(enriched, selected)
    }

    LaunchedEffect(Unit) {
        refreshLogs()
        runCatching { firstCategoryFocusRequester.requestFocus() }
    }

    fun copyReport() {
        val snapshot = buildSnapshot()
        val selected = enabledCategories.toSet()
        scope.launch {
            transferState = "正在整理诊断报告…"
            val report = withContext(Dispatchers.IO) { makeReport(snapshot, selected) }
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("hongguoTV-next-diagnostics", report))
            transferState = "报告已复制 · ${report.toByteArray(Charsets.UTF_8).size / 1024} KiB"
            Toast.makeText(context, "诊断报告已复制", Toast.LENGTH_SHORT).show()
        }
    }

    fun sendReport() {
        if (sendingReport) return
        val snapshot = buildSnapshot()
        val selected = enabledCategories.toSet()
        sendingReport = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                transferState = "正在整理报告并搜索开心果手机…"
                val result = try {
                    Result.success(
                        run {
                            val report = withContext(Dispatchers.IO) { makeReport(snapshot, selected) }
                            PhoneDiagnosticClient.sendToPreferredThenFallback(context, report) { line ->
                                if (DebugCenter.isEnabled(DebugCategory.HANDOFF)) {
                                    DebugCenter.record(DebugCategory.HANDOFF, "诊断发送: $line")
                                } else if (DebugCenter.isEnabled(DebugCategory.APP_DATA)) {
                                    DebugCenter.record(DebugCategory.APP_DATA, "诊断发送: $line")
                                }
                            }
                        },
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Result.failure(error)
                }
                transferState = result.fold(
                    {
                        val recent = when {
                            it.preferredHost == null -> "没有历史接力地址"
                            it.preferredMatched -> "已优先匹配最近投屏手机 ${it.preferredHost}"
                            else -> "最近投屏手机 ${it.preferredHost} 未匹配，已回退扫描"
                        }
                        val delivery = if (it.delivered > 0) {
                            "已收到手机回执：${it.attemptedServiceName ?: "开心果"}"
                        } else {
                            "未收到手机回执"
                        }
                        "扫描 ${it.scanDurationMs}ms · 发现 ${it.found} 个接收端 · $recent · $delivery · 失败：${it.failures.joinToString().ifBlank { "无" }}"
                    },
                    { "发送失败：${it.message ?: it.javaClass.simpleName}" },
                )
                refreshLogs()
            } finally {
                sendingReport = false
            }
        }
    }

    fun runInstallCheck() {
        scope.launch {
            val result = withContext(Dispatchers.IO) { inspectInstallEnvironment(context) }
            installCheckSummary = result
            DiagnosticSessionCache.installCheckSummary = result
            DebugCenter.record(DebugCategory.UPDATE_INSTALL, "手动安装环境检测完成：${result.replace('\n', ' ')}")
            transferState = "安装检测完成；复制/发送报告时会自动附带检测结果"
            refreshLogs()
        }
    }

    fun runCodecCapabilityScan() {
        scope.launch {
            transferState = "正在扫描电视注册的视频解码器…"
            val result = withContext(Dispatchers.IO) { CodecCapabilityScanner.scan(context) }
            codecCapabilitySummary = result
            DiagnosticSessionCache.codecCapabilitySummary = result
            DebugCenter.record(DebugCategory.APP_DATA, "芯片解码能力扫描完成：" + result.lineSequence().take(8).joinToString(" | "))
            transferState = "解码能力扫描完成；复制/发送报告时会自动附带完整结果"
            refreshLogs()
        }
    }

    fun runHandoffSelfCheck() {
        if (handoffCheckBusy) return
        handoffCheckBusy = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                transferState = "正在执行接力与局域网自检（扫描约 4 秒，随后探测 TCP）…"
                val result = try {
                    HandoffSelfCheck.run(context, handoffServer)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    "接力自检异常：${DebugCenter.errorTypeChain(error)}"
                }
                handoffSelfCheckSummary = result
                DiagnosticSessionCache.handoffSelfCheckSummary = result
                transferState = "接力自检完成；复制/发送报告时会自动附带完整结果"
                refreshLogs()
            } finally {
                handoffCheckBusy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF0D131A)).padding(horizontal = 28.dp, vertical = 20.dp).focusGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("设备诊断中心", color = Color(0xFFF3F6FA), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                Text("按需采集 · 分类记录 · 遥控器焦点清晰高亮", color = Color(0xFF9EACBA), fontSize = 14.sp)
            }
            Text(
                if (enabledCategories.isEmpty()) "DEBUG 全部关闭" else "已开启 ${enabledCategories.size}/4 类",
                color = if (enabledCategories.isEmpty()) Color(0xFF91A0AE) else Color(0xFF65D6A5),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Row(
            Modifier.fillMaxWidth().weight(1f).focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.weight(1.08f).fillMaxHeight().verticalScroll(rememberScrollState()).focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("DEBUG 采集管理", color = Color(0xFFF3F6FA), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth().focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DebugVerbosity.values().forEach { mode ->
                        DiagnosticFilterButton(
                            label = mode.title,
                            selected = verbosity == mode,
                            onClick = {
                                DebugCenter.setVerbosity(mode)
                                verbosity = mode
                            },
                        )
                    }
                }
                Text(verbosity.summary, color = Color(0xFF9EACBA), fontSize = 11.sp)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DebugPreset.values().forEach { preset ->
                        DiagnosticActionButton(
                            label = preset.title,
                            onClick = {
                                DebugCenter.applyPreset(preset)
                                syncFlagsFromCenter()
                                refreshLogs()
                                transferState = "已应用预设：${preset.title}（${preset.verbosity.title}）"
                            },
                            modifier = Modifier.widthIn(min = 78.dp),
                            height = 36.dp,
                            fontSize = 11.sp,
                        )
                    }
                }
                DebugCategoryCard(
                    category = DebugCategory.APP_DATA,
                    checked = appDataEnabled,
                    description = "启动、SDK、API、封面与片库数据 · ${categoryCounts[DebugCategory.APP_DATA] ?: 0} 条",
                    focusRequester = firstCategoryFocusRequester,
                    onCheckedChange = {
                        DebugCenter.setEnabled(DebugCategory.APP_DATA, it)
                        appDataEnabled = it
                        if (!appDataEnabled && !playbackEnabled) SdkDiagnostics.clear()
                        refreshLogs()
                    },
                )
                DebugCategoryCard(
                    category = DebugCategory.PLAYBACK,
                    checked = playbackEnabled,
                    description = "播放状态、MediaCodec 解码/色彩、缓冲、CENC 与切集 · ${categoryCounts[DebugCategory.PLAYBACK] ?: 0} 条",
                    onCheckedChange = {
                        DebugCenter.setEnabled(DebugCategory.PLAYBACK, it)
                        playbackEnabled = it
                        PlaybackDiagnostics.setDebugEnabled(it)
                        if (!appDataEnabled && !playbackEnabled) SdkDiagnostics.clear()
                        refreshLogs()
                    },
                )
                DebugCategoryCard(
                    category = DebugCategory.HANDOFF,
                    checked = handoffEnabled,
                    description = "NSD 发现/广播、TCP 探测、入站/出站接力与诊断发送 · ${categoryCounts[DebugCategory.HANDOFF] ?: 0} 条",
                    onCheckedChange = {
                        DebugCenter.setEnabled(DebugCategory.HANDOFF, it)
                        handoffEnabled = it
                        refreshLogs()
                    },
                )
                DebugCategoryCard(
                    category = DebugCategory.UPDATE_INSTALL,
                    checked = updateInstallEnabled,
                    description = "更新检查、下载、校验、权限、安装器、离开与返回 · ${categoryCounts[DebugCategory.UPDATE_INSTALL] ?: 0} 条",
                    onCheckedChange = {
                        DebugCenter.setEnabled(DebugCategory.UPDATE_INSTALL, it)
                        updateInstallEnabled = it
                        refreshLogs()
                    },
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151F2A)),
                    border = BorderStroke(1.dp, Color(0xFF398767)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("接力与局域网自检", color = Color(0xFFF3F6FA), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (handoffSelfCheckSummary.isBlank()) "扫描局域网手机/电视接力服务，并探测 TCP 端口连通性（不触发播放）"
                                else handoffSelfCheckSummary.lineSequence().take(2).joinToString(" · "),
                                color = Color(0xFF9EACBA), fontSize = 11.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("结果自动附带到诊断报告，无需开启全部开关", color = Color(0xFFD6E0EA), fontSize = 10.sp)
                        }
                        DiagnosticActionButton(
                            label = when {
                                handoffCheckBusy -> "检测中…"
                                handoffSelfCheckSummary.isBlank() -> "立即自检"
                                else -> "重新自检"
                            },
                            enabled = !handoffCheckBusy,
                            onClick = ::runHandoffSelfCheck,
                            modifier = Modifier.widthIn(min = 96.dp), height = 40.dp,
                            primary = true, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151F2A)),
                    border = BorderStroke(1.dp, Color(0xFF397A9A)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("芯片解码能力扫描", color = Color(0xFFF3F6FA), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (codecCapabilitySummary.isBlank()) "读取 Android 注册的视频硬件/软件解码器、编码类型、Profile/Level、尺寸和色彩格式"
                                else codecCapabilitySummary.lineSequence().take(2).joinToString(" · "),
                                color = Color(0xFF9EACBA), fontSize = 11.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("系统声明能力清单，不等同于特定视频实际播放成功", color = Color(0xFFD6E0EA), fontSize = 10.sp)
                        }
                        DiagnosticActionButton(
                            label = if (codecCapabilitySummary.isBlank()) "开始扫描" else "重新扫描",
                            onClick = ::runCodecCapabilityScan,
                            modifier = Modifier.widthIn(min = 96.dp), height = 40.dp,
                            primary = true, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151F2A)),
                    border = BorderStroke(1.dp, Color(0xFF263646)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("更新安装专项检测", color = Color(0xFFF3F6FA), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "手动读取本应用安装授权、系统安装器和可见限制",
                                color = Color(0xFF9EACBA), fontSize = 11.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (installCheckSummary.isBlank()) "按需检测，不自动启动安装"
                                else installCheckSummary.replace('\n', ' '),
                                color = Color(0xFFD6E0EA), fontSize = 10.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.focusGroup()) {
                            DiagnosticActionButton(label = "立即检测", onClick = ::runInstallCheck,
                                modifier = Modifier.widthIn(min = 88.dp), height = 36.dp, primary = true,
                                fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            DiagnosticActionButton(label = "授权设置", onClick = { openUnknownSourcesSettings(context) },
                                modifier = Modifier.widthIn(min = 88.dp), height = 36.dp,
                                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O, fontSize = 12.sp)
                        }
                    }
                }
            }

            Column(Modifier.weight(1.5f).fillMaxHeight().focusGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("统一 DEBUG 日志", color = Color(0xFFF3F6FA), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${logLines.size} 条 · ${String.format(Locale.US, "%.1f", storageBytes / 1024.0)} KiB",
                        color = Color(0xFF9EACBA), fontSize = 13.sp,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    DiagnosticFilterButton(label = "全部", selected = selectedFilter == null,
                        onClick = { selectedFilter = null })
                    DebugCategory.values().forEach { category ->
                        DiagnosticFilterButton(label = category.title, selected = selectedFilter == category,
                            onClick = { selectedFilter = if (selectedFilter == category) null else category })
                    }
                    DiagnosticActionButton(label = "刷新", onClick = ::refreshLogs,
                        modifier = Modifier.widthIn(min = 68.dp), height = 40.dp, fontSize = 13.sp)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    color = Color(0xFF090F15),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(if (logPanelFocused) 3.dp else 1.dp,
                        if (logPanelFocused) DiagnosticFocusBorder else Color(0xFF263646)),
                ) {
                    if (displayedLogs.isEmpty()) {
                        Box(
                            Modifier.fillMaxSize()
                                .onFocusChanged { logPanelFocused = it.isFocused }
                                .focusable()
                                .padding(18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (logLines.isEmpty()) "暂无 DEBUG 事件\n开启对应分类后，事件会在这里按时间汇总。"
                                else "当前筛选分类没有日志。",
                                color = Color(0xFF8291A0), fontSize = 15.sp, lineHeight = 22.sp,
                            )
                        }
                    } else {
                        LazyColumn(
                            state = logListState,
                            modifier = Modifier.fillMaxSize()
                                .onFocusChanged { logPanelFocused = it.isFocused }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) false
                                    else when (event.key) {
                                        Key.DirectionUp -> {
                                            if (!logListState.canScrollBackward) false
                                            else {
                                                scope.launch { logListState.animateScrollBy(-240f) }
                                                true
                                            }
                                        }
                                        Key.DirectionDown -> {
                                            if (!logListState.canScrollForward) false
                                            else {
                                                scope.launch { logListState.animateScrollBy(240f) }
                                                true
                                            }
                                        }
                                        else -> false
                                    }
                                }
                                .focusable(),
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            itemsIndexed(displayedLogs, key = { index, _ -> index }) { _, line ->
                                Text(
                                    line,
                                    color = Color(0xFFD2DCE6),
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
                Text(
                    "日志框可用遥控器上下键滚动；当前焦点以金色高亮标出。复制/发送只包含当前开启的分类。",
                    color = Color(0xFF9EACBA), fontSize = 12.sp,
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DiagnosticActionButton(label = "清空全部日志", onClick = { clearConfirmOpen = true },
                modifier = Modifier.widthIn(min = 112.dp))
            DiagnosticActionButton(label = "更换匿名设备", onClick = { resetConfirmOpen = true },
                modifier = Modifier.widthIn(min = 112.dp))
            Spacer(Modifier.weight(1f))
            Text(transferState, modifier = Modifier.weight(1.4f), color = Color(0xFF9EACBA),
                fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            DiagnosticActionButton(label = "复制报告", onClick = ::copyReport,
                modifier = Modifier.widthIn(min = 96.dp))
            DiagnosticActionButton(label = "发送到开心果手机", onClick = ::sendReport,
                modifier = Modifier.widthIn(min = 148.dp), enabled = !sendingReport,
                primary = true, fontWeight = FontWeight.Bold)
            DiagnosticActionButton(label = "返回", onClick = onBack, modifier = Modifier.widthIn(min = 72.dp))
        }
    }

    if (clearConfirmOpen) {
        AlertDialog(
            onDismissRequest = { clearConfirmOpen = false },
            title = { Text("清空全部 DEBUG 日志？") },
            text = { Text("只删除三类 DEBUG 日志文件，不修改开关状态、收藏、历史、播放进度、匿名身份或其他应用数据。清理后会为当前开启的分类建立新的诊断会话。") },
            confirmButton = {
                DiagnosticActionButton(label = "确认清空", onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { DebugCenter.clearAll() }
                        SdkDiagnostics.clear()
                        PlaybackDiagnostics.resetMedia()
                        DebugCenter.startNewSession()
                        clearConfirmOpen = false
                        refreshLogs()
                        transferState = "日志已清空，新的诊断会话已开始"
                    }
                }, modifier = Modifier.widthIn(min = 92.dp), height = 44.dp, primary = true)
            },
            dismissButton = {
                DiagnosticActionButton(label = "取消", onClick = { clearConfirmOpen = false },
                    modifier = Modifier.widthIn(min = 84.dp), height = 44.dp)
            },
        )
    }

    if (resetConfirmOpen) {
        AlertDialog(
            onDismissRequest = { if (!resetInProgress) resetConfirmOpen = false },
            title = { Text("更换匿名设备") },
            text = {
                Text("将更换本电视的匿名身份。不会删除收藏、观看历史、播放进度、缓存或设置。注册失败时 SDK 会尝试恢复旧身份。")
            },
            confirmButton = {
                DiagnosticActionButton(
                    label = if (resetInProgress) "正在更换…" else "确认更换",
                    enabled = !resetInProgress,
                    onClick = {
                        if (!resetInProgress) {
                            val targetModel = model
                            val appCtx = context.applicationContext
                            resetInProgress = true
                            (targetModel?.scope ?: scope).launch {
                                try {
                                    DebugCenter.record(DebugCategory.APP_DATA, "手动更换匿名设备：开始")
                            val result = try {
                                Result.success(targetModel?.catalog?.resetDevice() ?: error("SDK 尚未初始化"))
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (error: Exception) {
                                Result.failure(error)
                            }
                            if (result.isSuccess) targetModel?.player?.invalidateAfterDeviceReset()
                            if (DebugCenter.isEnabled(DebugCategory.APP_DATA)) SdkDiagnostics.recordManualReset(result.isSuccess)
                            resetStatus = result.fold(
                                { "更换成功 · ${java.time.Instant.now()}" },
                                { "更换失败 · ${it.message ?: it.javaClass.simpleName}" },
                            )
                            DebugCenter.record(DebugCategory.APP_DATA, "手动更换匿名设备：$resetStatus")
                            val toastMessage = if (result.isSuccess) {
                                "匿名设备更换成功"
                            } else {
                                val reason = result.exceptionOrNull()?.message
                                if (reason.isNullOrBlank()) "更换失败：未知错误" else "更换失败：$reason"
                            }
                            Toast.makeText(appCtx, toastMessage, Toast.LENGTH_LONG).show()
                                } finally {
                                    resetInProgress = false
                                    resetConfirmOpen = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.widthIn(min = 92.dp),
                    height = 44.dp,
                    primary = true,
                )
            },
            dismissButton = {
                DiagnosticActionButton(label = "取消", enabled = !resetInProgress,
                    onClick = { resetConfirmOpen = false }, modifier = Modifier.widthIn(min = 84.dp), height = 44.dp)
            },
        )
    }
}

@Composable
private fun DebugCategoryCard(category: DebugCategory, checked: Boolean, description: String,
    focusRequester: FocusRequester? = null, onCheckedChange: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Card(
        modifier = Modifier.fillMaxWidth()
            .then(focusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
            .onFocusChanged { focused = it.isFocused }
            .zIndex(if (focused) 1f else 0f)
            .graphicsLayer { val scale = if (focused) 1.025f else 1f; scaleX = scale; scaleY = scale }
            .shadow(if (focused) 6.dp else 0.dp, shape)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        colors = CardDefaults.cardColors(containerColor = if (focused) DiagnosticFocus else Color(0xFF151F2A)),
        border = BorderStroke(if (focused) 3.dp else 1.dp, when {
            focused -> DiagnosticFocusBorder
            checked -> Color(0xFF398767)
            else -> Color(0xFF263646)
        }),
        shape = shape,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(category.title, color = if (focused) Color(0xFF17202A) else Color(0xFFF3F6FA),
                    fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(description, color = if (focused) Color(0xFF26313B) else Color(0xFF9EACBA),
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.size(width = 54.dp, height = 30.dp)
                    .background(when {
                        focused && checked -> Color(0xFF27674E)
                        checked -> Color(0xFF65D6A5)
                        else -> Color(0xFF465361)
                    }, CircleShape).padding(3.dp),
                    contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
                    Box(Modifier.size(22.dp).background(if (focused) Color(0xFF17202A) else Color(0xFFF3F6FA), CircleShape))
                }
                Text(if (checked) "已开启" else "已关闭", color = when {
                    focused -> Color(0xFF17202A)
                    checked -> Color(0xFF65D6A5)
                    else -> Color(0xFF9EACBA)
                }, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DiagnosticFilterButton(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Surface(
        modifier = Modifier.height(40.dp).onFocusChanged { focused = it.isFocused }
            .zIndex(if (focused) 1f else 0f)
            .graphicsLayer { val scale = if (focused) 1.045f else 1f; scaleX = scale; scaleY = scale }
            .shadow(if (focused) 5.dp else 0.dp, shape).clickable(onClick = onClick).focusable(),
        shape = shape,
        color = when { focused -> DiagnosticFocus; selected -> Color(0xFF2B5E49); else -> Color(0xFF1A2632) },
        contentColor = when { focused -> Color(0xFF17202A); selected -> Color(0xFFE4FFF3); else -> Color(0xFFD6E0EA) },
        border = BorderStroke(if (focused) 3.dp else 1.dp, when {
            focused -> DiagnosticFocusBorder
            selected -> Color(0xFF65D6A5)
            else -> Color(0xFF344454)
        }),
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(if (selected) "✓ $label" else label,
                color = if (focused) Color(0xFF17202A) else if (selected) Color(0xFFE4FFF3) else Color(0xFFD6E0EA),
                fontSize = 12.sp, fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun DiagnosticActionButton(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    primary: Boolean = false, height: Dp = 48.dp, fontSize: TextUnit = 14.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)
    Surface(
        modifier = modifier.height(height).onFocusChanged { focused = it.isFocused }
            .zIndex(if (focused) 1f else 0f)
            .graphicsLayer { val scale = if (focused) 1.035f else 1f; scaleX = scale; scaleY = scale }
            .shadow(if (focused) 5.dp else 0.dp, shape)
            .clickable(enabled = enabled, onClick = onClick).focusable(enabled = enabled),
        shape = shape,
        color = when { !enabled -> Color(0xFF303B45); focused -> DiagnosticFocus; primary -> Color(0xFFDBA84C); else -> Color(0xFF1A2632) },
        contentColor = if (focused || primary) Color(0xFF17202A) else Color(0xFFEAF1F7),
        border = BorderStroke(if (focused) 3.dp else 1.dp, when {
            focused -> DiagnosticFocusBorder
            primary -> Color(0xFFDBA84C)
            else -> Color(0xFF465361)
        }),
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, color = when {
                !enabled -> Color(0xFF9EACBA)
                focused || primary -> Color(0xFF17202A)
                else -> Color(0xFFEAF1F7)
            }, fontSize = fontSize, fontWeight = if (focused) FontWeight.Bold else fontWeight,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun buildDeviceSnapshot(
    context: Context,
    model: AppModel?,
    covers: CoverStore?,
    handoffServer: TvHandoffServer?,
    installCheckSummary: String,
    resetStatus: String,
    categories: Set<DebugCategory>,
): String {
    val configuration = context.resources.configuration
    val metrics = context.resources.displayMetrics
    val view = (context as? Activity)?.window?.decorView
    val viewWidth = view?.width ?: 0
    val viewHeight = view?.height ?: 0
    val windowPx = if (viewWidth > 0 && viewHeight > 0) "${viewWidth}x${viewHeight}"
        else "${metrics.widthPixels}x${metrics.heightPixels}"
    val dp = "${configuration.screenWidthDp}x${configuration.screenHeightDp}"
    val lastInboundAt = TvHandoffServer.lastHandoffPhoneAt(context)?.let {
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(java.util.Date(it))
    } ?: "无记录"
    val lastOutbound = TvHandoffResultRecord.load(context)?.diagnosticSummary() ?: "无记录"
    val lastInbound = TvHandoffResultRecord.loadInbound(context)?.diagnosticSummary() ?: "无记录"
    return buildString {
        appendLine("红果 TV Next v${BuildConfig.VERSION_NAME}")
        appendLine("ApplicationId: ${BuildConfig.APPLICATION_ID}")
        appendLine("设备: ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("Android: ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
        appendLine("Build: ${Build.DISPLAY}")
        appendLine("当前应用窗口: ${windowPx}px / ${dp}dp")
        appendLine("显示密度: density=${String.format(Locale.US, "%.2f", metrics.density)}, densityDpi=${metrics.densityDpi}")
        appendLine("当前网络: ${networkDiagnosticSummary(context)}")
        appendLine("接力服务状态: ${handoffServer?.diagnosticSummary() ?: "不可用"}")
        appendLine("最近入站接力手机: ${TvHandoffServer.lastHandoffPhoneHost(context) ?: "无记录"} · $lastInboundAt")
        appendLine("最近入站接力记录: $lastInbound")
        appendLine("最近出站接力记录: $lastOutbound")
        if (DebugCategory.APP_DATA in categories) {
            appendLine("SDK 启动状态: ${if (model == null) "失败或未就绪" else "已初始化"}")
            appendLine("匿名身份手动操作: $resetStatus")
            appendLine("封面诊断: ${covers?.diagnosticSummary() ?: "封面服务不可用"}")
        }
        if (DebugCategory.PLAYBACK in categories) {
            appendLine("播放状态: ${model?.player?.state ?: "不可用"}")
            appendLine("播放运行快照: ${runCatching { PlaybackDiagnostics.compactSnapshotSummary() }.getOrNull() ?: "不可用"}")
            model?.let { appModel ->
                val lab = appModel.playbackLab.config.normalized()
                val stats = runCatching { appModel.playbackLabStats() }.getOrNull()
                appendLine(
                    "播放实验室配置: profile=${lab.profileId}, transition=${lab.transitionModeId}(lead=${lab.effectiveQueueLeadSeconds()}s), " +
                        "prewarm=${lab.prewarmEnabled}(depth=${lab.resourceDepth}), prefetch=${lab.mediaPrefetchEnabled}(${lab.prefetchTimingId}), " +
                        "ram=${lab.ramModeId}(target=${lab.ramTargetLimitMiB}MiB)",
                )
                appendLine("预热与队列状态: prewarm=${appModel.player.prewarmStatus} | queue=${appModel.player.queueStatus}")
                if (stats != null) {
                    appendLine(
                        "RAM 缓存统计: cached=${stats.memoryCachedBytes / 1024}KiB, allocated=${stats.memoryAllocatedBytes / 1024}KiB, " +
                            "budget=${stats.memoryEffectiveBudgetBytes / 1024}KiB, hit=${stats.memoryHitBytes / 1024}KiB, " +
                            "prefetched=${stats.prefetchedBytes / 1024}KiB, network=${stats.networkBytes / 1024}KiB",
                    )
                }
            }
        }
        if (DebugCategory.UPDATE_INSTALL in categories) {
            appendLine("安装环境最近检测: ${installCheckSummary.ifBlank { "尚未执行更新安装专项检测" }}")
        }
        appendLine("系统安装器诊断只反映应用可见的 PackageManager 查询结果，不代表能够读取厂商文件管理器内部日志。")
    }
}

private fun inspectInstallEnvironment(context: Context): String {
    val packageManager = context.packageManager
    val packageInfo = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
    }.getOrNull()
    val declaresPermission = packageInfo?.requestedPermissions
        ?.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES) == true
    val unknownSources = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching { packageManager.canRequestPackageInstalls().toString() }
            .getOrElse { "读取失败：${it.javaClass.simpleName}: ${it.message}" }
    } else "Android 8.0 以下不适用逐应用未知来源授权"
    val settingsIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
    } else null
    val settingsHandler = settingsIntent?.let {
        packageManager.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    } ?: "当前系统未提供可解析的逐应用授权页面"
    val installProbe = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
        setDataAndType(
            Uri.parse("content://${context.packageName}.diagnostic-probe/placeholder.apk"),
            "application/vnd.android.package-archive",
        )
    }
    val installerHandler = packageManager.resolveActivity(installProbe, PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName ?: "未发现可解析 APK 安装请求的 Activity"
    val restrictions = runCatching {
        val userManager = context.getSystemService(Context.USER_SERVICE) as UserManager
        listOf("no_install_apps", "no_install_unknown_sources", "no_install_unknown_sources_globally")
            .filter { userManager.hasUserRestriction(it) }
            .ifEmpty { listOf("未检测到常见安装限制标记") }
            .joinToString()
    }.getOrElse { "读取失败：${it.javaClass.simpleName}" }
    return buildString {
        appendLine("REQUEST_INSTALL_PACKAGES 已声明：$declaresPermission")
        appendLine("本应用允许请求安装未知来源：$unknownSources")
        appendLine("未知来源授权设置处理程序：$settingsHandler")
        appendLine("APK 安装请求处理程序：$installerHandler")
        appendLine("UserManager 限制：$restrictions")
        append("注意：以上结果不能证明或排除 TCL/Huawei 厂商系统额外限制。")
    }
}


private fun networkDiagnosticSummary(context: Context): String = runCatching {
    val manager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        ?: return@runCatching "connectivity_manager=unavailable"
    val network = manager.activeNetwork ?: return@runCatching "active_network=none"
    val capabilities = manager.getNetworkCapabilities(network)
    val links = manager.getLinkProperties(network)
    val transports = buildList {
        if (capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true) add("wifi")
        if (capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ethernet")
        if (capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true) add("vpn")
        if (capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("cellular")
    }.ifEmpty { listOf("unknown") }
    val dns = links?.dnsServers.orEmpty().mapNotNull { it.hostAddress?.substringBefore('%') }
        .distinct().joinToString(",").ifBlank { "none" }
    val addrs = links?.linkAddresses.orEmpty().mapNotNull { addr ->
        val host = addr.address?.hostAddress?.substringBefore('%') ?: return@mapNotNull null
        "$host/${addr.prefixLength}"
    }.distinct().joinToString(",").ifBlank { "none" }
    val proxy = links?.httpProxy?.let { p ->
        val host = p.host
        if (!host.isNullOrBlank()) "$host:${p.port}"
        else p.pacFileUrl?.takeIf { it != Uri.EMPTY }?.toString()
    } ?: "none"
    "transports=${transports.joinToString("+")}, internet=${capabilities?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)}, " +
        "validated=${capabilities?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)}, " +
        "interface=${links?.interfaceName ?: "none"}, addrs=$addrs, dns=$dns, proxy=$proxy"
}.getOrElse { "network_snapshot_failed=${it.javaClass.name}" }


private fun openUnknownSourcesSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(intent) }
        .onFailure {
            Toast.makeText(context, "无法打开安装授权设置：${it.message ?: it.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
}

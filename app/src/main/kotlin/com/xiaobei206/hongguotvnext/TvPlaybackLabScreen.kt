package com.xiaobei206.hongguotvnext

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import androidx.compose.ui.text.style.TextOverflow
import com.xiaobei206.hongguotvnext.model.AppModel
import com.xiaobei206.hongguotvnext.model.PlaybackLabConfig
import com.xiaobei206.hongguotvnext.model.PlaybackLabPreset
import com.xiaobei206.hongguotvnext.model.EpisodeTransitionMode
import com.xiaobei206.hongguotvnext.model.RamCacheMode
import kotlinx.coroutines.delay

private val LabBackground = Color(0xFF0D131A)
private val LabPanel = Color(0xFF18212B)
private val LabRaised = Color(0xFF24313D)
private val LabAccent = Color(0xFFF0B65A)
private val LabText = Color(0xFFF4F1E9)
private val LabMuted = Color(0xFFA7B0BA)

/** TV-first playback lab with a stable D-pad layout and real cache counters. */
@Composable
internal fun TvPlaybackLabScreen(model: AppModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var draft by remember(model.playbackLab.config) { mutableStateOf(model.playbackLab.config) }
    var stats by remember { mutableStateOf(model.playbackLabStats()) }
    val firstPresetFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstPresetFocus.requestFocus() } }
    LaunchedEffect(model) {
        while (true) {
            stats = model.playbackLabStats()
            delay(750L)
        }
    }
    val dirty = draft != model.playbackLab.config

    Column(
        Modifier.fillMaxSize().background(LabBackground).verticalScroll(rememberScrollState()).padding(horizontal = 34.dp, vertical = 26.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("播放实验室", color = LabText, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                Text("RAM 优先 · 视频正文不写闪存 · 遥控器方向键调整、OK 确认", color = LabMuted, fontSize = 17.sp)
            }
            LabActionCard("返回设置", "不丢弃已应用配置", onBack, Modifier.width(210.dp))
        }
        LabSectionTitle("一键播放方案", "先选方案，再按需要微调下方参数")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaybackLabPreset.oneTap.forEachIndexed { index, preset ->
                LabChoiceCard(preset.title, preset.summary, draft.profileId == preset.id,
                    Modifier.weight(1f).then(if (index == 0) Modifier.focusRequester(firstPresetFocus) else Modifier)) {
                    draft = PlaybackLabConfig.forPreset(preset)
                }
            }
        }
        LabSectionTitle("切集模式", "方案 A 使用单 ExoPlayer 原生队列；方案 B 在电视端保留入口但强制禁用")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EpisodeTransitionMode.displayOrder.forEach { mode ->
                val lockedOnTv = !mode.availableOnTv
                LabChoiceCard(
                    title = mode.title,
                    description = mode.summary,
                    selected = !lockedOnTv && draft.transitionMode == mode,
                    locked = lockedOnTv,
                    modifier = Modifier.weight(1f),
                ) {
                    if (lockedOnTv) {
                        Toast.makeText(context, "电视芯片大多只有单路硬解，方案 B 容易抢解码器黑屏；TV 端暂未开放 😏", Toast.LENGTH_SHORT).show()
                    } else {
                        draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, transitionModeId = mode.id)
                    }
                }
            }
        }
        if (draft.prewarmEnabled && draft.transitionMode == EpisodeTransitionMode.QUEUE) {
            LabSectionTitle("方案 A 提前量", "距片尾剩余的实际播放时间；倍速播放时自动换算")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 20, 30).forEach { seconds ->
                    LabChoiceCard(
                        "$seconds 秒",
                        if (draft.queueLeadSeconds == seconds) "当前提前量" else "片尾前 $seconds 秒入队",
                        draft.queueLeadSeconds == seconds,
                        Modifier.weight(1f),
                        compact = true,
                    ) { draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, queueLeadSeconds = seconds) }
                }
            }
        }
        LabSectionTitle("后台预热", "默认开启；关闭后停止后台准备后续集资源和视频正文，当前集播放不受影响")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabChoiceCard(
                if (draft.prewarmEnabled) "后台预热已开启" else "后台预热已关闭",
                if (draft.prewarmEnabled) "点击关闭，停止后台准备后续集" else "点击开启，恢复后续集资源准备与 RAM 预取",
                draft.prewarmEnabled,
                Modifier.weight(1f),
            ) {
                draft = draft.copy(
                    profileId = PlaybackLabPreset.CUSTOM.id,
                    prewarmEnabled = !draft.prewarmEnabled,
                )
            }
        }
        if (draft.prewarmEnabled) {
        LabSectionTitle("预热策略", "开启后解析后续集播放链接、文件大小和 CENC 布局，再按 RAM 预算预取正文")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabChoiceCard("立即预缓存正文", "资源准备完成后，按 RAM 预算开始缓存后续集正文",
                draft.prefetchTimingId == "immediate" && draft.mediaPrefetchEnabled, Modifier.weight(1f)) {
                draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, mediaPrefetchEnabled = true, prefetchTimingId = "immediate")
            }
            LabChoiceCard("结束前补齐", "预计剩余指定的实际播放时间时，再启动正文预取",
                draft.prefetchTimingId == "near_end" && draft.mediaPrefetchEnabled, Modifier.weight(1f)) {
                draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, mediaPrefetchEnabled = true, prefetchTimingId = "near_end")
            }
            LabChoiceCard("仅预热资源", "只准备链接、文件大小和 CENC 布局，不预取正文",
                !draft.mediaPrefetchEnabled, Modifier.weight(1f)) {
                draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, mediaPrefetchEnabled = false)
            }
        }
        LabSectionTitle("预缓存深度", "优先下一集；只有它准备完成后才继续填充更远的集数")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(1, 2, 3).forEach { count ->
                LabChoiceCard("$count 集", when (count) {
                    1 -> "只准备紧接着播放的一集"
                    2 -> "推荐：下一集和下下集"
                    else -> "更积极；受 RAM 预算与系统压力约束"
                }, draft.resourceDepth == count, Modifier.weight(1f)) {
                    draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, resourceDepth = count)
                }
            }
        }
        }
        LabSectionTitle("RAM 缓存管理", "自动模式按应用堆与系统可用 RAM 动态收缩；手动上限不会在启动时一次性分配")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(RamCacheMode.AUTO, RamCacheMode.MANUAL, RamCacheMode.OFF).forEach { mode ->
                LabChoiceCard(mode.title, mode.summary, draft.ramModeId == mode.id, Modifier.weight(1f)) {
                    draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, ramModeId = mode.id)
                }
            }
        }
        if (draft.ramModeId == RamCacheMode.MANUAL.id) {
            LabSectionTitle("手动 RAM 上限", "运行时仍服从堆上限、系统压力与当前播放负载")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(16, 32, 64, 128, 256, 512).forEach { mib ->
                    LabChoiceCard("$mib MiB", if (draft.ramLimitMiB == mib) "当前选择" else "设为缓存池上限",
                        draft.ramLimitMiB == mib, Modifier.weight(1f), compact = true) {
                        draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, ramLimitMiB = mib)
                    }
                }
            }
        } else if (draft.ramModeId == RamCacheMode.AUTO.id) {
            Text("自动目标上限：${draft.autoRamLimitMiB} MiB（方案目标，不是预分配量）；真实有效预算在运行时动态计算。",
                color = LabMuted, fontSize = 15.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(64, 128, 256, 384, 512).forEach { mib ->
                    LabChoiceCard("$mib MiB", if (draft.autoRamLimitMiB == mib) "当前自动上限" else "设为自动上限",
                        draft.autoRamLimitMiB == mib, Modifier.weight(1f), compact = true) {
                        draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, autoRamLimitMiB = mib)
                    }
                }
            }
        }
        if (draft.prewarmEnabled && draft.prefetchTimingId == "near_end" && draft.mediaPrefetchEnabled) {
            LabSectionTitle("结束前预取时机", "默认提前 10 秒实际时间；2 倍速对应媒体时间剩余 20 秒，3 倍速对应 30 秒")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(5, 10, 15, 20).forEach { seconds ->
                    LabChoiceCard("提前 $seconds 秒", "按当前倍速动态换算", draft.leadSeconds == seconds,
                        Modifier.weight(1f), compact = true) {
                        draft = draft.copy(profileId = PlaybackLabPreset.CUSTOM.id, leadSeconds = seconds)
                    }
                }
            }
        }
        LabSectionTitle("实时预热状态", "以下数值来自真实 RAM 缓存，而不是静态配置目标")
        Surface(Modifier.fillMaxWidth(), color = LabPanel, shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, LabRaised)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(model.player.prewarmStatus, color = LabAccent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("切集队列：${model.player.queueStatus}", color = LabText, fontSize = 16.sp)
                Text(if (model.player.prewarmEpisodes.isEmpty()) "已准备集数：暂无"
                    else "已准备集数：" + model.player.prewarmEpisodes.joinToString("、") { "第 $it 集" },
                    color = LabText, fontSize = 17.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LabMetric("RAM 有效数据", formatLabBytes(stats.memoryCachedBytes), Modifier.weight(1f))
                    LabMetric("实际分配", formatLabBytes(stats.memoryAllocatedBytes), Modifier.weight(1f))
                    LabMetric("当前有效预算", formatLabBytes(stats.memoryEffectiveBudgetBytes), Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    LabMetric("RAM 命中", formatLabBytes(stats.memoryHitBytes), Modifier.weight(1f))
                    LabMetric("正文预取累计", formatLabBytes(stats.prefetchedBytes), Modifier.weight(1f))
                    LabMetric("网络读取累计", formatLabBytes(stats.networkBytes), Modifier.weight(1f))
                }
                Text("视频正文闪存缓存：关闭；此实现只缓存到 RAM。", color = LabMuted, fontSize = 15.sp)
                Text("设备：Android API ${android.os.Build.VERSION.SDK_INT} · 应用最大堆 ${formatLabBytes(Runtime.getRuntime().maxMemory())}",
                    color = LabMuted, fontSize = 14.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabActionCard("应用参数", if (dirty) "保存并立即应用到预热调度器" else "当前配置已应用", {
                model.updatePlaybackLabConfig(draft)
                draft = model.playbackLab.config
            }, Modifier.weight(1f), prominent = true)
            LabActionCard("恢复默认", "恢复均衡流畅与 RAM 自动管理", {
                val defaults = PlaybackLabConfig.forPreset(PlaybackLabPreset.BALANCED)
                model.updatePlaybackLabConfig(defaults)
                draft = model.playbackLab.config
            }, Modifier.weight(1f))
            LabActionCard("返回设置", "不影响当前播放", onBack, Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun LabSectionTitle(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = LabAccent, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Text(description, color = LabMuted, fontSize = 15.sp)
    }
}

@Composable
private fun LabChoiceCard(
    title: String,
    description: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    locked: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val highlighted = !locked && (focused || selected)
    val cardColor = when {
        locked && focused -> Color(0xFF303039)
        locked -> Color(0xFF131A22)
        highlighted -> LabAccent
        else -> LabPanel
    }
    val titleColor = if (locked) LabMuted else if (highlighted) Color(0xFF18212B) else LabText
    val descriptionColor = if (locked) Color(0xFF7D8792) else if (highlighted) Color(0xFF26313B) else LabMuted
    Box(
        modifier = modifier.height(if (compact) 64.dp else 94.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = if (focused && !locked || highlighted) 1.025f else 1f
                scaleY = if (focused && !locked || highlighted) 1.025f else 1f
            }.shadow(if (focused || highlighted) 5.dp else 0.dp, RoundedCornerShape(12.dp))
                .clip(RoundedCornerShape(12.dp)),
            color = cardColor,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(if (focused) 3.dp else 1.dp,
                when {
                    locked && focused -> Color(0xFF8B8A86)
                    focused || highlighted -> Color(0xFFFFF3DD)
                    else -> LabRaised
                }),
        ) {}
        Row(
            Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = if (compact) 7.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = titleColor, fontSize = if (focused) 19.sp else if (compact) 16.sp else 18.sp, fontWeight = FontWeight.ExtraBold)
                if (!compact) Text(description, color = descriptionColor, fontSize = if (focused) 14.sp else 13.sp,
                    lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            when {
                locked -> Text("未开放", color = if (focused) LabText else LabMuted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                selected -> Text("✓", color = Color(0xFF18212B), fontSize = 23.sp, fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun LabActionCard(title: String, description: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, prominent: Boolean = false) {
    LabChoiceCard(title, description, selected = prominent, modifier = modifier, onClick = onClick)
}

@Composable
private fun LabMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = LabMuted, fontSize = 14.sp)
        Text(value, color = LabText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
    }
}

private fun formatLabBytes(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L)
    return when {
        value >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f GiB", value / (1024.0 * 1024.0 * 1024.0))
        value >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MiB", value / (1024.0 * 1024.0))
        value >= 1024L -> String.format(java.util.Locale.US, "%.0f KiB", value / 1024.0)
        else -> "$value B"
    }
}

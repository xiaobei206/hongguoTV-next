package com.xiaobei206.hongguotvnext.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

enum class PlaybackLabPreset(
    val id: String,
    val title: String,
    val summary: String,
    val defaultAutoRamLimitMiB: Int,
    val defaultTimingId: String,
    val defaultTransitionModeId: String,
) {
    COMPATIBILITY("compatibility", "兼容省心", "适合老电视：立即准备两集资源，正文在预计结束前 10 秒才预取。", 128, "near_end", "classic"),
    BALANCED("balanced", "均衡流畅", "推荐日常使用：立即准备两集资源，RAM 允许时开始预取正文。", 256, "immediate", "queue"),
    FLAGSHIP("flagship", "旗舰内存加速", "更积极利用安全的 RAM 余量，优先缓存下一集，不写视频闪存。", 512, "immediate", "queue"),
    CUSTOM("custom", "自定义", "手动调整播放实验室参数。", 256, "immediate", "queue");

    companion object {
        val oneTap: List<PlaybackLabPreset> = listOf(COMPATIBILITY, BALANCED, FLAGSHIP)
        fun fromId(id: String): PlaybackLabPreset = values().firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class RamCacheMode(val id: String, val title: String, val summary: String) {
    AUTO("auto", "自动", "根据当前堆内存和内存压力动态调整，尽可能利用方案允许的 RAM 余量。"),
    MANUAL("manual", "手动上限", "设置缓存池容量上限；运行时仍服从系统和应用堆内存保护。"),
    OFF("off", "关闭正文预缓存", "仍预热播放资源，但不主动预取视频正文。");

    companion object {
        fun fromId(id: String): RamCacheMode = values().firstOrNull { it.id == id } ?: AUTO
    }
}

enum class EpisodeTransitionMode(
    val id: String,
    val title: String,
    val summary: String,
    val availableOnTv: Boolean = true,
) {
    CLASSIC("classic", "默认方案", "当前集播完后再加载下一集，兼容性最好。"),
    QUEUE("queue", "方案 A（队列连播）", "单 ExoPlayer 原生队列：片尾前将下一集挂到队尾，尽可能复用解码管线。"),
    DUAL_RELAY("dual_relay", "方案 B（TV 未开放）", "双播放器预渲染首帧；电视端不启用，以免争抢单路硬解。", availableOnTv = false);

    companion object {
        val displayOrder: List<EpisodeTransitionMode> = listOf(CLASSIC, QUEUE, DUAL_RELAY)
        fun fromId(id: String): EpisodeTransitionMode =
            values().firstOrNull { it.id == id && it.availableOnTv } ?: CLASSIC
    }
}

data class PlaybackLabConfig(
    val profileId: String = PlaybackLabPreset.BALANCED.id,
    val prewarmEnabled: Boolean = true,
    val resourceDepth: Int = 2,
    val ramModeId: String = RamCacheMode.AUTO.id,
    val ramLimitMiB: Int = 256,
    val autoRamLimitMiB: Int = PlaybackLabPreset.BALANCED.defaultAutoRamLimitMiB,
    val mediaPrefetchEnabled: Boolean = true,
    val prefetchTimingId: String = PlaybackLabPreset.BALANCED.defaultTimingId,
    val leadSeconds: Int = 10,
    val transitionModeId: String = PlaybackLabPreset.BALANCED.defaultTransitionModeId,
    val queueLeadSeconds: Int = 15,
) {
    val profile: PlaybackLabPreset get() = PlaybackLabPreset.fromId(profileId)
    val transitionMode: EpisodeTransitionMode get() = EpisodeTransitionMode.fromId(transitionModeId)
    val ramMode: RamCacheMode get() = RamCacheMode.fromId(ramModeId)
    val ramTargetLimitMiB: Int get() = when (ramMode) {
        RamCacheMode.AUTO -> autoRamLimitMiB
        RamCacheMode.MANUAL -> ramLimitMiB
        RamCacheMode.OFF -> 0
    }

    fun normalized(): PlaybackLabConfig = copy(
        profileId = if (PlaybackLabPreset.values().any { it.id == profileId }) profileId else PlaybackLabPreset.CUSTOM.id,
        resourceDepth = resourceDepth.coerceIn(1, 3),
        ramModeId = RamCacheMode.fromId(ramModeId).id,
        ramLimitMiB = ramLimitMiB.coerceIn(16, 512),
        autoRamLimitMiB = autoRamLimitMiB.coerceIn(16, 512),
        prefetchTimingId = if (prefetchTimingId == "near_end") "near_end" else "immediate",
        leadSeconds = leadSeconds.coerceIn(3, 30),
        transitionModeId = EpisodeTransitionMode.fromId(transitionModeId).id,
        queueLeadSeconds = queueLeadSeconds.coerceIn(5, 30),
    )

    /** Lead time uses wall-clock seconds: at 3x, 10 seconds real time is 30 media seconds. */
    fun shouldStartBodyPrefetch(positionSeconds: Double, durationSeconds: Double, speed: Float): Boolean {
        if (prefetchTimingId != "near_end") return true
        if (!positionSeconds.isFinite() || !durationSeconds.isFinite() || durationSeconds <= 0.0) return true
        val remainingMediaSeconds = (durationSeconds - positionSeconds).coerceAtLeast(0.0)
        return remainingMediaSeconds <= leadSeconds * speed.coerceIn(0.25f, 4f)
    }

    /** Uses the same effective lead for scheduling and the displayed queue status. */
    fun effectiveQueueLeadSeconds(): Int =
        if (prefetchTimingId == "near_end") minOf(queueLeadSeconds, leadSeconds) else queueLeadSeconds

    fun shouldEnqueueNext(positionSeconds: Double, durationSeconds: Double, speed: Float): Boolean {
        if (transitionMode != EpisodeTransitionMode.QUEUE) return false
        if (!positionSeconds.isFinite() || !durationSeconds.isFinite() || durationSeconds <= 0.0) return false
        val remainingMediaSeconds = (durationSeconds - positionSeconds).coerceAtLeast(0.0)
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0.25f, 4f) else 1f
        return remainingMediaSeconds <= effectiveQueueLeadSeconds() * safeSpeed
    }

    fun toJson(): JSONObject = JSONObject()
        .put("schemaVersion", 2)
        .put("profileId", profileId)
        .put("prewarmEnabled", prewarmEnabled)
        .put("resourceDepth", resourceDepth)
        .put("ramModeId", ramModeId)
        .put("ramLimitMiB", ramLimitMiB)
        .put("autoRamLimitMiB", autoRamLimitMiB)
        .put("mediaPrefetchEnabled", mediaPrefetchEnabled)
        .put("prefetchTimingId", prefetchTimingId)
        .put("leadSeconds", leadSeconds)
        .put("transitionModeId", transitionModeId)
        .put("queueLeadSeconds", queueLeadSeconds)

    companion object {
        fun forPreset(preset: PlaybackLabPreset): PlaybackLabConfig = PlaybackLabConfig(
            profileId = preset.id,
            prewarmEnabled = true,
            resourceDepth = 2,
            ramModeId = RamCacheMode.AUTO.id,
            ramLimitMiB = preset.defaultAutoRamLimitMiB,
            autoRamLimitMiB = preset.defaultAutoRamLimitMiB,
            mediaPrefetchEnabled = true,
            prefetchTimingId = preset.defaultTimingId,
            leadSeconds = 10,
            transitionModeId = preset.defaultTransitionModeId,
            queueLeadSeconds = 15,
        ).normalized()

        fun fromJson(json: JSONObject): PlaybackLabConfig {
            val id = json.optString("profileId", PlaybackLabPreset.BALANCED.id)
            val base = forPreset(PlaybackLabPreset.fromId(id))
            return base.copy(
                profileId = id,
                prewarmEnabled = json.optBoolean("prewarmEnabled", base.prewarmEnabled),
                resourceDepth = json.optInt("resourceDepth", base.resourceDepth),
                ramModeId = json.optString("ramModeId", base.ramModeId),
                ramLimitMiB = json.optInt("ramLimitMiB", base.ramLimitMiB),
                autoRamLimitMiB = json.optInt("autoRamLimitMiB", base.autoRamLimitMiB),
                mediaPrefetchEnabled = json.optBoolean("mediaPrefetchEnabled", base.mediaPrefetchEnabled),
                prefetchTimingId = json.optString("prefetchTimingId", base.prefetchTimingId),
                leadSeconds = json.optInt("leadSeconds", base.leadSeconds),
                transitionModeId = json.optString("transitionModeId", base.transitionModeId),
                queueLeadSeconds = json.optInt("queueLeadSeconds", base.queueLeadSeconds),
            ).normalized()
        }
    }
}

data class PlaybackLabStats(
    val memoryTargetBytes: Long = 0L,
    val memoryEffectiveBudgetBytes: Long = 0L,
    val memoryAllocatedBytes: Long = 0L,
    val memoryCachedBytes: Long = 0L,
    val memoryHitBytes: Long = 0L,
    val prefetchedBytes: Long = 0L,
    val networkBytes: Long = 0L,
)

class PlaybackLabStore(dataDir: File) {
    private val file = File(dataDir, "playback-lab.json")
    var config by mutableStateOf(load())
        private set

    private fun load(): PlaybackLabConfig = runCatching {
        if (file.isFile) PlaybackLabConfig.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
        else PlaybackLabConfig()
    }.getOrDefault(PlaybackLabConfig()).normalized()

    fun update(next: PlaybackLabConfig) {
        val safe = next.normalized()
        config = safe
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            FileOutputStream(temp).use { output ->
                output.write(safe.toJson().toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
        }
    }
}

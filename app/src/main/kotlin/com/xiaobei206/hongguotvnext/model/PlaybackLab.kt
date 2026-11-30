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
) {
    COMPATIBILITY("compatibility", "兼容省心", "适合老电视：立即准备两集资源，正文在预计结束前 10 秒才预取。", 128, "near_end"),
    BALANCED("balanced", "均衡流畅", "推荐日常使用：立即准备两集资源，RAM 允许时开始预取正文。", 256, "immediate"),
    FLAGSHIP("flagship", "旗舰内存加速", "更积极利用安全的 RAM 余量，优先缓存下一集，不写视频闪存。", 512, "immediate"),
    CUSTOM("custom", "自定义", "手动调整播放实验室参数。", 256, "immediate");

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
) {
    val profile: PlaybackLabPreset get() = PlaybackLabPreset.fromId(profileId)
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
    )

    /** Lead time uses wall-clock seconds: at 3x, 10 seconds real time is 30 media seconds. */
    fun shouldStartBodyPrefetch(positionSeconds: Double, durationSeconds: Double, speed: Float): Boolean {
        if (prefetchTimingId != "near_end") return true
        if (!positionSeconds.isFinite() || !durationSeconds.isFinite() || durationSeconds <= 0.0) return true
        val remainingMediaSeconds = (durationSeconds - positionSeconds).coerceAtLeast(0.0)
        return remainingMediaSeconds <= leadSeconds * speed.coerceIn(0.25f, 4f)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("schemaVersion", 1)
        .put("profileId", profileId)
        .put("prewarmEnabled", prewarmEnabled)
        .put("resourceDepth", resourceDepth)
        .put("ramModeId", ramModeId)
        .put("ramLimitMiB", ramLimitMiB)
        .put("autoRamLimitMiB", autoRamLimitMiB)
        .put("mediaPrefetchEnabled", mediaPrefetchEnabled)
        .put("prefetchTimingId", prefetchTimingId)
        .put("leadSeconds", leadSeconds)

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

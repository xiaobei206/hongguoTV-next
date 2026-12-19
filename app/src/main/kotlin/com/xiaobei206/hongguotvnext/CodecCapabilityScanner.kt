package com.xiaobei206.hongguotvnext

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import com.xiaobei206.hongguotvnext.playback.MediaCodecQueueingPolicy
import com.xiaobei206.hongguotvnext.playback.VideoSurfaceMode
import java.util.Locale

/**
 * Enumerates decoder capabilities reported by Android's public MediaCodec API.
 * This is a capability inventory, not proof that a particular file can be decoded.
 */
object CodecCapabilityScanner {
    fun scan(context: Context): String = buildString {
        appendLine("===== 设备与 SoC =====")
        appendLine("manufacturer=${Build.MANUFACTURER}")
        appendLine("model=${Build.MODEL}")
        appendLine("device=${Build.DEVICE}")
        appendLine("board=${Build.BOARD}")
        appendLine("hardware=${Build.HARDWARE}")
        val forceSynchronousQueueing = MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            device = Build.DEVICE,
            hardware = Build.HARDWARE,
            apiLevel = Build.VERSION.SDK_INT,
        )
        val prefs = context.getSharedPreferences("display_calibration", Context.MODE_PRIVATE)
        val surfaceMode = VideoSurfaceMode.fromId(
            prefs.getString("video_surface_mode", VideoSurfaceMode.AUTO.id),
        )
        val calibrationDefault = DisplayCalibration(
            videoScalePercent = prefs.getInt("video_scale_percent", 100),
            videoLeftExpandSteps = prefs.getInt("video_left_expand_steps", 0),
            videoRightExpandSteps = prefs.getInt("video_right_expand_steps", 0),
            videoTopExpandSteps = prefs.getInt("video_top_expand_steps", 0),
            videoBottomExpandSteps = prefs.getInt("video_bottom_expand_steps", 0),
        ).isDefault(CalibrationTarget.VIDEO)
        val useSurfaceView = MediaCodecQueueingPolicy.shouldUseSurfaceView(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            device = Build.DEVICE,
            hardware = Build.HARDWARE,
            apiLevel = Build.VERSION.SDK_INT,
            videoCalibrationIsDefault = calibrationDefault,
            surfaceMode = surfaceMode,
        )
        appendLine("media_codec_queueing=${if (forceSynchronousQueueing) "forced_synchronous" else "platform_default"}")
        appendLine("player_surface=${if (useSurfaceView) "surface_view" else "texture_view"} (mode=${surfaceMode.id})")

        appendLine("soc_manufacturer=${if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else "API<31"}")
        appendLine("soc_model=${if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "API<31"}")
        appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("abis=${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("package=${context.packageName}")
        appendLine()
        appendLine("===== MediaCodec 视频解码器能力 =====")
        val infos = runCatching { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos }
            .getOrElse {
                appendLine("MediaCodecList 查询失败：${it.javaClass.simpleName}: ${it.message}")
                return@buildString
            }
        val videoDecoders = infos
            .filter { !it.isEncoder && it.supportedTypes.any { type -> type.startsWith("video/", ignoreCase = true) } }
            .sortedBy { info ->
                val types = info.supportedTypes.map { it.lowercase(Locale.ROOT) }
                when {
                    types.any { it.contains("hevc") } -> 0
                    types.any { it.contains("avc") } -> 1
                    types.any { it.contains("av01") || it.contains("vp9") } -> 2
                    else -> 3
                }
            }
        var count = 0
        for (info in videoDecoders) {
            if (info.isEncoder) continue
            val videoTypes = info.supportedTypes.filter { it.startsWith("video/", ignoreCase = true) }
            if (videoTypes.isEmpty()) continue
            if (count++ >= 100) {
                appendLine("…解码器数量超过 100，后续条目省略")
                break
            }
            val hardware = if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated else
                !info.name.contains("google", true) &&
                    !info.name.contains("software", true) &&
                    !info.name.contains("ffmpeg", true)
            val software = if (Build.VERSION.SDK_INT >= 29) info.isSoftwareOnly else !hardware
            appendLine()
            appendLine("decoder=${info.name}")
            appendLine("hardware_accelerated=$hardware software_only=$software vendor=${if (Build.VERSION.SDK_INT >= 29) info.isVendor else false}")
            for (mime in videoTypes) {
                appendLine("  mime=$mime")
                val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull()
                if (caps == null) {
                    appendLine("  capabilities=unavailable")
                    continue
                }
                appendLine("  secure_playback=${runCatching { caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback) }.getOrDefault(false)}")
                appendLine("  adaptive_playback=${runCatching { caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_AdaptivePlayback) }.getOrDefault(false)}")
                appendLine("  color_formats=${caps.colorFormats.joinToString()}")
                val levels = caps.profileLevels
                val levelSummary = levels.take(32).joinToString(",") { "${it.profile}:${it.level}" }.ifBlank { "none" }
                val extraLevels = if (levels.size > 32) ",+${levels.size - 32}" else ""
                appendLine("  profile_levels=$levelSummary$extraLevels")
                val video = caps.videoCapabilities
                if (video != null) {
                    appendLine("  max_width=${video.supportedWidths.upper} max_height=${video.supportedHeights.upper}")
                    appendLine("  width_range=${video.supportedWidths} height_range=${video.supportedHeights}")
                    appendLine("  bitrate_range=${video.bitrateRange}")
                }
            }
        }
        appendLine()
        appendLine("decoder_count=$count")
        appendLine("说明：以上是系统注册解码器声明的能力；不代表任意封装、CENC 加密、Profile/Level 或码流均能实际播放。")
    }.take(48 * 1024)
}

package com.xiaobei206.hongguotvnext.playback

/**
 * Device-scoped workaround for the reported Huawei NYHS-360A / Novatek n82002
 * MediaCodec runtime decode failure on Android 12+.
 *
 * Matching is intentionally strict so other Huawei TVs and all unrelated TV
 * vendors keep Media3's platform-default queueing behavior.
 */
internal object MediaCodecQueueingPolicy {
    fun shouldForceSynchronousQueueing(
        manufacturer: String,
        model: String,
        device: String,
        hardware: String,
        apiLevel: Int,
    ): Boolean {
        if (apiLevel < 31) return false

        val isHuawei = manufacturer.trim().equals("HUAWEI", ignoreCase = true)
        val isTargetModel =
            model.trim().equals("NYHS-360A", ignoreCase = true) ||
                device.trim().equals("HWNYHS-360A", ignoreCase = true)
        val isNovatekN82002 = hardware.trim().equals("n82002", ignoreCase = true)

        return isHuawei && isTargetModel && isNovatekN82002
    }
}

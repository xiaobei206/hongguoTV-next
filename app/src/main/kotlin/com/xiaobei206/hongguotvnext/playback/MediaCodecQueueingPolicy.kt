package com.xiaobei206.hongguotvnext.playback

/**
 * Device-scoped compatibility policy for the reported Huawei NYHS-360A /
 * Novatek n82002 TV. Other devices retain the existing Media3 defaults.
 */
internal object MediaCodecQueueingPolicy {
    fun shouldForceSynchronousQueueing(
        manufacturer: String,
        model: String,
        device: String,
        hardware: String,
        apiLevel: Int,
    ): Boolean = isTargetHuaweiNovatekTv(manufacturer, model, device, hardware, apiLevel)

    /**
     * SurfaceView is an isolated experiment for the exact TV where HEVC fails
     * with the vendor decoder. Keep TextureView on every unrelated device.
     */
    fun shouldUseSurfaceView(
        manufacturer: String,
        model: String,
        device: String,
        hardware: String,
        apiLevel: Int,
    ): Boolean = isTargetHuaweiNovatekTv(manufacturer, model, device, hardware, apiLevel)

    private fun isTargetHuaweiNovatekTv(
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

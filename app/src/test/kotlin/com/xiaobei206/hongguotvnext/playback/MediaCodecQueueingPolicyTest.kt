package com.xiaobei206.hongguotvnext.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCodecQueueingPolicyTest {
    @Test
    fun targetsReportedHuaweiNyhs360aNovatekAndroid12Device() {
        assertTrue(
            MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
                manufacturer = "HUAWEI",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 31,
            )
        )
    }

    @Test
    fun acceptsExactDeviceAliasWhenModelPropertyDiffers() {
        assertTrue(
            MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
                manufacturer = "Huawei",
                model = "HWNYHS-360A",
                device = "HWNYHS-360A",
                hardware = "N82002",
                apiLevel = 31,
            )
        )
    }

    @Test
    fun doesNotAffectOtherHuaweiModels() {
        assertFalse(
            MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
                manufacturer = "HUAWEI",
                model = "OTHER-TV",
                device = "OTHER-TV",
                hardware = "n82002",
                apiLevel = 31,
            )
        )
    }

    @Test
    fun doesNotAffectOtherManufacturersOrChipsets() {
        assertFalse(
            MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
                manufacturer = "SKYWORTH",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 31,
            )
        )
        assertFalse(
            MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
                manufacturer = "HUAWEI",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "other-chip",
                apiLevel = 31,
            )
        )
    }

    @Test
    fun usesSurfaceViewOnlyForReportedHuaweiNovatekAndroid12Tv() {
        assertTrue(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "HUAWEI",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 31,
            )
        )
    }

    @Test
    fun keepsTextureViewForOtherDevicesAndOlderAndroidVersions() {
        assertFalse(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "HUAWEI",
                model = "OTHER-TV",
                device = "OTHER-TV",
                hardware = "n82002",
                apiLevel = 31,
            )
        )
        assertFalse(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "HUAWEI",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 30,
            )
        )
        assertFalse(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "SKYWORTH",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 31,
            )
        )
    }

    @Test
    fun doesNotForceSynchronousModeBeforeAndroid12() {
        assertFalse(
            MediaCodecQueueingPolicy.shouldForceSynchronousQueueing(
                manufacturer = "HUAWEI",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 30,
            )
        )
    }
}

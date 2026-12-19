package com.xiaobei206.hongguotvnext.playback

import org.junit.Assert.assertEquals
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
    fun keepsSurfaceViewForReportedHuaweiNovatekAndroid12Tv() {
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
    fun autoUsesSurfaceViewForDefaultViewportAndTextureForCustomCalibration() {
        assertTrue(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "XIAOMI",
                model = "MiTV4-ANSM0",
                device = "xmen",
                hardware = "amlogic",
                apiLevel = 23,
            )
        )
        assertFalse(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "XIAOMI",
                model = "MiTV4-ANSM0",
                device = "xmen",
                hardware = "amlogic",
                apiLevel = 23,
                videoCalibrationIsDefault = false,
            )
        )
        assertTrue(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "HUAWEI",
                model = "NYHS-360A",
                device = "HWNYHS-360A",
                hardware = "n82002",
                apiLevel = 31,
                videoCalibrationIsDefault = false,
            )
        )
        assertFalse(
            MediaCodecQueueingPolicy.shouldUseSurfaceView(
                manufacturer = "XIAOMI",
                model = "MiTV4-ANSM0",
                device = "xmen",
                hardware = "amlogic",
                apiLevel = 23,
                surfaceMode = VideoSurfaceMode.FORCE_TEXTURE,
            )
        )
    }

    @Test
    fun aspectModeCyclesAndUnknownPreferenceFallsBackToAuto() {
        assertEquals(VideoAspectMode.PORTRAIT_9_16, VideoAspectMode.AUTO.next())
        assertEquals(VideoAspectMode.LANDSCAPE_16_9, VideoAspectMode.PORTRAIT_9_16.next())
        assertEquals(VideoAspectMode.AUTO, VideoAspectMode.LANDSCAPE_16_9.next())
        assertEquals(VideoAspectMode.AUTO, VideoAspectMode.fromId("unknown"))
        assertEquals(VideoSurfaceMode.AUTO, VideoSurfaceMode.fromId(null))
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

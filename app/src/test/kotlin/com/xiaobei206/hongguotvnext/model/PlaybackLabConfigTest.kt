package com.xiaobei206.hongguotvnext.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLabConfigTest {
    @Test
    fun allPresetsUseRamAndPrepareTwoEpisodes() {
        PlaybackLabPreset.oneTap.forEach { preset ->
            val config = PlaybackLabConfig.forPreset(preset)
            assertEquals(2, config.resourceDepth)
            assertEquals(RamCacheMode.AUTO.id, config.ramModeId)
            assertTrue(config.mediaPrefetchEnabled)
            assertTrue(config.ramTargetLimitMiB > 0)
        }
    }

    @Test
    fun nearEndLeadUsesRealTimeAndPlaybackSpeed() {
        val config = PlaybackLabConfig.forPreset(PlaybackLabPreset.COMPATIBILITY)
        assertTrue(config.shouldStartBodyPrefetch(80.0, 100.0, 1f))
        assertFalse(config.shouldStartBodyPrefetch(79.0, 100.0, 1f))
        assertTrue(config.shouldStartBodyPrefetch(70.0, 100.0, 3f))
        assertFalse(config.shouldStartBodyPrefetch(69.0, 100.0, 3f))
    }

    @Test
    fun manualRamLimitIsClampedAndCanBeDisabled() {
        val manual = PlaybackLabConfig(ramModeId = RamCacheMode.MANUAL.id, ramLimitMiB = 999).normalized()
        assertEquals(512, manual.ramLimitMiB)
        assertEquals(512, manual.ramTargetLimitMiB)
        val off = manual.copy(ramModeId = RamCacheMode.OFF.id)
        assertEquals(0, off.ramTargetLimitMiB)
    }
}

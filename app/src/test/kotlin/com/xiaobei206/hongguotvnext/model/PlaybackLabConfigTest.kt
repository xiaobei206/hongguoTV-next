package com.xiaobei206.hongguotvnext.model

import org.json.JSONObject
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
        assertEquals(EpisodeTransitionMode.CLASSIC, PlaybackLabConfig.forPreset(PlaybackLabPreset.COMPATIBILITY).transitionMode)
        assertEquals(EpisodeTransitionMode.QUEUE, PlaybackLabConfig.forPreset(PlaybackLabPreset.BALANCED).transitionMode)
        assertEquals(EpisodeTransitionMode.QUEUE, PlaybackLabConfig.forPreset(PlaybackLabPreset.FLAGSHIP).transitionMode)
    }

    @Test
    fun nearEndLeadUsesRealTimeAndPlaybackSpeed() {
        val config = PlaybackLabConfig.forPreset(PlaybackLabPreset.COMPATIBILITY)
        assertTrue(config.shouldStartBodyPrefetch(90.0, 100.0, 1f))
        assertFalse(config.shouldStartBodyPrefetch(89.0, 100.0, 1f))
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

    @Test
    fun dualRelayIsAlwaysCoercedOffOnTvIncludingJson() {
        assertFalse(EpisodeTransitionMode.DUAL_RELAY.availableOnTv)
        assertEquals(EpisodeTransitionMode.CLASSIC, EpisodeTransitionMode.fromId("dual_relay"))
        val config = PlaybackLabConfig.fromJson(JSONObject().put("schemaVersion", 2)
            .put("profileId", PlaybackLabPreset.BALANCED.id).put("transitionModeId", "dual_relay"))
        assertEquals(EpisodeTransitionMode.CLASSIC, config.transitionMode)
    }

    @Test
    fun queueLeadUsesRealTimeAndPlaybackSpeedAndHonorsNearEndLimit() {
        val config = PlaybackLabConfig.forPreset(PlaybackLabPreset.BALANCED)
        assertTrue(config.shouldEnqueueNext(85.0, 100.0, 1f))
        assertFalse(config.shouldEnqueueNext(84.0, 100.0, 1f))
        assertTrue(config.shouldEnqueueNext(55.0, 100.0, 3f))
        assertFalse(config.shouldEnqueueNext(54.0, 100.0, 3f))
        assertFalse(config.copy(transitionModeId = EpisodeTransitionMode.CLASSIC.id).shouldEnqueueNext(99.0, 100.0, 1f))
        val nearEnd = config.copy(prefetchTimingId = "near_end", leadSeconds = 10)
        assertEquals(10, nearEnd.effectiveQueueLeadSeconds())
        assertTrue(nearEnd.shouldEnqueueNext(70.0, 100.0, 3f))
        assertFalse(nearEnd.shouldEnqueueNext(69.0, 100.0, 3f))
        assertEquals(5, nearEnd.copy(queueLeadSeconds = 5).effectiveQueueLeadSeconds())
        assertEquals(15, config.effectiveQueueLeadSeconds())
    }

    @Test
    fun transitionSettingsRoundTripAndClamp() {
        val config = PlaybackLabConfig(profileId = PlaybackLabPreset.CUSTOM.id,
            transitionModeId = EpisodeTransitionMode.QUEUE.id, queueLeadSeconds = 999).normalized()
        assertEquals(30, config.queueLeadSeconds)
        assertEquals(config, PlaybackLabConfig.fromJson(JSONObject(config.toJson().toString())))
        assertEquals(5, PlaybackLabConfig(queueLeadSeconds = 0).normalized().queueLeadSeconds)
    }
}

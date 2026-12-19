package com.xiaobei206.hongguotvnext

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackScreenPolicyTest {
    @Test
    fun activePlaybackKeepsScreenAwake() {
        // Player.playing also covers resolving and buffering states when playback is intended.
        assertTrue(shouldKeepPlaybackScreenOn(away = false, playing = true))
    }

    @Test
    fun pausedOrBackgroundPlaybackDoesNotKeepScreenAwake() {
        assertFalse(shouldKeepPlaybackScreenOn(away = false, playing = false))
        assertFalse(shouldKeepPlaybackScreenOn(away = true, playing = true))
        assertFalse(shouldKeepPlaybackScreenOn(away = true, playing = false))
    }
}

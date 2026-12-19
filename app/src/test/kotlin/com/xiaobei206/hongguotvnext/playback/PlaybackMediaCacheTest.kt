package com.xiaobei206.hongguotvnext.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.BitSet

class PlaybackMediaCacheTest {
    @Test
    fun ordinaryUiHiddenDoesNotTrimRamButRealPressureDoes() {
        val allocated = 128L * 1024L * 1024L
        assertNull(ramTrimTargetBytes(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, allocated))
        assertNull(ramTrimTargetBytes(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, allocated))
        assertEquals(allocated / 2L, ramTrimTargetBytes(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, allocated) ?: -1L)
        assertEquals(allocated / 2L, ramTrimTargetBytes(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, allocated) ?: -1L)
        assertEquals(allocated / 4L, ramTrimTargetBytes(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, allocated) ?: -1L)
        assertEquals(0L, ramTrimTargetBytes(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE, allocated) ?: -1L)
    }

    @Test
    fun countsSetBitsAcrossEmptyFullAndFragmentedRanges() {
        val bits = BitSet(1024)
        assertEquals(0, countSetBitsInRange(bits, 0, 1024))

        bits.set(10, 50)
        bits.set(100, 120)
        bits.set(300, 400)

        assertEquals(40, countSetBitsInRange(bits, 10, 50))
        assertEquals(60, countSetBitsInRange(bits, 0, 200))
        assertEquals(15, countSetBitsInRange(bits, 45, 110))
        assertEquals(0, countSetBitsInRange(bits, 50, 100))
        assertEquals(0, countSetBitsInRange(bits, 100, 100))
    }

    @Test
    fun activePlaybackPriorityExceedsPrefetchAndHeaderPriorities() {
        val nextEpisode = PlaybackMediaCache.prefetchPriority(0)
        val secondEpisode = PlaybackMediaCache.prefetchPriority(1)
        val thirdEpisode = PlaybackMediaCache.prefetchPriority(2)

        assertEquals(6, nextEpisode)
        assertEquals(5, secondEpisode)
        assertEquals(4, thirdEpisode)
        assertTrue(PlaybackMediaCache.PRIORITY_ACTIVE_HOT > nextEpisode)
        assertTrue(nextEpisode > secondEpisode)
        assertTrue(secondEpisode > thirdEpisode)
        assertTrue(thirdEpisode > PlaybackMediaCache.PRIORITY_HEADER)
        assertTrue(PlaybackMediaCache.PRIORITY_HEADER > PlaybackMediaCache.PRIORITY_ACTIVE_COLD)
    }
    @Test
    fun ramChunkTracksContiguousRangeAndPromotesToBitSetOnGap() {
        val chunk = PlaybackMediaCache.RamChunk(priority = 6)
        assertEquals(100, chunk.markValid(100, 200))
        assertEquals(50, chunk.markValid(150, 250))
        assertNull(chunk.sparseValid)
        assertEquals(150, chunk.validBytes)
        assertEquals(150, chunk.contiguousAvailableFrom(100))
        assertTrue(chunk.isValidAt(249))
        assertTrue(!chunk.isValidAt(250))

        assertEquals(30, chunk.markValid(50, 80))
        assertTrue(chunk.sparseValid != null)
        assertEquals(180, chunk.validBytes)
        assertEquals(30, chunk.contiguousAvailableFrom(50))
        assertEquals(0, chunk.contiguousAvailableFrom(80))
        assertEquals(150, chunk.contiguousAvailableFrom(100))
        assertTrue(chunk.isValidAt(50))
        assertTrue(!chunk.isValidAt(90))
    }

}

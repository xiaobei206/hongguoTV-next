package com.xiaobei206.hongguotvnext.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class StreamCacheIdentityTest {
    @Test
    fun signedUrlRotationReusesCanonicalMediaIdentity() {
        val first = canonicalMediaCacheKey(
            "https://cdn.example/episode.mp4?token=old&quality=720&expires=100#player",
        )
        val rotated = canonicalMediaCacheKey(
            "https://cdn.example/episode.mp4?expires=999&quality=720&token=new",
        )

        assertEquals("https://cdn.example/episode.mp4?quality=720", first)
        assertEquals(first, rotated)
        assertEquals(
            streamCacheIdentityDigest("series|episode|720p", listOf(first), byteArrayOf(1, 2, 3, 4)),
            streamCacheIdentityDigest("series|episode|720p", listOf(rotated), byteArrayOf(1, 2, 3, 4)),
        )
    }

    @Test
    fun cacheIdentitySeparatesDifferentSourcePathsAndContentKeys() {
        val source = canonicalMediaCacheKey("https://cdn.example/episode.mp4?token=one")
        val rotated = canonicalMediaCacheKey("https://cdn.example/episode.mp4?token=two")
        val otherEpisode = canonicalMediaCacheKey("https://cdn.example/other.mp4?token=two")
        val key = byteArrayOf(7, 8, 9, 10)

        val original = streamCacheIdentityDigest("series|episode|720p", listOf(source), key)
        assertEquals(original, streamCacheIdentityDigest("series|episode|720p", listOf(rotated), key))
        assertNotEquals(original, streamCacheIdentityDigest("series|other-episode|720p", listOf(source), key))
        assertNotEquals(original, streamCacheIdentityDigest("series|episode|1080p", listOf(source), key))
        assertNotEquals(original, streamCacheIdentityDigest("series|episode|720p", listOf(source), byteArrayOf(7, 8, 9, 11)))
        assertNotEquals(original, streamCacheIdentityDigest("series|episode|720p", listOf(otherEpisode), key))
        assertNotEquals(original, streamCacheIdentityDigest("series|episode|720p", listOf(source), null))
    }

    @Test
    fun segmentContentLengthIsNotTreatedAsWholeFileLength() {
        assertNull(totalSize(mapOf("Content-Length" to listOf("65536"))))
        assertEquals(123_456L, totalSize(mapOf(
            "Content-Range" to listOf("bytes 0-65535/123456"),
            "Content-Length" to listOf("65536"),
        )))
        assertNull(totalSize(mapOf(
            "Content-Range" to listOf("bytes 0-65535/*"),
            "Content-Length" to listOf("65536"),
        )))
    }

    @Test
    fun sourceIndexIsClampedWhenBackupListShrinks() {
        assertEquals(0, clampStreamSourceIndex(1, 1))
        assertEquals(1, clampStreamSourceIndex(9, 2))
        assertEquals(0, clampStreamSourceIndex(-4, 2))
        assertNull(clampStreamSourceIndex(1, 0))
    }

    @Test
    fun canonicalizationKeepsNonAuthenticationQueryParameters() {
        assertEquals(
            "https://cdn.example/episode.mp4?language=zh&quality=1080",
            canonicalMediaCacheKey(
                "https://cdn.example/episode.mp4?token=secret&quality=1080&language=zh&signature=rotating",
            ),
        )
    }

@Test
    fun unknownLengthRangeEndOfInputIsNotRetriedAsInterruption() {
        assertFalse(shouldRetryUnexpectedEof(null))
        assertTrue(shouldRetryUnexpectedEof(123_456L))
    }
}

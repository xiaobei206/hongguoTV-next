package com.xiaobei206.hongguotvnext.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
            streamCacheIdentityDigest(listOf(first), byteArrayOf(1, 2, 3, 4)),
            streamCacheIdentityDigest(listOf(rotated), byteArrayOf(1, 2, 3, 4)),
        )
    }

    @Test
    fun cacheIdentitySeparatesDifferentSourcePathsAndContentKeys() {
        val source = canonicalMediaCacheKey("https://cdn.example/episode.mp4?token=one")
        val rotated = canonicalMediaCacheKey("https://cdn.example/episode.mp4?token=two")
        val otherEpisode = canonicalMediaCacheKey("https://cdn.example/other.mp4?token=two")
        val key = byteArrayOf(7, 8, 9, 10)

        val original = streamCacheIdentityDigest(listOf(source), key)
        assertEquals(original, streamCacheIdentityDigest(listOf(rotated), key))
        assertNotEquals(original, streamCacheIdentityDigest(listOf(source), byteArrayOf(7, 8, 9, 11)))
        assertNotEquals(original, streamCacheIdentityDigest(listOf(otherEpisode), key))
        assertNotEquals(original, streamCacheIdentityDigest(listOf(source), null))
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
}

package com.xiaobei206.hongguotvnext

import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class AppUpdateManagerTest {
    @Test fun parsesOfficialLatestReleaseRedirect() {
        assertEquals("v0.1.45", AppUpdateManager.parseLatestReleaseTag(
            URL("https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.45"),
        ))
    }

    @Test fun acceptsOptionalTrailingSlashAndQuery() {
        assertEquals("v1.2.3", AppUpdateManager.parseLatestReleaseTag(
            URL("https://github.com/xiaobei206/hongguoTV-next/releases/tag/v1.2.3/?source=latest"),
        ))
    }

    @Test fun rejectsNonGithubHost() {
        assertInvalid("https://example.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.45")
    }

    @Test fun rejectsDifferentRepositoryPath() {
        assertInvalid("https://github.com/someone/another-repo/releases/tag/v0.1.45")
    }

    @Test fun rejectsPrereleaseOrUnexpectedTagFormats() {
        assertInvalid("https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.45-rc1")
        assertInvalid("https://github.com/xiaobei206/hongguoTV-next/releases/tag/latest")
    }

    @Test fun rejectsNonHttpsRedirect() {
        assertInvalid("http://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.45")
    }

    @Test fun api23AloneGetsLegacyFileUriFallback() {
        assertTrue(AppUpdateManager.shouldUseLegacyFileUriFallback(23))
        assertFalse(AppUpdateManager.shouldUseLegacyFileUriFallback(24))
        assertFalse(AppUpdateManager.shouldUseLegacyFileUriFallback(30))
    }

    @Test fun api23PrefersFileUriBeforeContentAndSession() {
        assertEquals(listOf("file", "content", "session"), AppUpdateManager.installSchemeOrderForSdk(23))
        assertEquals(listOf("content", "session"), AppUpdateManager.installSchemeOrderForSdk(24))
        assertEquals(listOf("content", "session"), AppUpdateManager.installSchemeOrderForSdk(30))
    }

    @Test fun exportTargetUsesVersionAppropriateStorage() {
        assertEquals("permission-gated-download-then-saf", AppUpdateManager.exportDestinationForSdk(23))
        assertEquals("permission-gated-download-then-saf", AppUpdateManager.exportDestinationForSdk(28))
        assertEquals("media-store-downloads", AppUpdateManager.exportDestinationForSdk(29))
    }

    @Test
    fun interruptingDownloadOwnerDisconnectsItsBlockedConnection() {
        val ownerStarted = CountDownLatch(1)
        val stopOwner = AtomicBoolean(false)
        val owner = Thread {
            ownerStarted.countDown()
            while (!stopOwner.get()) {
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1))
            }
        }.apply {
            isDaemon = true
            start()
        }
        assertTrue(ownerStarted.await(1, TimeUnit.SECONDS))
        val disconnected = CountDownLatch(1)
        val guard = InterruptibleDisconnectGuard(owner) { disconnected.countDown() }
        try {
            owner.interrupt()
            assertTrue(
                "Connection disconnect must be triggered promptly after cancellation",
                disconnected.await(1, TimeUnit.SECONDS),
            )
        } finally {
            guard.close()
            stopOwner.set(true)
            owner.interrupt()
            owner.join(1_000L)
        }
    }

    private fun assertInvalid(value: String) {
        try {
            AppUpdateManager.parseLatestReleaseTag(URL(value))
            fail("Expected URL to be rejected: $value")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun extractsOfficialReleaseApkVersionAndComparesVersions() {
        assertEquals(
            "0.1.49",
            AppUpdateManager.extractReleaseApkVersion("hongguoTV-next-v0.1.49-universal-release-signed.apk"),
        )
        assertEquals(
            null,
            AppUpdateManager.extractReleaseApkVersion("hongguoTV-next-v0.1.49-universal-test-signed.apk"),
        )
        assertTrue(AppUpdateManager.compareVersions("0.1.49", "0.1.48") > 0)
        assertEquals(0, AppUpdateManager.compareVersions("0.1.48", "0.1.48"))
        assertTrue(AppUpdateManager.compareVersions("0.1.47", "0.1.48") < 0)
    }


}

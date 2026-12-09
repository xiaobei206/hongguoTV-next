package com.xiaobei206.hongguotvnext

import java.net.URL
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

    @Test fun exportTargetUsesVersionAppropriateStorage() {
        assertEquals("permission-gated-download-then-saf", AppUpdateManager.exportDestinationForSdk(23))
        assertEquals("permission-gated-download-then-saf", AppUpdateManager.exportDestinationForSdk(28))
        assertEquals("media-store-downloads", AppUpdateManager.exportDestinationForSdk(29))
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

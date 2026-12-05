package com.xiaobei206.hongguotvnext

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class AppUpdateManagerTest {
    @Test
    fun parsesOfficialLatestReleaseRedirect() {
        assertEquals(
            "v0.1.44",
            AppUpdateManager.parseLatestReleaseTag(
                URL("https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.44"),
            ),
        )
    }

    @Test
    fun acceptsOptionalTrailingSlashAndQuery() {
        assertEquals(
            "v1.2.3",
            AppUpdateManager.parseLatestReleaseTag(
                URL("https://github.com/xiaobei206/hongguoTV-next/releases/tag/v1.2.3/?source=latest"),
            ),
        )
    }

    @Test
    fun rejectsNonGithubHost() {
        assertInvalid("https://example.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.44")
    }

    @Test
    fun rejectsDifferentRepositoryPath() {
        assertInvalid("https://github.com/someone/another-repo/releases/tag/v0.1.44")
    }

    @Test
    fun rejectsPrereleaseOrUnexpectedTagFormats() {
        assertInvalid("https://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.44-rc1")
        assertInvalid("https://github.com/xiaobei206/hongguoTV-next/releases/tag/latest")
    }

    @Test
    fun rejectsNonHttpsRedirect() {
        assertInvalid("http://github.com/xiaobei206/hongguoTV-next/releases/tag/v0.1.44")
    }

    private fun assertInvalid(value: String) {
        try {
            AppUpdateManager.parseLatestReleaseTag(URL(value))
            fail("Expected URL to be rejected: $value")
        } catch (_: IllegalArgumentException) {
            // Expected: the fallback accepts only the official HTTPS repository/tag path.
        }
    }
}

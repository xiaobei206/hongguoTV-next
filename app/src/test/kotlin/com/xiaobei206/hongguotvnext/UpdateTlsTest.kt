package com.xiaobei206.hongguotvnext

import java.net.URL
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateTlsTest {
    @Test fun platformTrustIsAlwaysTriedFirst() {
        val platform = FakeTrustManager(true)
        val supplemental = FakeTrustManager(false)
        SystemFirstSupplementalTrustManager(platform, supplemental).checkServerTrusted(emptyArray(), "RSA")
        assertEquals(1, platform.serverChecks)
        assertEquals(0, supplemental.serverChecks)
    }

    @Test fun supplementalRootIsTriedOnlyAfterPlatformRejectsChain() {
        val platform = FakeTrustManager(false)
        val supplemental = FakeTrustManager(true)
        SystemFirstSupplementalTrustManager(platform, supplemental).checkServerTrusted(emptyArray(), "RSA")
        assertEquals(1, platform.serverChecks)
        assertEquals(1, supplemental.serverChecks)
    }

    @Test fun bothTrustManagersMustRejectAnUntrustedChain() {
        val platform = FakeTrustManager(false)
        val supplemental = FakeTrustManager(false)
        try {
            SystemFirstSupplementalTrustManager(platform, supplemental).checkServerTrusted(emptyArray(), "RSA")
            throw AssertionError("Untrusted chain must be rejected")
        } catch (expected: CertificateException) {
            assertEquals("platform rejected", expected.message)
            assertEquals(1, expected.suppressed.size)
        }
    }

    @Test fun supplementalCaDoesNotExpandClientCertificateTrust() {
        val platform = FakeTrustManager(false)
        val supplemental = FakeTrustManager(true)
        try {
            SystemFirstSupplementalTrustManager(platform, supplemental).checkClientTrusted(emptyArray(), "RSA")
            throw AssertionError("Supplemental public CA must not trust client certificates")
        } catch (expected: CertificateException) {
            assertEquals("platform rejected", expected.message)
            assertEquals(0, supplemental.clientChecks)
        }
    }

    @Test fun githubReleaseAssetRedirectIsAllowed() {
        val target = UpdateTls.resolveGithubRedirect(
            URL("https://github.com/xiaobei206/hongguoTV-next/releases/download/v0.1.45/app.apk"),
            "https://release-assets.githubusercontent.com/github-production-release-asset/example",
        )
        assertEquals("release-assets.githubusercontent.com", target.host)
    }

    @Test fun githubRedirectRejectsUntrustedHostDowngradePortAndCredentials() {
        listOf(
            "https://evil.example/asset.apk",
            "http://release-assets.githubusercontent.com/asset.apk",
            "//github.com.attacker.example/asset.apk",
            "https://github.com:444/asset.apk",
            "https://user:pass@github.com/asset.apk",
        ).forEach { location ->
            try {
                UpdateTls.resolveGithubRedirect(
                    URL("https://github.com/xiaobei206/hongguoTV-next/releases/download/v0.1.45/app.apk"),
                    location,
                )
                throw AssertionError("Expected redirect to be rejected: $location")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }

    private class FakeTrustManager(private val accept: Boolean) : X509TrustManager {
        var serverChecks = 0
        var clientChecks = 0
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            clientChecks++
            if (!accept) throw CertificateException("platform rejected")
        }
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            serverChecks++
            if (!accept) throw CertificateException("platform rejected")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}

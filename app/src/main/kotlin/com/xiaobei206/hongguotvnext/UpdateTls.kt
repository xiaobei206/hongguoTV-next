package com.xiaobei206.hongguotvnext

import android.content.Context
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Platform CA validation is always attempted first; supplemental CA is never used for client certs. */
internal class SystemFirstSupplementalTrustManager(
    private val systemTrustManager: X509TrustManager,
    private val supplementalTrustManager: X509TrustManager,
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        systemTrustManager.checkClientTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        try {
            systemTrustManager.checkServerTrusted(chain, authType)
        } catch (systemFailure: CertificateException) {
            try {
                supplementalTrustManager.checkServerTrusted(chain, authType)
            } catch (supplementalFailure: CertificateException) {
                systemFailure.addSuppressed(supplementalFailure)
                throw systemFailure
            }
        }
    }

    private val mergedIssuers: Array<X509Certificate> by lazy {
        val issuers = systemTrustManager.acceptedIssuers + supplementalTrustManager.acceptedIssuers
        val digest = MessageDigest.getInstance("SHA-256")
        issuers.distinctBy { certificate ->
            digest.reset()
            digest.digest(certificate.encoded).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }.toTypedArray()
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = mergedIssuers.copyOf()
    }
}

internal object UpdateTls {
    private const val ISRG_ROOT_X1_SHA256 =
        "96BCEC06264976F37460779ACF28C5A7CFE8A3C0AAE11A8FFCEE05C0BDDF08C6"
    private val allowedHosts = setOf(
        "api.github.com",
        "github.com",
        "release-assets.githubusercontent.com",
        "objects.githubusercontent.com",
    )
    @Volatile private var cachedSocketFactory: SSLSocketFactory? = null

    fun sslSocketFactory(context: Context): SSLSocketFactory {
        cachedSocketFactory?.let { return it }
        return synchronized(this) {
            cachedSocketFactory ?: createSocketFactory(context.applicationContext).also { cachedSocketFactory = it }
        }
    }

    private fun createSocketFactory(context: Context): SSLSocketFactory {
        val root = context.resources.openRawResource(R.raw.isrg_root_x1).use { input ->
            CertificateFactory.getInstance("X.509").generateCertificate(input) as X509Certificate
        }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(root.encoded)
            .joinToString("") { "%02X".format(Locale.US, it.toInt() and 0xff) }
        require(fingerprint == ISRG_ROOT_X1_SHA256) { "Bundled ISRG Root X1 certificate fingerprint mismatch" }
        require(root.subjectX500Principal.name.contains("CN=ISRG Root X1")) { "Bundled CA is not ISRG Root X1" }

        val systemFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        systemFactory.init(null as KeyStore?)
        val system = systemFactory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: throw CertificateException("Platform X.509 trust manager unavailable")
        val supplementalStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("isrg-root-x1", root)
        }
        val supplementalFactory =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(supplementalStore) }
        val supplemental = supplementalFactory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
            ?: throw CertificateException("Supplemental X.509 trust manager unavailable")

        val combined = SystemFirstSupplementalTrustManager(system, supplemental)
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(combined), SecureRandom()) }.socketFactory
    }

    internal fun validateGithubHttpsUrl(url: URL): URL {
        require(url.protocol.equals("https", ignoreCase = true)) { "Update redirects must remain HTTPS" }
        require(url.host.lowercase(Locale.US) in allowedHosts) { "Update redirect host is not an approved GitHub host" }
        require(url.userInfo == null && (url.port == -1 || url.port == 443)) {
            "Update redirect contains an unexpected authority"
        }
        return url
    }

    internal fun resolveGithubRedirect(from: URL, location: String): URL {
        require(location.isNotBlank()) { "GitHub returned an empty redirect location" }
        return validateGithubHttpsUrl(URL(from, location))
    }
}

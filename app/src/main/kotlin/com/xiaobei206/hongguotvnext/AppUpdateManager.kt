package com.xiaobei206.hongguotvnext

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import java.security.MessageDigest

internal data class AppUpdateInfo(
    val version: String,
    val releasePageUrl: String,
    val releaseNotes: String,
    val apkFileName: String,
    val apkUrl: String,
    val checksumUrl: String,
    val updateAvailable: Boolean,
)

internal enum class UpdateInstallResult {
    INSTALLER_OPENED,
    INSTALL_PERMISSION_SETTINGS_OPENED,
}

internal object AppUpdateManager {
    private const val RELEASE_API =
        "https://api.github.com/repos/xiaobei206/hongguoTV-next/releases/latest"
    private const val LATEST_RELEASE_PAGE =
        "https://github.com/xiaobei206/hongguoTV-next/releases/latest"
    private const val RELEASE_DOWNLOAD_BASE =
        "https://github.com/xiaobei206/hongguoTV-next/releases/download"
    private const val MAX_APK_BYTES = 160L * 1024L * 1024L
    private const val USER_AGENT = "hongguoTV-next-update-checker"

    fun checkLatest(context: Context, currentVersion: String): AppUpdateInfo {
        val apiText = try {
            readText(context, RELEASE_API, "application/vnd.github+json", 64 * 1024, "release_api_check")
        } catch (apiError: IOException) {
            return checkLatestFromReleasePage(context, currentVersion, apiError)
        }
        val json = JSONObject(apiText)
        require(!json.optBoolean("draft", false)) { "GitHub 返回了草稿版本，暂时无法检查更新" }
        require(!json.optBoolean("prerelease", false)) { "GitHub 最新版本是预发布版本，暂不提供安装" }

        val tag = json.optString("tag_name")
        require(tag.startsWith("v")) { "Release 版本标签格式不正确：$tag" }
        val version = tag.removePrefix("v")
        require(version.matches(Regex("\\d+(?:\\.\\d+){1,3}"))) { "无法识别 Release 版本号：$tag" }

        val assets = json.optJSONArray("assets") ?: error("Release 没有附件")
        var apkName: String? = null
        var apkUrl: String? = null
        var checksumUrl: String? = null
        for (index in 0 until assets.length()) {
            val asset = assets.getJSONObject(index)
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (name == "hongguoTV-next-$tag-universal-release-signed.apk") {
                apkName = name
                apkUrl = url
            } else if (name == "hongguoTV-next-$tag-RELEASE-SHA256SUMS.txt") {
                checksumUrl = url
            }
        }

        val updateAvailable = compareVersions(version, currentVersion) > 0
        if (updateAvailable) {
            require(!apkName.isNullOrBlank() && !apkUrl.isNullOrBlank()) {
                "Release 缺少通用正式签名 APK"
            }
            require(!checksumUrl.isNullOrBlank()) { "Release 缺少 SHA-256 校验文件" }
            requireOfficialReleaseAsset(apkUrl, tag, apkName)
            requireOfficialReleaseAsset(checksumUrl, tag, "hongguoTV-next-$tag-RELEASE-SHA256SUMS.txt")
        }

        return AppUpdateInfo(
            version = version,
            releasePageUrl = json.optString("html_url"),
            releaseNotes = json.optString("body").trim(),
            apkFileName = apkName.orEmpty(),
            apkUrl = apkUrl.orEmpty(),
            checksumUrl = checksumUrl.orEmpty(),
            updateAvailable = updateAvailable,
        )
    }

    private fun checkLatestFromReleasePage(
        context: Context,
        currentVersion: String,
        apiError: IOException,
    ): AppUpdateInfo {
        val response = openGithubResponse(context, LATEST_RELEASE_PAGE, "text/html", "latest_release_page_fallback")
        try {
            val tag = parseLatestReleaseTag(response.finalUrl)
            val version = tag.removePrefix("v")
            val updateAvailable = compareVersions(version, currentVersion) > 0
            val apkName = "hongguoTV-next-$tag-universal-release-signed.apk"
            val checksumName = "hongguoTV-next-$tag-RELEASE-SHA256SUMS.txt"
            val apkUrl = "$RELEASE_DOWNLOAD_BASE/$tag/$apkName"
            val checksumUrl = "$RELEASE_DOWNLOAD_BASE/$tag/$checksumName"
            return AppUpdateInfo(
                version = version,
                releasePageUrl = response.finalUrl.toString(),
                releaseNotes = "已使用 GitHub 官方 Release 页面备用方式完成版本检查；API 回退原因：${apiError.javaClass.simpleName}。",
                apkFileName = if (updateAvailable) apkName else "",
                apkUrl = if (updateAvailable) apkUrl else "",
                checksumUrl = if (updateAvailable) checksumUrl else "",
                updateAvailable = updateAvailable,
            )
        } finally {
            response.connection.disconnect()
        }
    }

    internal fun parseLatestReleaseTag(finalUrl: URL): String {
        UpdateTls.validateGithubHttpsUrl(finalUrl)
        require(finalUrl.host.equals("github.com", ignoreCase = true)) { "Release 页面不是 github.com" }
        val parts = finalUrl.path.trimEnd('/').split("/")
        require(
            parts.size == 6 &&
                parts[1] == "xiaobei206" &&
                parts[2] == "hongguoTV-next" &&
                parts[3] == "releases" &&
                parts[4] == "tag",
        ) { "GitHub 未将 latest 页面重定向到此仓库的正式版本页" }
        val tag = parts[5]
        require(tag.startsWith("v") && tag.removePrefix("v").matches(Regex("\\d+(?:\\.\\d+){1,3}"))) {
            "无法识别 GitHub Release 版本标签"
        }
        return tag
    }

    private fun requireOfficialReleaseAsset(urlValue: String, tag: String, fileName: String) {
        val url = UpdateTls.validateGithubHttpsUrl(URL(urlValue))
        val expectedPath = "/xiaobei206/hongguoTV-next/releases/download/$tag/$fileName"
        require(url.host.equals("github.com", ignoreCase = true) && url.path == expectedPath) {
            "Release 附件地址不是此仓库对应版本的官方 GitHub 下载地址"
        }
        require(url.query == null && url.ref == null) {
            "Release 附件初始地址不应包含额外查询参数或片段"
        }
    }

    fun downloadAndVerify(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (Int) -> Unit,
    ): File {
        require(update.updateAvailable) { "当前没有可下载的新版本" }
        requireOfficialReleaseAsset(update.apkUrl, "v"+update.version, update.apkFileName)
        requireOfficialReleaseAsset(update.checksumUrl, "v"+update.version, "hongguoTV-next-v"+update.version+"-RELEASE-SHA256SUMS.txt")
        val expectedHash = findExpectedHash(readText(context, update.checksumUrl, "text/plain", 64 * 1024, "release_checksum_download"), update.apkFileName)
        val directory = File(context.filesDir, "updates").apply {
            if (!exists() && !mkdirs()) error("无法创建更新下载目录")
        }
        val destination = File(directory, update.apkFileName)
        val temporary = File(directory, update.apkFileName + ".part")
        temporary.delete()

        val response = openGithubResponse(context, update.apkUrl, "application/octet-stream", "release_apk_download")
        val connection = response.connection

        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("下载 APK 失败：HTTP $status")
            val declaredSize = connection.contentLength.toLong()
            if (declaredSize > MAX_APK_BYTES) throw IOException("APK 文件超过 160 MiB 安全上限")
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastProgress = -1
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        if (downloaded > MAX_APK_BYTES) throw IOException("APK 文件超过 160 MiB 安全上限")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        if (declaredSize > 0L) {
                            val progress = ((downloaded * 100L) / declaredSize).toInt().coerceIn(0, 100)
                            if (progress != lastProgress) {
                                lastProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (downloaded <= 0L) throw IOException("下载到的 APK 文件为空")
            val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                throw IOException("APK SHA-256 校验失败，已拒绝安装")
            }
            if (destination.exists() && !destination.delete()) {
                throw IOException("无法替换旧的更新 APK 文件")
            }
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
            onProgress(100)
            return destination
        } catch (error: Throwable) {
            temporary.delete()
            if (containsNetworkFailure(error)) {
                recordNetworkFailure("release_apk_download_stream", response.finalUrl, error)
            }
            throw error
        } finally {
            connection.disconnect()
        }
    }

    fun startInstaller(context: Context, apkFile: File): UpdateInstallResult {
        require(apkFile.isFile && apkFile.length() > 0L) { "更新 APK 不存在或为空，请重新下载" }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return UpdateInstallResult.INSTALL_PERMISSION_SETTINGS_OPENED
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return UpdateInstallResult.INSTALLER_OPENED
    }

    private data class OpenedGithubConnection(
        val connection: HttpsURLConnection,
        val finalUrl: URL,
        val redirects: Int,
    )

    private fun openGithubResponse(
        context: Context,
        rawUrl: String,
        accept: String,
        stage: String,
    ): OpenedGithubConnection {
        var currentUrl = UpdateTls.validateGithubHttpsUrl(URL(rawUrl))
        var redirects = 0
        while (true) {
            val connection = (currentUrl.openConnection() as HttpsURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
                sslSocketFactory = UpdateTls.sslSocketFactory(context)
                hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
            }
            try {
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    if (redirects >= 5) throw IOException("GitHub 下载重定向次数超过安全上限")
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("GitHub 返回了缺少 Location 的重定向")
                    val nextUrl = UpdateTls.resolveGithubRedirect(currentUrl, location)
                    DebugCenter.record(
                        DebugCategory.UPDATE_INSTALL,
                        "更新网络重定向：stage=$stage; from=${currentUrl.host}; to=${nextUrl.host}; Android API=${Build.VERSION.SDK_INT}",
                    )
                    connection.disconnect()
                    currentUrl = nextUrl
                    redirects++
                    continue
                }
                if (status !in 200..299) {
                    DebugCenter.record(
                        DebugCategory.UPDATE_INSTALL,
                        "更新网络 HTTP 失败：stage=$stage; host=${currentUrl.host}; HTTP=$status; Android API=${Build.VERSION.SDK_INT}",
                    )
                    throw IOException("连接 GitHub 失败：HTTP $status")
                }
                DebugCenter.record(
                    DebugCategory.UPDATE_INSTALL,
                    "更新网络请求成功：stage=$stage; finalHost=${currentUrl.host}; redirects=$redirects; Android API=${Build.VERSION.SDK_INT}",
                )
                return OpenedGithubConnection(connection, currentUrl, redirects)
            } catch (error: Exception) {
                recordNetworkFailure(stage, currentUrl, error)
                connection.disconnect()
                throw error
            }
        }
    }

    private fun recordNetworkFailure(stage: String, url: URL, error: Throwable) {
        val chain = generateSequence(error as Throwable?) { it.cause }.take(10).toList()
        val types = chain.map { it.javaClass.simpleName.ifBlank { it.javaClass.name } }
        val tls = chain.any { it is SSLHandshakeException || it is SSLException || it is CertPathValidatorException }
        val dns = chain.any { it is UnknownHostException }
        val timeout = chain.any { it is SocketTimeoutException }
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "更新网络请求失败：stage=$stage; host=${url.host}; Android API=${Build.VERSION.SDK_INT}; " +
                "exceptionChain=${types.joinToString(">")}; tls=$tls; dns=$dns; timeout=$timeout",
        )
    }

    private fun containsNetworkFailure(error: Throwable): Boolean =
        generateSequence(error as Throwable?) { it.cause }.take(10).any {
            it is IOException || it is SSLException || it is CertPathValidatorException
        }

    private fun readText(
        context: Context,
        url: String,
        accept: String,
        maxBytes: Int,
        stage: String,
    ): String {
        val response = openGithubResponse(context, url, accept, stage)
        try {
            val output = ByteArrayOutputStream()
            response.connection.inputStream.use { input ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maxBytes) throw IOException("GitHub 返回的数据超过允许大小")
                    output.write(buffer, 0, count)
                }
            }
            return String(output.toByteArray(), Charsets.UTF_8)
        } catch (error: IOException) {
            recordNetworkFailure(stage + "_body", response.finalUrl, error)
            throw error
        } finally {
            response.connection.disconnect()
        }
    }

    private fun findExpectedHash(checksums: String, fileName: String): String {
        val line = checksums.lineSequence().firstOrNull { candidate ->
            val trimmed = candidate.trim()
            trimmed.endsWith("  $fileName") || trimmed.endsWith(" *$fileName")
        } ?: throw IOException("SHA-256 文件中找不到 APK 对应的校验值")
        val trimmed = line.trim()
        val hash = trimmed.substringBefore(Regex("\\s+").find(trimmed)?.value ?: " ")
        if (!hash.matches(Regex("[a-fA-F0-9]{64}"))) throw IOException("Release SHA-256 格式不正确")
        return hash
    }

    private fun compareVersions(left: String, right: String): Int {
        val leftParts = left.split(".").map { it.toIntOrNull() ?: 0 }
        val rightParts = right.split(".").map { it.toIntOrNull() ?: 0 }
        for (index in 0 until maxOf(leftParts.size, rightParts.size)) {
            val a = leftParts.getOrElse(index) { 0 }
            val b = rightParts.getOrElse(index) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }
}

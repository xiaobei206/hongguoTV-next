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
import java.net.HttpURLConnection
import java.net.URL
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

    fun checkLatest(currentVersion: String): AppUpdateInfo {
        val apiText = try {
            readText(RELEASE_API, "application/vnd.github+json", 64 * 1024)
        } catch (apiError: IOException) {
            return checkLatestFromReleasePage(currentVersion, apiError)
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
            require(apkUrl.startsWith("https://github.com/")) { "APK 下载地址不是可信的 GitHub 地址" }
            require(checksumUrl.startsWith("https://github.com/")) { "校验文件地址不是可信的 GitHub 地址" }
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

    private fun checkLatestFromReleasePage(currentVersion: String, apiError: IOException): AppUpdateInfo {
        val connection = (URL(LATEST_RELEASE_PAGE).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("HTTP $status")
            val finalUrl = connection.url
            val tag = parseLatestReleaseTag(finalUrl)
            val version = tag.removePrefix("v")
            val updateAvailable = compareVersions(version, currentVersion) > 0
            val apkName = "hongguoTV-next-$tag-universal-release-signed.apk"
            val checksumName = "hongguoTV-next-$tag-RELEASE-SHA256SUMS.txt"
            val apkUrl = "$RELEASE_DOWNLOAD_BASE/$tag/$apkName"
            val checksumUrl = "$RELEASE_DOWNLOAD_BASE/$tag/$checksumName"
            return AppUpdateInfo(
                version = version,
                releasePageUrl = finalUrl.toString(),
                releaseNotes = "已使用 GitHub 官方 Release 页面备用方式完成版本检查；API 回退原因：${apiError.javaClass.simpleName}。",
                apkFileName = if (updateAvailable) apkName else "",
                apkUrl = if (updateAvailable) apkUrl else "",
                checksumUrl = if (updateAvailable) checksumUrl else "",
                updateAvailable = updateAvailable,
            )
        } catch (fallbackError: Exception) {
            val apiDetail = apiError.message.orEmpty().replace(Regex("[\\r\\n]+"), " ").take(180)
            val fallbackDetail = fallbackError.message.orEmpty().replace(Regex("[\\r\\n]+"), " ").take(180)
            throw IOException(
                "GitHub API 查询失败（${apiError.javaClass.simpleName}: $apiDetail）；" +
                    "官方 Release 页面备用查询也失败（${fallbackError.javaClass.simpleName}: $fallbackDetail）",
                fallbackError,
            )
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseLatestReleaseTag(finalUrl: URL): String {
        require(finalUrl.protocol.equals("https", ignoreCase = true)) { "Release 页面不是 HTTPS" }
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

    fun downloadAndVerify(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (Int) -> Unit,
    ): File {
        require(update.updateAvailable) { "当前没有可下载的新版本" }
        val expectedHash = findExpectedHash(readText(update.checksumUrl, "text/plain", 64 * 1024), update.apkFileName)
        val directory = File(context.filesDir, "updates").apply {
            if (!exists() && !mkdirs()) error("无法创建更新下载目录")
        }
        val destination = File(directory, update.apkFileName)
        val temporary = File(directory, update.apkFileName + ".part")
        temporary.delete()

        val connection = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/octet-stream")
        }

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

    private fun readText(url: String, accept: String, maxBytes: Int): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", accept)
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("连接 GitHub 失败：HTTP $status")
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > maxBytes) throw IOException("GitHub 返回的数据超过允许大小")
                    output.write(buffer, 0, count)
                }
            }
            return String(output.toByteArray(), Charsets.UTF_8)
        } finally {
            connection.disconnect()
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

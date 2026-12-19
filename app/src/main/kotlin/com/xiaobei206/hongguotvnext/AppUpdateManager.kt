package com.xiaobei206.hongguotvnext

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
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
import java.io.InterruptedIOException
import java.net.URL
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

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
    SESSION_SUBMITTED,
    FALLBACK_REQUIRED,
}

internal class InterruptibleDisconnectGuard(
    private val ownerThread: Thread = Thread.currentThread(),
    private val disconnect: () -> Unit,
) : AutoCloseable {
    private val active = AtomicBoolean(true)
    private val monitorThread = Thread({
        try {
            while (active.get()) {
                if (ownerThread.isInterrupted) {
                    if (active.compareAndSet(true, false)) runCatching { disconnect() }
                    return@Thread
                }
                Thread.sleep(25L)
            }
        } catch (_: InterruptedException) {
            // close() interrupts the monitor so it exits without waiting for another poll.
        }
    }, "hongguotv-update-disconnect-watch").apply {
        isDaemon = true
        start()
    }

    override fun close() {
        active.set(false)
        monitorThread.interrupt()
    }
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
    internal const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    internal const val ACTION_INSTALL_UI_STATUS =
        "com.xiaobei206.hongguotvnext.action.INSTALL_UI_STATUS"
    internal const val EXTRA_INSTALL_STATUS_MESSAGE = "install_status_message"
    internal const val EXTRA_INSTALL_FALLBACK_REQUIRED = "install_fallback_required"
    private const val INSTALL_PREFS = "update_install_state"
    private const val KEY_FALLBACK_REQUIRED = "fallback_required"
    private const val KEY_SESSION_ID = "pending_session_id"
    private const val KEY_SESSION_STATE = "pending_session_state"
    private const val KEY_SESSION_STARTED = "pending_session_started"
    private const val KEY_VERIFIED_APK_PATH = "verified_apk_path"
    private const val KEY_VERIFIED_APK_SHA256 = "verified_apk_sha256"
    private const val SESSION_TIMEOUT_MS = 60_000L

    fun checkLatest(context: Context, currentVersion: String): AppUpdateInfo {
        val apiText = try {
            readText(context, RELEASE_API, "application/vnd.github+json", 64 * 1024, "release_api_check")
        } catch (apiError: IOException) {
            if (apiError is InterruptedIOException && Thread.currentThread().isInterrupted) throw apiError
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
        val disconnectGuard = InterruptibleDisconnectGuard { connection.disconnect() }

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
                        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("更新下载已取消")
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
            if (declaredSize > 0L && downloaded != declaredSize) {
                throw IOException("APK 下载不完整：收到 $downloaded / $declaredSize 字节")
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
            context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_VERIFIED_APK_PATH, destination.absolutePath)
                .putString(KEY_VERIFIED_APK_SHA256, actualHash)
                .apply()
            DebugCenter.recordCritical(
                DebugCategory.UPDATE_INSTALL,
                "安装包下载并校验成功：name=${destination.name}; bytes=${destination.length()}; sha256_verified=true",
            )
            // Only a newly verified package may be used; remove stale packages to reclaim app-private storage.
            directory.listFiles()?.forEach { old ->
                if (old.isFile && old.name != destination.name &&
                    (old.name.endsWith(".apk", ignoreCase = true) || old.name.endsWith(".part", ignoreCase = true))
                ) {
                    runCatching { old.delete() }
                }
            }
            return destination
        } catch (error: Throwable) {
            temporary.delete()
            val normalized = normalizeCancellationIo(error)
            if (normalized === error && error !is InterruptedIOException && containsNetworkFailure(error)) {
                recordNetworkFailure("release_apk_download_stream", response.finalUrl, error)
            }
            throw normalized
        } finally {
            disconnectGuard.close()
            connection.disconnect()
        }
    }

    fun startInstaller(context: Context, apkFile: File): UpdateInstallResult {
        require(apkFile.isFile && apkFile.length() > 0L) { "更新 APK 不存在或为空，请重新下载" }
        val startedAt = SystemClock.elapsedRealtime()
        val apkPath = runCatching { apkFile.canonicalPath }.getOrDefault(apkFile.absolutePath)
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "安装环境：brand=${Build.BRAND}; model=${Build.MODEL}; android=${Build.VERSION.RELEASE}; api=${Build.VERSION.SDK_INT}; app=${BuildConfig.VERSION_NAME}; apk=$apkPath; bytes=${apkFile.length()}",
        )
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_FALLBACK_REQUIRED, false)
            .putString(KEY_SESSION_STATE, "none")
            .apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(settingsIntent)
                recordInstallAttempt("permission-settings", "package", "opened", startedAt, null)
                UpdateInstallResult.INSTALL_PERMISSION_SETTINGS_OPENED
            } catch (error: Exception) {
                recordInstallAttempt("permission-settings", "package", "failed", startedAt, error)
                markFallbackRequired(context, "无法打开未知来源安装授权页面：${describe(error)}")
                UpdateInstallResult.FALLBACK_REQUIRED
            }
        }

        for (scheme in installSchemeOrderForSdk(Build.VERSION.SDK_INT)) {
            when (scheme) {
                "file" -> {
                    try {
                        val legacyCopy = copyToLegacyExternalCache(context, apkFile)
                        val fileUri = Uri.fromFile(legacyCopy)
                        if (tryLaunchInstallerIntent(
                                context, "legacy-file-action-view", Intent.ACTION_VIEW, fileUri, "file",
                            )
                        ) return UpdateInstallResult.INSTALLER_OPENED

                        if (tryLaunchInstallerIntent(
                                context, "legacy-file-action-install-package",
                                Intent.ACTION_INSTALL_PACKAGE, fileUri, "file",
                            )
                        ) return UpdateInstallResult.INSTALLER_OPENED
                    } catch (error: Exception) {
                        recordInstallAttempt("legacy-file-copy", "file", "failed", startedAt, error)
                    }
                }

                "content" -> {
                    val contentUri = runCatching {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
                    }.onFailure { error ->
                        recordInstallAttempt("content-file-provider", "content", "failed", startedAt, error)
                    }.getOrNull()

                    if (contentUri != null) {
                        if (tryLaunchInstallerIntent(
                                context, "content-action-view", Intent.ACTION_VIEW, contentUri, "content",
                            )
                        ) return UpdateInstallResult.INSTALLER_OPENED

                        if (tryLaunchInstallerIntent(
                                context, "content-action-install-package",
                                Intent.ACTION_INSTALL_PACKAGE, contentUri, "content",
                            )
                        ) return UpdateInstallResult.INSTALLER_OPENED
                    } else {
                        recordInstallAttempt("content-action-install-package", "content", "skipped-no-provider-uri", startedAt, null)
                    }
                }

                "session" -> {
                    return try {
                        val sessionId = submitPackageInstallerSession(context, apkFile)
                        recordInstallAttempt("package-installer-session", "session", "submitted-session-$sessionId", startedAt, null)
                        UpdateInstallResult.SESSION_SUBMITTED
                    } catch (error: Exception) {
                        recordInstallAttempt("package-installer-session", "session", "failed", startedAt, error)
                        markFallbackRequired(context, "PackageInstaller 会话失败：${describe(error)}")
                        UpdateInstallResult.FALLBACK_REQUIRED
                    }
                }
            }
        }
        markFallbackRequired(context, "未找到可用的系统安装入口")
        return UpdateInstallResult.FALLBACK_REQUIRED
    }

    internal fun extractReleaseApkVersion(fileName: String): String? =
        Regex("""^hongguoTV-next-v(\d+(?:\.\d+){1,3})-universal-release-signed\.apk$""")
            .matchEntire(fileName)?.groupValues?.get(1)

    fun loadVerifiedUpdateApk(context: Context): File? {
        val preferences = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
        val path = preferences.getString(KEY_VERIFIED_APK_PATH, null) ?: return null
        val expectedHash = preferences.getString(KEY_VERIFIED_APK_SHA256, null) ?: return null
        val updatesDirectory = File(context.filesDir, "updates").canonicalFile
        val candidate = runCatching { File(path).canonicalFile }.getOrNull()
        val validLocation = candidate != null &&
            candidate.parentFile == updatesDirectory &&
            candidate.name.startsWith("hongguoTV-next-v") &&
            candidate.name.endsWith("-universal-release-signed.apk")
        if (!validLocation || candidate == null || !candidate.isFile || candidate.length() <= 0L) {
            preferences.edit().remove(KEY_VERIFIED_APK_PATH).remove(KEY_VERIFIED_APK_SHA256).apply()
            return null
        }
        val apkVersion = extractReleaseApkVersion(candidate.name)
        if (apkVersion == null || compareVersions(apkVersion, BuildConfig.VERSION_NAME) <= 0) {
            candidate.delete()
            context.externalCacheDir?.let { root ->
                cleanupTemporaryUpdateCopies(File(root, "updates"))
            }
            preferences.edit()
                .remove(KEY_VERIFIED_APK_PATH)
                .remove(KEY_VERIFIED_APK_SHA256)
                .putBoolean(KEY_FALLBACK_REQUIRED, false)
                .apply()
            return null
        }
        val actualHash = runCatching { sha256(candidate) }.getOrNull()
        if (actualHash == null || !actualHash.equals(expectedHash, ignoreCase = true)) {
            DebugCenter.recordCritical(
                DebugCategory.UPDATE_INSTALL,
                "已缓存安装包复核失败：name=${candidate.name}; sha256_match=false; 原文件保留但不再提供安装",
            )
            preferences.edit().remove(KEY_VERIFIED_APK_PATH).remove(KEY_VERIFIED_APK_SHA256).apply()
            return null
        }
        return candidate
    }

    internal fun shouldUseLegacyFileUriFallback(sdkInt: Int): Boolean = sdkInt < Build.VERSION_CODES.N

    /** API 23 installers may silently accept content:// but fail to present an install confirmation UI. */
    internal fun installSchemeOrderForSdk(sdkInt: Int): List<String> =
        if (shouldUseLegacyFileUriFallback(sdkInt)) {
            listOf("file", "content", "session")
        } else {
            listOf("content", "session")
        }

    internal fun exportDestinationForSdk(sdkInt: Int): String =
        if (sdkInt >= Build.VERSION_CODES.Q) "media-store-downloads" else "permission-gated-download-then-saf"

    private fun tryLaunchInstallerIntent(
        context: Context,
        stage: String,
        action: String,
        uri: Uri,
        scheme: String,
    ): Boolean {
        val startedAt = SystemClock.elapsedRealtime()
        val intent = Intent(action).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (scheme == "content") addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(intent)
            recordInstallAttempt(stage, scheme, "opened", startedAt, null)
            true
        } catch (error: ActivityNotFoundException) {
            recordInstallAttempt(stage, scheme, "no-matching-activity", startedAt, error)
            false
        } catch (error: SecurityException) {
            recordInstallAttempt(stage, scheme, "security-denied", startedAt, error)
            false
        } catch (error: Exception) {
            recordInstallAttempt(stage, scheme, "failed", startedAt, error)
            false
        }
    }

    private fun copyToLegacyExternalCache(context: Context, apkFile: File): File {
        val root = context.externalCacheDir
            ?: throw IOException("Android 6 外部缓存目录不可用")
        val directory = File(root, "updates")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("无法创建 Android 6 外部缓存更新目录")
        }
        val destination = File(directory, apkFile.name)
        copyFileAndVerify(apkFile, destination)
        cleanupTemporaryUpdateCopies(directory, keepFileName = destination.name)
        return destination
    }

    private fun cleanupTemporaryUpdateCopies(directory: File, keepFileName: String? = null) {
        directory.listFiles()?.forEach { old ->
            if (old.isFile && old.name != keepFileName &&
                (old.name.endsWith(".apk", ignoreCase = true) ||
                    old.name.endsWith(".copying", ignoreCase = true))
            ) {
                runCatching { old.delete() }
            }
        }
    }

    private fun submitPackageInstallerSession(context: Context, apkFile: File): Int {
        val installer = context.packageManager.packageInstaller
        val previousSessionId = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SESSION_ID, -1)
        if (previousSessionId >= 0) runCatching { installer.abandonSession(previousSessionId) }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apkFile.length())
        }
        val sessionId = installer.createSession(params)
        var session: PackageInstaller.Session? = null
        try {
            val openedSession = installer.openSession(sessionId)
            session = openedSession
            apkFile.inputStream().buffered().use { input ->
                openedSession.openWrite("base.apk", 0L, apkFile.length()).use { output ->
                    input.copyTo(output, 64 * 1024)
                    openedSession.fsync(output)
                }
            }

            val callbackIntent = Intent(context, PackageInstallStatusReceiver::class.java).apply {
                action = PackageInstallStatusReceiver.ACTION_SESSION_STATUS
                putExtra(PackageInstallStatusReceiver.EXTRA_SESSION_ID, sessionId)
            }
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val callback = PendingIntent.getBroadcast(context, sessionId, callbackIntent, pendingFlags)
            val now = System.currentTimeMillis()
            context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_SESSION_ID, sessionId)
                .putString(KEY_SESSION_STATE, "pending")
                .putLong(KEY_SESSION_STARTED, now)
                .putBoolean(KEY_FALLBACK_REQUIRED, false)
                .apply()

            openedSession.commit(callback.intentSender)
            openedSession.close()
            session = null

            Handler(Looper.getMainLooper()).postDelayed({
                val preferences = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
                val stillPending = preferences.getInt(KEY_SESSION_ID, -1) == sessionId &&
                    preferences.getString(KEY_SESSION_STATE, "") == "pending"
                if (stillPending) {
                    markSessionFailure(
                        context,
                        sessionId,
                        "PackageInstaller 在 ${SESSION_TIMEOUT_MS / 1000} 秒内没有返回状态回调；可导出已校验 APK 人工安装",
                    )
                }
            }, SESSION_TIMEOUT_MS)
            return sessionId
        } catch (error: Exception) {
            runCatching { session?.abandon() }
            runCatching { session?.close() }
            runCatching { installer.abandonSession(sessionId) }
            context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SESSION_STATE, "failed")
                .apply()
            throw error
        }
    }

    internal fun isFallbackRequired(context: Context): Boolean {
        val preferences = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
        val sessionId = preferences.getInt(KEY_SESSION_ID, -1)
        if (sessionId >= 0 &&
            preferences.getString(KEY_SESSION_STATE, "") == "pending" &&
            System.currentTimeMillis() - preferences.getLong(KEY_SESSION_STARTED, 0L) > SESSION_TIMEOUT_MS
        ) {
            markSessionFailure(
                context, sessionId,
                "PackageInstaller 状态回调超时；可导出已校验 APK 人工安装",
            )
        }
        return context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_FALLBACK_REQUIRED, false)
    }

    internal fun markSessionConfirmationOpened(context: Context, sessionId: Int) {
        if (!isCurrentSession(context, sessionId)) return
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SESSION_STATE, "awaiting-user-confirmation")
            .apply()
        val message = "PackageInstaller 已打开系统安装确认界面，请在电视上确认安装"
        DebugCenter.recordCritical(DebugCategory.UPDATE_INSTALL, "安装尝试：4-package-installer-session; result=confirmation-opened; session=$sessionId")
        notifyInstallUi(context, message, false)
    }

    internal fun markSessionSuccess(context: Context, sessionId: Int, statusMessage: String?) {
        if (!isCurrentSession(context, sessionId)) return
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SESSION_STATE, "success")
            .putBoolean(KEY_FALLBACK_REQUIRED, false)
            .apply()
        val message = "系统安装会话已报告安装成功${statusMessage?.takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""}"
        DebugCenter.recordCritical(DebugCategory.UPDATE_INSTALL, "安装尝试：4-package-installer-session; result=success; session=$sessionId; statusMessage=${statusMessage.orEmpty()}")
        notifyInstallUi(context, message, false)
    }

    internal fun markSessionFailure(context: Context, sessionId: Int, reason: String) {
        if (!isCurrentSession(context, sessionId)) return
        markFallbackRequired(context, reason, sessionId)
    }

    private fun isCurrentSession(context: Context, sessionId: Int): Boolean =
        context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SESSION_ID, -1) == sessionId

    private fun markFallbackRequired(context: Context, reason: String, sessionId: Int? = null) {
        val preferences = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
        if (sessionId != null && preferences.getInt(KEY_SESSION_ID, -1) != sessionId) return
        preferences.edit()
            .putBoolean(KEY_FALLBACK_REQUIRED, true)
            .putString(KEY_SESSION_STATE, "failed")
            .apply()
        DebugCenter.recordCritical(DebugCategory.UPDATE_INSTALL, "安装降级链结束：manual-export-required; reason=$reason")
        notifyInstallUi(context, "系统安装入口均未成功：$reason。已保留通过 SHA-256 校验的 APK，可导出后手动覆盖安装。", true)
    }

    private fun notifyInstallUi(context: Context, message: String, fallbackRequired: Boolean) {
        context.sendBroadcast(
            Intent(ACTION_INSTALL_UI_STATUS).setPackage(context.packageName)
                .putExtra(EXTRA_INSTALL_STATUS_MESSAGE, message)
                .putExtra(EXTRA_INSTALL_FALLBACK_REQUIRED, fallbackRequired),
        )
    }

    private fun recordInstallAttempt(
        stage: String,
        scheme: String,
        result: String,
        startedAt: Long,
        error: Throwable?,
    ) {
        val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
        val failure = error?.let { "; exception=${it.javaClass.name}; message=${describe(it)}" }.orEmpty()
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "安装尝试：stage=$stage; scheme=$scheme; result=$result; elapsedMs=$elapsed$failure",
        )
    }

    private fun describe(error: Throwable): String =
        error.message?.replace('\n', ' ')?.replace('\r', ' ')?.take(400)
            ?: error.javaClass.simpleName

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    fun exportToDownloads(context: Context, apkFile: File): String {
        require(apkFile.isFile && apkFile.length() > 0L) { "待导出的 APK 不存在或为空" }
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "此 Android 版本应使用系统文件选择器导出" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, apkFile.name)
            put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME_TYPE)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("系统无法创建公共 Download 安装包")
        try {
            val written = resolver.openOutputStream(uri, "w")
                ?: throw IOException("无法打开公共 Download 文件")
            written.use { output -> copyToOutputAndVerify(apkFile, output) }
            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, published, null, null)
            DebugCenter.recordCritical(
                DebugCategory.UPDATE_INSTALL,
                "安装包导出成功：target=Download; name=${apkFile.name}; bytes=${apkFile.length()}",
            )
            return "Download/${apkFile.name}"
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            DebugCenter.recordCritical(
                DebugCategory.UPDATE_INSTALL,
                "安装包导出失败：target=Download; exception=${error.javaClass.name}; message=${describe(error)}",
            )
            throw error
        }
    }

    @Suppress("DEPRECATION")
    fun exportToLegacyDownloads(context: Context, apkFile: File): String {
        require(apkFile.isFile && apkFile.length() > 0L) { "待导出的 APK 不存在或为空" }
        require(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        ) { "此 Android 版本不应直接写入传统公共 Download 目录" }
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!directory.isDirectory && !directory.mkdirs()) {
            throw IOException("无法创建公共 Download 目录；请授予存储权限或使用系统文件选择器")
        }
        val destination = File(directory, apkFile.name)
        copyFileAndVerify(apkFile, destination)
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "安装包导出成功：target=legacy-Download; path=${destination.absolutePath}; bytes=${destination.length()}",
        )
        return "Download/${apkFile.name}"
    }

    fun copyToDocumentUri(context: Context, apkFile: File, destination: Uri): String {
        require(apkFile.isFile && apkFile.length() > 0L) { "待导出的 APK 不存在或为空" }
        val output = context.contentResolver.openOutputStream(destination, "w")
            ?: throw IOException("系统文件选择器没有提供可写目标")
        output.use { target -> copyToOutputAndVerify(apkFile, target) }
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "安装包导出成功：target=SAF; uri=$destination; name=${apkFile.name}; bytes=${apkFile.length()}",
        )
        return destination.toString()
    }

    fun copyToExternalCache(context: Context, apkFile: File): String {
        require(apkFile.isFile && apkFile.length() > 0L) { "待导出的 APK 不存在或为空" }
        val root = context.externalCacheDir ?: context.cacheDir
        val directory = File(root, "updates")
        if (!directory.exists() && !directory.mkdirs()) throw IOException("无法创建备用安装包目录")
        val destination = File(directory, apkFile.name)
        copyFileAndVerify(apkFile, destination)
        cleanupTemporaryUpdateCopies(directory, keepFileName = destination.name)
        DebugCenter.recordCritical(
            DebugCategory.UPDATE_INSTALL,
            "安装包备用导出成功：target=external-cache; path=${destination.absolutePath}; bytes=${destination.length()}",
        )
        return destination.absolutePath
    }

    private fun copyToOutputAndVerify(source: File, output: java.io.OutputStream) {
        val expectedHash = sha256(source)
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        source.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                digest.update(buffer, 0, count)
                copied += count
            }
        }
        output.flush()
        val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (copied != source.length() || !actualHash.equals(expectedHash, true)) {
            throw IOException("导出安装包复制后长度或 SHA-256 不一致")
        }
    }

    private fun copyFileAndVerify(source: File, destination: File) {
        val expectedHash = sha256(source)
        val temporary = File(destination.parentFile, destination.name + ".copying")
        temporary.delete()
        source.inputStream().buffered().use { input ->
            temporary.outputStream().buffered().use { output ->
                val copied = input.copyTo(output, 64 * 1024)
                if (copied != source.length()) throw IOException("复制安装包时长度不一致")
            }
        }
        if (temporary.length() != source.length() || !sha256(temporary).equals(expectedHash, true)) {
            temporary.delete()
            throw IOException("备用安装包复制后 SHA-256 不一致")
        }
        if (destination.exists() && !destination.delete()) {
            temporary.delete()
            throw IOException("无法替换旧的备用安装包")
        }
        if (!temporary.renameTo(destination)) {
            temporary.copyTo(destination, overwrite = true)
            temporary.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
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
            val disconnectGuard = InterruptibleDisconnectGuard { connection.disconnect() }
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
                val normalized = normalizeCancellationIo(error)
                if (normalized === error && !(error is InterruptedIOException && Thread.currentThread().isInterrupted)) recordNetworkFailure(stage, currentUrl, error)
                connection.disconnect()
                throw normalized
            } finally {
                disconnectGuard.close()
            }
        }
    }

    private fun normalizeCancellationIo(error: Throwable): Throwable {
        if (Thread.currentThread().isInterrupted &&
            error !is InterruptedIOException &&
            error !is java.util.concurrent.CancellationException
        ) {
            return InterruptedIOException("更新请求已取消").apply { initCause(error) }
        }
        return error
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
        val disconnectGuard = InterruptibleDisconnectGuard { response.connection.disconnect() }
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
            val normalized = normalizeCancellationIo(error)
            if (normalized === error && !(error is InterruptedIOException && Thread.currentThread().isInterrupted)) recordNetworkFailure(stage + "_body", response.finalUrl, error)
            throw normalized
        } finally {
            disconnectGuard.close()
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

    internal fun compareVersions(left: String, right: String): Int {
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

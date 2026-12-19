package com.xiaobei206.hongguotvnext

import android.content.Context
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionHandler
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

enum class DebugCategory(
    val preferenceKey: String,
    val title: String,
    val logFileName: String,
) {
    APP_DATA("debug_app_data", "应用 / SDK / 数据", "app-data.log"),
    PLAYBACK("debug_playback", "播放", "playback.log"),
    HANDOFF("debug_handoff", "局域网接力", "handoff.log"),
    UPDATE_INSTALL("debug_update_install", "更新与安装", "update-install.log"),
}

enum class DebugVerbosity(
    val id: String,
    val title: String,
    val summary: String,
    val exportLimitPerCategory: Int,
) {
    COMPACT("compact", "精简模式", "只记录里程碑、解码器协商、切集与异常；每类导出最近 40 条。", 40),
    DETAILED("detailed", "详尽模式", "额外记录高频状态、单次分片传输和详细回执；每类导出最近 250 条。", 250);

    companion object {
        fun fromId(id: String?): DebugVerbosity =
            values().firstOrNull { it.id == id } ?: COMPACT
    }
}

enum class DebugPreset(
    val title: String,
    val verbosity: DebugVerbosity,
    val categories: Set<DebugCategory>,
) {
    DAILY_COMPACT("日常精简", DebugVerbosity.COMPACT, setOf(DebugCategory.PLAYBACK, DebugCategory.HANDOFF)),
    PLAYBACK_DECODE("查播放解码", DebugVerbosity.DETAILED, setOf(DebugCategory.PLAYBACK)),
    HANDOFF_DEBUG("查接力", DebugVerbosity.DETAILED, setOf(DebugCategory.HANDOFF)),
    UPDATE_DEBUG("查更新安装", DebugVerbosity.DETAILED, setOf(DebugCategory.UPDATE_INSTALL)),
}

/**
 * Opt-in, bounded diagnostic event storage.
 * No event is sampled or persisted while its category is disabled.
 */
object DebugCenter {
    private const val PREFS = "diagnostic_debug_preferences"
    private const val KEY_VERBOSITY = "debug_verbosity"
    private const val MAX_FILE_BYTES = 512L * 1024L
    private const val MAX_REPORT_BYTES = 160 * 1024
    private const val MAX_EVENT_CHARS = 1_200
    private const val MAX_QUEUE = 256

    private val queryRegex = Regex("(?i)(https?://[^\\s?]+)\\?[^\\s]+")
    private val identityRegex = Regex("(?i)(device[_ -]?id|profile[_ -]?id|anonymous[_ -]?(?:id|device)|identity)(\\s*[:=]\\s*)[^\\s,;]+")
    private val uuidRegex = Regex("\\b[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\\b")
    private val secretRegex = Regex("(?i)(authorization|cookie|token|password|secret|signature|sign)(\\s*[:=]\\s*)[^\\s,;]+")
    private val bearerRegex = Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/-]+=*")
    private val logTimestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)

    /** Fixed-width millisecond timestamp with local offset so logs align with snapshot times and sort cleanly. */
    internal fun formatLogTimestamp(
        instant: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = instant.atZone(zone).format(logTimestampFormatter)

    /** Parses both new local-offset timestamps and legacy UTC Instant timestamps (with or without millis). */
    internal fun parseLogTimestampMillis(line: String): Long? {
        val prefix = line.substringBefore(" [", "").trim()
        if (prefix.isEmpty()) return null
        return runCatching {
            OffsetDateTime.parse(prefix, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: runCatching {
            Instant.parse(prefix).toEpochMilli()
        }.getOrNull()
    }

    /** Short, non-reversible identifier digest for correlating LAN handoff logs without leaking raw UUIDs. */
    fun shortFingerprint(value: String?): String {
        val clean = value?.trim().orEmpty()
        if (clean.isEmpty()) return "none"
        return runCatching {
            MessageDigest.getInstance("SHA-256")
                .digest(clean.toByteArray(StandardCharsets.UTF_8))
                .take(3)
                .joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }
        }.getOrDefault("err")
    }

    /** Safe exception class chain without raw error messages that might contain sensitive URLs. */
    fun errorTypeChain(error: Throwable?): String {
        if (error == null) return "none"
        val types = mutableListOf<String>()
        var current: Throwable? = error
        while (current != null && types.size < 6) {
            types += current.javaClass.name
            val next = current.cause
            if (next === current) break
            current = next
        }
        return types.joinToString(" <- ")
    }

    data class LogOverview(
        val lines: List<String>,
        val counts: Map<DebugCategory, Int>,
        val storageBytes: Long,
    )

    private val lock = Any()
    @Volatile private var appContext: Context? = null
    @Volatile private var appDataEnabled = false
    @Volatile private var playbackEnabled = false
    @Volatile private var handoffEnabled = false
    @Volatile private var updateInstallEnabled = false
    @Volatile private var currentVerbosity = DebugVerbosity.COMPACT

    /** Called lazily when app/SDK diagnostics are enabled after application startup. */
    @Volatile var onAppDataDebugEnabled: (() -> Unit)? = null

    private val writerLazy = lazy {
        ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS,
            ArrayBlockingQueue(MAX_QUEUE),
            { task -> Thread(task, "HongguoDebugWriter").apply { isDaemon = true } },
            RejectedExecutionHandler { task, executor ->
                if (!executor.isShutdown) {
                    executor.queue.poll()
                    executor.queue.offer(task)
                }
            },
        )
    }
    private val writer: ThreadPoolExecutor get() = writerLazy.value

    fun initialize(context: Context) {
        val application = context.applicationContext
        appContext = application
        val preferences = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        appDataEnabled = preferences.getBoolean(DebugCategory.APP_DATA.preferenceKey, false)
        playbackEnabled = preferences.getBoolean(DebugCategory.PLAYBACK.preferenceKey, false)
        handoffEnabled = preferences.getBoolean(DebugCategory.HANDOFF.preferenceKey, false)
        updateInstallEnabled = preferences.getBoolean(DebugCategory.UPDATE_INSTALL.preferenceKey, false)
        currentVerbosity = DebugVerbosity.fromId(preferences.getString(KEY_VERBOSITY, DebugVerbosity.COMPACT.id))
    }

    fun isEnabled(category: DebugCategory): Boolean = when (category) {
        DebugCategory.APP_DATA -> appDataEnabled
        DebugCategory.PLAYBACK -> playbackEnabled
        DebugCategory.HANDOFF -> handoffEnabled
        DebugCategory.UPDATE_INSTALL -> updateInstallEnabled
    }

    fun verbosity(): DebugVerbosity = currentVerbosity

    fun setVerbosity(next: DebugVerbosity) {
        currentVerbosity = next
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()?.putString(KEY_VERBOSITY, next.id)?.apply()
    }

    fun applyPreset(preset: DebugPreset) {
        setVerbosity(preset.verbosity)
        DebugCategory.values().forEach { setEnabled(it, it in preset.categories) }
    }

    fun enabledCategories(): Set<DebugCategory> =
        DebugCategory.values().filterTo(linkedSetOf(), ::isEnabled)

    fun setEnabled(category: DebugCategory, enabled: Boolean) {
        val context = appContext ?: return
        if (isEnabled(category) == enabled) return
        if (enabled) {
            setFlag(category, true)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(category.preferenceKey, true).commit()
            if (category == DebugCategory.APP_DATA || category == DebugCategory.PLAYBACK) {
                onAppDataDebugEnabled?.invoke()
            }
            enqueue(category, "DEBUG 已开启", force = true)
        } else {
            enqueue(category, "DEBUG 已关闭", force = true)
            setFlag(category, false)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(category.preferenceKey, false).commit()
        }
    }

    fun record(category: DebugCategory, message: String) {
        if (!isEnabled(category)) return
        enqueue(category, message, force = false)
    }

    /** High-frequency events are omitted in compact mode. */
    fun recordVerbose(category: DebugCategory, message: String) {
        if (currentVerbosity != DebugVerbosity.DETAILED) return
        record(category, message)
    }

    /** Persist lifecycle/update checkpoints before Android may kill this process. */
    fun recordCritical(category: DebugCategory, message: String) {
        if (!isEnabled(category)) return
        enqueue(category, message, force = false)
        flushPendingWrites()
    }

    fun startNewSession() {
        for (category in enabledCategories()) record(category, "新的诊断会话开始")
    }

    fun readLogs(
        categories: Set<DebugCategory> = DebugCategory.values().toSet(),
        limitPerCategory: Int? = null,
    ): List<String> {
        flushPendingWrites()
        val root = logDirectory() ?: return emptyList()
        val result = mutableListOf<Triple<Long, Int, String>>()
        var order = 0
        synchronized(lock) {
            for (category in categories) {
                val categoryLines = mutableListOf<String>()
                val files = listOf(
                    File(root, category.logFileName + ".1"),
                    File(root, category.logFileName),
                )
                for (file in files) {
                    if (!file.isFile) continue
                    runCatching { categoryLines.addAll(file.readLines(StandardCharsets.UTF_8)) }
                }
                val kept = if (limitPerCategory != null && categoryLines.size > limitPerCategory) {
                    categoryLines.takeLast(limitPerCategory.coerceAtLeast(0))
                } else categoryLines
                kept.forEach { line ->
                    result += Triple(parseLogTimestampMillis(line) ?: Long.MAX_VALUE, order++, line)
                }
            }
        }
        return result.sortedWith(compareBy<Triple<Long, Int, String>>({ it.first }, { it.second })).map { it.third }
    }

    fun readOverview(): LogOverview {
        flushPendingWrites()
        val root = logDirectory() ?: return LogOverview(emptyList(), emptyMap(), 0L)
        val merged = mutableListOf<Triple<Long, Int, String>>()
        val counts = LinkedHashMap<DebugCategory, Int>()
        var bytes = 0L
        var order = 0
        synchronized(lock) {
            for (category in DebugCategory.values()) {
                var count = 0
                val files = listOf(
                    File(root, category.logFileName + ".1"),
                    File(root, category.logFileName),
                )
                for (file in files) {
                    if (!file.isFile) continue
                    bytes += file.length()
                    runCatching {
                        file.readLines(StandardCharsets.UTF_8).forEach { line ->
                            count++
                            merged += Triple(parseLogTimestampMillis(line) ?: Long.MAX_VALUE, order++, line)
                        }
                    }
                }
                counts[category] = count
            }
        }
        return LogOverview(
            merged.sortedWith(compareBy<Triple<Long, Int, String>>({ it.first }, { it.second })).map { it.third },
            counts,
            bytes,
        )
    }

    fun logCounts(): Map<DebugCategory, Int> =
        DebugCategory.values().associateWith { category ->
            readCategoryFiles(category).sumOf { it.size }
        }

    fun storageBytes(): Long {
        val root = logDirectory() ?: return 0L
        return synchronized(lock) {
            DebugCategory.values().sumOf { category ->
                listOf(
                    File(root, category.logFileName),
                    File(root, category.logFileName + ".1"),
                ).sumOf { if (it.isFile) it.length() else 0L }
            }
        }
    }

    fun clearAll() {
        val clear = Runnable {
            val root = logDirectory() ?: return@Runnable
            synchronized(lock) {
                DebugCategory.values().forEach { category ->
                    File(root, category.logFileName).delete()
                    File(root, category.logFileName + ".1").delete()
                }
            }
        }
        if (writerLazy.isInitialized()) {
            runCatching { writer.submit(clear).get(5, TimeUnit.SECONDS) }
        } else clear.run()
    }

    fun buildReport(snapshot: String, categories: Set<DebugCategory>): String {
        val mode = currentVerbosity
        val logs = readLogs(categories, limitPerCategory = mode.exportLimitPerCategory)
        val header = buildString {
            appendLine("BEIXIAOGUO_DIAG_V1")
            appendLine("app=hongguoTV-next version=${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) platform=android-tv api=${android.os.Build.VERSION.SDK_INT}")
            appendLine("mode=${mode.id} domains=${categories.joinToString(",") { it.name.lowercase(Locale.US) }.ifBlank { "none" }}")
            appendLine()
            appendLine(snapshot.trim())
            appendLine()
            appendLine("===== DEBUG 事件日志 =====")
            appendLine("模式：${mode.title}（每类上限 ${mode.exportLimitPerCategory} 条）· 启用分类：${categories.joinToString { it.title }.ifBlank { "无（仅本次手动快照）" }}")
            appendLine("日志条数：${logs.size}")
        }
        val full = header + if (logs.isEmpty()) {
            "当前没有已采集的 DEBUG 事件。\n"
        } else logs.joinToString(separator = "\n", postfix = "\n")
        if (full.toByteArray(StandardCharsets.UTF_8).size <= MAX_REPORT_BYTES) return full

        val notice = "[日志已截断：为符合局域网投送限制，保留最近的事件记录。]\n"
        val budget = (MAX_REPORT_BYTES -
            header.toByteArray(StandardCharsets.UTF_8).size -
            notice.toByteArray(StandardCharsets.UTF_8).size).coerceAtLeast(0)
        val kept = keepRecentLogsBalancedByCategory(logs, categories, budget)
        return header + notice + kept.joinToString(separator = "\n", postfix = "\n")
    }


    internal fun keepRecentLogsBalancedByCategory(
        logs: List<String>,
        categories: Set<DebugCategory>,
        totalByteBudget: Int,
    ): List<String> {
        if (logs.isEmpty() || categories.isEmpty() || totalByteBudget <= 0) return emptyList()
        val perCategoryBudget = totalByteBudget / categories.size
        val selected = BooleanArray(logs.size)
        var selectedBytes = 0

        for (category in categories) {
            var categoryBytes = 0
            for (index in logs.indices.reversed()) {
                val line = logs[index]
                val encodedCategory = line.substringAfter(" [", "").substringBefore("] ")
                if (encodedCategory != category.title) continue
                val lineBytes = (line + "\n").toByteArray(StandardCharsets.UTF_8).size
                if (categoryBytes + lineBytes > perCategoryBudget) break
                selected[index] = true
                categoryBytes += lineBytes
                selectedBytes += lineBytes
            }
        }

        // Use unused category budget without allowing a busy category to starve others.
        if (selectedBytes < totalByteBudget) {
            for (index in logs.indices.reversed()) {
                if (selected[index]) continue
                val lineBytes = (logs[index] + "\n").toByteArray(StandardCharsets.UTF_8).size
                if (selectedBytes + lineBytes > totalByteBudget) continue
                selected[index] = true
                selectedBytes += lineBytes
            }
        }
        return logs.indices.filter { selected[it] }.map { logs[it] }
    }

    private fun enqueue(category: DebugCategory, message: String, force: Boolean) {
        if (!force && !isEnabled(category)) return
        val safeMessage = sanitize(message).take(MAX_EVENT_CHARS)
        val line = "${formatLogTimestamp()} [${category.title}] $safeMessage\n"
        runCatching {
            writer.execute {
                val root = logDirectory() ?: return@execute
                val file = File(root, category.logFileName)
                synchronized(lock) {
                    root.mkdirs()
                    val bytes = line.toByteArray(StandardCharsets.UTF_8)
                    if (file.isFile && file.length() + bytes.size > MAX_FILE_BYTES) {
                        val previous = File(root, category.logFileName + ".1")
                        previous.delete()
                        file.renameTo(previous)
                    }
                    file.appendBytes(bytes)
                }
            }
        }
    }

    private fun flushPendingWrites() {
        if (!writerLazy.isInitialized()) return
        runCatching { writer.submit {}.get(3, TimeUnit.SECONDS) }
    }

    private fun readCategoryFiles(category: DebugCategory): List<List<String>> {
        val root = logDirectory() ?: return emptyList()
        val files = listOf(
            File(root, category.logFileName + ".1"),
            File(root, category.logFileName),
        )
        return synchronized(lock) {
            files.filter { it.isFile }.map { file ->
                runCatching { file.readLines(StandardCharsets.UTF_8) }.getOrDefault(emptyList())
            }
        }
    }

    private fun logDirectory(): File? = appContext?.let { File(it.filesDir, "debug-logs") }

    private fun setFlag(category: DebugCategory, enabled: Boolean) {
        when (category) {
            DebugCategory.APP_DATA -> appDataEnabled = enabled
            DebugCategory.PLAYBACK -> playbackEnabled = enabled
            DebugCategory.HANDOFF -> handoffEnabled = enabled
            DebugCategory.UPDATE_INSTALL -> updateInstallEnabled = enabled
        }
    }

    private fun sanitize(input: String): String {
        var value = input.replace('\r', ' ').replace('\n', ' ').trim()
        value = queryRegex.replace(value, "$1?<query-redacted>")
        value = identityRegex.replace(value, "$1$2<redacted>")
        value = uuidRegex.replace(value, "<id-redacted>")
        value = secretRegex.replace(value, "$1$2<redacted>")
        value = bearerRegex.replace(value, "$1<redacted>")
        return value
    }
}

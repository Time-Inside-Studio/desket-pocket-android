package app.desket.pocket

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Structured diagnostic logger aligned with desket PC `desket-diagnostics` schema v2.
 * Persists redacted JSONL records under `filesDir/platform-diagnostics/<runId>-<bootId>/0.jsonl`
 * with size-based rotation and a thread-safe in-memory tail for UI preview.
 */
internal object DiagnosticLogger {
    const val FORMAT = "desket-diagnostics"
    const val SCHEMA_VERSION = 2
    private const val MAX_FILE_BYTES = 5L * 1024 * 1024
    private const val MAX_FILES = 4
    private const val MAX_LINE_BYTES = 16 * 1024
    private const val MAX_MEMORY_EVENTS = 200

    enum class Level(val wire: String) {
        Trace("trace"),
        Debug("debug"),
        Info("info"),
        Warn("warn"),
        Error("error"),
        Fatal("fatal"),
    }

    enum class Category(val wire: String) {
        Action("action"),
        Business("business"),
        State("state"),
        System("system"),
        Error("error"),
        Performance("performance"),
        Recovery("recovery"),
    }

    enum class Status(val wire: String) {
        Started("started"),
        Succeeded("succeeded"),
        Rejected("rejected"),
        Failed("failed"),
        Cancelled("cancelled"),
        Stopped("stopped"),
        Partial("partial"),
    }

    data class Entry(
        val sequence: Long,
        val utcTime: String,
        val level: Level,
        val category: Category,
        val status: Status,
        val module: String,
        val code: String,
        val redactedJson: String,
        val rawJson: String,
        val errorCode: String? = null,
    )

    private val runId: String = UUID.randomUUID().toString()
    private val processBootId: String = UUID.randomUUID().toString()
    private val startMonotonicMs: Long = SystemClock.elapsedRealtime()
    private val sequence = AtomicLong(0L)
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "desket-diagnostics").apply { isDaemon = true }
    }
    private val lock = Any()
    private val memoryEntries = ArrayDeque<Entry>(MAX_MEMORY_EVENTS)
    @Volatile
    private var logDir: File? = null
    @Volatile
    private var activeFileIndex = 0
    @Volatile
    private var onChangeListener: (() -> Unit)? = null
    @Volatile
    private var writeFailure: String? = null
    private var rootDir: File? = null

    private val sensitiveKeyPattern = Regex(
        "(token|secret|key|password|authorization|cookie|bearer|prompt|message|content|url|address|peer|path|email|phone)",
        RegexOption.IGNORE_CASE,
    )
    private val urlPattern = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val bearerPattern = Regex("(Bearer\\s+)\\S+", RegexOption.IGNORE_CASE)
    private val codePattern = Regex("^[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+$")

    private val isoFormat: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }

    fun init(context: Context) {
        val dir = File(context.applicationContext.filesDir, "platform-diagnostics/$runId-$processBootId")
        runCatching { dir.mkdirs() }
        rootDir = File(context.applicationContext.filesDir, "platform-diagnostics")
        logDir = dir
        info(
            module = "app.lifecycle",
            code = "app.started",
            category = Category.System,
            status = Status.Succeeded,
            details = mapOf(
                "version" to BuildConfig.VERSION_NAME,
                "build" to BuildConfig.VERSION_CODE,
                "core" to BuildConfig.DESKET_CORE,
                "sdk" to android.os.Build.VERSION.SDK_INT,
            ),
        )
    }

    fun setOnChangeListener(listener: (() -> Unit)?) {
        onChangeListener = listener
    }

    fun info(
        module: String,
        code: String,
        category: Category = Category.State,
        status: Status = Status.Succeeded,
        details: Map<String, Any?> = emptyMap(),
        scope: Map<String, String> = emptyMap(),
    ) = log(Level.Info, category, status, module, code, details, scope, null)

    fun trace(module: String, code: String, details: Map<String, Any?> = emptyMap(), scope: Map<String, String> = emptyMap()) =
        log(Level.Trace, Category.State, Status.Succeeded, module, code, details, scope, null)

    fun debug(module: String, code: String, details: Map<String, Any?> = emptyMap(), scope: Map<String, String> = emptyMap()) =
        log(Level.Debug, Category.State, Status.Succeeded, module, code, details, scope, null)

    fun warn(
        module: String,
        code: String,
        category: Category = Category.System,
        status: Status = Status.Partial,
        details: Map<String, Any?> = emptyMap(),
        scope: Map<String, String> = emptyMap(),
        error: Throwable? = null,
    ) = log(Level.Warn, category, status, module, code, details, scope, error)

    fun error(
        module: String,
        code: String,
        error: Throwable?,
        category: Category = Category.Error,
        status: Status = Status.Failed,
        details: Map<String, Any?> = emptyMap(),
        scope: Map<String, String> = emptyMap(),
    ) = log(Level.Error, category, status, module, code, details, scope, error)

    fun fatal(module: String, code: String, error: Throwable? = null, details: Map<String, Any?> = emptyMap(), scope: Map<String, String> = emptyMap()) =
        log(Level.Fatal, Category.Error, Status.Failed, module, code, details, scope, error)

    fun log(
        level: Level,
        category: Category,
        status: Status,
        module: String,
        code: String,
        details: Map<String, Any?> = emptyMap(),
        scope: Map<String, String> = emptyMap(),
        error: Throwable? = null,
    ) {
        val normalizedCode = normalizeCode(code)
        val seq = sequence.incrementAndGet()
        val now = isoFormat.get()!!.format(Date())
        val monotonicMs = (SystemClock.elapsedRealtime() - startMonotonicMs).coerceAtLeast(0L)
        val eventId = UUID.randomUUID().toString()
        val redactedFields = mutableListOf<String>()

        val safeDetails = JSONObject()
        val rawDetails = JSONObject()
        details.forEach { (k, v) ->
            if (v == null) return@forEach
            val strVal = v.toString()
            rawDetails.put(k, strVal.take(240))
            if (sensitiveKeyPattern.containsMatchIn(k)) {
                safeDetails.put(k, "[redacted]")
                redactedFields.add("details.$k")
            } else {
                val sanitized = redactText(strVal)
                if (sanitized != strVal) redactedFields.add("details.$k")
                safeDetails.put(k, when (v) {
                    is Boolean, is Int, is Long, is Double, is Float -> v
                    else -> sanitized.take(240)
                })
            }
        }

        val safeScope = JSONObject()
        val allowedScopeKeys = setOf(
            "traceId", "spanId", "parentSpanId", "instanceId", "profileId",
            "worldId", "characterId", "packageId", "packageVersion", "incidentId", "buildId",
        )
        scope.forEach { (k, v) ->
            if (k in allowedScopeKeys && v.isNotBlank()) {
                safeScope.put(k, v.take(96))
            }
        }

        val errCode = error?.let {
            val raw = it.message.orEmpty()
            Regex("HTTP [1-5][0-9]{2}").find(raw)?.value?.lowercase(Locale.US)?.replace(" ", ".")
                ?: it.javaClass.simpleName
        }

        fun buildRecord(redact: Boolean): String {
            val root = JSONObject()
                .put("format", FORMAT)
                .put("schemaVersion", SCHEMA_VERSION)
                .put("eventId", eventId)
                .put("runId", runId)
                .put("processBootId", processBootId)
                .put("utcTime", now)
                .put("monotonicMs", monotonicMs)
                .put("sequence", seq)
                .put("level", level.wire)
                .put("category", category.wire)
                .put("status", status.wire)
                .put("process", "host")
                .put("module", module)
                .put("code", normalizedCode)
                .put("details", if (redact) safeDetails else rawDetails)
            if (safeScope.length() > 0) root.put("scope", safeScope)
            if (redactedFields.isNotEmpty() && redact) {
                root.put("redactedFields", JSONArray(redactedFields.distinct()))
            }
            if (error != null) {
                val errObj = JSONObject()
                    .put("type", error.javaClass.simpleName)
                    .put("code", errCode ?: "unknown")
                val msg = error.message.orEmpty()
                if (msg.isNotBlank()) {
                    errObj.put("message", if (redact) redactText(msg).take(160) else msg.take(240))
                }
                error.cause?.let { cause ->
                    errObj.put("cause", JSONObject().put("code", cause.javaClass.simpleName))
                }
                root.put("error", errObj)
            }
            return root.toString().take(MAX_LINE_BYTES)
        }

        val redactedJson = buildRecord(redact = true)
        val rawJson = buildRecord(redact = false)
        val entry = Entry(
            sequence = seq,
            utcTime = now,
            level = level,
            category = category,
            status = status,
            module = module,
            code = normalizedCode,
            redactedJson = redactedJson,
            rawJson = rawJson,
            errorCode = errCode,
        )

        synchronized(lock) {
            if (memoryEntries.size >= MAX_MEMORY_EVENTS) memoryEntries.removeFirst()
            memoryEntries.addLast(entry)
        }

        io.execute {
            persist(redactedJson)
        }
        onChangeListener?.invoke()
    }

    private fun persist(line: String) {
        val dir = logDir ?: return
        try {
            if (!dir.exists() && !dir.mkdirs()) throw java.io.IOException("日志目录创建失败")
            var target = File(dir, "$activeFileIndex.jsonl")
            if (target.exists() && target.length() + line.length + 1 > MAX_FILE_BYTES) {
                activeFileIndex = (activeFileIndex + 1) % MAX_FILES
                target = File(dir, "$activeFileIndex.jsonl")
                target.writeText("", Charsets.UTF_8)
            }
            target.appendText(line + "\n", Charsets.UTF_8)
            writeFailure = null
        } catch (error: Throwable) {
            writeFailure = error.javaClass.simpleName
        }
    }

    fun snapshot(): List<Entry> = synchronized(lock) { memoryEntries.toList().asReversed() }

    fun errorCount(): Int = synchronized(lock) {
        memoryEntries.count { it.level == Level.Error || it.level == Level.Fatal }
    }

    fun warnCount(): Int = synchronized(lock) {
        memoryEntries.count { it.level == Level.Warn }
    }

    fun totalCount(): Int = synchronized(lock) { memoryEntries.size }

    fun diskUsageBytes(): Long {
        val dir = logDir ?: return 0L
        return runCatching {
            dir.listFiles()?.sumOf { it.length() } ?: 0L
        }.getOrDefault(0L)
    }

    fun exportJsonl(redact: Boolean): String {
        val lines = linkedMapOf<String, String>()
        fun add(line: String) { runCatching { JSONObject(line).optString("eventId") }.getOrNull()?.takeIf { it.isNotBlank() }?.let { lines[it] = line } }
        rootDir?.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { runDir ->
            runDir.listFiles()?.filter { it.extension == "jsonl" }?.sortedBy { it.name }?.forEach { file -> file.useLines { rows -> rows.forEach { row -> if (row.isNotBlank()) add(row) } } }
        }
        synchronized(lock) { memoryEntries.forEach { add(if (redact) it.redactedJson else it.rawJson) } }
        return lines.values.joinToString("\n")
    }

    fun historyRuns(): List<String> = rootDir?.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() }?.map { it.name } ?: emptyList()
    fun writeFailure(): String? = writeFailure
    fun latestErrorSummary(): String? = synchronized(lock) {
        memoryEntries.firstOrNull { it.level == Level.Error || it.level == Level.Fatal }?.let { "${it.code}（${it.status.wire}）" }
    }

    fun clear() {
        synchronized(lock) { memoryEntries.clear() }
        io.execute {
            rootDir?.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
            activeFileIndex = 0
            writeFailure = null
        }
        onChangeListener?.invoke()
    }

    private fun normalizeCode(raw: String): String {
        val lower = raw.lowercase(Locale.US).replace(Regex("[^a-z0-9.-]"), ".").trim('.')
        val collapsed = lower.replace(Regex("\\.{2,}"), ".")
        return if (codePattern.matches(collapsed)) collapsed else "app.event.$collapsed".take(64).trimEnd('.')
    }

    private fun redactText(input: String): String {
        var out = urlPattern.replace(input, "https://[redacted]")
        out = bearerPattern.replace(out, "$1[redacted]")
        return out
    }
}

internal typealias RuntimeLogger = DiagnosticLogger

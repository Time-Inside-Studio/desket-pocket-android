package app.desket.pocket

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import androidx.javascriptengine.JavaScriptSandbox
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.io.FileNotFoundException
import java.text.BreakIterator
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal fun json(vararg entries: Pair<String, Any?>) = JSONObject().apply {
    for ((key, value) in entries) put(key, value ?: JSONObject.NULL)
}

internal class PocketProfile(context: Context, characterId: String) {
    // Preview reads and bridge writes can use different AtomicFile instances for one profile.
    private companion object { val fileLock = Any() }
    private val file = AtomicFile(File(context.filesDir, "pocket-profile-$characterId.json"))

    fun load(): JSONObject? = try {
        val bytes = synchronized(fileLock) { file.readFully() }
        JSONObject(bytes.toString(Charsets.UTF_8))
    } catch (error: FileNotFoundException) {
        if (file.baseFile.exists()) throw error
        null
    }

    fun save(snapshot: JSONObject) = synchronized(fileLock) {
        val stream = file.startWrite()
        try {
            stream.write(snapshot.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
}

internal interface CoreIsolate : AutoCloseable {
    val backend: String
    suspend fun evaluate(script: String): String
    suspend fun awaitString(expression: String): String = evaluate(expression)
}

private const val EMBEDDED_CORE_SHA256 = "04d766e31966f51891923e59a35d04b9bcaab2f283bd39aa4c581faa1a1357da"
private const val EMBEDDED_AUTHORITY_SHA256 = "1258483790765e74e8deee3621c54ae89e285a92d37736244c6d588f5e79aec0"

// Each bridge owns a separate JS heap. Only the packaged scripts execute here.
internal class EmbeddedIsolate : CoreIsolate {
    override val backend = "quickjs"
    private val js = QuickJs.create(Dispatchers.Default)

    init {
        try {
            // QuickJS has no Intl.Segmenter. Android's character iterator also uses UTF-16 offsets.
            val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
            js.function<String, String>("pocketGraphemeEnds") { text ->
                iterator.setText(text)
                buildString {
                    append("[0")
                    var end = iterator.next()
                    while (end != BreakIterator.DONE) {
                        append(',').append(end)
                        end = iterator.next()
                    }
                    append(']')
                }
            }
        } catch (failure: Throwable) {
            js.close()
            throw failure
        }
    }

    override suspend fun evaluate(script: String) = js.evaluate<String>(script)
    override suspend fun awaitString(expression: String) = js.evaluate<String>("await ($expression)")
    override fun close() = js.close()
}

internal class CoreSandbox(private val context: Context) : AutoCloseable {
    // Bound service startup and the Promise probe share this part of the command timeout.
    private companion object { const val SYSTEM_PROBE_MS = 5_000L }

    private var sandbox: JavaScriptSandbox? = null
    private val creation = Mutex()
    private var embedded = false

    private suspend fun systemIsolate(): CoreIsolate? {
        if (!JavaScriptSandbox.isSupported()) return null
        val host = sandbox ?: JavaScriptSandbox.createConnectedInstanceAsync(context).awaitResult { it.close() }
        try {
            if (!host.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN)) return null
            val isolate = host.createIsolate()
            val supported = try {
                isolate.evaluateJavaScriptAsync("Promise.resolve(typeof globalThis.Intl?.Segmenter)").awaitResult()
            } catch (failure: Throwable) {
                isolate.close()
                throw failure
            }
            if (supported != "function") {
                isolate.close()
                return null
            }
            sandbox = host
            return object : CoreIsolate {
                override val backend = "androidx"
                override suspend fun evaluate(script: String) = isolate.evaluateJavaScriptAsync(script).awaitResult()
                override fun close() = isolate.close()
            }
        } finally {
            if (sandbox !== host) host.close()
        }
    }

    private suspend fun newIsolate(): CoreIsolate = creation.withLock {
        if (!embedded) {
            val system = try {
                withTimeoutOrNull(SYSTEM_PROBE_MS) { systemIsolate() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
            if (system != null) return@withLock system
            embedded = true
            DiagnosticLogger.info("pocket.runtime", "engine.fallback", details = mapOf("backend" to "quickjs"))
        }
        try {
            EmbeddedIsolate()
        } catch (error: LinkageError) {
            throw IllegalStateException("当前环境无法加载内置运行组件，请检查应用安装包", error)
        }
    }

    suspend fun modelBridge(connection: ModelConnection): CoreBridge {
        val isolate = newIsolate()
        return try { CoreBridge.prepare(context, isolate, connection, "model") }
        catch (error: Throwable) { isolate.close(); throw error }
    }

    suspend fun prompt(method: String, params: JSONObject, connection: ModelConnection): JSONObject = newIsolate().use { isolate ->
        val bridge = CoreBridge.prepare(context, isolate, connection, "group")
        checkNotNull(bridge.call(method, params).view)
    }

    suspend fun open(character: CharacterAssets, connection: ModelConnection, textOnly: Boolean = false): Pair<CoreBridge, CoreBridge.Result> {
        val isolate = newIsolate()
        try {
            return CoreBridge.open(context, isolate, character, connection, textOnly)
        } catch (failure: Throwable) {
            isolate.close()
            throw failure
        }
    }

    override fun close() {
        sandbox?.close()
        sandbox = null
    }
}

internal class CoreBridge private constructor(
    private val isolate: CoreIsolate,
    private val profile: TranscriptStore,
    private val connection: ModelConnection,
    private val characterId: String,
) : AutoCloseable {
    val backend get() = isolate.backend
    @Volatile var disconnect: (() -> Unit)? = null
    fun interruptRequest() { disconnect?.invoke() }
    private var nextId = 0L
    private var serviceBase = ""
    private var serviceProtocol = "chat"
    private var serviceId = ""

    // One transport at a time per character. The next encode replaces any cancelled decoder.
    suspend fun wire(method: String, input: JSONObject): JSONObject {
        val argument = provideArgument(json("method" to method, "input" to input))
        val result = readOutput("PocketHost.wire($argument)")
        check(!result.optBoolean("invalid")) { "模型回复中断或格式无效，请重新发送" }
        return result
    }

    data class Result(val view: JSONObject?, val presentation: List<JSONObject>)

    suspend fun call(method: String, params: JSONObject = JSONObject(), current: () -> Boolean = { true }, onDraft: (String) -> Unit = {}): Result = withContext(Dispatchers.Default) {
        val id = ++nextId
        DiagnosticLogger.info("core.command", "core.command.started", category = DiagnosticLogger.Category.Business, status = DiagnosticLogger.Status.Started, details = mapOf("method" to method))
        val input = withContext(Dispatchers.IO) {
            profile.retry()
            profile.validateSync(method, params)
            when {
                method == "backup.export" -> json("records" to profile.backupRecords())
                method == "session.history" && params.optInt("offset") > 0 -> profile.history(params.getInt("offset"))
                else -> params
            }
        }
        val packet = json("id" to id, "method" to method, "params" to input)
        val clock = json("wall" to System.currentTimeMillis(), "mono" to SystemClock.elapsedRealtime(), "revision" to profile.revision)
        val started = SystemClock.elapsedRealtime()
        val argument = provideArgument(packet)
        var output = readOutput("PocketHost.receive($argument, $clock)")
        val preparedMs = SystemClock.elapsedRealtime() - started
        var requests = 0
        while (output.has("transport") || output.has("deliveryMs")) {
            if (!current()) {
                output = readOutput("PocketHost.transportResult({superseded:true})")
                continue
            }
            if (output.has("deliveryMs")) {
                val interrupted = CompletableDeferred<Unit>()
                disconnect = { interrupted.complete(Unit) }
                try {
                    if (current()) withTimeoutOrNull(output.getLong("deliveryMs")) { interrupted.await() }
                } finally { disconnect = null }
                val result = if (current() && !interrupted.isCompleted) "{}" else "{superseded:true}"
                output = readOutput("PocketHost.transportResult($result, " + System.currentTimeMillis() + ")")
                continue
            }
            val modelRequest = output.getJSONObject("transport")
            val context = output.optJSONObject("diagnostics")?.optJSONObject("contextChars")
            context?.put("contextReadyMs", preparedMs)
            check(++requests <= 2) { "本轮查询次数已达上限" }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val batch = StringBuilder()
                    var lastFlush = 0L
                    var previous = ""
                    val remaining = 30_000L - (SystemClock.elapsedRealtime() - started)
                    check(remaining > 0) { "等待回复超时" }
                    fun checkTarget() {
                        val current = connection.view()
                        check(current.optBoolean("enabled") && current.optString("activeProviderId") == serviceId &&
                            current.optString("protocol") == serviceProtocol && current.optString("baseUrl") == serviceBase &&
                            (context == null || current.optString("model") == modelRequest.optString("model"))) { "模型设置已更新" }
                    }
                    suspend fun flush() {
                        if (batch.isEmpty()) return
                        checkTarget()
                        lastFlush = SystemClock.elapsedRealtime()
                        val argument = provideArgument(json("text" to batch.toString()))
                        batch.clear()
                        val draft = isolate.evaluate(
                            "PocketHost.transportDelta($argument.text, ${System.currentTimeMillis()})"
                        )
                        if (draft.isNotBlank() && context != null && !context.has("firstTextMs")) {
                            context.put("firstTextMs", SystemClock.elapsedRealtime() - started)
                        }
                        if (draft != previous) {
                            previous = draft
                            withContext(Dispatchers.Main) { onDraft(draft) }
                        }
                    }
                    val response = connection.request(modelRequest, characterId, method, expectedBase = serviceBase,
                        context = context, timeout = remaining.toInt(), bridge = this@CoreBridge, expectedProtocol = serviceProtocol,
                        expectedId = serviceId) { delta ->
                        batch.append(delta)
                        if (SystemClock.elapsedRealtime() - lastFlush > 50 || batch.length >= 8192) flush()
                    }
                    flush()
                    checkTarget()
                    response
                }.fold(
                    onSuccess = { json("body" to it) },
                    onFailure = { json("error" to (it.localizedMessage ?: "模型连接失败"), "httpStatus" to (it as? ChatHttpError)?.status) },
                )
            }
            val reply = if (current()) result else json("superseded" to true)
            output = readOutput("PocketHost.transportResult(${provideArgument(reply)}, ${System.currentTimeMillis()})")
        }
        val packets = output.getJSONArray("packets")
        var response: JSONObject? = null
        val presentation = buildList {
            for (index in 0 until packets.length()) {
                val received = packets.getJSONObject(index)
                if (received.optString("method") == "presentation.event") add(received.getJSONObject("params"))
                if (received.optLong("id") == id) {
                    check(response == null) { "收到重复的 Core 回执" }
                    response = received
                }
            }
        }
        val reply = checkNotNull(response) { "缺少 Core 回执" }
        if (reply.has("error")) throw CommandRejected(reply.getString("error"))
        output.optJSONObject("save")?.let { snapshot ->
            withContext(Dispatchers.IO) { profile.save(snapshot) }
        }
        if (method == "backup.restore") return@withContext call("backup.committed", current = current)
        if (method == "runtime.start" || method == "model.settings") {
            val settings = if (method == "runtime.start") params.optJSONObject("modelSettings") else params
            serviceProtocol = settings?.optString("protocol", "chat") ?: "chat"
            serviceId = settings?.optString("activeProviderId").orEmpty()
        }
        when (method) {
            "runtime.start" -> serviceBase = params.optJSONObject("modelSettings")?.optString("baseUrl").orEmpty()
            "model.settings" -> serviceBase = params.optString("baseUrl")
        }
        DiagnosticLogger.info("core.command", "core.command.succeeded", category = DiagnosticLogger.Category.Business, details = mapOf("method" to method, "requests" to requests, "durationMs" to (SystemClock.elapsedRealtime() - started)))
        Result(reply.optJSONObject("result")?.also(profile::decorate), presentation)
    }

    private suspend fun provideArgument(value: JSONObject): String {
        val text = value.toString()
        if (text.length <= 24_000) return "JSON.parse(${JSONObject.quote(text)})"
        pushChunks(isolate, text)
        return "JSON.parse(coreSource.splice(0).join(''))"
    }

    private suspend fun readOutput(expression: String): JSONObject {
        val length = isolate.awaitString("PocketHost.stage($expression)").toInt()
        check(length in 1..40_000_000) { "Core 响应大小超限" }
        val contents = StringBuilder(length)
        while (contents.length < length) {
            val chunk = isolate.evaluate("PocketHost.read(${contents.length})")
            check(chunk.isNotEmpty()) { "Core 响应不完整" }
            contents.append(chunk)
        }
        return JSONObject(contents.toString())
    }

    override fun close() = isolate.close()

    companion object {
        suspend fun open(context: Context, isolate: CoreIsolate, character: CharacterAssets,
                         connection: ModelConnection, textOnly: Boolean): Pair<CoreBridge, Result> = withContext(Dispatchers.IO) {
            val bridge = prepare(context, isolate, connection, character.entry.id)
            val params = json("textOnly" to textOnly, "pack" to character.pack, "instanceId" to UUID.randomUUID().toString(),
                "assetRevision" to character.revision, "saved" to bridge.profile.load(),
                "storage" to "sqlite-v1", "revision" to bridge.profile.revision, "modelSettings" to connection.view())
            bridge to bridge.call("runtime.start", params)
        }

        suspend fun prepare(context: Context, isolate: CoreIsolate, connection: ModelConnection, id: String): CoreBridge = withContext(Dispatchers.IO) {
            val assets = context.assets
            val vendor = JSONObject(assets.open("vendor.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
            val source = assets.open("desket-core.js").use { it.readBytes() }
            val authority = assets.open("authority.json").use { it.readBytes() }
            check(vendor.getString("coreSha256") == EMBEDDED_CORE_SHA256 && source.sha256() == EMBEDDED_CORE_SHA256) {
                "Core 摘要校验失败"
            }
            check(vendor.getString("authoritySha256") == EMBEDDED_AUTHORITY_SHA256 &&
                authority.sha256() == EMBEDDED_AUTHORITY_SHA256) { "根授权摘要校验失败" }

            val adapter = assets.open("pocket-host.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
            pushChunks(isolate, source.toString(Charsets.UTF_8))
            isolate.evaluate("(0, eval)(coreSource.splice(0).join('')); 'ready';")
            isolate.evaluate("$adapter\n;'ready';")
            CoreBridge(isolate, TranscriptStore(context, id), connection, id)
        }

        private suspend fun pushChunks(isolate: CoreIsolate, script: String) {
            isolate.evaluate("globalThis.coreSource = []; 'ready';")
            var start = 0
            while (start < script.length) {
                var end = (start + 32_768).coerceAtMost(script.length)
                if (end < script.length && script[end - 1].isHighSurrogate()) end--
                val chunk = JSONObject.quote(script.substring(start, end))
                isolate.evaluate("coreSource.push($chunk); 'ready';")
                start = end
            }
        }
    }
}

internal class CommandRejected(message: String) : Exception(message)

private suspend fun <Value> ListenableFuture<Value>.awaitResult(abandoned: (Value) -> Unit = {}): Value =
    suspendCancellableCoroutine { continuation ->
        addListener({
            val result = runCatching { get() }.recoverCatching { error ->
                throw (error as? ExecutionException)?.cause ?: error
            }
            result.onSuccess { value -> continuation.resume(value) { _, cancelled, _ -> abandoned(cancelled) } }
            result.onFailure { error -> continuation.resumeWith(Result.failure(error)) }
        }, Executor { it.run() })
        continuation.invokeOnCancellation { cancel(false) }
    }

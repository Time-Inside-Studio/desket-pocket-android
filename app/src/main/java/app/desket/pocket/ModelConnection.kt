package app.desket.pocket

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.File
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject

internal class ModelConnection(context: Context) {
    private val settings = context.getSharedPreferences("pocket-model", Context.MODE_PRIVATE)
    val usage = UsageJournal(context.noBackupFilesDir)
    private val alias = "desket-pocket-model-v1"

    private fun providerKey(id: String) = "secret:$id"
    private fun secretFor(id: String) = PocketSecret("$alias-$id")

    private fun providers(): MutableList<JSONObject> {
        val stored = settings.getString("providers", null)
        if (!stored.isNullOrBlank()) runCatching {
            val rows = JSONArray(stored)
            if (rows.length() > 0) return (0 until rows.length()).map { JSONObject(rows.getJSONObject(it).toString()) }.toMutableList()
        }
        val base = settings.getString("baseUrl", "").orEmpty()
        if (base.isBlank()) return mutableListOf()
        return mutableListOf(json(
            "id" to settings.getString("activeProviderId", "legacy").orEmpty().ifBlank { "legacy" },
            "name" to settings.getString("providerName", "当前服务"),
            "baseUrl" to base, "model" to settings.getString("model", ""),
            "memoryModel" to settings.getString("memoryModel", ""),
            "enabled" to settings.getBoolean("enabled", false),
        ))
    }

    private fun hasKey(id: String): Boolean = settings.contains(providerKey(id)) || id == "legacy" && settings.contains("secret")

    private fun readKey(id: String): String? {
        val encrypted = settings.getString(providerKey(id), null)
            ?: if (id == "legacy") settings.getString("secret", null) else null
        return encrypted?.let { value ->
            runCatching { secretFor(id).decrypt(value) }.getOrElse { PocketSecret(alias).decrypt(value) }
        }
    }

    private fun activeProvider(rows: List<JSONObject> = providers()): JSONObject? {
        val active = settings.getString("activeProviderId", null)
        return rows.firstOrNull { it.optString("id") == active } ?: rows.firstOrNull()
    }

    private fun providerView(row: JSONObject): JSONObject = JSONObject(row.toString()).apply { remove("modelKeyVersion") }.put("hasKey", hasKey(row.optString("id")))

    private fun persist(rows: List<JSONObject>, activeId: String, editor: android.content.SharedPreferences.Editor = settings.edit()): JSONObject {
        val active = rows.firstOrNull { it.optString("id") == activeId } ?: rows.firstOrNull()
        editor.putString("providers", JSONArray(rows).toString()).putString("activeProviderId", active?.optString("id") ?: "")
        if (active == null) {
            editor.remove("baseUrl").remove("model").remove("memoryModel").putBoolean("enabled", false).remove("providerName")
        } else {
            editor.putString("baseUrl", active.optString("baseUrl"))
                .putString("model", active.optString("model"))
                .putString("memoryModel", active.optString("memoryModel"))
                .putBoolean("enabled", active.optBoolean("enabled"))
                .putString("providerName", active.optString("name", "当前服务"))
        }
        check(editor.commit()) { "模型配置保存失败" }
        return view()
    }

    fun view(): JSONObject {
        val rows = providers()
        val active = activeProvider(rows)
        return json(
            "baseUrl" to active?.optString("baseUrl").orEmpty(),
            "model" to active?.optString("model").orEmpty(),
            "memoryModel" to active?.optString("memoryModel").orEmpty(),
            "providerId" to active?.optString("id").orEmpty(),
            "providerName" to active?.optString("name", "当前服务").orEmpty(),
            "streaming" to settings.getBoolean("streaming", true),
            "enabled" to (active?.optBoolean("enabled") == true),
            "hasKey" to (active?.let { hasKey(it.optString("id")) } == true),
        ).put("activeProviderId", active?.optString("id").orEmpty())
            .put("providers", JSONArray(rows.map(::providerView)))
    }

    private fun version(row: JSONObject): String = row.optString("modelKeyVersion").ifEmpty {
        if (hasKey(row.getString("id"))) "0" else ""
    }

    fun exchangeKey(body: JSONObject): JSONObject {
        val rows = providers()
        val available = rows.filter { it.optString("baseUrl").isNotEmpty() }
        fun portable(row: JSONObject) = portableProviderId(row.getString("id"), row.getString("baseUrl"))
        if (body.getString("op") == "index") return json("providers" to JSONArray(available.map { row ->
            json("id" to portable(row), "baseUrl" to row.getString("baseUrl"), "version" to version(row))
        }))
        val target = available.singleOrNull { portable(it) == body.getString("id") && it.getString("baseUrl") == body.getString("baseUrl") }
            ?: error("模型服务已更改")
        origin(target.getString("baseUrl"))
        val id = target.getString("id")
        val previous = version(target)
        val next = body.getString("version")
        require(validKeyVersion(next)) { "密钥版本无效" }
        if (body.getString("op") == "get" && previous == next) {
            if (!hasKey(id)) return json("clear" to true)
            val key = readKey(id)
            check(!key.isNullOrBlank()) { "本机密钥不可用" }
            return json("apiKey" to key)
        }
        check(body.getString("op") == "put" && body.getString("expected") == previous && next > previous) { "密钥版本已变化" }
        val changes = settings.edit()
        if (body.optBoolean("clear")) {
            require(!body.has("apiKey") && next != "0")
            changes.remove(providerKey(id))
            if (id == "legacy") changes.remove("secret")
        } else {
            val key = body.getString("apiKey")
            require(key.isNotBlank() && key.length <= 4000 && key.none { it == '\r' || it == '\n' || it == '\u0000' }) { "密钥格式无效" }
            changes.putString(providerKey(id), secretFor(id).encrypt(key))
        }
        target.put("modelKeyVersion", next)
        persist(rows, checkNotNull(activeProvider(rows)).getString("id"), changes)
        return json("state" to "applied")
    }

    fun save(baseUrl: String, model: String, memoryModel: String, enabled: Boolean, apiKey: String, clear: Boolean, streaming: Boolean?,
             providerId: String? = null, providerName: String? = null): JSONObject {
        val base = baseUrl.trim().trimEnd('/')
        val name = model.trim()
        val typed = apiKey.trim()
        require(base.length <= 500 && name.length <= 500 && memoryModel.length <= 500 && typed.length <= 4000 && typed.none { it == '\r' || it == '\n' }) { "模型配置格式无效" }
        if (base.isNotEmpty()) origin(base)
        if (enabled) require(base.isNotEmpty() && name.isNotEmpty()) { "请填写接口地址和模型名称" }
        if (memoryModel.isNotBlank()) require(base.isNotEmpty()) { "请填写记忆总结所用的接口地址" }
        val rows = providers()
        val current = activeProvider(rows)
        val id = when {
            providerId == null -> current?.optString("id") ?: java.util.UUID.randomUUID().toString()
            providerId.isBlank() -> java.util.UUID.randomUUID().toString()
            else -> providerId
        }
        val target = rows.firstOrNull { it.optString("id") == id } ?: json("id" to id)
        val old = target.optString("baseUrl")
        val oldKey = readKey(id)
        if (typed.isEmpty() && !clear && oldKey != null && old != base) {
            require(old.isNotEmpty() && base.isNotEmpty() && origin(old) == origin(base)) { "服务域名已变更，请重新输入或清除密钥" }
        }
        target.put("name", providerName?.trim().orEmpty().ifBlank { target.optString("name", "当前服务") })
            .put("baseUrl", base).put("model", name).put("memoryModel", memoryModel.trim()).put("enabled", enabled)
        if (clear || typed.isNotEmpty()) target.put("modelKeyVersion", nextKeyVersion(version(target)))
        else if (old != base) target.remove("modelKeyVersion")
        val next = rows.filterNot { it.optString("id") == id }.toMutableList().apply { add(target) }
        val changes = settings.edit()
        if (streaming != null) changes.putBoolean("streaming", streaming)
        if (clear) { changes.remove(providerKey(id)); if (id == "legacy") changes.remove("secret") }
        else if (typed.isNotEmpty()) changes.putString(providerKey(id), secretFor(id).encrypt(typed))
        return persist(next, id, changes)
    }

    fun selectProvider(id: String): JSONObject {
        require(providers().any { it.optString("id") == id }) { "模型服务不存在" }
        return persist(providers(), id)
    }

    fun importPortable(value: JSONObject): JSONObject {
        val incoming = value.optJSONArray("providers")
        if (incoming == null) return save(value.getString("baseUrl"), value.getString("model"), value.getString("memoryModel"), value.getBoolean("enabled"), "", false, null)
        val clean = portableModel(value)
        val rows = clean.rows("providers")
        require(rows.isNotEmpty() && rows.size == incoming.length()) { "模型服务列表无效" }
        val local = providers()
        val requested = clean.getString("activeProviderId")
        var active = ""
        val next = rows.map { item ->
            val base = item.getString("baseUrl")
            val id = item.getString("id")
            val match = local.firstOrNull { portableProviderId(it.getString("id"), it.getString("baseUrl")) == id }
            val localId = match?.getString("id") ?: id
            check(!hasKey(localId) || match?.optString("baseUrl") == base) { "服务地址已变化，请先核对本机访问密钥" }
            if (match?.optString("baseUrl") == base && match.has("modelKeyVersion")) {
                item.put("modelKeyVersion", match.getString("modelKeyVersion"))
            }
            if (id == requested) active = localId
            item.put("id", localId)
        }
        check(local.none { old -> hasKey(old.getString("id")) && next.none { it.getString("id") == old.getString("id") } }) {
            "本机仍保存该服务的访问密钥，请先核对"
        }
        return persist(next, active)
    }

    suspend fun request(body: JSONObject, character: String, feature: String, expectedBase: String? = null,
                        onDelta: suspend (String) -> Unit = {}): JSONObject =
        exchange("chat/completions", body, onDelta, expectedBase = expectedBase, character = character, feature = feature)

    suspend fun requestAssist(body: JSONObject, expectedBase: String, character: String, kind: String): JSONObject =
        exchange("chat/completions", body, expectedBase = expectedBase, timeout = if (kind == "complete") 8000 else 20000,
            character = character, feature = kind)

    suspend fun test(memory: Boolean) {
        val model = view().getString(if (memory) "memoryModel" else "model")
        require(model.isNotBlank()) { "请先保存用途配置" }
        val messages = org.json.JSONArray().put(json("role" to "user", "content" to "Reply with OK."))
        val result = request(json("model" to model, "messages" to messages, "max_tokens" to 16), "", "model.test")
        check(result.getJSONArray("choices").getJSONObject(0).has("message")) { "服务响应缺少消息" }
    }

    suspend fun models(): List<String> {
        val rows = exchange("models", null).getJSONArray("data")
        return List(rows.length().coerceAtMost(500)) { rows.getJSONObject(it).getString("id") }.distinct().sorted()
    }

    private suspend fun exchange(route: String, body: JSONObject?, onDelta: suspend (String) -> Unit = {},
                                 expectedBase: String? = null, timeout: Int = 30_000,
                                 character: String = "", feature: String = ""): JSONObject {
        val active = activeProvider()
        val base = active?.optString("baseUrl").orEmpty()
        if (feature == "memory.extract" || feature == "memory.remember") {
            check(expectedBase == base && active?.optBoolean("enabled") == true && active.optString("memoryModel") == body?.optString("model")) { "请核对在线聊天和记忆整理设置" }
        }
        check(expectedBase == null || expectedBase == base && active?.optBoolean("enabled") == true) { "模型设置已更新" }
        require(base.isNotEmpty()) { "请先保存接口地址" }
        val (host, port) = origin(base)
        val location = base.removeSuffix("/chat/completions") + "/$route"
        val connection = URI(location).toURL().openConnection() as HttpsURLConnection
        var start: Long? = null
        var time = 0L
        var response: JSONObject? = null
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = minOf(12_000, timeout)
            connection.readTimeout = timeout
            val stream = body?.optBoolean("stream") == true
            connection.setRequestProperty("Accept", if (stream) "text/event-stream, application/json" else "application/json")
            active?.optString("id")?.let(::readKey)?.let { token -> connection.setRequestProperty("Authorization", "Bearer $token") }
            currentCoroutineContext().ensureActive()
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                if (stream) body.put("stream_options", json("include_usage" to true))
                time = System.currentTimeMillis()
                start = SystemClock.elapsedRealtime()
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            check(code in 200..299) { if (code == 401) "访问密钥无效或与当前模型服务不匹配，请重新保存密钥" else "模型服务返回 HTTP $code" }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                if (stream && connection.contentType?.substringBefore(';')?.trim().equals("text/event-stream", true)) {
                    return readChatStream(input, onDelta).also { response = it }
                }
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(output.size() + read <= 256_000) { "模型响应大小超限" }
                    output.write(buffer, 0, read)
                }
            }
            return JSONObject(output.toString("UTF-8")).also { response = it }
        } finally {
            if (body != null && start != null) {
                val provider = if (port == 443) host else "$host:$port"
                val status = if (response != null) "success" else if (currentCoroutineContext().isActive) "failed" else "cancelled"
                usage.append(usageRecord(time, SystemClock.elapsedRealtime() - start, provider, character, feature, status, body, response))
            }
            connection.disconnect()
        }
    }

    private fun origin(base: String): Pair<String, Int> {
        val uri = URI(base)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) { "模型地址须为 HTTPS 接口地址" }
        return uri.host.lowercase() to (if (uri.port < 0) 443 else uri.port)
    }
}

internal class UsageJournal(directory: File) {
    private val file = File(directory, "model-usage.jsonl")
    private val previous = File(directory, "model-usage.jsonl.previous")
    private val pending = mutableListOf<JSONObject>()

    @Synchronized fun append(row: JSONObject) {
        pending.add(row)
        try {
            if (file.length() >= 2 * 1024 * 1024) check(file.renameTo(previous))
            file.appendText(pending.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            pending.clear()
        } catch (_: Exception) {
            if (pending.size > 500) pending.removeAt(0)
        }
    }

    @Synchronized fun read(): Pair<List<JSONObject>, Boolean> {
        val rows = mutableListOf<JSONObject>()
        for (source in listOf(previous, file)) if (source.exists()) {
            source.forEachLine(Charsets.UTF_8) { line ->
                runCatching { JSONObject(line) }.getOrNull()?.takeIf { it.has("time") && it.has("model") }?.let(rows::add)
            }
        }
        rows.addAll(pending)
        return rows.asReversed() to pending.isNotEmpty()
    }
}

internal fun usageRecord(time: Long, durationMs: Long, provider: String, character: String, feature: String,
                         status: String, body: JSONObject, response: JSONObject?): JSONObject {
    fun lengthOf(value: Any?): Int = when (value) {
        is String -> value.codePointCount(0, value.length)
        is JSONArray -> (0 until value.length()).sumOf { lengthOf(value.opt(it)) }
        is JSONObject -> lengthOf(value.opt("content") ?: value.opt("text") ?: value.opt("message"))
        else -> 0
    }
    val usage = response?.optJSONObject("usage")
    fun tokens(key: String) = (usage?.opt(key) as? Number)?.toLong()?.takeIf { it >= 0 }
    val input = tokens("prompt_tokens") ?: tokens("input_tokens")
    val output = tokens("completion_tokens") ?: tokens("output_tokens")
    val total = tokens("total_tokens") ?: if (input != null && output != null) input + output else null
    return json("time" to time, "durationMs" to durationMs, "provider" to provider, "model" to body.optString("model"),
        "character" to character, "feature" to feature, "status" to status,
        "inputLength" to lengthOf(body.opt("messages")), "outputLength" to lengthOf(response?.opt("choices")),
        "input" to input, "output" to output, "total" to total)
}

internal suspend fun readChatStream(input: InputStream, onDelta: suspend (String) -> Unit): JSONObject {
    val bounded = object : FilterInputStream(input) {
        private var remaining = 2_000_000
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, length)
            if (count > 0) remaining -= count
            check(remaining >= 0) { "流式响应大小超限" }
            return count
        }
    }
    val reader = bounded.bufferedReader(Charsets.UTF_8)
    val content = StringBuilder()
    val data = StringBuilder()
    var finish: String? = null
    var usage: JSONObject? = null
    var done = false
    while (true) {
        currentCoroutineContext().ensureActive()
        val line = reader.readLine()?.removePrefix("\uFEFF")
        if (line == null && data.isEmpty()) break
        if (!line.isNullOrEmpty()) {
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substring(5).removePrefix(" "))
            }
            continue
        }
        if (data.isEmpty()) continue
        val payload = data.toString().trim()
        data.clear()
        if (payload == "[DONE]") {
            done = true
            break
        }
        if (payload.isBlank()) continue
        val chunk = runCatching { JSONObject(payload) }.getOrNull() ?: error("模型流式响应格式无效")
        check(chunk.isNull("error")) { "模型服务中断了回复" }
        chunk.optJSONObject("usage")?.let { usage = it }
        val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: continue
        if (choice.optInt("index", 0) != 0) continue
        if (!choice.isNull("finish_reason")) finish = choice.getString("finish_reason")
        val delta = choice.optJSONObject("delta") ?: continue
        check(delta.isNull("refusal")) { "模型未提供回复" }
        val text = delta.opt("content") as? String ?: continue
        if (text.isEmpty()) continue
        check(content.length + text.length <= 256_000) { "模型响应大小超限" }
        content.append(text)
        onDelta(text)
    }
    check(finish == "stop" || done && finish == null) { "模型回复中断或已达输出上限，请重新发送" }
    val choice = json("message" to json("content" to content.toString()), "finish_reason" to "stop")
    return json("choices" to JSONArray().put(choice)).putOpt("usage", usage)
}

internal class PocketSecret(private val alias: String) {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encoded = cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encoded, Base64.NO_WRAP)
    }

    fun decrypt(value: String): String {
        val data = Base64.decode(value, Base64.NO_WRAP)
        require(data.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12)) }
        return cipher.doFinal(data, 12, data.size - 12).toString(Charsets.UTF_8)
    }
}

package com.time_inside.desket_pocket

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal class ModelConnection(context: Context) {
    private val settings = context.getSharedPreferences("pocket-model", Context.MODE_PRIVATE)
    private val alias = "desket-pocket-model-v1"
    private val secret = PocketSecret(alias)

    fun view(): JSONObject = json("baseUrl" to settings.getString("baseUrl", ""), "model" to settings.getString("model", ""),
        "memoryModel" to settings.getString("memoryModel", ""),
        "streaming" to settings.getBoolean("streaming", true),
        "enabled" to settings.getBoolean("enabled", false), "hasKey" to settings.contains("secret"))

    fun save(baseUrl: String, model: String, memoryModel: String, enabled: Boolean, apiKey: String, clear: Boolean, streaming: Boolean?): JSONObject {
        val base = baseUrl.trim().trimEnd('/')
        val name = model.trim()
        val typed = apiKey.trim()
        require(base.length <= 500 && name.length <= 500 && memoryModel.length <= 500 && typed.length <= 4000 && typed.none { it == '\r' || it == '\n' }) { "模型配置格式无效" }
        if (base.isNotEmpty()) origin(base)
        if (enabled) require(base.isNotEmpty() && name.isNotEmpty()) { "请填写接口地址和模型名称" }
        if (memoryModel.isNotBlank()) require(base.isNotEmpty()) { "请填写记忆总结所用的接口地址" }
        val old = settings.getString("baseUrl", "").orEmpty()
        if (typed.isEmpty() && !clear && settings.contains("secret") && old != base) {
            require(old.isNotEmpty() && base.isNotEmpty() && origin(old) == origin(base)) { "服务域名已变更，请重新输入或清除密钥" }
        }
        val changes = settings.edit().putString("baseUrl", base).putString("model", name).putString("memoryModel", memoryModel.trim()).putBoolean("enabled", enabled)
        if (streaming != null) changes.putBoolean("streaming", streaming)
        if (clear) changes.remove("secret")
        else if (typed.isNotEmpty()) changes.putString("secret", secret.encrypt(typed))
        check(changes.commit()) { "模型配置保存失败" }
        return view()
    }

    suspend fun request(body: JSONObject, onDelta: suspend (String) -> Unit = {}): JSONObject = exchange("chat/completions", body, onDelta)

    suspend fun requestAssist(body: JSONObject, expectedBase: String, completion: Boolean): JSONObject =
        exchange("chat/completions", body, expectedBase = expectedBase, timeout = if (completion) 8000 else 20000)

    suspend fun test(memory: Boolean) {
        val model = view().getString(if (memory) "memoryModel" else "model")
        require(model.isNotBlank()) { "请先保存用途配置" }
        val messages = org.json.JSONArray().put(json("role" to "user", "content" to "Reply with OK."))
        val result = request(json("model" to model, "messages" to messages, "max_tokens" to 16))
        check(result.getJSONArray("choices").getJSONObject(0).has("message")) { "服务响应缺少消息" }
    }

    suspend fun models(): List<String> {
        val rows = exchange("models", null).getJSONArray("data")
        return List(rows.length().coerceAtMost(500)) { rows.getJSONObject(it).getString("id") }.distinct().sorted()
    }

    private suspend fun exchange(route: String, body: JSONObject?, onDelta: suspend (String) -> Unit = {},
                                 expectedBase: String? = null, timeout: Int = 30_000): JSONObject {
        val saved = settings.all
        val base = saved["baseUrl"] as? String ?: ""
        check(expectedBase == null || expectedBase == base && saved["enabled"] == true) { "模型设置已更新" }
        require(base.isNotEmpty()) { "请先保存接口地址" }
        origin(base)
        val location = base.removeSuffix("/chat/completions") + "/$route"
        val connection = URI(location).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = minOf(12_000, timeout)
            connection.readTimeout = timeout
            val stream = body?.optBoolean("stream") == true
            connection.setRequestProperty("Accept", if (stream) "text/event-stream, application/json" else "application/json")
            (saved["secret"] as? String)?.let { connection.setRequestProperty("Authorization", "Bearer ${secret.decrypt(it)}") }
            currentCoroutineContext().ensureActive()
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            check(code in 200..299) { "模型服务返回 HTTP $code" }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                if (stream && connection.contentType?.substringBefore(';')?.trim().equals("text/event-stream", true)) {
                    return readChatStream(input, onDelta)
                }
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    check(output.size() + read <= 256_000) { "模型响应大小超限" }
                    output.write(buffer, 0, read)
                }
            }
            return JSONObject(output.toString("UTF-8"))
        } finally {
            connection.disconnect()
        }
    }

    private fun origin(base: String): Pair<String, Int> {
        val uri = URI(base)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) { "模型地址须为 HTTPS 接口地址" }
        return uri.host.lowercase() to (if (uri.port < 0) 443 else uri.port)
    }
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
    check(finish == "stop" || done && finish == null) { "模型回复中断或已达输出上限，请重新发送。" }
    val choice = json("message" to json("content" to content.toString()), "finish_reason" to "stop")
    return json("choices" to JSONArray().put(choice))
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

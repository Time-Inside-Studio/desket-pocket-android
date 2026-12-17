package com.time_inside.desket_pocket

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ChatLine(val id: String, val fromUser: Boolean, val text: String)

internal data class PocketState(
    val name: String = "",
    val hunger: Int = 0,
    val energy: Int = 0,
    val cleanliness: Int = 0,
    val sleeping: Boolean = false,
    val status: String = "",
    val messages: List<ChatLine> = emptyList(),
    val details: JSONObject = JSONObject(),
)

internal class PocketViewModel(application: Application) : AndroidViewModel(application) {
    var player by mutableStateOf(PresentationPlayer())
        private set
    var state by mutableStateOf<PocketState?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var opening by mutableStateOf<String?>(null)
        private set
    var installed by mutableStateOf<CharacterEntry?>(null)
        private set
    var inspected by mutableStateOf<PocketState?>(null)
        private set
    var foreground by mutableStateOf(false)
        private set
    var floating by mutableStateOf(false)
        private set
    var overlayHidden by mutableStateOf(false)
        private set
    var wardrobeRequested by mutableStateOf(false)
    private val active get() = foreground || (floating && !overlayHidden)
    private val appearance = application.getSharedPreferences("pocket-display", Application.MODE_PRIVATE)
    var showMeters by mutableStateOf(appearance.getBoolean("showMeters", false))
        private set
    var busy by mutableStateOf(false)
        private set
    var libraryEntries by mutableStateOf(emptyList<CharacterEntry>())
        private set
    var currentCharacter by mutableStateOf<CharacterEntry?>(null)
        private set
    var packagePreview by mutableStateOf<PackagePreview?>(null)
        private set
    var availableModels by mutableStateOf(emptyList<String>())
        private set
    var notice by mutableStateOf("")
        private set
    var textures by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
        private set
    var archiveDocument by mutableStateOf<Pair<String, String>?>(null)
        private set
    val archiveDocuments: List<ArchiveDocument> get() = (inspection ?: character)?.documents.orEmpty()

    private data class Command(val method: String, val params: JSONObject, val interactive: Boolean = false)
    private val library = CharacterLibrary(application)
    private val packages = library.packages
    private val sandbox = CoreSandbox(application)
    private val connection = ModelConnection(application)
    var modelSettings by mutableStateOf(connection.view())
        private set
    private var inspection: CharacterAssets? = null
    private var character: CharacterAssets? = null
    private val queue = Channel<Command>(Channel.UNLIMITED)
    private var engine: CoreBridge? = null
    private var refresh: Job? = null

    init {
        viewModelScope.launch {
            for (command in queue) {
                try {
                    val timeout = when (command.method) {
                        "runtime.start", "character.select", "character.inspect", "package.preview" -> 120_000L
                        "chat.send", "model.list", "model.test", "memory.extract" -> 60_000L
                        else -> 30_000L
                    }
                    withTimeout(timeout) { execute(command) }
                } catch (rejected: CommandRejected) {
                    error = rejected.message.orEmpty()
                } catch (timeout: TimeoutCancellationException) {
                    failed(command.method, "操作超时，请重试。")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    failed(command.method, failure.localizedMessage ?: "操作暂时无法完成。")
                } finally {
                    opening = null
                    if (command.interactive) busy = false
                }
            }
        }
        busy = true
        queue.trySend(Command("runtime.start", JSONObject(), interactive = true))
    }

    fun displayMeters(show: Boolean) {
        showMeters = show
        appearance.edit().putBoolean("showMeters", show).apply()
        state?.let { CompanionWidget.update(getApplication(), it, show) }
    }

    fun overlayError(message: String) { error = message }

    fun overlay(enabled: Boolean) {
        if (floating == enabled) return
        val wasActive = active
        floating = enabled
        overlayHidden = false
        if (enabled) notice = "切到其他应用后，长按角色打开快捷菜单，双指缩放"
        if (wasActive != active) syncActivity()
    }

    fun setHidden(hidden: Boolean) {
        if (!floating || hidden == overlayHidden) return
        overlayHidden = hidden
        if (!foreground) syncActivity()
    }

    fun activity(visible: Boolean) {
        if (foreground == visible) return
        foreground = visible
        if (!floating || overlayHidden) syncActivity()
    }

    private fun syncActivity() {
        player.activity(active && engine != null, SystemClock.elapsedRealtime())
        queue.trySend(Command("runtime.activity", json("active" to active)))
        refresh?.cancel()
        if (active) refresh = viewModelScope.launch {
            while (true) {
                delay(60_000)
                if (engine != null && !busy) queue.trySend(Command("role.refresh", JSONObject()))
            }
        }
    }

    fun action(action: String) = interactive("role.action", json("action" to action))

    fun touch(x: Float, y: Float) = interactive("role.touch", json("x" to x.toDouble(), "y" to y.toDouble()))

    fun send(text: String) = interactive("chat.send", json("text" to text.trim()))
    fun command(method: String, params: JSONObject = JSONObject()) = interactive(method, params)

    fun selectCharacter(key: String) = command("character.select", json("key" to key))
    suspend fun previewTextures(scene: Scene, thumbnail: Boolean): Map<String, ImageBitmap> {
        val source = character ?: return emptyMap()
        val current = textures
        return withContext(Dispatchers.IO) {
            val ids = scene.layers.map { it.asset }.distinct()
            val budget = (if (thumbnail) 48_000L else 2_097_152L) / ids.size.coerceAtLeast(1)
            buildMap {
                for (id in ids) (current[id] ?: source.texture(id, budget))?.let { put(id, it) }
            }
        }
    }
    fun inspectCharacter(key: String) = command("character.inspect", json("key" to key))
    fun clearInspection() {
        inspection = null
        inspected = null
        archiveDocument = null
    }
    fun dismissInstallation() { installed = null }
    fun dismissError() { error = null }
    fun preview(uri: Uri) = interactive("package.preview", json("uri" to uri.toString()), requireForeground = false)
    fun dismissNotice() { notice = "" }
    fun closeDocument() { archiveDocument = null }
    fun refreshReminders() { state?.let(::publishSystemState) }

    private fun interactive(method: String, params: JSONObject, requireForeground: Boolean = true): Boolean {
        if (busy || requireForeground && !active) return false
        if (engine == null && !method.startsWith("package.") && !method.startsWith("model.") &&
            !method.startsWith("character.") && method != "archive.read") return false
        notice = ""
        error = null
        busy = true
        if (queue.trySend(Command(method, params, interactive = true)).isSuccess) return true
        busy = false
        return false
    }

    private fun failed(method: String, message: String) {
        error = message
        if (method.startsWith("package.") || method.startsWith("model.") || method.startsWith("character.") ||
            method == "archive.read" || method == "runtime.start") {
            if (engine == null) sandbox.close()
            return
        }
        releaseCharacter()
    }

    private fun releaseCharacter() {
        engine?.close()
        engine = null
        sandbox.close()
        state = null
        character = null
        currentCharacter = null
        textures = emptyMap()
        player.activity(false, SystemClock.elapsedRealtime())
        CompanionWidget.clear(getApplication())
    }

    private suspend fun execute(command: Command) {
        val bridge = engine
        when (command.method) {
            "runtime.start" -> {
                val (entries, key) = withContext(Dispatchers.IO) { packages.entries() to library.selected() }
                libraryEntries = entries
                if (entries.any { it.key == key }) changeCharacter(checkNotNull(key))
                else CompanionWidget.clear(getApplication())
            }
            "character.select" -> changeCharacter(command.params.getString("key"))
            "character.stop" -> {
                bridge?.call("runtime.save")
                withContext(Dispatchers.IO) { library.select(null) }
                try { bridge?.call("runtime.close") } finally { releaseCharacter() }
                notice = "已保存并停止陪伴"
            }
            "character.inspect" -> {
                val key = command.params.getString("key")
                val candidate = withContext(Dispatchers.IO) { packages.load(key) }
                val (reader, result) = sandbox.open(candidate, connection)
                reader.use {
                    inspected = decodeState(checkNotNull(result.view))
                    inspection = candidate
                }
            }
            "character.preferences" -> {
                val candidate = inspection
                if (candidate == null || candidate.entry.id == currentCharacter?.id) {
                    accept(checkNotNull(bridge).call(command.method, command.params))
                    if (candidate != null) {
                        val data = checkNotNull(inspected)
                        val details = JSONObject(data.details.toString())
                        val current = checkNotNull(state).details.getJSONObject("character")
                        details.getJSONObject("character").put("preferences", current.getJSONObject("preferences"))
                        inspected = data.copy(details = details)
                    }
                } else {
                    val (editor, _) = sandbox.open(candidate, connection)
                    editor.use { inspected = decodeState(checkNotNull(editor.call(command.method, command.params).view)) }
                }
                notice = "已保存角色设置"
            }
            "package.preview" -> {
                val previous = packagePreview
                packagePreview = null
                packagePreview = withContext(Dispatchers.IO) {
                    previous?.let(packages::discard)
                    library.preview(Uri.parse(command.params.getString("uri")))
                }
            }
            "package.cancel" -> {
                packagePreview?.let { withContext(Dispatchers.IO) { packages.discard(it) } }
                packagePreview = null
            }
            "package.install" -> {
                val preview = packagePreview ?: return
                val entry = withContext(Dispatchers.IO) { packages.install(preview) }
                libraryEntries = withContext(Dispatchers.IO) { packages.entries() }
                packagePreview = null
                installed = entry
            }
            "model.save" -> {
                val params = command.params
                val saved = withContext(Dispatchers.IO) { connection.save(params.getString("baseUrl"), params.getString("model"),
                    params.getString("memoryModel"), params.getBoolean("enabled"), params.getString("apiKey"), params.getBoolean("clear")) }
                modelSettings = saved
                availableModels = emptyList()
                bridge?.call("model.settings", saved)?.let(::accept)
                notice = "已保存模型连接"
            }
            "model.list" -> {
                availableModels = withContext(Dispatchers.IO) { connection.models() }
                if (availableModels.isEmpty()) notice = "服务返回的模型列表为空"
            }
            "model.test" -> {
                val start = SystemClock.elapsedRealtime()
                withContext(Dispatchers.IO) { connection.test(command.params.getBoolean("memory")) }
                notice = "测试成功 · ${SystemClock.elapsedRealtime() - start} ms"
            }
            "archive.read" -> {
                val current = inspection ?: character ?: return
                val document = current.documents.firstOrNull { it.id == command.params.optString("id") } ?: return
                archiveDocument = document.title to withContext(Dispatchers.IO) { current.readDocument(document) }
            }
            else -> {
                val result = bridge?.call(command.method, command.params) ?: return
                loadTextures(result)
                if (!accept(result)) {
                    val restored = bridge.call("presentation.resync")
                    loadTextures(restored)
                    check(accept(restored)) { "Player 场景恢复失败。" }
                }
                if (command.method == "chat.send" && active && state?.details?.optJSONObject("memorySettings")?.optBoolean("due") == true) {
                    queue.trySend(Command("memory.extract", JSONObject()))
                }
                if (!active) player.activity(false, SystemClock.elapsedRealtime())
            }
        }
    }

    private suspend fun changeCharacter(key: String) {
        if (currentCharacter?.key == key && engine != null) return
        opening = key
        val next = withContext(Dispatchers.IO) { packages.load(key) }
        val previous = engine
        val (bridge, started) = sandbox.open(next, connection)
        try {
            val nextPlayer = PresentationPlayer()
            val now = SystemClock.elapsedRealtime()
            check(started.presentation.all { nextPlayer.receive(it, now) } && nextPlayer.sample(now)?.layers?.isNotEmpty() == true) {
                "${next.entry.name} 的初始场景无效"
            }
            val nextState = decodeState(checkNotNull(started.view))
            val imageSet = collectTextures(started, next, emptyMap())
            check(imageSet.isNotEmpty()) { "${next.entry.name} 缺少可用立绘" }
            bridge.call("runtime.save")
            if (!active) bridge.call("runtime.activity", json("active" to false)).presentation.forEach {
                check(nextPlayer.receive(it, now))
            }
            withContext(Dispatchers.IO) { library.select(key) }
            nextPlayer.activity(active, SystemClock.elapsedRealtime())
            player = nextPlayer
            textures = imageSet
            state = nextState
            character = next
            currentCharacter = next.entry
            clearInspection()
            engine = bridge
        } catch (failure: Exception) {
            bridge.close()
            throw failure
        }
        previous?.close()
        publishSystemState(checkNotNull(state))
    }

    private suspend fun loadTextures(result: CoreBridge.Result) {
        val current = character ?: return
        textures = collectTextures(result, current, textures)
    }

    private suspend fun collectTextures(result: CoreBridge.Result, character: CharacterAssets, cached: Map<String, ImageBitmap>): Map<String, ImageBitmap> {
        val frame = result.presentation.asReversed().firstNotNullOfOrNull { event ->
            val payload = event.optJSONObject("payload")
            when (event.optString("kind")) {
                "resync" -> payload?.optJSONObject("frame")
                "describe", "state" -> payload
                else -> null
            }
        } ?: return cached
        val ids = frame.getJSONArray("assets").strings().distinct()
        val layers = frame.getJSONArray("layers")
        val pool = frame.getJSONArray("pool")
        val visible = List(layers.length()) { pool.getJSONObject(layers.getInt(it)).getString("assetId") }.toSet()
        check(visible.isNotEmpty() && ids.containsAll(visible)) { "场景缺少可见图层" }
        check(ids.size <= 128) { "场景图层素材数量超限" }
        return withContext(Dispatchers.IO) {
            val mainBudget = 4_194_304L / visible.size
            val variantBudget = 4_194_304L / (ids.size - visible.size).coerceAtLeast(1)
            ids.associateWith { id ->
                val pixels = if (id in visible) mainBudget else variantBudget
                cached[id]?.takeIf { it.width.toLong() * it.height <= pixels }
                    ?: checkNotNull(character.texture(id, pixels)) { "素材不可读取：$id" }
            }
        }
    }

    private fun accept(result: CoreBridge.Result): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (!result.presentation.all { player.receive(it, now) }) return false
        result.view?.let { view ->
            if (view.optString("notice").isNotBlank()) notice = view.optString("notice")
            val next = decodeState(view)
            state = next
            publishSystemState(next)
        }
        return true
    }

    private fun decodeState(view: JSONObject): PocketState {
        val history = view.getJSONArray("messages")
        return PocketState(
            name = view.getString("name"),
            hunger = view.getInt("hunger"),
            energy = view.getInt("energy"),
            cleanliness = view.getInt("cleanliness"),
            sleeping = view.getBoolean("sleeping"),
            status = view.getString("status"),
            messages = List(history.length()) { index ->
                val row = history.getJSONObject(index)
                ChatLine(row.getString("id"), row.getString("role") == "user", row.getString("text"))
            },
            details = view,
        )
    }

    private fun publishSystemState(value: PocketState) {
        val context = getApplication<Application>()
        val id = value.details.optJSONObject("character")?.optString("id").orEmpty()
        CompanionWidget.update(context, value, showMeters)
        PocketNotices.update(context, id, value.details.rows("reminders"))
    }

    override fun onCleared() {
        queue.close()
        engine?.close()
        sandbox.close()
    }
}

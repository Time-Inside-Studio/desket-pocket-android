package com.time_inside.desket_pocket

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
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
    var characterAvatars by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
        private set
    var overlayVisibleBounds by mutableStateOf(OverlayVisibleBounds())
        private set
    var archiveDocument by mutableStateOf<Pair<String, String>?>(null)
        private set
    val archiveDocuments: List<ArchiveDocument> get() = (inspection ?: character)?.documents.orEmpty()

    private data class Command(val method: String, val params: JSONObject, val interactive: Boolean = false,
                               val completion: CompletableDeferred<JSONObject>? = null)
    private val library = CharacterLibrary(application)
    private val packages = library.packages
    private val sandbox = CoreSandbox(application)
    private val connection = ModelConnection(application)
    private val sync = PocketSync(application)
    val syncPeer get() = sync.address
    val syncMessage get() = sync.message
    val syncPreview get() = sync.summary
    val syncPending get() = sync.pending
    val syncScopes get() = sync.scopes
    val syncAutomatic get() = sync.automatic
    val syncLast get() = sync.last
    val syncDiscovered get() = sync.discovered
    private var discovery: Job? = null
    private var syncing: Job? = null

    fun discoverPeers(enabled: Boolean) {
        discovery?.cancel()
        sync.watch(enabled)
        if (enabled) discovery = viewModelScope.launch {
            while (true) { delay(1500); sync.refreshDiscovery() }
        }
    }

    private suspend fun queued(method: String, params: JSONObject = JSONObject()): JSONObject {
        val completion = CompletableDeferred<JSONObject>()
        queue.send(Command(method, params, completion = completion))
        return try { completion.await() } finally { completion.cancel() }
    }

    fun backgroundSync(manual: Boolean = false): Job {
        syncing?.takeIf { it.isActive }?.let { return it }
        return viewModelScope.launch {
            try {
                queued("sync.ready")
                sync.reconcile(currentCharacter, manual,
                    read = { queued("sync.snapshot", json("scope" to it)) },
                    apply = { scope, value, expected -> queued("sync.receive", json("scope" to scope, "value" to value, "expected" to expected)) },
                    refresh = { queued("sync.library") })
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { sync.report("暂时无法连接电脑，将在下一轮重试") }
        }.also { syncing = it }
    }
    var modelSettings by mutableStateOf(connection.view())
        private set
    private var inspection: CharacterAssets? = null
    private var character: CharacterAssets? = null
    private var textureBudgets = emptyMap<String, Long>()
    private val queue = Channel<Command>(Channel.UNLIMITED)
    private var engine: CoreBridge? = null
    private var refresh: Job? = null

    init {
        viewModelScope.launch {
            for (command in queue) {
                try {
                    if (command.completion != null) {
                        if (command.completion.isActive) try {
                            command.completion.complete(withTimeout(30_000L) { syncLocal(command) })
                        } catch (failure: Exception) { command.completion.completeExceptionally(failure) }
                        continue
                    }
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
                if (sync.address.isNotEmpty() && sync.automatic && !busy) backgroundSync()
            }
        }
    }

    fun action(action: String) = interactive("role.action", json("action" to action))

    fun touch(x: Float, y: Float) = interactive("role.touch", json("x" to x.toDouble(), "y" to y.toDouble()))

    fun send(text: String) = interactive("chat.send", json("text" to text.trim()))
    fun command(method: String, params: JSONObject = JSONObject()) = interactive(method, params, requireForeground = method != "sync.pair")

    fun selectCharacter(key: String) = command("character.select", json("key" to key))
    suspend fun previewTextures(scene: Scene, thumbnail: Boolean): Map<String, ImageBitmap> {
        val source = character ?: return emptyMap()
        val current = textures
        val budgets = textureBudgets
        return withContext(Dispatchers.IO) {
            val ids = scene.layers.map { it.asset }.distinct()
            val budget = if (thumbnail) (524_288L / ids.size.coerceAtLeast(1)).coerceIn(131_072L, 262_144L)
            else (16_777_216L / ids.size.coerceAtLeast(1)).coerceIn(2_097_152L, 4_194_304L)
            buildMap {
                for (id in ids) {
                    val reusable = current[id]?.takeIf { thumbnail || (budgets[id] ?: 0L) >= budget }
                    (reusable ?: source.texture(id, budget))?.let { put(id, it) }
                }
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
        if (engine == null && !method.startsWith("package.") && !method.startsWith("model.") && !method.startsWith("sync.") &&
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
        if (method.startsWith("sync.")) return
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
        textureBudgets = emptyMap()
        overlayVisibleBounds = OverlayVisibleBounds()
        player.activity(false, SystemClock.elapsedRealtime())
        CompanionWidget.clear(getApplication())
    }

    private suspend fun readSync(scope: JSONObject): JSONObject = if (scope.getString("kind") == "model") portableModel(modelSettings)
        else checkNotNull(engine?.call("sync.read", json("scope" to scope))?.view?.getJSONObject("value")) { "请先启动目标角色" }

    private suspend fun writeSync(scope: JSONObject, value: JSONObject) {
        val kind = scope.getString("kind")
        if (kind == "model" || kind == "credentials") {
            check(!modelSettings.optBoolean("hasKey") || modelSettings.getString("baseUrl") == value.getString("baseUrl")) {
                "接口地址已改变，请先在链接与模型中清除旧密钥，或手动配置新服务"
            }
            val key = if (kind == "credentials") value.getString("apiKey") else ""
            execute(Command("model.save", portableModel(value).put("apiKey", key).put("clear", false)))
        } else {
            val result = checkNotNull(engine).call("sync.apply", json("scope" to scope, "value" to value))
            check(accept(result)) { "角色设置更新失败" }
            clearInspection()
        }
    }

    private suspend fun syncLocal(command: Command): JSONObject {
        when (command.method) {
            "sync.snapshot" -> return readSync(command.params.getJSONObject("scope"))
            "sync.receive" -> {
                val scope = command.params.getJSONObject("scope")
                check(syncHash(readSync(scope)) == command.params.getString("expected")) { "本机内容已更新" }
                writeSync(scope, command.params.getJSONObject("value"))
            }
            "sync.library" -> {
                libraryEntries = withContext(Dispatchers.IO) { packages.entries() }
                refreshAvatars(libraryEntries)
            }
        }
        return JSONObject()
    }

    private suspend fun execute(command: Command) {
        val bridge = engine
        if (command.method.startsWith("sync.")) {
            if (command.method == "sync.now") { backgroundSync(manual = true); return }
            syncing?.cancelAndJoin()
            sync.run(command.method, command.params, currentCharacter, ::readSync, ::writeSync)
            if (command.method in setOf("sync.pair", "sync.options", "sync.forget")) {
                val enabled = sync.automatic && sync.address.isNotEmpty()
                PocketSyncWorker.schedule(getApplication(), enabled)
                if (enabled) backgroundSync()
            }
            return
        }
        when (command.method) {
            "runtime.start" -> {
                val (entries, key) = withContext(Dispatchers.IO) { packages.entries() to library.selected() }
                libraryEntries = entries
                refreshAvatars(entries)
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
                refreshAvatars(libraryEntries)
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
                if (result.presentation.any { it.optString("kind") in setOf("describe", "state", "resync") }) {
                    val frame = player.sample(SystemClock.elapsedRealtime())
                    val bitmaps = textures
                    if (frame != null && bitmaps.isNotEmpty()) {
                        overlayVisibleBounds = withContext(Dispatchers.IO) { computeVisibleBounds(frame, bitmaps) }
                    }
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
            val (imageSet, budgets) = collectTextures(started, next, emptyMap(), emptyMap())
            check(imageSet.isNotEmpty()) { "${next.entry.name} 缺少可用立绘" }
            val nextBounds = withContext(Dispatchers.IO) {
                nextPlayer.sample(now)?.let { computeVisibleBounds(it, imageSet) } ?: OverlayVisibleBounds()
            }
            bridge.call("runtime.save")
            if (!active) bridge.call("runtime.activity", json("active" to false)).presentation.forEach {
                check(nextPlayer.receive(it, now))
            }
            withContext(Dispatchers.IO) { library.select(key) }
            nextPlayer.activity(active, SystemClock.elapsedRealtime())
            player = nextPlayer
            textures = imageSet
            textureBudgets = budgets
            overlayVisibleBounds = nextBounds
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

    private fun refreshAvatars(entries: List<CharacterEntry>) {
        val missing = entries.map { it.key }.distinct().filter { it !in characterAvatars }
        if (missing.isEmpty()) return
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                buildMap {
                    for (key in missing) packages.avatar(key)?.let { put(key, it) }
                }
            }
            if (loaded.isNotEmpty()) characterAvatars = characterAvatars + loaded
        }
    }

    private suspend fun loadTextures(result: CoreBridge.Result) {
        val current = character ?: return
        val (nextTextures, nextBudgets) = collectTextures(result, current, textures, textureBudgets)
        textures = nextTextures
        textureBudgets = nextBudgets
    }

    private suspend fun collectTextures(
        result: CoreBridge.Result,
        character: CharacterAssets,
        cached: Map<String, ImageBitmap>,
        cachedBudgets: Map<String, Long>,
    ): Pair<Map<String, ImageBitmap>, Map<String, Long>> {
        val frame = result.presentation.asReversed().firstNotNullOfOrNull { event ->
            val payload = event.optJSONObject("payload")
            when (event.optString("kind")) {
                "resync" -> payload?.optJSONObject("frame")
                "describe", "state" -> payload
                else -> null
            }
        } ?: return cached to cachedBudgets
        val ids = frame.getJSONArray("assets").strings().distinct()
        val layers = frame.getJSONArray("layers")
        val pool = frame.getJSONArray("pool")
        val visible = List(layers.length()) { pool.getJSONObject(layers.getInt(it)).getString("assetId") }.toSet()
        check(visible.isNotEmpty() && ids.containsAll(visible)) { "场景缺少可见图层" }
        check(ids.size <= 128) { "场景图层素材数量超限" }
        return withContext(Dispatchers.IO) {
            val mainBudget = (20_971_520L / visible.size).coerceIn(2_097_152L, 4_194_304L)
            val variantBudget = (16_777_216L / (ids.size - visible.size).coerceAtLeast(1)).coerceIn(1_048_576L, 2_097_152L)
            val nextTextures = mutableMapOf<String, ImageBitmap>()
            val nextBudgets = mutableMapOf<String, Long>()
            for (id in ids) {
                val pixels = if (id in visible) mainBudget else variantBudget
                val existing = cached[id]
                val existingBudget = cachedBudgets[id] ?: 0L
                if (existing != null && existingBudget >= pixels) {
                    nextTextures[id] = existing
                    nextBudgets[id] = existingBudget
                } else {
                    nextTextures[id] = checkNotNull(character.texture(id, pixels)) { "素材不可读取：$id" }
                    nextBudgets[id] = pixels
                }
            }
            nextTextures to nextBudgets
        }
    }

    private fun computeVisibleBounds(frame: MotionFrame, bitmaps: Map<String, ImageBitmap>): OverlayVisibleBounds {
        val viewW = 184
        val viewH = 220
        val placement = SpritePlacement().apply { place(frame, viewW, viewH) }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        for (layer in frame.layers) {
            if (layer.opacity <= 0.08f || layer.width <= 0f || layer.height <= 0f || layer.scale <= 0f) continue
            val id = layer.assetAt(frame.elapsed) ?: continue
            val bmp = bitmaps[id]?.asAndroidBitmap() ?: continue
            val bw = bmp.width
            val bh = bmp.height
            if (bw < 1 || bh < 1) continue
            val stepX = (bw / 48).coerceAtLeast(1)
            val stepY = (bh / 48).coerceAtLeast(1)
            var bMinX = bw
            var bMinY = bh
            var bMaxX = -1
            var bMaxY = -1
            var y = 0
            while (y < bh) {
                var x = 0
                while (x < bw) {
                    if ((bmp.getPixel(x, y) ushr 24) > 20) {
                        if (x < bMinX) bMinX = x
                        if (x > bMaxX) bMaxX = x
                        if (y < bMinY) bMinY = y
                        if (y > bMaxY) bMaxY = y
                    }
                    x += stepX
                }
                y += stepY
            }
            if (bMaxX < bMinX || bMaxY < bMinY) continue
            val cx = layer.left + layer.width / 2f
            val cy = layer.top + layer.height / 2f
            val lLeft = cx + ((bMinX.toFloat() / bw) - 0.5f) * layer.width * layer.scale
            val lRight = cx + (((bMaxX + stepX).coerceAtMost(bw).toFloat() / bw) - 0.5f) * layer.width * layer.scale
            val lTop = cy + ((bMinY.toFloat() / bh) - 0.5f) * layer.height * layer.scale
            val lBottom = cy + (((bMaxY + stepY).coerceAtMost(bh).toFloat() / bh) - 0.5f) * layer.height * layer.scale
            val vx1 = (placement.left + lLeft * placement.scaleX) / viewW
            val vx2 = (placement.left + lRight * placement.scaleX) / viewW
            val vy1 = (placement.top + lTop * placement.scaleY) / viewH
            val vy2 = (placement.top + lBottom * placement.scaleY) / viewH
            minX = minOf(minX, vx1, vx2)
            maxX = maxOf(maxX, vx1, vx2)
            minY = minOf(minY, vy1, vy2)
            maxY = maxOf(maxY, vy1, vy2)
        }
        if (!minX.isFinite() || !minY.isFinite() || maxX <= minX || maxY <= minY) return OverlayVisibleBounds()
        val left = minX.coerceIn(0f, 0.45f)
        val top = minY.coerceIn(0f, 0.45f)
        val right = maxX.coerceIn((left + 0.25f).coerceAtMost(1f), 1f)
        val bottom = maxY.coerceIn((top + 0.25f).coerceAtMost(1f), 1f)
        return OverlayVisibleBounds(left, top, right, bottom)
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
        sync.watch(false)
        queue.close()
        engine?.close()
        sandbox.close()
    }
}

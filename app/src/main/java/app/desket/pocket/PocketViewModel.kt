package app.desket.pocket

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class ChatLine(
    val id: String,
    val fromUser: Boolean,
    val text: String,
    val time: Long = 0L,
    val storyKey: String = "",
    val storyLabel: String = "",
    val rawJson: String = "",
    val durationMs: Long? = null,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val totalTokens: Long? = null,
    val incomplete: Boolean = false,
    val channel: String = "",
)

internal fun hasCommittedReply(previousId: String?, messages: List<ChatLine>?): Boolean =
    messages?.lastOrNull()?.let { !it.fromUser && it.id != previousId } == true

internal fun chatLineFromJson(row: JSONObject): ChatLine {
    val debug = row.optJSONObject("debug")
    val usage = row.optJSONObject("usage") ?: debug?.optJSONObject("usage")
    val meta = row.optJSONObject("meta")
    val durationMs = listOf(
        row.optLong("durationMs", -1L),
        row.optLong("elapsedMs", -1L),
        row.optLong("latencyMs", -1L),
        debug?.optLong("durationMs", -1L) ?: -1L,
        meta?.optLong("durationMs", -1L) ?: -1L,
    ).firstOrNull { it >= 0L }
    fun JSONObject.tokens(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
        optLong(key, -1L).takeIf { it >= 0L }
    }
    val inputTokens = row.tokens("inputTokens", "promptTokens")
        ?: usage?.tokens("promptTokens", "inputTokens", "prompt_tokens", "input_tokens")
    val outputTokens = row.tokens("outputTokens", "completionTokens")
        ?: usage?.tokens("completionTokens", "outputTokens", "completion_tokens", "output_tokens")
    val totalTokens = row.tokens("totalTokens") ?: usage?.tokens("totalTokens", "total_tokens")
        ?: if (inputTokens != null && outputTokens != null && inputTokens <= Long.MAX_VALUE - outputTokens) {
            inputTokens + outputTokens
        } else null
    return ChatLine(
        id = row.getString("id"),
        fromUser = row.getString("role") == "user",
        text = row.getString("text"),
        time = row.optLong("time"),
        storyKey = row.optString("storyKey"),
        storyLabel = formatStoryLabel(row.optString("storyLabel")),
        rawJson = runCatching { row.toString(2) }.getOrDefault(row.toString()),
        durationMs = durationMs,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        totalTokens = totalTokens,
        incomplete = row.optBoolean("incomplete"),
        channel = row.optString("channel"),
    )
}

internal data class ChatDraft(val dialogue: String = "", val action: String = "") {
    val empty get() = dialogue.isBlank() && action.isBlank()
    val preview get() = if (action.isBlank()) dialogue.trim() else listOfNotNull("【实际行动】\n${action.trim()}",
        dialogue.trim().takeIf { it.isNotEmpty() }?.let { "【对话】\n$it" }).joinToString("\n\n")
}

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
    val reality = PocketReality(application)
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
    private val appearance = application.getSharedPreferences("pocket-display", Application.MODE_PRIVATE)
    var showBrandIntro by mutableStateOf(!appearance.getBoolean("brandIntroSeen", false))
        private set
    var brandIntroSeen by mutableStateOf(appearance.getBoolean("brandIntroSeen", false))
        private set

    fun markBrandIntroSeen() {
        brandIntroSeen = true
        appearance.edit { putBoolean("brandIntroSeen", true) }
        if (!showBrandIntro) return
        showBrandIntro = false
    }

    fun updateBrandIntroSeen(seen: Boolean) {
        brandIntroSeen = seen
        appearance.edit { putBoolean("brandIntroSeen", seen) }
    }

    fun replayBrandIntro() {
        showBrandIntro = true
    }

    var themeAccent by mutableStateOf(readThemeAccentSettings(appearance))
        private set

    fun updateThemeAccent(next: ThemeAccentSettings) {
        themeAccent = next
        writeThemeAccentSettings(appearance, next)
    }

    var immersiveBackground by mutableStateOf(
        ImmersiveBackgroundSettings(
            mode = ImmersiveBackgroundMode.entries.find { it.name == appearance.getString("immersiveBgMode", null) }
                ?: ImmersiveBackgroundMode.Recent,
            scope = ImmersiveBackgroundScope.entries.find { it.name == appearance.getString("immersiveBgScope", null) }
                ?: ImmersiveBackgroundScope.Home,
            intensity = ImmersiveBackgroundIntensity.entries.find { it.name == appearance.getString("immersiveBgIntensity", null) }
                ?: ImmersiveBackgroundIntensity.Standard,
            collectionId = appearance.getString("immersiveBgCollectionId", "").orEmpty(),
            customImageStamp = appearance.getLong("immersiveBgImageStamp", 0L),
        )
    )
        private set

    var immersiveBackdropArt by mutableStateOf<ImmersiveBackdropArt?>(null)
        private set

    fun hasCustomImmersiveImage(): Boolean = immersiveCustomImageFile(getApplication()).isFile

    fun updateImmersiveBackground(next: ImmersiveBackgroundSettings) {
        immersiveBackground = next
        appearance.edit {
            putString("immersiveBgMode", next.mode.name)
            putString("immersiveBgScope", next.scope.name)
            putString("immersiveBgIntensity", next.intensity.name)
            putString("immersiveBgCollectionId", next.collectionId)
            putLong("immersiveBgImageStamp", next.customImageStamp)
        }
    }

    fun importImmersiveBackgroundImage(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { saveImmersiveCustomImage(getApplication(), uri) }
            }.onSuccess {
                updateImmersiveBackground(
                    immersiveBackground.copy(
                        mode = ImmersiveBackgroundMode.Image,
                        customImageStamp = System.currentTimeMillis(),
                    )
                )
                notice = "已更新沉浸背景图片"
            }.onFailure { failure ->
                notice = failure.message?.takeIf { it.isNotBlank() } ?: "导入背景图片失败"
            }
        }
    }

    private fun resolveImmersiveBackgroundFile(
        settings: ImmersiveBackgroundSettings,
        current: CharacterEntry?,
        entries: List<CharacterEntry>,
        groups: List<CollectionEntry>,
    ): java.io.File? = when (settings.mode) {
        ImmersiveBackgroundMode.Off -> null
        ImmersiveBackgroundMode.Recent -> {
            val target = current ?: entries.firstOrNull()
            if (target == null) null
            else groups.resolve(target)?.let { packages.catalog.themeBackgroundFile(it) }
                ?: packages.portraitFile(target.key)
        }
        ImmersiveBackgroundMode.Collection -> {
            val group = groups.find { it.active && it.id == settings.collectionId }
                ?: groups.firstOrNull { it.active }
            group?.let { packages.catalog.themeBackgroundFile(it) }
        }
        ImmersiveBackgroundMode.Image -> {
            immersiveCustomImageFile(getApplication()).takeIf { it.isFile }
        }
    }
    private val power = CompanionPower(application)
    private var device by mutableStateOf(power.current())
    val unlocked get() = device.unlocked
    val overlayVisible get() = unlocked && floating && !overlayHidden && !foreground
    private val active get() = unlocked && (foreground || overlayVisible)
    fun rendering(overlay: Boolean) = if (overlay) overlayVisible else unlocked && foreground
    var motionSettings by mutableStateOf(MotionSettings(
        MotionMode.entries.find { it.name == appearance.getString("motionMode", null) } ?: MotionMode.Balanced,
        appearance.getBoolean("followSaver", true), appearance.getBoolean("boostCharging", false)))
        private set
    val motionMode get() = motionSettings.effective(device)
    var deepIdle by mutableStateOf(false)
        private set
    private var idleTimer: Job? = null
    private var lastInteraction = 0L
    private var runtimeActive = false
    private var careTimer: Job? = null
    private var messageTimer: Job? = null
    private var textMessageTimer: Job? = null
    private val quietMinutes get() = if (deepIdle) motionMode.syncMinutes else 0

    fun saveMotion(settings: MotionSettings) {
        motionSettings = settings
        appearance.edit {
            putString("motionMode", settings.mode.name)
            putBoolean("followSaver", settings.followSaver)
            putBoolean("boostCharging", settings.boostCharging)
        }
        scheduleIdle()
    }

    fun overlayInteraction() {
        if (!overlayVisible) return
        lastInteraction = SystemClock.elapsedRealtime()
        scheduleIdle()
    }

    private fun scheduleIdle() {
        idleTimer?.cancel()
        val remaining = motionMode.idleMs - (SystemClock.elapsedRealtime() - lastInteraction)
        val idle = overlayVisible && remaining <= 0
        if (deepIdle != idle) {
            deepIdle = idle
            CompanionStats.idle(idle)
            scheduleRefresh()
            scheduleCareTimer()
        }
        syncSchedule.standby(quietMinutes)
        if (overlayVisible && !idle) idleTimer = viewModelScope.launch {
            delay(remaining)
            scheduleIdle()
        }
    }
    var overlayEnabled by mutableStateOf(appearance.getBoolean("overlayEnabled", false))
        private set
    var drawerOpacity by mutableIntStateOf(appearance.getInt("drawerOpacity", 72))
        private set
    var limitArtworkScale by mutableStateOf(appearance.getBoolean("limitArtworkScale", false))
        private set

    fun enableOverlay(enabled: Boolean) {
        overlayEnabled = enabled
        appearance.edit { putBoolean("overlayEnabled", enabled) }
    }

    fun previewChatOpacity(percent: Int) {
        drawerOpacity = percent.coerceIn(0, 100)
    }

    fun saveChatOpacity() {
        if (drawerOpacity != appearance.getInt("drawerOpacity", 72)) {
            appearance.edit { putInt("drawerOpacity", drawerOpacity) }
        }
    }

    fun useOriginalSize(enabled: Boolean) {
        limitArtworkScale = enabled
        appearance.edit { putBoolean("limitArtworkScale", enabled) }
    }
    private val voice = PocketVoice(viewModelScope)
    var voiceEnabled by mutableStateOf(appearance.getBoolean("voiceSound", true))
        private set
    var voiceVolume by mutableIntStateOf(appearance.getInt("voiceVolume", 45))
        private set
    fun previewVoiceVolume(percent: Int) {
        voiceVolume = percent.coerceIn(0, 100)
    }

    fun saveVoiceVolume() {
        if (voiceVolume != appearance.getInt("voiceVolume", 45)) voiceSettings(voiceEnabled, voiceVolume)
    }

    fun voiceSettings(enabled: Boolean, volume: Int) {
        voiceEnabled = enabled
        voiceVolume = volume.coerceIn(0, 100)
        appearance.edit().putBoolean("voiceSound", enabled).putInt("voiceVolume", voiceVolume).apply()
        if (enabled && active && voiceVolume > 0) voice.prepare(character?.voice) else voice.release()
    }
    var showMeters by mutableStateOf(appearance.getBoolean("showMeters", false))
        private set
    var busy by mutableStateOf(false)
        private set
    private val drafts = mutableStateMapOf<String, ChatDraft>()
    // The companion keeps its own selection. Only an inactive profile needs a separate isolate.
    var conversation by mutableStateOf<CharacterEntry?>(null)
        private set
    private var textEngine: CoreBridge? = null
    private var textState by mutableStateOf<PocketState?>(null)
    val chatCharacter get() = conversation ?: currentCharacter
    val chatState get() = textState ?: state
    private val chatEngine get() = textEngine ?: engine
    private val chatKey get() = "${chatCharacter?.id}:${chatState?.details?.optJSONObject("session")?.optString("id")}"
    var draft: ChatDraft
        get() = drafts[chatKey] ?: ChatDraft()
        set(value) { if (value == ChatDraft()) drafts.remove(chatKey) else drafts[chatKey] = value }
    fun draftPreview(characterId: String): String {
        val prefix = "$characterId:"
        for ((key, value) in drafts) {
            if (!key.startsWith(prefix)) continue
            val text = value.dialogue.trim().ifEmpty { value.action.trim() }
            if (text.isNotEmpty()) return text
        }
        return ""
    }
    @Volatile private var sendRevision = 0L
    private var sendingKey by mutableStateOf("")
    fun canSendMessage(standalone: Boolean) = !busy || (sendingKey.isNotEmpty() && pendingStandalone == standalone)
    private var collectTask: Job? = null
    val outgoing = androidx.compose.runtime.mutableStateListOf<ChatLine>()
    var pendingStandalone by mutableStateOf(false)
        private set
    val overlayReply get() = if (pendingStandalone) "" else pendingReply
    var pendingChat by mutableStateOf<ChatDraft?>(null)
        private set
    var pendingReply by mutableStateOf("")
        private set
    var libraryEntries by mutableStateOf(emptyList<CharacterEntry>())
        private set
    var collections by mutableStateOf(emptyList<CollectionEntry>())
        private set
    var currentCharacter by mutableStateOf<CharacterEntry?>(null)
        private set
    var conversationPalette by mutableStateOf<ConversationPalette?>(null)
        private set
    var signatures by mutableStateOf(emptyMap<String, SignatureStatus>())
        private set
    var publisherPreview by mutableStateOf<PublisherKey?>(null)
        private set
    var publishers by mutableStateOf(emptyList<PublisherKey>())
        private set
    var pendingPackages by mutableStateOf(emptyList<String>())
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
                               val completion: CompletableDeferred<JSONObject>? = null, val chatTarget: String? = null) {
        var synchronized = false
    }
    private val library = CharacterLibrary(application)
    private val packages = library.packages
    private val sandbox = CoreSandbox(application)
    private val connection = ModelConnection(application, sandbox)
    suspend fun collectionDetails(group: CollectionEntry, members: List<CharacterEntry>) = withContext(Dispatchers.IO) {
        buildCollectionDetails(packages, group, members)
    }

    suspend fun collectionLayer(entry: CharacterEntry, group: CollectionEntry) = withContext(Dispatchers.IO) {
        packages.collectionLayer(entry, group)
    }

    suspend fun collectionLayerData(entry: CharacterEntry, group: CollectionEntry) = withContext(Dispatchers.IO) {
        packages.collectionLayerData(entry, group)
    }

    suspend fun collectionImage(group: CollectionEntry, path: String) = withContext(Dispatchers.IO) {
        packages.catalog.image(group, path)
    }

    private val sceneChoices = application.getSharedPreferences("pocket-scenes", android.content.Context.MODE_PRIVATE)
    fun selectedScene(id: String) = sceneChoices.getString(id, "").orEmpty()
    fun selectScene(id: String, scene: String) { sceneChoices.edit().putString(id, scene).apply() }

    private val chatDebugPrefs = application.getSharedPreferences("pocket-chat-ui", android.content.Context.MODE_PRIVATE)
    var showChatDebugInfo by mutableStateOf(chatDebugPrefs.getBoolean("showChatDebugInfo", false))
        private set
    fun updateShowChatDebugInfo(enabled: Boolean) {
        showChatDebugInfo = enabled
        chatDebugPrefs.edit().putBoolean("showChatDebugInfo", enabled).apply()
    }

    fun usageRequests() = connection.usage.read()
    var recentIssues by mutableStateOf(emptyList<String>())
        private set
    var rawRecentIssues by mutableStateOf(emptyList<String>())
        private set

    fun clearRecentIssues() {
        DiagnosticLogger.clear()
        recentIssues = emptyList()
        rawRecentIssues = emptyList()
    }

    private fun recordIssue(method: String, failure: Throwable) {
        val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date())
        val raw = failure.message.orEmpty()
        val status = Regex("HTTP [1-5][0-9]{2}").find(raw)?.value ?: failure.javaClass.simpleName
        val cancelled = failure is kotlinx.coroutines.CancellationException || raw.contains("取消", ignoreCase = true)
        val timeout = raw.contains("超时", ignoreCase = true) || failure is java.net.SocketTimeoutException
        DiagnosticLogger.error(
            module = "pocket.runtime",
            code = method,
            error = failure,
            status = if (cancelled) DiagnosticLogger.Status.Cancelled else DiagnosticLogger.Status.Failed,
            details = mapOf("status" to status, "outcome" to when { cancelled -> "cancelled"; timeout -> "timeout"; else -> "failed" }),
        )
        recentIssues = (listOf("$time | $method | $status") + recentIssues).take(50)
        rawRecentIssues = (listOf("$time | $method | $status | ${raw.take(240)}") + rawRecentIssues).take(50)
    }
    private val sync = PocketSync(application, groups = GroupHistory(application) { params ->
        sandbox.prompt("group.merge", params, connection)
    })
    private val syncGroup = PocketGroup(application)
    val deviceEvents get() = sync.events
    val receiver = PocketListener(
        application, viewModelScope, deviceEvents, { currentCharacter }, { sync.devices.size }, { sync.automatic && !sync.needsReview },
        ::relayChange, ::memberFound, ::handleRemoteRemoval,
    ) {
        queued("sync.peer", it)
    }

    fun forgetDevice(outboundId: String? = null, incomingId: String? = null) {
        if (busy) return
        viewModelScope.launch {
            syncSchedule.pause()
            var pin = ""
            if (outboundId != null) {
                pin = sync.notifyAndForgetMember(outboundId, notify = true)
            }
            val inPin = receiver.notifyAndForget(owner = incomingId, pin = pin.ifEmpty { null }, notify = true)
            if (pin.isEmpty()) pin = inPin
            if (outboundId == null && pin.isNotEmpty() && PeerStore(getApplication()).contains(pin)) {
                sync.notifyAndForgetMember(pin, notify = true)
            }
            withContext(Dispatchers.IO) {
                if (pin.isNotEmpty()) syncGroup.forget(pin)
                syncGroup.resetIfEmpty()
            }
            sync.refreshAfterGroupChange()
            sync.setMessageText("已将设备移出设备组")
            if (receiver.active) receiver.changed()
            if (hasSyncGroup && !sync.needsReview && sync.automatic) {
                receiver.stop()
                receiver.start(sync.scopes)
                startMeshLoop()
                syncSchedule.activity(active, quietMinutes)
                syncSchedule.schedule(50L)
            } else {
                receiver.stop()
                stopMeshLoop()
                syncSchedule.activity(false)
            }
        }
    }

    private fun handleRemoteRemoval(pin: String, owner: String = "") {
        viewModelScope.launch {
            syncSchedule.pause()
            if (pin.isNotEmpty()) {
                sync.notifyAndForgetMember(pin, notify = false)
            }
            receiver.notifyAndForget(owner = owner.ifEmpty { null }, pin = pin.ifEmpty { null }, notify = false)
            withContext(Dispatchers.IO) {
                if (pin.isNotEmpty()) syncGroup.removeLocally(pin)
                syncGroup.resetIfEmpty()
            }
            sync.refreshAfterGroupChange()
            sync.setMessageText("对方设备已将本机移出设备组")
            if (hasSyncGroup && !sync.needsReview && sync.automatic) {
                receiver.stop()
                receiver.start(sync.scopes)
                startMeshLoop()
                syncSchedule.activity(active, quietMinutes)
            } else {
                receiver.stop()
                stopMeshLoop()
                syncSchedule.activity(false)
            }
        }
    }
    private var meshRetryJob: Job? = null
    private fun startMeshLoop() {
        if (meshRetryJob?.isActive == true) return
        if (!foreground || !unlocked || !sync.automatic || sync.needsReview || !hasSyncGroup) return
        meshRetryJob = viewModelScope.launch {
            var backoffMs = 8_000L
            while (isActive && foreground && unlocked && sync.automatic && !sync.needsReview && hasSyncGroup) {
                val before = sync.onlineCount
                if (syncing?.isActive != true) connectMissing()
                if (sync.onlineCount > before) backoffMs = 8_000L
                else backoffMs = (backoffMs * 2).coerceAtMost(300_000L)
                delay(backoffMs)
            }
        }
    }
    private fun stopMeshLoop() {
        meshRetryJob?.cancel()
        meshRetryJob = null
    }
    private suspend fun connectMissing() {
        if (!foreground || !unlocked || !sync.automatic || sync.needsReview) return
        val live = receiver.connectedDevices.map(receiver::linkedPin).toSet()
        val added = try {
            sync.connectMesh(live) { err -> viewModelScope.launch { recordIssue("mesh.connect", err) } }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (err: Exception) { recordIssue("mesh.connect", err); false }
        if (added) syncSchedule.activity(active, quietMinutes)
    }
    private fun memberFound(pin: String) {
        if (!active || !sync.automatic || sync.needsReview || memberRealtime(pin) || !sync.discoveryDue(pin)) return
        if (sync.rediscovered(pin)) syncSchedule.schedule(50L, immediate = false)
        else viewModelScope.launch { connectMissing() }
    }
    private fun relayChange(kind: String? = null) {
        sync.localChange(kind)
        startMeshLoop()
        syncSchedule.schedule(250L)
    }
    private fun receivedChanges(kind: String? = null) {
        if (receiver.active) receiver.changed(kind)
        // A later member can supply data that earlier members have not seen yet.
        if (sync.devices.size > 1) relayChange(kind)
    }
    private fun resumeReceiver() {
        if (foreground && unlocked && sync.automatic && !sync.needsReview) {
            receiver.start(sync.scopes)
            startMeshLoop()
        } else {
            stopMeshLoop()
        }
    }
    val exchangingPeer get() = sync.exchanging
    fun memberDetail(id: String) = sync.detail(id)
    fun memberOnline(id: String): Boolean {
        if (sync.memberOnline(id)) return true
        return receiver.connectedDevices.any { receiver.linkedPin(it) == id }
    }
    fun memberRealtime(id: String): Boolean {
        if (sync.memberRealtime(id)) return true
        return receiver.connectedDevices.any { receiver.linkedPin(it) == id }
    }
    fun memberPlatform(id: String) = sync.memberPlatform(id)
    val groupId get() = sync.groupId
    val trustedPeers get() = sync.devices
    val uniqueIncomingDevices get() = receiver.devices.filter { id ->
        val pin = receiver.linkedPin(id)
        pin.isEmpty() || trustedPeers.none { it.id == pin }
    }
    val selectedPeer get() = sync.selected
    val hasSyncGroup get() = trustedPeers.isNotEmpty() || receiver.devices.isNotEmpty()
    val syncTotalCount get() = trustedPeers.size + uniqueIncomingDevices.size
    val syncOnlineCount get() = trustedPeers.count { memberOnline(it.id) } + uniqueIncomingDevices.count { it in receiver.connectedDevices }
    val syncRealtime get() = sync.realtimeCount > 0 || receiver.connectedDevices.isNotEmpty()
    val syncPeer get() = sync.address
    val syncMessage get() = sync.message
    val syncPreview get() = sync.summary
    val syncPending get() = sync.pending
    val syncScopes get() = sync.scopes
    val syncAutomatic get() = sync.automatic
    val syncNeedsReview get() = sync.needsReview
    val syncLast get() = sync.last
    val syncConflicts get() = sync.conflicts
    fun modelConflict(id: String) = sync.modelConflict(id)
    var syncRunning by mutableStateOf(false)
        private set
    private var syncing: Job? = null
    private val syncSchedule = PocketSyncSchedule(
        application, viewModelScope, sync, { syncing }, receiver::networkChanged,
        onRemoteRemoved = { pin -> handleRemoteRemoval(pin) },
    ) { periodic, minutes ->
        backgroundSync(periodic = periodic, minutes = minutes)
    }
    val groupChat = GroupChat(
        viewModelScope, sync.groups, connection::view, connection::requestAssist,
        ::queued, ::overlayError, { receiver.changed("groups"); sync.localChange("groups"); syncSchedule.schedule(150L) },
        replySpeed = { groupSpeed },
    ) { progress ->
        if (progress.dismissed) {
            liveUpdates.dismiss(LiveActivityKind.GROUP)
        } else {
            val speakerEntry = libraryEntries.find {
                it.id == progress.speakerId && it.version == progress.speakerVersion
            } ?: libraryEntries.find { it.id == progress.speakerId }
            val subtitle = if (progress.completed) "一起聊天已完成" else "${progress.speakerName} 正在输入…"
            liveUpdates.update(
                LiveProgressPayload(
                    kind = LiveActivityKind.GROUP,
                    title = progress.topic.ifBlank { "一起聊天" },
                    subtitle = subtitle,
                    detail = progress.lastLine,
                    indeterminate = !progress.completed,
                    completed = progress.completed,
                    accentColor = conversationPalette?.accent?.toArgb(),
                    avatarKey = speakerEntry?.key ?: currentCharacter?.key,
                ),
            )
        }
    }
    val needsWorkerSync get() = !active && sync.automaticReady && !syncRunning
    val needsWorkerCare get() = !active && !checkingCare

    suspend fun roleBackup(owner: String): String = queued("backup.export", json("owner" to owner)).getString("file")

    private suspend fun queued(method: String, params: JSONObject = JSONObject()): JSONObject {
        val completion = CompletableDeferred<JSONObject>()
        queue.send(Command(method, params, completion = completion))
        return try { completion.await() } finally { completion.cancel() }
    }

    fun configureSyncNetwork(host: String, mode: String, mobile: Boolean) {
        sync.stopWatching()
        receiver.configureNetwork(host, mode, mobile)
        if (sync.automaticReady && active) {
            receiver.start(sync.scopes)
            sync.wakeAll()
            syncSchedule.schedule(0L)
        }
    }

    fun backgroundSync(manual: Boolean = false, periodic: Boolean = false, minutes: Int = 0): Job {
        syncing?.takeIf { it.isActive }?.let { return it }
        syncSchedule.pauseTimer()
        return viewModelScope.launch {
            syncRunning = true
            var syncLiveShown = false
            try {
                DiagnosticLogger.info("sync", "sync.exchange.started", category = DiagnosticLogger.Category.Business, status = DiagnosticLogger.Status.Started, details = mapOf("manual" to manual, "periodic" to periodic))
                queued("sync.ready")
                CompanionStats.syncAttempts++
                val failed = sync.reconcile(
                    currentCharacter,
                    manual,
                    read = { queued("sync.snapshot", json("scope" to it)) },
                    apply = { scope, value, expected -> queued("sync.receive", json("scope" to scope, "value" to value, "expected" to expected)) },
                    modelKeys = { queued("sync.keys", it) },
                    refresh = { queued("sync.library"); receivedChanges() },
                    onChange = { receivedChanges("groups") },
                    onProgress = { subtitle, detail, percent, indeterminate ->
                        syncLiveShown = true
                        liveUpdates.update(
                            LiveProgressPayload(
                                kind = LiveActivityKind.SYNC,
                                title = "设备同步",
                                subtitle = subtitle,
                                detail = detail,
                                percent = percent,
                                indeterminate = indeterminate,
                                accentColor = conversationPalette?.accent?.toArgb(),
                                avatarKey = currentCharacter?.key,
                            ),
                            throttleMs = if (percent != null && percent in 1..99) 700L else 0L,
                        )
                    },
                    periodic = periodic, minutes = minutes, onFailure = ::recordIssue,
                    onConnected = syncSchedule::watchConnected,
                    onRemoteRemoved = { pin -> handleRemoteRemoval(pin) },
                )
                if (failed.isNotEmpty()) CompanionStats.syncFailures++
                if (syncLiveShown) {
                    val summary = if (failed.isNotEmpty()) "有 " + failed.size + " 台设备未完成同步"
                        else sync.message.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() } ?: "同步完成"
                    liveUpdates.update(
                        LiveProgressPayload(
                            kind = LiveActivityKind.SYNC,
                            title = "设备同步",
                            subtitle = summary,
                            percent = 100,
                            completed = true,
                            accentColor = conversationPalette?.accent?.toArgb(),
                            avatarKey = currentCharacter?.key,
                        ),
                    )
                }
                DiagnosticLogger.info("sync", "sync.exchange.finished", category = DiagnosticLogger.Category.Business, status = if (failed.isEmpty()) DiagnosticLogger.Status.Succeeded else DiagnosticLogger.Status.Partial, details = mapOf("failed" to failed.size))
                syncSchedule.completed(failed.isEmpty())
            } catch (cancelled: CancellationException) {
                DiagnosticLogger.info("sync", "sync.exchange.cancelled", category = DiagnosticLogger.Category.Recovery, status = DiagnosticLogger.Status.Cancelled)
                if (syncLiveShown) liveUpdates.dismiss(LiveActivityKind.SYNC)
                throw cancelled
            } catch (failure: Exception) {
                DiagnosticLogger.error("sync", "sync.exchange.failed", failure, details = mapOf("outcome" to "failed"))
                if (syncLiveShown) liveUpdates.dismiss(LiveActivityKind.SYNC)
                CompanionStats.syncFailures++
                if (syncOnlineCount == 0) {
                    sync.report(if (sync.automatic) "部分设备暂时无法连接，稍后会自动重试" else "暂时联系不上组内设备，请检查对方是否开启同步")
                }
                syncSchedule.completed(false)
            } finally { syncRunning = false }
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
    var careStage = false
    var careOverlayBusy = false
    var openCompanion by mutableStateOf(false)
    var openStage by mutableStateOf(false)
    var openWardrobe by mutableStateOf(false)
    var openSettings by mutableStateOf(false)
    var openGroups by mutableStateOf(false)
    var openSync by mutableStateOf(false)
    val liveUpdates = (application as PocketApplication).liveUpdates
    private var chatLiveTarget: CharacterEntry? = null
    private var chatLivePosted = false
    private var chatLiveTimer: Job? = null
    var widgetShowMeters by mutableStateOf(appearance.getBoolean("widgetShowMeters", true))
        private set
    var widgetTapAction by mutableStateOf(WidgetTapAction.fromKey(appearance.getString("widgetTapAction", null)))
        private set
    var widgetAvatarMode by mutableStateOf(WidgetAvatarMode.fromKey(appearance.getString("widgetAvatarMode", null)))
        private set
    var openCare by mutableStateOf<String?>(null)
    var careNotifications by mutableStateOf(appearance.getBoolean("careNotifications", false))
        private set
    private var careScheduled: Boolean? = null
    private var checkingCare = false

    fun enableCareNotifications(enabled: Boolean) {
        careNotifications = enabled
        appearance.edit { putBoolean("careNotifications", enabled) }
        scheduleCare()
    }

    private fun syncNewMessage() {
        if (receiver.active) receiver.changed("messages")
        sync.localChange("messages")
        syncSchedule.schedule(150L)
    }

    private fun scheduleMessage(view: JSONObject, text: Boolean) {
        if (text) textMessageTimer?.cancel() else messageTimer?.cancel()
        val next = view.optJSONObject("nextMessage") ?: return
        val bridge = (if (text) textEngine else engine) ?: return
        val target = if (text) conversation?.key ?: return else null
        val timer = viewModelScope.launch {
            delay((next.getLong("due") - System.currentTimeMillis()).coerceAtLeast(1L))
            if (bridge === (if (text) textEngine else engine)) {
                queue.send(Command("chat.advance", json("id" to next.getString("id")), chatTarget = target))
            }
        }
        if (text) textMessageTimer = timer else messageTimer = timer
    }

    private fun scheduleCare() {
        scheduleCareTimer()
        val care = state?.details?.optJSONObject("proactive")
        val enabled = careNotifications && modelSettings.optBoolean("enabled") && (care?.optLong("next") ?: 0L) > 0L
        val next = if (enabled) care?.optLong("next") ?: 0L else 0L
        if (appearance.getLong("careNext", 0L) != next) appearance.edit { putLong("careNext", next) }
        if (careScheduled != enabled) {
            PocketCareWorker.schedule(getApplication(), enabled)
            careScheduled = enabled
        }
    }

    private fun scheduleCareTimer() {
        careTimer?.cancel()
        val care = state?.details?.optJSONObject("proactive") ?: return
        if (!active || !modelSettings.optBoolean("enabled")) return
        val due = care.optLong("next")
        if (due <= 0) return
        careTimer = viewModelScope.launch {
            delay((due - System.currentTimeMillis()).coerceAtLeast(1000L))
            while (active) {
                if (canDeliverCare()) viewModelScope.launch { checkCare() }
                delay(if (deepIdle) 900_000L else 60_000L)
            }
        }
    }

    private fun scheduleRefresh() {
        refresh?.cancel()
        if (!active || state == null) return
        val period = if (deepIdle) 900_000L else 60_000L
        val boundary = state?.details?.optLong("sleepBoundary") ?: 0L
        val remaining = boundary - System.currentTimeMillis()
        refresh = viewModelScope.launch {
            delay(if (remaining in 1..period) remaining else period)
            if (active && engine != null && !busy) queue.trySend(Command("role.refresh", JSONObject()))
            else scheduleRefresh()
        }
    }

    private fun canDeliverCare(reply: Boolean = state?.details?.optJSONObject("proactive")?.has("replyKind") == true): Boolean {
        if (busy || pendingChat != null || !draft.empty || !modelSettings.optBoolean("enabled")) return false
        if (unlocked && foreground) return if (chatVisible) reply && textEngine == null else careStage
        if (overlayVisible) return !careOverlayBusy
        return careNotifications && PocketNotices.careAllowed(getApplication())
    }

    suspend fun checkCare() {
        if (checkingCare) return
        checkingCare = true
        try {
            val bridge = engine ?: return
            val entry = currentCharacter ?: return
            val config = state?.details?.optJSONObject("proactive") ?: return
            val reply = config.has("replyKind")
            if (config.optLong("next") !in 1L..System.currentTimeMillis() || !canDeliverCare(reply)) return
            val model = modelSettings
            if (!queued("proactive.due").optBoolean("due")) return
            val desktop = !reply && sync.desktopHandlesCare(entry)
            if (bridge !== engine || model !== modelSettings) return
            val session = config.optString("dailySessionId")
            val realityRevision = reality.revision
            val snapshot = if (desktop) null else reality.snapshot(entry.id, session, foreground && unlocked, care = true)
            if (bridge !== engine || model !== modelSettings || !canDeliverCare(reply)) return
            val prepared = queued("proactive.prepare", json("desktop" to desktop, "key" to entry.key,
                "visible" to (foreground && chatVisible), "reality" to snapshot))
            val body = prepared.optJSONObject("body") ?: return
            val finish = json("id" to prepared.getString("id"), "reply" to reply)
            if (bridge === engine && model === modelSettings && canDeliverCare(reply) &&
                (snapshot == null || realityRevision == reality.revision)) {
                try {
                    val response = withContext(Dispatchers.IO) { connection.requestAssist(body, model.getString("baseUrl"), entry.id, "care") }
                    finish.put("response", response)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { finish.put("failed", true) }
            } else finish.put("cancel", true)
            if (snapshot != null && realityRevision != reality.revision) finish.put("cancel", true)
            if (bridge === engine) queued("proactive.finish", finish)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return }
        finally { checkingCare = false }
    }

    private val assistPreferences = application.getSharedPreferences("pocket-chat-assist", Application.MODE_PRIVATE)
    private fun normalizedReplySpeed(value: String?): String = if (value == "fast") "fast" else "slow"
    private fun readReplySpeed(key: String): String {
        val value = normalizedReplySpeed(assistPreferences.getString(key, null))
        if (assistPreferences.getString(key, null) != value) assistPreferences.edit { putString(key, value) }
        return value
    }
    var directSpeed by mutableStateOf(readReplySpeed("directSpeed"))
        private set
    var groupSpeed by mutableStateOf(readReplySpeed("groupSpeed"))
        private set
    fun setReplySpeed(group: Boolean, speed: String) {
        val value = normalizedReplySpeed(speed)
        assistPreferences.edit { putString(if (group) "groupSpeed" else "directSpeed", value) }
        if (group) groupSpeed = value else directSpeed = value
    }
    var assistSettings by mutableStateOf(JSONObject(assistPreferences.getString("options", "{}") ?: "{}"))
        private set
    val assistPrompts: JSONObject get() = json(
        "global" to JSONObject(assistPreferences.getString("global", "{}") ?: "{}"),
        "character" to JSONObject(chatCharacter?.id?.let { assistPreferences.getString("role:$it", "{}") } ?: "{}"),
    )
    var generatingTitle by mutableStateOf<String?>(null)
        private set
    private var chatVisible by mutableStateOf(false)
    var completionReady by mutableStateOf(false)
    private data class AssistInput(val key: String, val session: String, val last: String?, val prefix: String,
                                   val settings: JSONObject, val model: JSONObject)
    private var recommended by mutableStateOf<Pair<AssistInput, List<String>>?>(null)
    private var manualSuggested by mutableStateOf<Pair<String, List<String>>?>(null)
    private val suggestionsByTurn = SuggestionCache<AssistInput>(viewModelScope)
    private var predicted by mutableStateOf<Pair<AssistInput, String>?>(null)
    private fun manualSuggestKey(): String? {
        val current = chatState ?: return null
        val session = current.details.optJSONObject("session")?.optString("id").orEmpty()
        if (session.isEmpty()) return null
        return "${chatCharacter?.key}:$session:${current.messages.lastOrNull()?.id.orEmpty()}"
    }
    val suggestions get() = recommended?.takeIf { it.first == assistInput("suggest") }?.second
        ?: manualSuggested?.takeIf { draft.empty && pendingChat == null && it.first == manualSuggestKey() }?.second.orEmpty()
    val completion get() = predicted?.takeIf { it.first == assistInput("complete") }?.second.orEmpty()

    fun assistVisible(visible: Boolean) { chatVisible = visible }

    fun saveAssistSettings(value: JSONObject, prompts: JSONObject) {
        for (kind in listOf("title", "suggest", "complete")) {
            val name = value.getJSONObject(kind).getString("model")
            if (listOf("global", "character").any { group ->
                    val text = prompts.getJSONObject(group).getString(kind)
                    text.length > 2000 || '\u0000' in text
                }) { notice = "提示词须为 2000 字以内的文字"; return }
            if (name.length > 500 || name.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                notice = "请检查对话辅助模型名称"
                return
            }
        }
        assistPreferences.edit {
            putString("options", value.toString())
            putString("global", prompts.getJSONObject("global").toString())
            chatCharacter?.id?.let { putString("role:$it", prompts.getJSONObject("character").toString()) }
        }
        assistSettings = value
        notice = "已保存对话辅助设置"
    }

    private fun assistInput(kind: String, visibleOnly: Boolean = true): AssistInput? {
        if ((visibleOnly && (!chatVisible || !foreground || !unlocked)) || pendingChat != null || !modelSettings.optBoolean("enabled") ||
            assistSettings.optJSONObject(kind)?.optBoolean("enabled") != true) return null
        val current = chatState ?: return null
        val info = current.details.getJSONObject("session")
        if (info.optString("storyKey").isNotEmpty()) return null
        val session = info.getString("id")
        val last = current.messages.lastOrNull()
        if (kind == "suggest" && ((visibleOnly && !draft.empty) || last?.fromUser == true ||
                    last?.incomplete == true || last?.channel == "qq")) return null
        if (kind == "complete" && (!completionReady || draft.dialogue.isBlank() || draft.preview.length >= 2000)) return null
        val key = "${chatCharacter?.key}:${info.optLong("createdAt")}:${info.optLong("messageCount")}"
        return AssistInput(key, session, last?.id, if (kind == "complete") draft.dialogue else "", assistSettings, modelSettings)
    }

    private suspend fun recommendations(input: AssistInput) = suggestionsByTurn.get(input) {
        val result = assist("suggest", input.session) { input == assistInput("suggest", visibleOnly = false) }
        val choices = result.getJSONArray("suggestions")
        List(choices.length()) { choices.getString(it) }
    }

    private suspend fun assist(
        kind: String,
        sessionId: String,
        prefix: String = "",
        forceEnable: Boolean = false,
        valid: () -> Boolean,
    ): JSONObject {
        val bridge = checkNotNull(chatEngine)
        val settings = if (forceEnable) {
            JSONObject(assistSettings.toString()).apply {
                val item = optJSONObject(kind)?.let { JSONObject(it.toString()) } ?: JSONObject()
                put(kind, item.put("enabled", true))
            }
        } else assistSettings
        val params = json("characterId" to chatCharacter?.id, "kind" to kind, "sessionId" to sessionId, "prefix" to prefix, "settings" to settings, "prompts" to assistPrompts)
        val prepared = queued("assist.prepare", params)
        check(bridge === chatEngine && valid()) { "会话已更新" }
        val baseUrl = modelSettings.getString("baseUrl")
        val character = checkNotNull(chatCharacter).id
        val response = withContext(Dispatchers.IO) {
            connection.requestAssist(prepared.getJSONObject("body"), baseUrl, character, kind)
        }
        check(bridge === chatEngine && valid()) { "会话已更新" }
        return queued("assist.finish", params.put("revision", prepared.getString("revision")).put("response", response))
    }

    private fun observeAssist(kind: String) = viewModelScope.launch {
        var nextSample = 0L
        snapshotFlow { assistInput(kind) }.collectLatest { input ->
            if (kind == "suggest") recommended = null else predicted = null
            if (input == null) { nextSample = 0L; return@collectLatest }
            if (kind == "complete") {
                if (nextSample == 0L) nextSample = SystemClock.elapsedRealtime() + 1200
                delay((nextSample - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                nextSample = SystemClock.elapsedRealtime() + 1200
            }
            try {
                if (kind == "suggest") {
                    val choices = recommendations(input)
                    if (input == assistInput(kind)) recommended = input to choices
                } else {
                    val result = assist(kind, input.session, input.prefix) { input == assistInput(kind) }
                    if (input == assistInput(kind)) predicted = input to result.getString("suffix").take((2000 - draft.preview.length).coerceAtLeast(0))
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { return@collectLatest }
        }
    }

    fun acceptCompletion() {
        val suffix = completion
        if (suffix.isNotEmpty()) {
            completionReady = false
            draft = draft.copy(dialogue = (draft.dialogue + suffix).take(2000))
        }
    }

    fun requestManualAssist(kind: String) {
        if (busy || pendingChat != null) return
        val state = chatState ?: return
        val sessionId = state.details.optJSONObject("session")?.optString("id").orEmpty()
        if (sessionId.isEmpty()) return
        if (kind == "title") {
            regenerateTitle(sessionId)
            return
        }
        val settings = assistSettings
        val model = modelSettings
        val prefix = if (kind == "complete") draft.dialogue else ""
        val key = chatCharacter?.key ?: return
        viewModelScope.launch {
            try {
                val result = assist(kind, sessionId, prefix, forceEnable = true) {
                    chatCharacter?.key == key && settings === assistSettings && model === modelSettings
                }
                if (kind == "suggest") {
                    val choices = result.getJSONArray("suggestions")
                    val list = List(choices.length()) { choices.getString(it) }
                    manualSuggestKey()?.let { manualSuggested = it to list }
                } else if (kind == "complete") {
                    val suffix = result.getString("suffix").take((2000 - draft.preview.length).coerceAtLeast(0))
                    if (suffix.isNotEmpty()) {
                        draft = draft.copy(dialogue = (draft.dialogue + suffix).take(2000))
                    } else {
                        notice = "当前草稿没有可补充的内容"
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { notice = failure.message ?: "对话辅助请求失败" }
        }
    }

    fun regenerateTitle(sessionId: String, automatic: Boolean = false, onGenerated: ((String) -> Unit)? = null) {
        if (generatingTitle != null || pendingChat != null) return
        val settings = assistSettings
        val model = modelSettings
        generatingTitle = sessionId
        viewModelScope.launch {
            try {
                assist("title", sessionId, forceEnable = !automatic) { settings === assistSettings && model === modelSettings }
                val updated = chatState?.details?.rows("sessions")
                    ?.firstOrNull { it.optString("id") == sessionId }
                    ?.optString("title")
                    .orEmpty()
                if (updated.isNotEmpty()) onGenerated?.invoke(updated)
                if (!automatic) notice = "已更新会话标题"
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { if (!automatic) notice = failure.message ?: "标题生成失败" }
            finally { generatingTitle = null }
        }
    }

    init {
        power.start { next, clockChanged ->
            updatePower(next)
            if (clockChanged && active) {
                queue.trySend(Command("role.refresh", JSONObject()))
                scheduleCareTimer()
            }
        }
        observeAssist("suggest")
        observeAssist("complete")
        viewModelScope.launch {
            snapshotFlow {
                val bg = immersiveBackground
                val cur = currentCharacter
                val entries = libraryEntries
                val groups = collections
                listOf(bg, cur, entries, groups)
            }.collectLatest {
                val settings = immersiveBackground
                val current = currentCharacter
                val entries = libraryEntries
                val groups = collections
                if (settings.mode == ImmersiveBackgroundMode.Off) {
                    immersiveBackdropArt = null
                    return@collectLatest
                }
                val file = withContext(Dispatchers.IO) {
                    resolveImmersiveBackgroundFile(settings, current, entries, groups)
                }
                if (file == null) {
                    immersiveBackdropArt = null
                    return@collectLatest
                }
                val key = "${file.absolutePath}:${file.lastModified()}:${settings.customImageStamp}"
                if (immersiveBackdropArt?.sourceKey == key) return@collectLatest
                immersiveBackdropArt = withContext(Dispatchers.Default) {
                    buildImmersiveBackdropArt(file, key)
                }
            }
        }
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
                        "runtime.start", "session.import", "backup.restore", "character.chat", "character.select", "character.inspect", "package.preview", "package.install", "package.pending", "package.uninstall" -> 120_000L
                        "chat.send", "model.list", "model.test", "memory.extract", "memory.remember" -> 60_000L
                        else -> 30_000L
                    }
                    withTimeout(timeout) { execute(command) }
                    if (syncDelay(command.method) != null || command.method in setOf("character.select", "character.stop")) {
                        val hintKind = when (command.method) {
                            "role.action" -> "care"
                            "wardrobe.confirm" -> "wardrobe"
                            "chat.send" -> "messages"
                            "model.save", "model.guide", "model.provider.select", "model.import" -> "model"
                            "character.preferences" -> "preferences"
                            "book.save", "book.delete", "book.settings" -> "worldbook"
                            else -> null
                        }
                        if (receiver.active) receiver.changed(hintKind)
                        sync.localChange(hintKind)
                    }
                    if (command.method == "character.select" || command.method == "character.stop") syncSchedule.activity(active, quietMinutes)
                    else if ((!command.synchronized || sync.devices.size > 1) && (command.interactive || command.method == "memory.extract") &&
                        (command.method != "chat.send" || sync.scopes.any { it == "messages" || it in profileScopes })) {
                        syncDelay(command.method)?.let { syncSchedule.schedule(it) }
                    }
                } catch (rejected: CommandRejected) {
                    recordIssue(command.method, rejected)
                    error = rejected.message.orEmpty()
                } catch (timeout: TimeoutCancellationException) {
                    recordIssue(command.method, timeout)
                    failed(command, "操作超时，请重试")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    recordIssue(command.method, failure)
                    failed(command, failure.localizedMessage ?: "操作暂时无法完成")
                } finally {
                    if (command.method == "chat.accept") {
                        val id = command.params.getString("clientId")
                        outgoing.removeAll { it.id == id }
                        if (!command.params.has("acceptedId")) {
                            val key = command.params.getString("draftKey")
                            val sent = ChatDraft(command.params.optString("text"), command.params.optString("action"))
                            if (drafts[key]?.empty != false) drafts[key] = sent
                            finishSending(command)
                        }
                    }
                    if (command.method == "chat.send") finishSending(command)
                    if (command.method == "runtime.start" && isActive && currentCharacter == null) {
                        updateWidget()
                    }
                    opening = null
                    if (command.interactive && command.method != "chat.send") busy = false
                }
            }
        }
        busy = true
        queue.trySend(Command("runtime.start", JSONObject(), interactive = true))
    }

    fun displayMeters(show: Boolean) {
        showMeters = show
        appearance.edit().putBoolean("showMeters", show).apply()
    }

    fun showWidgetMeters(show: Boolean) {
        widgetShowMeters = show
        appearance.edit { putBoolean("widgetShowMeters", show) }
        updateWidget()
    }

    fun updateWidgetTapAction(action: WidgetTapAction) {
        widgetTapAction = action
        appearance.edit { putString("widgetTapAction", action.key) }
        CompanionWidget.setTapAction(getApplication(), action)
    }

    fun updateWidgetAvatarMode(mode: WidgetAvatarMode) {
        widgetAvatarMode = mode
        appearance.edit { putString("widgetAvatarMode", mode.key) }
        updateWidget()
    }

    private fun updateWidget() {
        val entry = currentCharacter
        val snapshot = state
        if (entry != null && snapshot != null) {
            val avatar = player.sample(SystemClock.elapsedRealtime())?.let { frame ->
                WidgetAvatarRenderer.render(frame, textures)
            }
            CompanionWidget.update(
                getApplication(), entry, snapshot, widgetShowMeters,
                avatar = avatar, appearanceRevision = player.revision, avatarMode = widgetAvatarMode,
            )
        }
        else CompanionWidget.clear(getApplication())
    }

    fun overlayError(message: String) { error = message }

    fun overlay(enabled: Boolean) {
        if (floating == enabled) return
        floating = enabled
        overlayHidden = false
        if (!foreground) syncActivity()
    }

    fun setHidden(hidden: Boolean) {
        if (!floating || hidden == overlayHidden) return
        overlayHidden = hidden
        if (!foreground) syncActivity()
    }

    private fun updatePower(next: PowerState) {
        val previous = device
        device = next
        if (previous.unlocked != unlocked) syncActivity()
        else if (previous != next) scheduleIdle()
    }

    fun refreshPower() {
        if (foreground) updatePower(power.current())
    }

    fun runtimeReport(): String = "foreground=$foreground unlocked=$unlocked system_unlocked=${power.current().unlocked} " +
        "runtime_active=$active busy=$busy engine=${engine?.backend ?: "idle"} rendering=${rendering(false)} " +
        "textures=${textures.size} missing_textures=${if (state == null) 0 else player.missingTextures(textures.keys)}"

    fun activity(visible: Boolean) {
        if (foreground == visible) return
        foreground = visible
        if (visible) {
            device = power.current()
            refreshAvatars(libraryEntries)
            if (chatLiveTarget == null) liveUpdates.dismiss(LiveActivityKind.CHAT)
        } else {
            chatLiveTarget?.let { target ->
                chatLivePosted = true
                liveUpdates.update(
                    LiveProgressPayload(
                        kind = LiveActivityKind.CHAT,
                        title = target.name,
                        subtitle = if (pendingReply.isBlank()) "正在思考回复…" else "正在回复…",
                        detail = pendingReply,
                        indeterminate = true,
                        accentColor = conversationPalette?.accent?.toArgb(),
                        avatarKey = target.key,
                    ),
                )
            }
        }
        syncActivity()
    }

    private fun syncActivity() {
        if (!foreground || !unlocked) { stopMeshLoop(); receiver.stop() } else resumeReceiver()
        val wasIdle = deepIdle
        if (overlayVisible) lastInteraction = SystemClock.elapsedRealtime()
        if (!active) syncSchedule.activity(false)
        scheduleIdle()
        if (runtimeActive != active) {
            runtimeActive = active
            if (active) syncSchedule.activity(true, resumeMinutes = if (overlayVisible) motionMode.syncMinutes else 0)
            if (active && voiceEnabled) voice.prepare(character?.voice) else voice.stop()
            player.activity(active && engine != null, SystemClock.elapsedRealtime())
            queue.trySend(Command("runtime.activity", json("active" to active)))
        } else if (active && foreground) {
            syncSchedule.schedule(0L)
            if (wasIdle) queue.trySend(Command("role.refresh", JSONObject()))
        }
        scheduleRefresh()
        scheduleCareTimer()
    }

    fun action(action: String) = interactive("role.action", json("action" to action))

    fun touch(x: Float, y: Float) = interactive("role.touch", json("x" to x.toDouble(), "y" to y.toDouble()))

    fun edgePose(pose: String?): Boolean = engine != null && queue.trySend(Command("overlay.edge", json("pose" to pose))).isSuccess

    private var autoTitleKey: String? = null

    private fun finishSending(command: Command) {
        if (sendRevision != command.params.optLong("revision")) return
        DiagnosticLogger.info("chat", "chat.send.succeeded", category = DiagnosticLogger.Category.Business, details = mapOf("revision" to command.params.optLong("revision")))
        pendingChat = null
        pendingReply = ""
        sendingKey = ""
        autoTitleKey = null
        busy = false
    }

    fun send(outgoing: ChatDraft = draft, fromOverlay: Boolean = false, retryId: String? = null): Boolean {
        if (outgoing.empty || (busy && sendingKey.isEmpty())) return false
        if (outgoing.preview.length > 2000) { error = "对话和动作合计请控制在 2000 字以内（含标记）"; return false }
        val direct = !fromOverlay && conversation != null
        val source = (if (direct) chatState else state) ?: return false
        val character = (if (direct) chatCharacter else currentCharacter) ?: return false
        val sessionId = source.details.getJSONObject("session").getString("id")
        val key = character.id + ":" + sessionId
        if (sendingKey.isNotEmpty() && (sendingKey != key || pendingStandalone != direct)) return false
        if (!active) refreshPower()
        if (!active) return false
        if (!source.details.getJSONObject("session").isNull("automaticTitle")) autoTitleKey = key
        val revision = ++sendRevision
        val target = if (direct) conversation?.key else null
        val clientId = "sending-" + revision
        val params = json("text" to outgoing.dialogue.trim(), "action" to outgoing.action.trim(), "draftKey" to key,
            "clientId" to clientId, "sessionId" to sessionId, "revision" to revision, "replySpeed" to directSpeed)
        if (retryId != null) params.put("acceptedId", retryId)
        val method = if (retryId == null) "chat.accept" else "chat.send"
        DiagnosticLogger.info("chat", "chat.send.started", category = DiagnosticLogger.Category.Business, status = DiagnosticLogger.Status.Started, details = mapOf("revision" to revision, "retry" to (retryId != null)))
        val command = Command(method, params, interactive = retryId != null, chatTarget = target)
        if (!queue.trySend(command).isSuccess) return false
        if (pendingChat != null) (if (direct) chatEngine else engine)?.interruptRequest()
        collectTask?.cancel()
        sendingKey = key
        pendingStandalone = direct
        pendingChat = outgoing
        pendingReply = ""
        busy = true
        error = null
        if (retryId == null) {
            this.outgoing.add(ChatLine(clientId, true, outgoing.preview, System.currentTimeMillis()))
            if (!fromOverlay) draft = ChatDraft()
        }
        return true
    }

    fun command(method: String, params: JSONObject = JSONObject()) = interactive(method, params, requireForeground = method != "sync.pair")

    fun selectStory(sessionId: String, key: String?) =
        command("session.story", json("id" to sessionId, "key" to key))

    suspend fun messagePreviews(entries: List<CharacterEntry>) = withContext(Dispatchers.IO) {
        entries.mapNotNull { entry ->
            runCatching {
                val save = TranscriptStore(getApplication(), entry.id).load(preview = true) ?: return@runCatching null
                val active = save.rows("sessions").find { it.optJSONObject("info")?.optString("id") == save.optString("activeSessionId") }
                val last = (active ?: save).rows("messages").lastOrNull() ?: return@runCatching null
                entry.id to (last.optString("text") to last.optLong("time"))
            }.getOrNull()
        }.toMap()
    }

    fun openChat(key: String) = command("character.chat", json("key" to key))

    fun leaveChat() {
        queue.trySend(Command("chat.leave", JSONObject()))
    }

    private fun releaseChat() {
        textMessageTimer?.cancel()
        textEngine?.close()
        textEngine = null
        textState = null
        conversation = null
    }

    private fun acceptChat(result: CoreBridge.Result) {
        val view = checkNotNull(result.view)
        val next = decodeState(view)
        if (view.optString("notice").isNotBlank()) notice = view.optString("notice")
        if (textEngine != null) {
            textState = next
            scheduleMessage(view, true)
        }
        else {
            state = next
            publishSystemState(next)
        }
    }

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

    fun previewPublisher(uri: Uri, token: String = "") =
        interactive("package.key", json("uri" to uri.toString(), "token" to token), requireForeground = false)
    fun dismissNotice() { notice = "" }
    fun closeDocument() { archiveDocument = null }
    fun refreshReminders() { state?.let(::publishSystemState) }

    private fun interactive(method: String, params: JSONObject, requireForeground: Boolean = true, fromOverlay: Boolean = false): Boolean {
        val chatTarget = conversation?.key?.takeIf { !fromOverlay &&
            method != "session.active" && (method == "chat.send" || method.startsWith("session.") || method == "backup.restore" || method.startsWith("memory.")) }
        if (requireForeground && !active) refreshPower()
        if (busy || requireForeground && !active) {
            if (method == "character.stop" || method == "character.select") {
                error = if (busy) "正在处理上一次操作，请稍后重试" else "请解锁屏幕并返回应用后重试"
                DiagnosticLogger.warn("pocket.runtime", "character.command.blocked", details = mapOf(
                    "method" to method, "busy" to busy, "foreground" to foreground, "unlocked" to unlocked,
                ))
            }
            return false
        }
        if (chatTarget == null && engine == null && !method.startsWith("package.") && !method.startsWith("model.") && !method.startsWith("sync.") &&
            !method.startsWith("character.") && method != "archive.read") return false
        if (chatTarget == null && method != "character.chat") overlayInteraction()
        notice = ""
        error = null
        busy = true
        if (queue.trySend(Command(method, params, interactive = true, chatTarget = chatTarget)).isSuccess) return true
        busy = false
        return false
    }

    private fun failed(command: Command, message: String) {
        val method = command.method
        if (method == "chat.send" || method == "chat.accept") {
            DiagnosticLogger.warn("chat", "chat.send.failed", category = DiagnosticLogger.Category.Recovery, status = DiagnosticLogger.Status.Failed, details = mapOf("message" to message.take(120)))
        }
        error = message
        if (command.chatTarget != null && textEngine != null) {
            releaseChat()
            return
        }
        if (method.startsWith("sync.")) return
        if (method.startsWith("package.") || method.startsWith("model.") || method.startsWith("character.") && method != "character.privacy" ||
            method == "archive.read" || method == "runtime.start") {
            if (engine == null) sandbox.close()
            return
        }
        releaseCharacter()
    }

    private fun releaseCharacter() {
        messageTimer?.cancel()
        releaseChat()
        voice.release()
        engine?.close()
        engine = null
        sandbox.close()
        state = null
        scheduleRefresh()
        character = null
        currentCharacter = null
        conversationPalette = null
        scheduleCare()
        sync.characterChanged(null)
        textures = emptyMap()
        textureBudgets = emptyMap()
        overlayVisibleBounds = OverlayVisibleBounds()
        player.activity(false, SystemClock.elapsedRealtime())
        updateWidget()
    }

    private suspend fun readSync(scope: JSONObject): JSONObject = if (scope.getString("kind") == "model") portableModel(modelSettings)
        else checkNotNull(engine?.call("sync.read", json("scope" to scope))?.view?.getJSONObject("value")) { "请先启动目标角色" }

    private suspend fun writeSync(scope: JSONObject, value: JSONObject) {
        val kind = scope.getString("kind")
        if (kind == "model") {
            check(value.optString("baseUrl").isNotEmpty() || modelSettings.optString("baseUrl").isEmpty()) {
                "对方未配置模型服务，已保留本机设置"
            }
        }
        if (kind == "model" && value.has("providers")) {
            execute(Command("model.import", value))
        } else if (kind == "model") {
            check(!modelSettings.optBoolean("hasKey") || modelSettings.getString("baseUrl") == value.getString("baseUrl")) {
                "接口地址已改变，请先在链接与模型中清除旧密钥，或手动配置新服务"
            }
            execute(Command("model.save", portableModel(value).put("apiKey", "").put("clear", false)))
        } else {
            val result = checkNotNull(engine).call("sync.apply", json("scope" to scope, "value" to value))
            applyResult(checkNotNull(engine), result)
            clearInspection()
        }
    }

    private suspend fun exchangeModelKey(body: JSONObject): JSONObject {
        check(unlocked && sync.automatic && !sync.needsReview && "model" in sync.scopes) {
            "模型配置同步已关闭"
        }
        val result = withContext(Dispatchers.IO) { connection.exchangeKey(body) }
        if (body.getString("op") == "put") {
            modelSettings = connection.view()
            availableModels = emptyList()
            engine?.call("model.settings", modelSettings)?.let(::accept)
            textEngine?.call("model.settings", modelSettings)?.let(::acceptChat)
        }
        return result
    }

    private suspend fun syncLocal(command: Command): JSONObject {
        when (command.method) {
            "backup.export" -> {
                val bridge = if (conversation != null) chatEngine else engine
                check(chatCharacter?.id == command.params.getString("owner"))
                return checkNotNull(bridge?.call("backup.export")?.view)
            }
            "proactive.due" -> return checkNotNull(engine?.call(command.method, command.params)?.view)
            "proactive.prepare" -> {
                if (!canDeliverCare() || currentCharacter?.key != command.params.optString("key")) return JSONObject()
                val prepared = checkNotNull(engine?.call(command.method, command.params)?.view)
                prepared.optJSONObject("state")?.let { state = decodeState(it); scheduleCare() }
                return prepared
            }
            "proactive.finish" -> {
                val background = !active
                if (!canDeliverCare(command.params.optBoolean("reply"))) command.params.put("cancel", true)
                val current = checkNotNull(engine)
                val result = current.call(command.method, command.params.put("background", background))
                applyResult(current, result)
                if (result.view?.optBoolean("followupSent") == true) syncNewMessage()
                val text = result.view?.optString("careMessage").orEmpty()
                if (background && text.isNotEmpty() && careNotifications && !active) {
                    PocketNotices.care(getApplication(), checkNotNull(currentCharacter).id, checkNotNull(state).name, text)
                }
                return JSONObject()
            }
            "assist.prepare", "assist.finish" -> {
                check(chatCharacter?.id == command.params.getString("characterId")) { "会话已更新" }
                val result = checkNotNull(chatEngine).call(command.method, command.params)
                if (command.method == "assist.finish" && command.params.getString("kind") == "title") {
                    acceptChat(result)
                    return JSONObject()
                }
                return checkNotNull(result.view)
            }
            "group.prompt", "group.delivery", "group.remember" -> {
                val params = command.params
                val person = params.optJSONObject("participant")
                val entry = person?.let { target -> libraryEntries.find {
                    it.id == target.getString("characterId") && it.version == target.getString("version")
                } ?: error("请先安装参与角色的对应版本") }
                if (command.method != "group.remember") {
                    val participants = params.optJSONArray("participants")
                    if (participants != null) params.put("participantsContext", withContext(Dispatchers.IO) {
                        JSONArray((0 until participants.length()).map { index ->
                            val target = participants.getJSONObject(index)
                            val participant = libraryEntries.find {
                                it.id == target.getString("characterId") && it.version == target.getString("version")
                            } ?: error("请先安装参与角色的对应版本")
                            val saved = TranscriptStore(getApplication(), participant.id).load(preview = true)
                            val context = packages.roleText(participant)
                            collections.resolve(participant)?.let { context.put("collection", packages.catalog.read(it)) }
                            context.put("preferences", saved?.optJSONObject("state")?.optJSONObject("character"))
                                .put("book", saved?.optJSONObject("book"))
                            context
                        })
                    })
                    if (entry != null) params.put("speaker", withContext(Dispatchers.IO) {
                        val saved = TranscriptStore(getApplication(), entry.id).load(preview = true)
                        val speaker = packages.roleText(entry)
                        collections.resolve(entry)?.let { speaker.put("collection", packages.catalog.read(it)) }
                        speaker.put("preferences", saved?.optJSONObject("state")?.optJSONObject("character"))
                            .put("book", saved?.optJSONObject("book"))
                    })
                    return engine?.call(command.method, params)?.view ?: sandbox.prompt(command.method, params, connection)
                }
                requireNotNull(entry)
                if (entry.id == currentCharacter?.id) {
                    val current = checkNotNull(engine)
                    applyResult(current, current.call(command.method, params))
                } else {
                    val assets = withContext(Dispatchers.IO) { packages.load(entry.key) }
                    val (editor, _) = sandbox.open(assets, connection, textOnly = true)
                    editor.use { it.call(command.method, params) }
                }
            }
            "sync.keys" -> {
                val result = exchangeModelKey(command.params)
                if (command.params.optString("op") == "put") receivedChanges("model")
                return result
            }
            "sync.peer" -> {
                check(foreground && unlocked && receiver.accepts(command.params)) { "接收已结束" }
                val route = command.params.optString("route")
                val body = command.params.optJSONObject("body")
                if (route == "modelkeys") {
                    val response = exchangeModelKey(checkNotNull(body))
                    check(foreground && unlocked && receiver.accepts(command.params)) { "接收已结束" }
                    return response
                }
                if (route != "groups" && body?.optJSONObject("scope")?.optString("kind") == "model") {
                    val target = body.getJSONObject("scope")
                    val value = readSync(target)
                    val revision = syncHash(value)
                    if (route == "apply") {
                        check(body.getString("revision") == revision) { "模型设置已变化，请重新同步" }
                        writeSync(target, body.getJSONObject("value"))
                        return json("state" to "applied")
                    }
                    check(route == "read" || route == "revision")
                    if (body.optString("knownRevision") == revision) return json("unchanged" to true, "revision" to revision)
                    return json("revision" to revision, "value" to value)
                }
                if (route == "groups") return sync.groups.receive(command.params.getJSONObject("body"))
                if (command.params.optBoolean("refresh")) {
                    refreshLibrary()
                    return JSONObject()
                }
                val bridge = checkNotNull(engine) { "请先打开目标角色" }
                val result = bridge.call("sync.peer", command.params)
                val view = checkNotNull(result.view)
                if (view.has("session")) applyResult(bridge, result)
                return view.getJSONObject("peerResponse")
            }
            "sync.snapshot" -> return readSync(command.params.getJSONObject("scope"))
            "sync.receive" -> {
                val scope = command.params.getJSONObject("scope")
                if (scope.getString("kind") != "messages") {
                    check(syncHash(readSync(scope)) == command.params.getString("expected")) { "本机内容已更新" }
                }
                writeSync(scope, command.params.getJSONObject("value"))
                receivedChanges(scope.getString("kind"))
            }
            "sync.library" -> refreshLibrary()
        }
        return JSONObject()
    }

    private suspend fun paletteFor(entry: CharacterEntry): ConversationPalette? {
        val group = collections.resolve(entry) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { packages.catalog.resource(group, "theme")?.conversationPalette() }.getOrNull()
        }
    }

    private suspend fun refreshLibrary() {
        val (entries, groups) = withContext(Dispatchers.IO) { packages.entries() to packages.collections() }
        val (statuses, trusted, pending) = withContext(Dispatchers.IO) {
            Triple(packages.signatureStatuses(entries.map { it.key } + groups.map { it.key }),
                packages.trustedPublishers(), packages.pendingKeys())
        }
        signatures = statuses
        publishers = trusted
        pendingPackages = pending
        libraryEntries = entries
        collections = groups
        val current = currentCharacter
        conversationPalette = current?.let { paletteFor(it) }
        if (current != null) engine?.let { bridge ->
            val group = withContext(Dispatchers.IO) { groups.resolve(current)?.let(packages.catalog::read) }
            applyResult(bridge, bridge.call("collection.reload", json("group" to group)))
        }
        characterAvatars = characterAvatars.filterKeys { key -> entries.any { it.key == key } }
        if (foreground) refreshAvatars(entries)
    }

    private suspend fun stopCharacter() {
        val current = engine
        current?.call("runtime.save")
        withContext(Dispatchers.IO) { library.select(null) }
        try { current?.call("runtime.close") } finally { releaseCharacter() }
    }

    private suspend fun uninstall(key: String) {
        val entry = libraryEntries.find { it.key == key }
        val name = entry?.name ?: collections.find { it.key == key }?.name ?: error("资源包列表已更新")
        syncSchedule.pause()
        try {
            syncing?.cancelAndJoin()
            if (currentCharacter?.key == key) stopCharacter()
            else if (library.selected() == key) withContext(Dispatchers.IO) { library.select(null) }
            if (inspection?.entry?.key == key) clearInspection()
            if (installed?.key == key) dismissInstallation()
            withContext(Dispatchers.IO) { packages.uninstall(key) }
            notice = "已卸载 $name"
        } finally {
            syncSchedule.activity(active, quietMinutes)
            refreshLibrary()
        }
    }

    private suspend fun execute(command: Command) {
        val direct = command.chatTarget != null
        if (direct && command.chatTarget != conversation?.key) return
        val bridge = if (direct) chatEngine else engine
        if (command.method == "chat.accept") {
            val accepted = checkNotNull(bridge).call("chat.accept", command.params)
            val view = checkNotNull(accepted.view)
            command.params.put("acceptedId", view.getString("acceptedId"))
            outgoing.removeAll { it.id == command.params.getString("clientId") }
            if (direct) acceptChat(accepted) else applyResult(bridge, accepted)
            syncNewMessage()
            if (view.optBoolean("localReply")) {
                finishSending(command)
                syncSchedule.schedule(150L)
            } else if (sendRevision == command.params.getLong("revision")) {
                collectTask = viewModelScope.launch {
                    delay(view.getLong("collectMs"))
                    queue.send(Command("chat.send", command.params, interactive = true, chatTarget = command.chatTarget))
                }
            }
            return
        }
        if (command.method == "chat.send" && sendRevision != command.params.getLong("revision")) return
        if (command.method.startsWith("sync.")) {
            if (command.method == "sync.now") { backgroundSync(manual = true); return }
            syncSchedule.pause()
            syncing?.cancelAndJoin()
            try {
                sync.run(command.method, command.params, currentCharacter, ::readSync, ::writeSync)
                if (command.method == "sync.apply") receivedChanges("model")
                if (command.method in setOf("sync.pair", "sync.select", "sync.options", "sync.forget")) {
                    if (command.method != "sync.select") { receiver.stop(); resumeReceiver() }
                    if (receiver.active) receiver.changed()
                    PocketSyncWorker.schedule(getApplication(), sync.automaticReady)
                }
            } finally {
                syncSchedule.activity(active, quietMinutes)
                if (command.method in setOf("sync.pair", "sync.options", "sync.status", "sync.apply")) syncSchedule.schedule(50L)
            }
            return
        }
        when (command.method) {
            "runtime.start" -> {
                DiagnosticLogger.info("character.lifecycle", "character.load.started", category = DiagnosticLogger.Category.Business, status = DiagnosticLogger.Status.Started)
                refreshLibrary()
                try { sync.groups.load() } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    error = "共同记录读取失败"
                }
                val key = withContext(Dispatchers.IO) { library.selected() }
                if (libraryEntries.any { it.key == key }) changeCharacter(checkNotNull(key))
                DiagnosticLogger.info("character.lifecycle", "character.load.succeeded", category = DiagnosticLogger.Category.Business, details = mapOf("count" to libraryEntries.size))
            }
            "character.chat" -> {
                DiagnosticLogger.info("chat", "chat.open.started", category = DiagnosticLogger.Category.Business, status = DiagnosticLogger.Status.Started)
                releaseChat()
                val key = command.params.getString("key")
                val entry = libraryEntries.single { it.key == key }
                if (entry.id != currentCharacter?.id) {
                    val assets = withContext(Dispatchers.IO) { packages.load(key) }
                    val (reader, result) = sandbox.open(assets, connection, textOnly = true)
                    try {
                        textState = decodeState(checkNotNull(result.view))
                        textEngine = reader
                    } catch (failure: Exception) {
                        reader.close()
                        throw failure
                    }
                }
                conversation = entry
                DiagnosticLogger.info("chat", "chat.open.succeeded", category = DiagnosticLogger.Category.Business, details = mapOf("characterId" to entry.id))
            }
            "chat.leave" -> releaseChat()
            "character.select" -> changeCharacter(command.params.getString("key"))
            "character.stop" -> {
                stopCharacter()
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
            "character.preferences", "character.privacy" -> {
                val candidate = inspection
                if (candidate == null || candidate.entry.id == currentCharacter?.id) {
                    val current = checkNotNull(bridge)
                    applyResult(current, current.call(command.method, command.params))
                    if (candidate != null) {
                        val data = checkNotNull(inspected)
                        val details = JSONObject(data.details.toString())
                        val activeDetails = checkNotNull(state).details
                        details.getJSONObject("character").put("preferences", activeDetails.getJSONObject("character").getJSONObject("preferences"))
                        details.put("adultMode", activeDetails.getBoolean("adultMode"))
                        inspected = data.copy(details = details)
                    }
                } else {
                    val (editor, _) = sandbox.open(candidate, connection)
                    editor.use { inspected = decodeState(checkNotNull(editor.call(command.method, command.params).view)) }
                }
                notice = "已保存角色设置"
            }
            "package.ignore" -> {
                withContext(Dispatchers.IO) { packages.pendingFile(command.params.getString("key")).delete() }
                refreshLibrary()
            }
            "package.revoke" -> {
                withContext(Dispatchers.IO) { packages.revokePublisher(command.params.getString("keyId")) }
                refreshLibrary()
            }
            "package.trust" -> {
                val key = publisherPreview ?: return
                check(command.params.getString("fingerprint") == key.fingerprint)
                withContext(Dispatchers.IO) { packages.trustPublisher(key) }
                publisherPreview = null
                refreshLibrary()
            }
            "package.dismissKey" -> publisherPreview = null
            "package.key" -> {
                val preview = packagePreview
                check(preview?.token.orEmpty() == command.params.getString("token"))
                val key = withContext(Dispatchers.IO) {
                    val uri = Uri.parse(command.params.getString("uri"))
                    val data = checkNotNull(getApplication<Application>().contentResolver.openInputStream(uri)).use { input ->
                        val bytes = ByteArray(16385)
                        var total = 0
                        while (total < bytes.size) {
                            val count = input.read(bytes, total, bytes.size - total)
                            if (count < 0) break
                            total += count
                        }
                        check(total < bytes.size) { "公钥文件过大" }
                        bytes.copyOf(total)
                    }
                    PublisherKey.parse(JSONObject(strictMetadata(data)))
                }
                if (preview == null) publisherPreview = key
                else packagePreview = withContext(Dispatchers.IO) { packages.supplyKey(preview, key) }
            }
            "package.preview", "package.pending" -> {
                val previous = packagePreview
                packagePreview = null
                packagePreview = withContext(Dispatchers.IO) {
                    previous?.let(packages::discard)
                    if (command.method == "package.pending") library.pending(command.params.getString("key"))
                    else library.preview(Uri.parse(command.params.getString("uri")))
                }
            }
            "package.cancel" -> {
                packagePreview?.let { withContext(Dispatchers.IO) { packages.discard(it) } }
                packagePreview = null
            }
            "package.collection" -> {
                val group = collections.single { it.key == command.params.getString("key") }
                withContext(Dispatchers.IO) { packages.catalog.configure(group, command.params) }
                refreshLibrary()
            }
            "package.install" -> {
                val preview = packagePreview ?: return
                check(command.params.getString("token") == preview.token) { "请重新预览资源包" }
                val approval = if (command.params.optBoolean("confirmed")) preview.token else null
                val entry = withContext(Dispatchers.IO) { packages.install(preview, approval) }
                packagePreview = null
                refreshLibrary()
                installed = entry
            }
            "package.uninstall" -> uninstall(command.params.getString("key"))
            "model.save" -> {
                val params = command.params
                val saved = withContext(Dispatchers.IO) { connection.save(params.getString("baseUrl"), params.getString("model"),
                    params.getString("memoryModel"), params.getBoolean("enabled"), params.getString("apiKey"), params.getBoolean("clear"),
                    params.opt("streaming") as? Boolean,
                    params.optString("providerId").takeIf { params.has("providerId") },
                    params.optString("providerName").takeIf { params.has("providerName") }, params.opt("protocol") as? String,
                    params.optJSONObject("sampling")) }
                modelSettings = saved
                availableModels = emptyList()
                bridge?.call("model.settings", saved)?.let(::accept)
                textEngine?.call("model.settings", saved)?.let(::acceptChat)
                notice = "已保存模型连接"
            }
            "model.provider.select" -> {
                modelSettings = withContext(Dispatchers.IO) { connection.selectProvider(command.params.getString("id")) }
                availableModels = emptyList()
                bridge?.call("model.settings", modelSettings)?.let(::accept)
                textEngine?.call("model.settings", modelSettings)?.let(::acceptChat)
                notice = "已切换模型服务"
            }
            "model.import" -> {
                modelSettings = withContext(Dispatchers.IO) { connection.importPortable(command.params) }
                availableModels = emptyList()
                bridge?.call("model.settings", modelSettings)?.let(::accept)
                textEngine?.call("model.settings", modelSettings)?.let(::acceptChat)
                notice = "已同步模型服务列表"
            }
            "model.guide" -> {
                val params = command.params
                val before = connection.view()
                check(before.optString("baseUrl") == params.getString("baseUrl")) { "模型服务已更改，请重新选择" }
                val mode = params.getString("mode")
                require(mode == "one" || mode == "two") { "请选择模型数量" }
                require(mode != "two" || params.getBoolean("assistEnabled") && params.getString("assistModel").isNotBlank()) { "请填写轻量生成模型" }
                val options = guidedAssistSettings(assistSettings, params.getBoolean("assistEnabled"), params.getString("assistModel"))
                val saved = withContext(Dispatchers.IO) {
                    connection.save(before.getString("baseUrl"), params.getString("model"), before.getString("memoryModel"),
                        true, "", false, null, params.optString("providerId").takeIf { params.has("providerId") },
                        params.optString("providerName").takeIf { params.has("providerName") })
                }
                modelSettings = saved
                availableModels = emptyList()
                bridge?.call("model.settings", saved)?.let(::accept)
                textEngine?.call("model.settings", saved)?.let(::acceptChat)
                check(assistPreferences.edit().putString("options", options.toString()).commit()) { "模型已保存，请重试保存对话辅助设置" }
                assistSettings = options
                notice = "已保存模型与对话辅助配置"
            }
            "model.list" -> {
                availableModels = withContext(Dispatchers.IO) { connection.models() }
                if (availableModels.isEmpty()) notice = "服务返回的模型列表为空"
            }
            "model.test" -> {
                val start = SystemClock.elapsedRealtime()
                withContext(Dispatchers.IO) { connection.test(command.params.getBoolean("memory")) }
                notice = "测试成功 ${SystemClock.elapsedRealtime() - start} ms"
            }
            "archive.read" -> {
                val current = inspection ?: character ?: return
                val document = current.documents.firstOrNull { it.id == command.params.optString("id") } ?: return
                archiveDocument = document.title to withContext(Dispatchers.IO) { current.readDocument(document) }
            }
            else -> {
                val before = if (direct) chatState else state
                val previousMessage = before?.messages?.lastOrNull()?.id
                val firstTurn = if (command.method == "chat.send" && modelSettings.optBoolean("enabled") &&
                    assistSettings.optJSONObject("title")?.optBoolean("enabled") == true)
                    before?.details?.getJSONObject("session")?.takeIf { autoTitleKey == sendingKey }
                else null
                if (direct) command.params.put("textOnly", true)
                val activeBridge = bridge ?: return
                if (command.method == "role.action" && !direct) {
                    currentCharacter?.let { sync.settleCare(it, command.params, ::readSync) }
                }
                val isChatSend = command.method == "chat.send"
                if (isChatSend || command.method == "chat.advance") command.params.put("visible", foreground && unlocked && chatVisible)
                val liveTarget = if (isChatSend) (if (direct) conversation else currentCharacter) else null
                val turn = liveTarget?.let { sync.reserve(it, before?.details?.optJSONObject("session")?.optString("id").orEmpty()) }
                if (liveTarget != null) {
                    chatLiveTarget = liveTarget
                    chatLivePosted = false
                    chatLiveTimer?.cancel()
                    chatLiveTimer = viewModelScope.launch {
                        if (foreground) delay(1200L)
                        if (chatLiveTarget?.key == liveTarget.key && !chatLivePosted) {
                            chatLivePosted = true
                            liveUpdates.update(
                                LiveProgressPayload(
                                    kind = LiveActivityKind.CHAT,
                                    title = liveTarget.name,
                                    subtitle = if (pendingReply.isBlank()) "正在思考回复…" else "正在回复…",
                                    detail = pendingReply,
                                    indeterminate = true,
                                    accentColor = conversationPalette?.accent?.toArgb(),
                                    avatarKey = liveTarget.key,
                                ),
                            )
                        }
                    }
                }
                val result = try {
                    val session = before?.details?.optJSONObject("session")
                    val params = if (liveTarget != null && modelSettings.optBoolean("enabled") && session != null &&
                        session.optString("storyKey").isBlank()) {
                        val snapshot = reality.snapshot(liveTarget.id, session.optString("id"), foreground && unlocked, care = false)
                        check(activeBridge === (if (direct) chatEngine else engine)) { "会话已更新" }
                        JSONObject(command.params.toString()).put("reality", snapshot)
                    } else command.params
                    val current = { !isChatSend || command.params.optLong("revision") == sendRevision }
                    activeBridge.call(command.method, params, current) { partial ->
                        if (!current() || params.optString("replySpeed") == "slow") return@call
                        pendingReply = partial
                        if (liveTarget != null && (chatLivePosted || !foreground)) {
                            chatLivePosted = true
                            liveUpdates.update(
                                LiveProgressPayload(
                                    kind = LiveActivityKind.CHAT,
                                    title = liveTarget.name,
                                    subtitle = "正在回复…",
                                    detail = partial,
                                    indeterminate = true,
                                    accentColor = conversationPalette?.accent?.toArgb(),
                                    avatarKey = liveTarget.key,
                                ),
                                throttleMs = 900L,
                            )
                        }
                    }
                } catch (failure: Throwable) {
                    turn?.finish()
                    if (liveTarget != null) {
                        chatLiveTimer?.cancel()
                        chatLiveTimer = null
                        chatLiveTarget = null
                        if (chatLivePosted) liveUpdates.dismiss(LiveActivityKind.CHAT)
                        chatLivePosted = false
                    }
                    throw failure
                }
                // Retire both temporary rows in the same UI turn that publishes the reply.
                // Texture work and device synchronization may suspend for several frames.
                fun published() {
                    val messages = (if (direct) chatState else state)?.messages
                    if (isChatSend && command.params.optLong("revision") == sendRevision && hasCommittedReply(previousMessage, messages)) {
                        pendingChat = null
                        pendingReply = ""
                    }
                }
                if (direct) {
                    acceptChat(result)
                    published()
                } else applyResult(activeBridge, result, ::published)
                val after = if (direct) chatState else state
                if (command.method == "backup.restore") notice = getApplication<Application>().getString(R.string.chat_files_restored)
                if (command.method == "session.import") notice = getApplication<Application>().getString(R.string.chat_files_loaded)
                if (command.method == "session.delete") drafts.remove("${chatCharacter?.id}:${command.params.optString("id")}")
                if (command.method == "chat.advance" && after?.messages?.lastOrNull()?.id != previousMessage) {
                    syncNewMessage()
                }
                val replied = isChatSend && hasCommittedReply(previousMessage, after?.messages)
                if (turn != null) {
                    val data = if (replied) runCatching {
                        activeBridge.call("sync.read", json("scope" to turn.target)).view?.getJSONObject("value")
                    }.getOrNull() else null
                    command.synchronized = turn.finish(data)
                }
                if (command.method == "role.action" && command.params.has("settledRevision")) {
                    currentCharacter?.let { sync.rememberCare(it, command.params) }
                    command.synchronized = true
                }
                if (liveTarget != null) {
                    chatLiveTimer?.cancel()
                    chatLiveTimer = null
                    val shouldNotifyDone = chatLivePosted || !foreground
                    chatLiveTarget = null
                    chatLivePosted = false
                    if (replied && shouldNotifyDone) {
                        val replyText = after?.messages?.lastOrNull()?.text.orEmpty()
                        liveUpdates.update(
                            LiveProgressPayload(
                                kind = LiveActivityKind.CHAT,
                                title = liveTarget.name,
                                subtitle = "已回复",
                                detail = replyText,
                                completed = true,
                                accentColor = conversationPalette?.accent?.toArgb(),
                                avatarKey = liveTarget.key,
                            ),
                        )
                    } else if (shouldNotifyDone) {
                        liveUpdates.dismiss(LiveActivityKind.CHAT)
                    }
                }
                if (replied) {
                    if (firstTurn != null) regenerateTitle(firstTurn.getString("id"), automatic = true)
                    if (active && after?.details?.optJSONObject("memorySettings")?.optBoolean("due") == true) {
                        queue.trySend(Command("memory.extract", JSONObject(), chatTarget = command.chatTarget))
                    }
                }
                if (!direct && !active) player.activity(false, SystemClock.elapsedRealtime())
            }
        }
    }

    private suspend fun applyResult(bridge: CoreBridge, result: CoreBridge.Result, published: () -> Unit = {}) {
        val render = foreground || floating
        if (render) loadTextures(result)
        val accepted = accept(result)
        // Background workers can start a player without bitmaps. A resume plan only references its existing scene.
        val missing = if (render && active) player.missingTextures(textures.keys) else 0
        val resync = !accepted || missing > 0
        if (resync) {
            val restored = bridge.call("presentation.resync")
            if (render) loadTextures(restored)
            check(accept(restored)) { "Player 场景恢复失败" }
            DiagnosticLogger.info("pocket.runtime", "presentation.resync", details = mapOf(
                "missingTextures" to missing, "sequenceAccepted" to accepted, "textures" to textures.size,
            ))
        }
        published()
        if (render && (resync || result.presentation.any { it.optString("kind") in setOf("describe", "state", "resync") })) {
            val frame = player.sample(SystemClock.elapsedRealtime())
            val bitmaps = textures
            if (frame != null && bitmaps.isNotEmpty()) {
                overlayVisibleBounds = withContext(Dispatchers.IO) { computeVisibleBounds(frame, bitmaps) }
            }
        }
    }

    private suspend fun changeCharacter(key: String) {
        if (currentCharacter?.key == key && engine != null) return
        opening = key
        val next = withContext(Dispatchers.IO) { packages.load(key) }
        val nextPalette = paletteFor(next.entry)
        val previous = engine
        val (bridge, started) = sandbox.open(next, connection)
        try {
            val nextPlayer = PresentationPlayer()
            val now = SystemClock.elapsedRealtime()
            check(started.presentation.all { nextPlayer.receive(it, now) } && nextPlayer.sample(now)?.layers?.isNotEmpty() == true) {
                "${next.entry.name} 的初始场景无效"
            }
            val nextState = decodeState(checkNotNull(started.view))
            val render = foreground || floating
            val (imageSet, budgets) = if (render) collectTextures(started, next, emptyMap(), emptyMap())
                else emptyMap<String, ImageBitmap>() to emptyMap<String, Long>()
            check(!render || imageSet.isNotEmpty()) { "${next.entry.name} 缺少可用立绘" }
            val nextBounds = if (!render) OverlayVisibleBounds() else withContext(Dispatchers.IO) {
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
            voice.prepare(next.voice.takeIf { active && voiceEnabled })
            currentCharacter = next.entry
            conversationPalette = nextPalette
            sync.characterChanged(next.entry)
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
            if (loaded.isNotEmpty()) characterAvatars = characterAvatars + loaded.filterKeys { key -> libraryEntries.any { it.key == key } }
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
            val reply = view.optString("replyId")
            if (reply.isNotBlank() && reply != state?.details?.optString("replyId") && voiceEnabled && active) {
                val animation = result.presentation.lastOrNull()?.optJSONObject("payload")?.optJSONObject("nativeAnimation")
                voice.play(next.status, animation?.optJSONObject("expression"), voiceVolume)
            }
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
                chatLineFromJson(row)
            },
            details = view,
        )
    }

    private fun publishSystemState(value: PocketState) {
        scheduleMessage(value.details, false)
        scheduleRefresh()
        scheduleCare()
        val context = getApplication<Application>()
        val id = value.details.optJSONObject("character")?.optString("id").orEmpty()
        updateWidget()
        PocketNotices.update(context, id, value.details.rows("reminders"))
    }

    override fun onCleared() {
        stopMeshLoop()
        receiver.stop()
        power.stop()
        CompanionStats.idle(false)
        syncSchedule.activity(false)
        voice.release()
        queue.close()
        releaseChat()
        engine?.close()
        sandbox.close()
    }
}

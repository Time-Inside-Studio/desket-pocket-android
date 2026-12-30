package app.desket.pocket

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class CompanionOverlay : Service(), SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val registry = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = registry.savedStateRegistry
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val displayContext by lazy {
        if (Build.VERSION.SDK_INT >= 30) {
            val screen = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(screen).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
    }
    private val windows by lazy { displayContext.getSystemService(WindowManager::class.java) }
    private val preferences by lazy { getSharedPreferences("overlay", MODE_PRIVATE) }
    private lateinit var model: PocketViewModel
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var area: OverlayArea
    private var safeTop = 0
    private var safeBottom = 0
    private var safeLeft = 0
    private var safeRight = 0
    private lateinit var placement: OverlayPlacement
    private var root: CharacterView? = null
    private var panel: OverlayPanel? = null
    private var showingReply = false
    private var hidePanel: Job? = null
    private var lockedHintShown = false
    private lateinit var edgeGesture: EdgeGesture
    private var requestedPose: String? = null
    private var lastMove = 0L
    private var movePending = false
    private var visual: OverlayVisual? = null
    private var visualFrom: OverlayVisual? = null
    private var visualTarget: OverlayVisual? = null
    private var visualStarted = 0L
    private var visualEdge: OverlayEdge? = null
    private var visualBounds: OverlayVisibleBounds? = null
    private var attachJob: Job? = null
    private val animatePlacement = object : Runnable {
        override fun run() {
            val target = visualTarget ?: return
            val from = visualFrom ?: target
            val fraction = ((SystemClock.uptimeMillis() - visualStarted) / 200f).coerceIn(0f, 1f)
            val remaining = 1f - fraction
            applyVisual(from.interpolate(target, 1f - remaining * remaining * remaining))
            if (fraction < 1f && root?.isShown == true) root?.postOnAnimation(this)
            else visualFrom = null
        }
    }
    private val applyMove = Runnable {
        movePending = false
        if (model.overlayVisible) position(placement)
    }
    private val density get() = displayContext.resources.displayMetrics.density
    private fun dp(size: Int) = (size * density).roundToInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        registry.performRestore(null)
        lifecycle.currentState = Lifecycle.State.RESUMED
        model = (application as PocketApplication).acquire(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "close" || !Settings.canDrawOverlays(this)) model.enableOverlay(false)
        val state = model.state
        if (!model.overlayEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (root != null) {
            if (intent?.action == "restore") model.setHidden(false)
            return START_STICKY
        }
        try {
            val channel = "floating-companion"
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "悬浮陪伴", NotificationManager.IMPORTANCE_LOW))
            startForeground(1001, notification(state?.name ?: "悬浮陪伴", hidden = false))
            attachJob?.cancel()
            attachJob = scope.launch {
                repeat(120) {
                    if (!model.overlayEnabled || !Settings.canDrawOverlays(this@CompanionOverlay)) {
                        stopSelf()
                        return@launch
                    }
                    val ready = model.state
                    if (ready != null) {
                        attach(ready.name)
                        return@launch
                    }
                    delay(250L)
                }
                if (root == null) {
                    model.overlayError("悬浮窗状态加载超时")
                    stopSelf()
                }
            }
        } catch (failure: RuntimeException) {
            model.enableOverlay(false)
            model.overlayError("悬浮窗启动失败：${failure.localizedMessage}")
            stopSelf()
        }
        return START_STICKY
    }

    private fun notification(name: String, hidden: Boolean): Notification {
        val options = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun command(action: String) = PendingIntent.getService(this, 0,
            Intent(this, CompanionOverlay::class.java).setAction(action), options)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), options)
        return Notification.Builder(this, "floating-companion").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(name)
            .setContentText(getString(R.string.overlay_notification_text))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(if (hidden) command("restore") else open)
            .addAction(Notification.Action.Builder(null, getString(R.string.overlay_quick_chat), openCompanion(this)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.overlay_close), command("close")).build())
            .build()
    }

    private fun availableArea(): OverlayArea {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            safeTop = insets.top
            safeBottom = insets.bottom
            safeLeft = insets.left
            safeRight = insets.right
            return OverlayArea(metrics.bounds.width().coerceAtLeast(1), metrics.bounds.height().coerceAtLeast(1), density)
        }
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        windows.defaultDisplay.getRealMetrics(metrics)
        safeTop = 0
        safeBottom = 0
        safeLeft = 0
        safeRight = 0
        return OverlayArea(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), density)
    }

    private fun layout(flags: Int, edgeToEdge: Boolean = false) = WindowManager.LayoutParams(
        -2,
        -2,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            if (edgeToEdge) WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (edgeToEdge) {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
        }
    }

    private fun attach(initialName: String) {
        area = availableArea()
        edgeGesture = EdgeGesture(density)
        val defaults = OverlayPlacement()
        placement = OverlayPlacement(preferences.getFloat("horizontal", defaults.horizontal),
            preferences.getFloat("vertical", defaults.vertical), preferences.getFloat("scale", defaults.scale),
            preferences.getBoolean("locked", false))
        params = layout(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, edgeToEdge = true)
        val window = CharacterView(displayContext, overlay = true).apply {
            bind(model, true)
            moveWindow = { dx, dy ->
                if (!placement.locked) {
                    move(edgeGesture.drag(area, placement, dx, dy, model.overlayVisibleBounds))
                    if (placement.edge == null && requestedPose == null && model.state?.sleeping == false) {
                        val sitting = model.state?.details?.optString("edgePose") == "sitting"
                        edgeGesture.pose(sitting)?.let { pose ->
                            if (model.edgePose(pose)) { requestedPose = pose; edgeGesture.reset() }
                        }
                    }
                }
                else if (!lockedHintShown) {
                    lockedHintShown = true
                    bubble("已锁定位置和大小，长按打开菜单可解锁")
                }
            }
            zoomWindow = { factor, focusX, focusY ->
                if (!placement.locked) move(area.zoom(placement, factor, focusX, focusY, model.overlayVisibleBounds))
                else if (!lockedHintShown) {
                    lockedHintShown = true
                    bubble("已锁定位置和大小，长按打开菜单可解锁")
                }
            }
            finishGesture = {
                if (movePending) position(placement)
                lockedHintShown = false
                edgeGesture.reset()
                requestedPose = null
                savePlacement()
            }
            setOnLongClickListener { showMenu(); true }
            visibility = View.GONE
        }
        position(placement)
        windows.addView(window, params)
        root = window
        model.overlay(true)
        scope.launch {
            var lastReply = model.state?.details?.optString("replyId")
            var lastMessage = model.state?.messages?.lastOrNull()?.id
            var streamingPanel: OverlayPanel? = null
            var finalText = mutableStateOf<String?>(null)
            var lastHidden = false
            var lastName = initialName
            var lastBounds = model.overlayVisibleBounds
            snapshotFlow { listOf(model.overlayVisible, model.overlayHidden, model.state, model.overlayVisibleBounds,
                model.overlayReply.isNotBlank()) }.collect { values ->
                val visible = values[0] as Boolean
                val hidden = values[1] as Boolean
                val state = values[2] as PocketState?
                val bounds = values[3] as OverlayVisibleBounds
                val streaming = values[4] as Boolean
                if (state?.details?.optString("edgePose") == requestedPose) requestedPose = null
                if (state == null || !Settings.canDrawOverlays(this@CompanionOverlay)) {
                    stopSelf()
                    return@collect
                }
                if (lastBounds != bounds) {
                    lastBounds = bounds
                    position(placement)
                }
                if (lastHidden != hidden || lastName != state.name) {
                    if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        getSystemService(NotificationManager::class.java).notify(1001, notification(state.name, hidden))
                    }
                    lastHidden = hidden
                    lastName = state.name
                }
                window.visibility = if (visible) View.VISIBLE else View.GONE
                val reply = state.details.optString("replyId")
                val message = state.messages.lastOrNull()?.id
                if (!visible) {
                    root?.removeCallbacks(animatePlacement)
                    visualFrom = null
                    visualTarget?.let(::applyVisual)
                    if (movePending) position(placement)
                    dismissPanel()
                } else {
                    val notice = state.details.optString("notice")
                    if (streaming && lastReply == reply) {
                        if (streamingPanel == null && (panel == null || showingReply)) {
                            val committed = mutableStateOf<String?>(null)
                            finalText = committed
                            val first = model.overlayReply
                            bubble(first, stream = {
                                committed.value ?: model.overlayReply.ifBlank { model.state?.status ?: first }
                            })
                            streamingPanel = panel
                        }
                    } else if (notice.isNotBlank()) bubble(notice)
                    else if (reply.isNotBlank() && lastReply != reply && state.status.isNotBlank()) {
                        // A dismissed stream stays dismissed. Keep the existing window, anchor
                        // and scroll state when the final text replaces its last fragment.
                        if (streamingPanel == null) bubble(state.status, compact = message == lastMessage)
                        else if (panel === streamingPanel) {
                            finalText.value = state.status
                            scheduleBubbleDismissal(state.status)
                        }
                    }
                    else if (panel != null && panel === streamingPanel) dismissPanel()
                }
                if (!streaming || !visible) streamingPanel = null
                lastReply = reply
                lastMessage = message
            }
        }
    }

    private fun move(next: OverlayPlacement) {
        if (next == placement) return
        placement = next
        if (movePending) return
        val remaining = lastMove + 1000L / model.motionMode.gestureFps - SystemClock.uptimeMillis()
        if (remaining <= 0) position(next) else {
            movePending = true
            root?.postOnAnimationDelayed(applyMove, remaining)
        }
    }

    private fun position(next: OverlayPlacement) {
        if (movePending) root?.removeCallbacks(applyMove)
        movePending = false
        lastMove = SystemClock.uptimeMillis()
        placement = next
        val bounds = model.overlayVisibleBounds
        val target = area.frame(placement, bounds).visual(placement.edge)
        val current = visual
        val oldTarget = visualTarget
        root?.removeCallbacks(animatePlacement)
        if (current != null && root?.isShown == true && (visualEdge != placement.edge || visualBounds != bounds)) {
            visualFrom = current
            visualStarted = SystemClock.uptimeMillis()
        } else if (visualFrom != null && oldTarget != null) {
            // Pointer translation stays immediate while the posture settles.
            visualFrom = visualFrom?.let { it.copy(centerX = it.centerX + target.centerX - oldTarget.centerX,
                centerY = it.centerY + target.centerY - oldTarget.centerY) }
        }
        visualEdge = placement.edge
        visualBounds = bounds
        visualTarget = target
        if (visualFrom != null) animatePlacement.run() else applyVisual(target)
    }

    private fun applyVisual(next: OverlayVisual) {
        visual = next
        val frame = next.frame()
        params.width = frame.width
        params.height = frame.height
        params.x = frame.x
        params.y = frame.y
        val window = root ?: return
        window.peek = placement.edge
        window.overlayVisual = next.copy(centerX = next.centerX - frame.x, centerY = next.centerY - frame.y)
        window.invalidate()
        try { windows.updateViewLayout(window, params) } catch (_: RuntimeException) { stopSelf() }
    }

    private fun savePlacement() {
        preferences.edit {
            putFloat("horizontal", placement.horizontal)
            putFloat("vertical", placement.vertical)
            putFloat("scale", placement.scale)
            putBoolean("locked", placement.locked)
        }
    }

    private fun dismissPanel() {
        showingReply = false
        model.careOverlayBusy = false
        hidePanel?.cancel()
        hidePanel = null
        val previous = panel ?: return
        panel = null
        if (previous.isAttachedToWindow) windows.removeViewImmediate(previous)
    }

    @Suppress("DEPRECATION")
    private fun showPanel(width: Int, input: Boolean = false, bubble: Boolean = false, content: @Composable () -> Unit) {
        dismissPanel()
        if (root?.isShown != true || !model.overlayVisible) return
        model.overlayInteraction()
        val margin = dp(12)
        val safeW = (area.width - safeLeft - safeRight).coerceAtLeast(1)
        val safeH = (area.height - safeTop - safeBottom).coerceAtLeast(1)
        val maxWidth = (safeW - margin * 2).coerceAtLeast(1)
        val flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            if (input) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        var anchorAbove = input
        var maxPanelHeight = (safeH - margin * 2).coerceAtLeast(1)
        val options = layout(flags, edgeToEdge = false).apply {
            this.width = minOf(dp(width), maxWidth)
            if (input) {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(fitInsetsTypes or WindowInsets.Type.ime())
                else softInputMode = softInputMode or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                y = dp(12)
            } else {
                val bounds = placement.edge?.rotated(model.overlayVisibleBounds) ?: model.overlayVisibleBounds
                val visCenterX = params.x + (params.width * (bounds.left + bounds.right) / 2f).roundToInt() - safeLeft
                val visTop = (params.y + (params.height * bounds.top).roundToInt() - safeTop).coerceIn(0, safeH)
                val visBottom = (params.y + (params.height * bounds.bottom).roundToInt() - safeTop).coerceIn(0, safeH)
                val horizontalMargin = margin.coerceAtMost((safeW - this.width) / 2)
                val maxX = safeW - this.width - horizontalMargin
                x = (visCenterX - this.width / 2).coerceIn(horizontalMargin, maxX)
                val spaceBelow = safeH - visBottom
                val above = visTop >= spaceBelow
                anchorAbove = above
                if (bubble) maxPanelHeight = ((if (above) visTop else spaceBelow) - dp(16)).coerceAtLeast(dp(144)).coerceAtMost(minOf(maxPanelHeight, dp(268)))
                gravity = Gravity.START or if (above) Gravity.BOTTOM else Gravity.TOP
                val offset = if (above) safeH - visTop + dp(8) else visBottom + dp(8)
                val reserve = if (bubble) maxPanelHeight else dp(200)
                y = offset.coerceIn(dp(8), (safeH - reserve - dp(8)).coerceAtLeast(dp(8)))
            }
        }
        val view = OverlayPanel(displayContext)
        view.bind(this, { if (panel === view) dismissPanel() }, anchorAbove = anchorAbove,
            palette = { if (input || bubble) model.conversationPalette else null },
            maxHeightDp = if (bubble) (maxPanelHeight / density).toInt().coerceAtLeast(1) else null, content = content)
        try {
            windows.addView(view, options)
            panel = view
            showingReply = bubble
            model.careOverlayBusy = true
        } catch (failure: RuntimeException) {
            model.overlayError("悬浮菜单打开失败：${failure.localizedMessage}")
            stopSelf()
        }
    }

    private fun bubble(message: String, stream: (() -> String)? = null, compact: Boolean = false) {
        if (panel != null && !showingReply) return
        val name = model.state?.name.orEmpty()
        showPanel(if (stream != null || message.length > 12) 316 else 252, bubble = true) {
            OverlayReply(
                name = name,
                message = stream?.invoke() ?: message,
                compact = compact,
                onReply = { select(Shortcut.Chat) },
                onDismiss = ::dismissPanel,
            )
        }
        if (stream == null) scheduleBubbleDismissal(message)
    }

    private fun scheduleBubbleDismissal(message: String) {
        if (message.length > 100) return
        hidePanel = scope.launch {
            delay((2000L + message.length * 220L).coerceIn(4200L, 15000L))
            dismissPanel()
        }
    }

    private fun showMenu() {
        showPanel(296) { OverlayMenu(model, placement.locked, ::dismissPanel, ::select) }
    }

    private fun select(action: Shortcut) {
        dismissPanel()
        when (action) {
            Shortcut.Feed -> model.action("feed")
            Shortcut.Rest -> model.action("rest")
            Shortcut.Chat -> showPanel(372, input = true) { OverlayComposer(model, ::dismissPanel) }
            Shortcut.Wardrobe -> {
                model.wardrobeRequested = true
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Shortcut.OpenApp -> {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Shortcut.Hide -> model.setHidden(true)
            Shortcut.Lock -> {
                placement = placement.copy(locked = !placement.locked)
                savePlacement()
                bubble(if (placement.locked) "位置和大小已锁定，长按可解锁" else "已解锁，可拖动或双指缩放")
            }
            Shortcut.Reset -> {
                model.edgePose(null)
                position(OverlayPlacement())
                savePlacement()
            }
            Shortcut.Close -> {
                model.enableOverlay(false)
                stopSelf()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (root != null) {
            dismissPanel()
            area = availableArea()
            edgeGesture = EdgeGesture(density)
            visual = null
            visualFrom = null
            visualTarget = null
            position(placement)
        }
    }

    override fun onDestroy() {
        attachJob?.cancel()
        attachJob = null
        model.edgePose(null)
        scope.cancel()
        root?.removeCallbacks(applyMove)
        root?.removeCallbacks(animatePlacement)
        dismissPanel()
        root?.let { if (it.isAttachedToWindow) windows.removeViewImmediate(it) }
        root = null
        lifecycle.currentState = Lifecycle.State.DESTROYED
        model.overlay(false)
        (application as PocketApplication).release(this)
        super.onDestroy()
    }
}

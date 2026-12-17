package com.time_inside.desket_pocket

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
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.Composable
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
    private lateinit var placement: OverlayPlacement
    private var root: CharacterView? = null
    private var panel: OverlayPanel? = null
    private var hidePanel: Job? = null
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
        if (intent?.action == "close" || !Settings.canDrawOverlays(this) || model.state == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (root != null) {
            if (intent?.action == "restore") model.setHidden(false)
            return START_NOT_STICKY
        }
        try {
            val channel = "floating-companion"
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "悬浮陪伴", NotificationManager.IMPORTANCE_LOW))
            startForeground(1001, notification(false))
            attach()
        } catch (failure: RuntimeException) {
            model.overlayError("悬浮窗启动失败：${failure.localizedMessage}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(hidden: Boolean): Notification {
        val options = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun command(action: String) = PendingIntent.getService(this, 0,
            Intent(this, CompanionOverlay::class.java).setAction(action), options)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), options)
        val builder = Notification.Builder(this, "floating-companion").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Desket Pocket · 悬浮陪伴").setOngoing(true).setOnlyAlertOnce(true)
            .setContentText(if (hidden) "角色已隐藏，轻触恢复" else "轻触互动，长按菜单，双指缩放")
            .setContentIntent(if (hidden) command("restore") else open)
        if (hidden) builder.addAction(Notification.Action.Builder(null, "恢复显示", command("restore")).build())
        return builder.addAction(Notification.Action.Builder(null, "关闭悬浮窗", command("close")).build()).build()
    }

    private fun availableArea(): OverlayArea {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return OverlayArea((metrics.bounds.width() - insets.left - insets.right).coerceAtLeast(1),
                (metrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(1), density)
        }
        val metrics = resources.displayMetrics
        return OverlayArea(metrics.widthPixels, metrics.heightPixels, density)
    }

    private fun layout(flags: Int) = WindowManager.LayoutParams(-2, -2,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }

    private fun attach() {
        area = availableArea()
        val defaults = OverlayPlacement()
        placement = OverlayPlacement(preferences.getFloat("horizontal", defaults.horizontal),
            preferences.getFloat("vertical", defaults.vertical), preferences.getFloat("scale", defaults.scale),
            preferences.getBoolean("locked", false))
        params = layout(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val window = CharacterView(displayContext).apply {
            bind(model, true)
            moveWindow = { dx, dy -> if (!placement.locked) position(area.drag(placement, dx, dy)) }
            zoomWindow = { factor, focusX, focusY -> if (!placement.locked) position(area.zoom(placement, factor, focusX, focusY)) }
            finishGesture = ::savePlacement
            setOnLongClickListener { showMenu(); true }
            visibility = View.GONE
        }
        position(placement)
        windows.addView(window, params)
        root = window
        model.overlay(true)
        scope.launch {
            var lastReply = model.state?.details?.optString("replyId")
            var lastHidden = false
            snapshotFlow { Triple(model.foreground, model.overlayHidden, model.state) }.collect { (foreground, hidden, state) ->
                if (state == null || !Settings.canDrawOverlays(this@CompanionOverlay)) {
                    stopSelf()
                    return@collect
                }
                if (lastHidden != hidden) {
                    if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        getSystemService(NotificationManager::class.java).notify(1001, notification(hidden))
                    }
                    lastHidden = hidden
                }
                window.visibility = if (foreground || hidden) View.GONE else View.VISIBLE
                val reply = state.details.optString("replyId")
                if (foreground || hidden) dismissPanel() else {
                    window.invalidate()
                    val notice = state.details.optString("notice")
                    if (notice.isNotBlank()) bubble(notice)
                    else if (reply.isNotBlank() && lastReply != reply && state.status.isNotBlank()) bubble(state.status)
                }
                lastReply = reply
            }
        }
    }

    private fun position(next: OverlayPlacement) {
        placement = next
        val frame = area.frame(placement)
        params.width = frame.width
        params.height = frame.height
        params.x = frame.x
        params.y = frame.y
        val window = root ?: return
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
        hidePanel?.cancel()
        hidePanel = null
        val previous = panel ?: return
        panel = null
        if (previous.isAttachedToWindow) windows.removeViewImmediate(previous)
    }

    private fun showPanel(width: Int, input: Boolean = false, content: @Composable () -> Unit) {
        dismissPanel()
        if (root?.isShown != true || model.foreground || model.overlayHidden) return
        val flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            if (input) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val options = layout(flags).apply {
            this.width = minOf(dp(width), area.width)
            if (input) {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(fitInsetsTypes or WindowInsets.Type.ime())
                else softInputMode = softInputMode or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                y = dp(8)
            } else {
                x = (params.x + (params.width - this.width) / 2).coerceIn(0, area.width - this.width)
                val below = area.height - params.y - params.height
                val above = params.y >= below
                gravity = Gravity.START or if (above) Gravity.BOTTOM else Gravity.TOP
                y = (area.height - maxOf(params.y, below) + dp(4)).coerceAtMost((area.height - dp(180)).coerceAtLeast(0))
            }
        }
        val view = OverlayPanel(displayContext)
        view.bind(this, { if (panel === view) dismissPanel() }, content)
        try {
            windows.addView(view, options)
            panel = view
        } catch (failure: RuntimeException) {
            model.overlayError("悬浮菜单打开失败：${failure.localizedMessage}")
            stopSelf()
        }
    }

    private fun bubble(message: String) {
        if (panel != null && hidePanel == null) return
        showPanel(252) { OverlayReply(message) }
        hidePanel = scope.launch {
            delay((2000L + message.length * 220L).coerceIn(4200L, 15000L))
            dismissPanel()
        }
    }

    private fun showMenu() {
        showPanel(288) { OverlayMenu(model, placement.locked, ::select) }
    }

    private fun select(action: Shortcut) {
        dismissPanel()
        when (action) {
            Shortcut.Feed -> model.action("feed")
            Shortcut.Play -> model.action("play")
            Shortcut.Rest -> model.action("rest")
            Shortcut.Chat -> showPanel(360, input = true) { OverlayComposer(model, ::dismissPanel) }
            Shortcut.Wardrobe -> {
                model.wardrobeRequested = true
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Shortcut.Hide -> model.setHidden(true)
            Shortcut.Lock -> {
                placement = placement.copy(locked = !placement.locked)
                savePlacement()
                bubble(if (placement.locked) "位置和大小已锁定，长按可解锁" else "已解锁，可拖动或双指缩放")
            }
            Shortcut.Reset -> {
                position(OverlayPlacement())
                savePlacement()
            }
            Shortcut.Close -> stopSelf()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (root != null) {
            dismissPanel()
            area = availableArea()
            position(placement)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        dismissPanel()
        root?.let { if (it.isAttachedToWindow) windows.removeViewImmediate(it) }
        root = null
        lifecycle.currentState = Lifecycle.State.DESTROYED
        model.overlay(false)
        (application as PocketApplication).release(this)
        super.onDestroy()
    }
}

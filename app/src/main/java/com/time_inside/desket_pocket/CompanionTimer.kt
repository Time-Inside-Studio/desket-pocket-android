package com.time_inside.desket_pocket

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class TimerSession(val key: String, val untilElapsed: Long) {
    fun remaining(currentKey: String, elapsed: Long): Long? =
        (untilElapsed - elapsed).takeIf { key == currentKey && it in 1..3_600_000L }

    companion object {
        fun start(key: String, minutes: Int, elapsed: Long): TimerSession {
            require(minutes == 30 || minutes == 60)
            return TimerSession(key, elapsed + minutes * 60_000L)
        }
    }
}

// The posted notification is the source of truth across process restarts. Never recreate a dismissed timer.
internal class CompanionTimer(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val expiry = Runnable { end() }
    var deadline by mutableStateOf<Long?>(null)
        private set
    private var session: TimerSession? = null

    fun allowed() = PocketNotices.allowed(context) &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun supportsPromotion() = Build.VERSION.SDK_INT >= 36

    fun canPostPromoted() = Build.VERSION.SDK_INT >= 36 && manager.canPostPromotedNotifications()

    fun start(entry: CharacterEntry, minutes: Int, accentColor: Int? = null) {
        if (session != null) return
        val channel = NotificationChannel(CHANNEL, "限时陪伴", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
        check(allowed()) { "请在系统设置中允许限时陪伴通知。" }
        val elapsed = SystemClock.elapsedRealtime()
        val next = TimerSession.start(entry.key, minutes, elapsed)
        val duration = next.untilElapsed - elapsed
        val end = System.currentTimeMillis() + duration
        val dismissed = PendingIntent.getBroadcast(context, 0,
            Intent(context, CompanionTimerReceiver::class.java).setData(Uri.fromParts("desket-timer", next.untilElapsed.toString(), null)),
            PendingIntent.FLAG_IMMUTABLE)
        val stopAction = PendingIntent.getBroadcast(context, 1,
            Intent(context, CompanionTimerReceiver::class.java)
                .setAction(ACTION_STOP)
                .setData(Uri.fromParts("desket-timer-stop", next.untilElapsed.toString(), null)),
            PendingIntent.FLAG_IMMUTABLE)
        val accent = LiveProgressFormat.appAccent(context, accentColor)
        val avatar = runCatching {
            CharacterLibrary(context).packages.avatarBitmap(entry.key, 384)?.let { raw ->
                circularLiveAvatar(raw, sizePx = 160).also { if (raw !== it) raw.recycle() }
            }
        }.getOrNull()
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setColor(accent)
            .setContentTitle("${entry.name.take(30)} · 陪伴中")
            .setContentText("正在安静陪着你 · 轻点回到对话")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(openCompanion(context)).setDeleteIntent(dismissed)
            .setWhen(end).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setTimeoutAfter(duration)
            .addAction(Notification.Action.Builder(null, "结束陪伴", stopAction).build())
        if (avatar != null) builder.setLargeIcon(Icon.createWithBitmap(avatar))
        builder.extras.apply {
            putString(PACK, next.key)
            putLong(UNTIL, next.untilElapsed)
            // NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING isn't exposed by the API 36 platform stubs.
            if (Build.VERSION.SDK_INT >= 36) putBoolean("android.requestPromotedOngoing", true)
        }
        val notification = builder.build()
        // Initial Android 16 used the colorized flag for promotion. Later releases require it to be absent.
        val compatible = if (Build.VERSION.SDK_INT == 36 && !notification.hasPromotableCharacteristics()) {
            builder.setColorized(true).build().takeIf { it.hasPromotableCharacteristics() } ?: notification
        } else notification
        manager.notify(CHANNEL, ID, compatible)
        track(next, duration)
    }

    fun restore(key: String) {
        val notification = manager.activeNotifications.firstOrNull {
            (it.tag == CHANNEL || it.tag == LEGACY_CHANNEL) && it.id == ID
        }?.notification
        if (notification == null) {
            untrack()
            return
        }
        val active = TimerSession(notification.extras.getString(PACK).orEmpty(), notification.extras.getLong(UNTIL))
        val remaining = active.remaining(key, SystemClock.elapsedRealtime())
        if (remaining == null || !allowed()) end() else track(active, remaining)
    }

    private fun track(active: TimerSession, remaining: Long) {
        handler.removeCallbacks(expiry)
        session = active
        deadline = System.currentTimeMillis() + remaining
        handler.postDelayed(expiry, remaining)
    }

    fun dismissed(until: Long) {
        if (session?.untilElapsed == until) untrack()
    }

    private fun untrack() {
        handler.removeCallbacks(expiry)
        session = null
        deadline = null
    }

    fun end() {
        untrack()
        manager.cancel(CHANNEL, ID)
        manager.cancel(LEGACY_CHANNEL, ID)
    }

    companion object {
        const val CHANNEL = "companion-timer-live"
        const val ACTION_STOP = "com.time_inside.desket_pocket.STOP_COMPANION_TIMER"
        private const val LEGACY_CHANNEL = "companion-timer"
        private const val ID = 1
        private const val PACK = "desket.pack"
        private const val UNTIL = "desket.untilElapsed"
    }
}

class CompanionTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val timer = (context.applicationContext as PocketApplication).companionTimer
        if (intent.action == CompanionTimer.ACTION_STOP) {
            timer.end()
            return
        }
        val until = intent.data?.schemeSpecificPart?.toLongOrNull() ?: return
        timer.dismissed(until)
    }
}

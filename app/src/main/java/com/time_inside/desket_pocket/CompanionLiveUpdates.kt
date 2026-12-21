package com.time_inside.desket_pocket

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val OPEN_GROUPS = "com.time_inside.desket_pocket.OPEN_GROUPS"
internal const val OPEN_SYNC = "com.time_inside.desket_pocket.OPEN_SYNC"

internal fun openDestination(context: Context, action: String, requestCode: Int): PendingIntent =
    PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

internal enum class LiveActivityKind { CHAT, GROUP, SYNC }

internal data class LiveProgressPayload(
    val kind: LiveActivityKind,
    val title: String,
    val subtitle: String,
    val detail: String = "",
    val chipText: String = "",
    val step: Int? = null,
    val totalSteps: Int? = null,
    val percent: Int? = null,
    val indeterminate: Boolean = false,
    val completed: Boolean = false,
    val accentColor: Int? = null,
    val avatarKey: String? = null,
)

internal object LiveProgressFormat {
    private const val DEFAULT_ACCENT = 0xFF4849CD.toInt()

    fun accentOrDefault(accentColor: Int?): Int = accentColor ?: DEFAULT_ACCENT

    fun appAccent(context: Context, overrideColor: Int?): Int {
        if (overrideColor != null) return overrideColor
        return if (Build.VERSION.SDK_INT >= 31) {
            runCatching { context.getColor(android.R.color.system_accent1_500) }.getOrDefault(DEFAULT_ACCENT)
        } else {
            DEFAULT_ACCENT
        }
    }

    /** Sanitizes and truncates single-line preview text for Live Updates / chips. */
    fun snippet(raw: String, maxChars: Int = 56): String {
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= maxChars) return clean
        return clean.take(max(1, maxChars - 1)) + "…"
    }

    /** Formats a short status-bar chip string (<= 7 chars recommended for Android 16 chips). */
    fun chip(payload: LiveProgressPayload): String {
        if (payload.chipText.isNotBlank()) return payload.chipText.take(7)
        if (payload.completed) {
            return when (payload.kind) {
                LiveActivityKind.CHAT -> "已回复"
                LiveActivityKind.GROUP -> "已完成"
                LiveActivityKind.SYNC -> "已同步"
            }
        }
        val step = payload.step
        val total = payload.totalSteps
        if (step != null && total != null && total > 0) return "${step.coerceIn(0, total)}/$total"
        val pct = payload.percent
        if (pct != null) return "${pct.coerceIn(0, 100)}%"
        return when (payload.kind) {
            LiveActivityKind.CHAT -> "思考中"
            LiveActivityKind.GROUP -> "群聊中"
            LiveActivityKind.SYNC -> "同步中"
        }
    }

    /** Computes overall 0..100 progress from percent or step/totalSteps. */
    fun normalizedPercent(payload: LiveProgressPayload): Int? {
        if (payload.completed) return 100
        payload.percent?.let { return it.coerceIn(0, 100) }
        val step = payload.step
        val total = payload.totalSteps
        if (step != null && total != null && total > 0) {
            return ((step.coerceIn(0, total).toFloat() / total) * 100f).roundToInt().coerceIn(0, 100)
        }
        return null
    }
}

internal fun circularLiveAvatar(source: Bitmap, sizePx: Int = 160): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)
    val crop = WidgetAvatarFraming.analyze(w, h) { x, y -> pixels[y * w + x] ushr 24 }
    val square = WidgetAvatarFraming.coverSourceRect(crop.width, crop.height, 1f)
    val src = Rect(crop.left + square[0], crop.top + square[1], crop.left + square[2], crop.top + square[3])
    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val circle = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
    canvas.save()
    canvas.clipPath(Path().apply { addOval(circle, Path.Direction.CW) })
    canvas.drawColor(Color.argb(36, 128, 128, 128))
    canvas.drawBitmap(source, src, circle, paint)
    canvas.restore()
    return out
}

internal class CompanionLiveUpdates(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val avatarCache = LinkedHashMap<String, Bitmap>(8, 0.75f, true)
    private val pendingDismiss = mutableMapOf<LiveActivityKind, Runnable>()
    private val lastPostedAt = mutableMapOf<LiveActivityKind, Long>()

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL, "实时状态与同步", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun allowed() = PocketNotices.allowed(context) &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    private fun idFor(kind: LiveActivityKind) = when (kind) {
        LiveActivityKind.CHAT -> ID_CHAT
        LiveActivityKind.GROUP -> ID_GROUP
        LiveActivityKind.SYNC -> ID_SYNC
    }

    private fun destinationFor(kind: LiveActivityKind) = when (kind) {
        LiveActivityKind.CHAT -> openCompanion(context)
        LiveActivityKind.GROUP -> openDestination(context, OPEN_GROUPS, 3)
        LiveActivityKind.SYNC -> openDestination(context, OPEN_SYNC, 4)
    }

    private fun resolveAvatar(key: String?): Bitmap? {
        if (key.isNullOrBlank()) return null
        synchronized(avatarCache) { avatarCache[key] }?.let { return it }
        val raw = runCatching { CharacterLibrary(context).packages.avatarBitmap(key, 384) }.getOrNull() ?: return null
        val circular = circularLiveAvatar(raw, sizePx = 160)
        if (raw !== circular) raw.recycle()
        synchronized(avatarCache) {
            if (avatarCache.size >= 8) {
                val oldest = avatarCache.entries.firstOrNull()
                if (oldest != null) avatarCache.remove(oldest.key)
            }
            avatarCache[key] = circular
        }
        return circular
    }

    fun update(payload: LiveProgressPayload, throttleMs: Long = 0L) {
        if (!PocketNotices.allowed(context)) return
        val now = System.currentTimeMillis()
        if (throttleMs > 0L && !payload.completed) {
            val prev = lastPostedAt[payload.kind] ?: 0L
            if (now - prev < throttleMs) return
        }
        lastPostedAt[payload.kind] = now
        cancelPendingDismiss(payload.kind)
        ensureChannel()
        if (!allowed()) return

        val accent = LiveProgressFormat.appAccent(context, payload.accentColor)
        val avatar = if (payload.kind == LiveActivityKind.SYNC) null else resolveAvatar(payload.avatarKey)
        val percent = if (payload.kind == LiveActivityKind.CHAT) null else LiveProgressFormat.normalizedPercent(payload)
        val chip = LiveProgressFormat.chip(payload)
        val effectiveSubtitle = payload.subtitle.takeUnless { it == chip }.orEmpty()
        val bodyText = buildString {
            if (effectiveSubtitle.isNotBlank()) append(effectiveSubtitle)
            if (payload.detail.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(LiveProgressFormat.snippet(payload.detail, 72))
            }
        }.ifBlank { payload.subtitle.ifBlank { payload.title } }

        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setColor(accent)
            .setContentTitle(payload.title.take(40))
            .setContentText(bodyText)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(!payload.completed)
            .setAutoCancel(payload.completed)
            .setOnlyAlertOnce(true)
            .setContentIntent(destinationFor(payload.kind))
            .setShowWhen(true)

        if (avatar != null) {
            builder.setLargeIcon(Icon.createWithBitmap(avatar))
        }

        val useProgressStyle = Build.VERSION.SDK_INT >= 36 && payload.kind != LiveActivityKind.CHAT
        if (Build.VERSION.SDK_INT >= 36) {
            builder.setShortCriticalText(chip)
            if (!payload.completed) {
                builder.extras.putBoolean("android.requestPromotedOngoing", true)
            }
        }
        if (useProgressStyle && Build.VERSION.SDK_INT >= 36) {
            val style = Notification.ProgressStyle().setStyledByProgress(true)
            val totalSteps = payload.totalSteps
            if (payload.kind == LiveActivityKind.GROUP && totalSteps != null && totalSteps in 2..12) {
                val perSegment = max(1, 100 / totalSteps)
                val remainder = 100 - perSegment * totalSteps
                for (i in 0 until totalSteps) {
                    val length = perSegment + if (i == totalSteps - 1) remainder else 0
                    style.addProgressSegment(Notification.ProgressStyle.Segment(length).setColor(accent))
                }
            } else {
                style.addProgressSegment(Notification.ProgressStyle.Segment(100).setColor(accent))
            }
            if (payload.indeterminate && percent == null) {
                style.setProgressIndeterminate(true)
            } else if (percent != null) {
                style.setProgress(percent)
            }
            if (avatar != null) {
                val tracker = Bitmap.createScaledBitmap(avatar, 72, 72, true)
                style.setProgressTrackerIcon(Icon.createWithBitmap(tracker))
            }
            builder.setStyle(style)
        } else {
            if (payload.detail.isNotBlank()) {
                builder.setStyle(Notification.BigTextStyle().bigText(bodyText))
            }
            if (!payload.completed && payload.kind != LiveActivityKind.CHAT) {
                if (payload.indeterminate && percent == null) builder.setProgress(0, 0, true)
                else if (percent != null) builder.setProgress(100, percent, false)
            }
        }

        if (payload.completed) {
            val ttl = when (payload.kind) {
                LiveActivityKind.SYNC -> 8_000L
                LiveActivityKind.CHAT -> 14_000L
                LiveActivityKind.GROUP -> 20_000L
            }
            builder.setTimeoutAfter(ttl)
            scheduleDismiss(payload.kind, ttl)
        }

        val built = builder.build()
        val notification = if (Build.VERSION.SDK_INT == 36 && !payload.completed && !built.hasPromotableCharacteristics()) {
            builder.setColorized(true).build().takeIf { it.hasPromotableCharacteristics() } ?: built
        } else built
        manager.notify(TAG, idFor(payload.kind), notification)
    }

    fun dismiss(kind: LiveActivityKind) {
        cancelPendingDismiss(kind)
        lastPostedAt.remove(kind)
        manager.cancel(TAG, idFor(kind))
    }

    private fun cancelPendingDismiss(kind: LiveActivityKind) {
        pendingDismiss.remove(kind)?.let(handler::removeCallbacks)
    }

    private fun scheduleDismiss(kind: LiveActivityKind, delayMs: Long) {
        val task = Runnable { dismiss(kind) }
        pendingDismiss[kind] = task
        handler.postDelayed(task, delayMs)
    }

    companion object {
        const val CHANNEL = "companion-live-updates"
        private const val TAG = "companion-live"
        private const val ID_CHAT = 21
        private const val ID_GROUP = 22
        private const val ID_SYNC = 23
    }
}

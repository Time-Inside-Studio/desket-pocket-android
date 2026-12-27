package app.desket.pocket

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.edit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

internal const val OPEN_COMPANION = "${BuildConfig.APPLICATION_ID}.OPEN_COMPANION"
internal const val OPEN_WIDGET_COMPANION = "${BuildConfig.APPLICATION_ID}.OPEN_WIDGET_COMPANION"
internal const val OPEN_WIDGET_WARDROBE = "${BuildConfig.APPLICATION_ID}.OPEN_WIDGET_WARDROBE"
internal const val OPEN_WIDGET_SETTINGS = "${BuildConfig.APPLICATION_ID}.OPEN_WIDGET_SETTINGS"

internal enum class WidgetTapAction(val key: String, val label: String) {
    QUICK_CHAT("quickChat", "快速聊天"),
    COMPANION("companion", "打开陪伴"),
    WARDROBE("wardrobe", "打开衣柜"),
    SETTINGS("settings", "打开设置");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: QUICK_CHAT
    }
}

private fun widgetAppearanceLabel(value: String): String = mapOf(
    "work" to "工作服", "casual" to "便服", "shirt" to "衬衫", "suit" to "西装",
    "swim" to "泳装", "matsuri" to "祭典服", "underwear" to "内衣",
    "standing" to "站立", "sitting" to "坐下",
)[value] ?: value

internal fun openCompanion(context: Context, action: WidgetTapAction = WidgetTapAction.QUICK_CHAT): PendingIntent = PendingIntent.getActivity(context, 2,
    Intent(context, MainActivity::class.java).setAction(when (action) {
        WidgetTapAction.WARDROBE -> OPEN_WIDGET_WARDROBE
        WidgetTapAction.SETTINGS -> OPEN_WIDGET_SETTINGS
        WidgetTapAction.COMPANION -> OPEN_WIDGET_COMPANION
        else -> OPEN_COMPANION
    })
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

// The package key locates the installed thumbnail and the rendered appearance file. No chat or profile is copied into preferences.
internal data class CompanionSnapshot(
    val key: String, val name: String, val hunger: Int, val energy: Int, val cleanliness: Int,
    val showMeters: Boolean = true, val outfit: String = "", val pose: String = "", val expression: String = "",
    val appearanceRevision: Long = 0L, val avatarMode: WidgetAvatarMode = WidgetAvatarMode.BUST,
) {
    constructor(entry: CharacterEntry, state: PocketState, showMeters: Boolean = true, appearanceRevision: Long = 0L, avatarMode: WidgetAvatarMode = WidgetAvatarMode.BUST) : this(entry.key, entry.name.take(40),
        state.hunger.coerceIn(0, 100), state.energy.coerceIn(0, 100), state.cleanliness.coerceIn(0, 100),
        showMeters = showMeters,
        outfit = (state.details.optJSONObject("settings") ?: state.details.optJSONObject("appearance"))?.optString("outfit").orEmpty(),
        pose = (state.details.optJSONObject("settings") ?: state.details.optJSONObject("appearance"))?.optString("pose").orEmpty(),
        expression = (state.details.optJSONObject("settings") ?: state.details.optJSONObject("appearance"))?.optString("expression").orEmpty(),
        appearanceRevision = appearanceRevision, avatarMode = avatarMode)

    fun needsUpdate(previous: CompanionSnapshot?, updated: Long, now: Long) =
        previous != this || now - updated !in 0L until 900_000L
}

class CompanionWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        worker.execute {
            try { render(context, manager, ids) } finally { pending?.finish() }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        onUpdate(context, manager, intArrayOf(id))
    }

    companion object {
        private val worker = Executors.newSingleThreadExecutor()
        private const val wide = 240
        private const val avatarSlotDp = 128f
        private const val widgetCornerDp = 24f
        private const val avatarDecodePx = 1024
        private const val avatarMaxPx = 384

        private data class FramedAvatar(val bitmap: Bitmap, val placement: WidgetAvatarPlacement)

        private fun storage(context: Context) = context.getSharedPreferences("pocket-widget", Context.MODE_PRIVATE)

        private fun dp(context: Context, value: Float) =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).roundToInt()

        private fun crispCropBitmap(source: Bitmap, src: Rect, dstW: Int, dstH: Int): Bitmap {
            var current = Bitmap.createBitmap(source, src.left, src.top, src.width(), src.height())
            var cw = current.width
            var ch = current.height
            while (cw / 2 >= dstW && ch / 2 >= dstH) {
                val nw = max(dstW, cw / 2)
                val nh = max(dstH, ch / 2)
                val next = Bitmap.createScaledBitmap(current, nw, nh, true)
                if (current !== source && current !== next) current.recycle()
                current = next
                cw = nw
                ch = nh
            }
            if (cw != dstW || ch != dstH) {
                val scaled = Bitmap.createScaledBitmap(current, dstW, dstH, true)
                if (current !== source && current !== scaled) current.recycle()
                current = scaled
            }
            return current
        }

        private fun frameAvatar(source: Bitmap, mode: WidgetAvatarMode): FramedAvatar {
            val w = source.width
            val h = source.height
            val pixels = IntArray(w * h)
            source.getPixels(pixels, 0, w, 0, 0, w, h)
            val crop = WidgetAvatarFraming.analyze(w, h, mode) { x, y -> pixels[y * w + x] ushr 24 }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            if (crop.placement == WidgetAvatarPlacement.COVER_LEADING) {
                val rect = WidgetAvatarFraming.coverSourceRect(crop.width, crop.height, avatarSlotDp / 136f)
                val src = Rect(crop.left + rect[0], crop.top + rect[1], crop.left + rect[2], crop.top + rect[3])
                val outH = avatarMaxPx
                val outW = max(1, (outH * src.width().toFloat() / src.height()).roundToInt())
                val scaled = crispCropBitmap(source, src, outW, outH)
                val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                Canvas(out).apply {
                    if (Build.VERSION.SDK_INT < 31) {
                        val r = outW * (widgetCornerDp / avatarSlotDp)
                        clipPath(cornerPath(outW.toFloat(), outH.toFloat(), r, left = true, top = true, bottom = true))
                    }
                    drawBitmap(scaled, 0f, 0f, paint)
                }
                if (scaled !== source && scaled !== out) scaled.recycle()
                return FramedAvatar(out, WidgetAvatarPlacement.COVER_LEADING)
            }

            val topMarginRatio = if (crop.topCropped) 0f else 0.04f
            val sideInsetRatio = if (crop.placement == WidgetAvatarPlacement.BOTTOM_CENTER_LEADING) 0.04f else 0f
            val canvasW = avatarMaxPx
            val maxDrawW = (canvasW * (1f - sideInsetRatio * 2f)).roundToInt()
            val drawW: Int
            val drawH: Int
            if (crop.width >= crop.height) {
                drawW = maxDrawW
                drawH = max(1, (drawW * crop.height.toFloat() / crop.width).roundToInt())
            } else {
                val contentH = (canvasW * (1f - topMarginRatio)).roundToInt()
                val fitScale = minOf(maxDrawW.toFloat() / crop.width, contentH.toFloat() / crop.height)
                drawW = max(1, (crop.width * fitScale).roundToInt())
                drawH = max(1, (crop.height * fitScale).roundToInt())
            }
            val topMarginPx = if (crop.topCropped) 0 else (drawH * topMarginRatio).roundToInt()
            val canvasH = max(1, drawH + topMarginPx)
            val leftPx = when (crop.placement) {
                WidgetAvatarPlacement.BOTTOM_TRAILING -> canvasW - drawW
                WidgetAvatarPlacement.BOTTOM_CENTER_LEADING -> (canvasW - drawW) / 2
                else -> 0
            }
            val src = Rect(crop.left, crop.top, crop.right + 1, crop.bottom + 1)
            val scaled = crispCropBitmap(source, src, drawW, drawH)
            val out = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
            Canvas(out).apply {
                if (Build.VERSION.SDK_INT < 31 &&
                    (crop.placement == WidgetAvatarPlacement.BOTTOM_LEADING || crop.placement == WidgetAvatarPlacement.BOTTOM_TRAILING)
                ) {
                    val r = canvasW * (widgetCornerDp / avatarSlotDp)
                    clipPath(cornerPath(canvasW.toFloat(), canvasH.toFloat(), r,
                        left = crop.placement == WidgetAvatarPlacement.BOTTOM_LEADING,
                        top = crop.topCropped, bottom = true))
                }
                drawBitmap(scaled, leftPx.toFloat(), (canvasH - drawH).toFloat(), paint)
            }
            if (scaled !== source && scaled !== out) scaled.recycle()
            return FramedAvatar(out, crop.placement)
        }

        private fun cornerPath(w: Float, h: Float, r: Float, left: Boolean, top: Boolean, bottom: Boolean): Path {
            val tl = if (left && top) r else 0f
            val bl = if (left && bottom) r else 0f
            val tr = if (!left && top) r else 0f
            val br = if (!left && bottom) r else 0f
            return Path().apply {
                addRoundRect(RectF(0f, 0f, w, h), floatArrayOf(tl, tl, tr, tr, br, br, bl, bl), Path.Direction.CW)
            }
        }

        private fun read(prefs: SharedPreferences): CompanionSnapshot? {
            val key = prefs.getString("key", null) ?: return null
            return CompanionSnapshot(key, prefs.getString("name", null).orEmpty(), prefs.getInt("hunger", 0),
                prefs.getInt("energy", 0), prefs.getInt("cleanliness", 0),
                prefs.getBoolean("showMeters", true), prefs.getString("outfit", null).orEmpty(),
                prefs.getString("pose", null).orEmpty(), prefs.getString("expression", null).orEmpty(),
                prefs.getLong("appearanceRevision", 0L),
                WidgetAvatarMode.fromKey(prefs.getString("avatarMode", null)))
        }

        internal fun clear(context: Context) {
            val prefs = storage(context)
            val avatarDirectory = java.io.File(context.filesDir, "widget-avatar")
            if (prefs.all.isEmpty() && !avatarDirectory.exists()) return
            prefs.edit { clear() }
            avatarDirectory.deleteRecursively()
            refresh(context)
        }

        internal fun setTapAction(context: Context, action: WidgetTapAction) {
            storage(context).edit { putString("tapAction", action.key) }
            refresh(context)
        }

        internal fun applyConfiguration(
            context: Context,
            showMeters: Boolean,
            avatarMode: WidgetAvatarMode,
            tapAction: WidgetTapAction,
        ) {
            storage(context).edit {
                putBoolean("showMeters", showMeters)
                putString("avatarMode", avatarMode.key)
                putString("tapAction", tapAction.key)
            }
            refresh(context)
        }

        internal fun update(
            context: Context,
            entry: CharacterEntry,
            state: PocketState,
            showMeters: Boolean = true,
            avatar: Bitmap? = null,
            appearanceRevision: Long = 0L,
            avatarMode: WidgetAvatarMode = WidgetAvatarMode.BUST,
        ) {
            val display = context.getSharedPreferences("pocket-display", Context.MODE_PRIVATE)
            val effectiveShowMeters = display.getBoolean("widgetShowMeters", showMeters)
            val effectiveAvatarMode = WidgetAvatarMode.fromKey(display.getString("widgetAvatarMode", avatarMode.key))
            val next = CompanionSnapshot(entry, state, effectiveShowMeters, appearanceRevision, effectiveAvatarMode)
            val prefs = storage(context)
            val tapAction = prefs.getString("tapAction", null)
            val now = System.currentTimeMillis()
            val previous = read(prefs)
            if (!next.needsUpdate(previous, prefs.getLong("updated", 0), now)) return
            if (previous != null && previous.key != entry.key && previous.key.matches(Regex("[a-f0-9]{64}"))) {
                widgetAvatarFile(context, previous.key).delete()
            }
            if (avatar != null) writeWidgetAvatar(context, entry.key, avatar)
            else if (previous?.key == entry.key && previous.appearanceRevision != appearanceRevision) {
                widgetAvatarFile(context, entry.key).delete()
            }
            prefs.edit {
                clear() // Also remove the pre-sharing widget's free-form status.
                putString("key", next.key)
                putString("name", next.name)
                putInt("hunger", next.hunger)
                putInt("energy", next.energy)
                putInt("cleanliness", next.cleanliness)
                putBoolean("showMeters", next.showMeters)
                putString("outfit", next.outfit)
                putString("pose", next.pose)
                putString("expression", next.expression)
                putLong("appearanceRevision", next.appearanceRevision)
                putString("avatarMode", next.avatarMode.key)
                if (tapAction != null) putString("tapAction", tapAction)
                putLong("updated", now)
            }
            refresh(context)
        }

        private fun refresh(context: Context) = worker.execute {
            val manager = AppWidgetManager.getInstance(context)
            render(context, manager, manager.getAppWidgetIds(ComponentName(context, CompanionWidget::class.java)))
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val prefs = storage(context)
            val snapshot = read(prefs)
            val updated = prefs.getLong("updated", 0)
            val avatar = snapshot?.let {
                readWidgetAvatar(context, it.key)
                    ?: CharacterLibrary(context).packages.avatarBitmap(it.key, avatarDecodePx)
            }?.let { frameAvatar(it, snapshot?.avatarMode ?: WidgetAvatarMode.BUST) }
            // Sharing may have been revoked or the character switched during decoding.
            if (read(prefs) != snapshot) return
            val small = smallViews(context, snapshot, avatar)
            val medium = mediumViews(context, snapshot, updated, avatar)
            if (Build.VERSION.SDK_INT >= 31) {
                manager.updateAppWidget(ids, RemoteViews(mapOf(SizeF(110f, 100f) to small, SizeF(wide.toFloat(), 100f) to medium)))
            } else for (id in ids) {
                val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                manager.updateAppWidget(id, if (width >= wide) medium else small)
            }
        }

        private fun widgetAvatarFile(context: Context, key: String): java.io.File {
            require(key.matches(Regex("[a-f0-9]{64}")))
            return java.io.File(java.io.File(context.filesDir, "widget-avatar"), "$key.png")
        }

        private fun readWidgetAvatar(context: Context, key: String): Bitmap? =
            widgetAvatarFile(context, key).takeIf { it.isFile && it.length() in 1L..8L * 1024 * 1024 }
                ?.let { BitmapFactory.decodeFile(it.path) }

        private fun writeWidgetAvatar(context: Context, key: String, avatar: Bitmap) {
            runCatching {
                val target = widgetAvatarFile(context, key)
                target.parentFile?.mkdirs()
                val temp = java.io.File(target.parentFile, ".${target.name}.${System.nanoTime()}.tmp")
                temp.outputStream().use { output ->
                    check(avatar.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
                if (target.exists()) target.delete()
                check(temp.renameTo(target)) { "保存小组件角色图失败" }
            }
        }

        private fun smallViews(context: Context, snapshot: CompanionSnapshot?, avatar: FramedAvatar?) =
            RemoteViews(context.packageName, R.layout.companion_widget_small).apply {
                setOnClickPendingIntent(R.id.widget_root, openCompanion(context, WidgetTapAction.fromKey(storage(context).getString("tapAction", null))))
                val name = snapshot?.name ?: context.getString(R.string.widget_brand)
                val cover = snapshot != null && avatar?.placement == WidgetAvatarPlacement.COVER_LEADING
                setTextViewText(R.id.widget_name, name)
                setTextViewText(R.id.widget_name_pill, name)
                setViewVisibility(R.id.widget_name, if (cover) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_name_pill, if (cover) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_empty, if (snapshot == null) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_small_cover, if (cover) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_small_cutout, if (snapshot != null && avatar != null && !cover) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_small_fallback, if (snapshot != null && avatar == null) View.VISIBLE else View.GONE)
                if (snapshot != null && avatar != null) {
                    setImageViewBitmap(if (cover) R.id.widget_small_cover else R.id.widget_small_cutout, avatar.bitmap)
                }
            }

        private fun mediumViews(context: Context, snapshot: CompanionSnapshot?, updated: Long, avatar: FramedAvatar?) =
            RemoteViews(context.packageName, R.layout.companion_widget).apply {
                setOnClickPendingIntent(R.id.widget_root, openCompanion(context, WidgetTapAction.fromKey(storage(context).getString("tapAction", null))))
                val placement = avatar?.placement
                setViewVisibility(R.id.widget_avatar, if (placement == WidgetAvatarPlacement.COVER_LEADING) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_avatar_cutout,
                    if (placement == WidgetAvatarPlacement.BOTTOM_LEADING || placement == WidgetAvatarPlacement.BOTTOM_CENTER_LEADING) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_avatar_end, if (placement == WidgetAvatarPlacement.BOTTOM_TRAILING) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_avatar_fallback, if (avatar == null) View.VISIBLE else View.GONE)
                when (placement) {
                    WidgetAvatarPlacement.COVER_LEADING -> setImageViewBitmap(R.id.widget_avatar, avatar.bitmap)
                    WidgetAvatarPlacement.BOTTOM_LEADING, WidgetAvatarPlacement.BOTTOM_CENTER_LEADING ->
                        setImageViewBitmap(R.id.widget_avatar_cutout, avatar.bitmap)
                    WidgetAvatarPlacement.BOTTOM_TRAILING -> setImageViewBitmap(R.id.widget_avatar_end, avatar.bitmap)
                    null -> Unit
                }
                val startPad = when (placement) {
                    WidgetAvatarPlacement.BOTTOM_TRAILING -> dp(context, 14f)
                    WidgetAvatarPlacement.COVER_LEADING, WidgetAvatarPlacement.BOTTOM_LEADING,
                    WidgetAvatarPlacement.BOTTOM_CENTER_LEADING -> dp(context, 10f)
                    null -> dp(context, 12f)
                }
                val endPad = if (placement == WidgetAvatarPlacement.BOTTOM_TRAILING) dp(context, 10f) else dp(context, 14f)
                setViewPadding(R.id.widget_body, startPad, dp(context, 8f), endPad, dp(context, 8f))
                setTextViewText(R.id.widget_name, snapshot?.name ?: context.getString(R.string.widget_brand))
                setViewVisibility(R.id.widget_meters, if (snapshot == null || !snapshot.showMeters) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_appearance, if (snapshot == null || snapshot.outfit.isBlank()) View.GONE else View.VISIBLE)
                if (snapshot != null && snapshot.outfit.isNotBlank()) {
                    val appearance = listOf(widgetAppearanceLabel(snapshot.outfit), snapshot.pose.takeIf { it.isNotBlank() }?.let(::widgetAppearanceLabel), snapshot.expression.takeIf { it.isNotBlank() })
                        .joinToString(" · ")
                    setTextViewText(R.id.widget_appearance, appearance)
                }
                setViewVisibility(R.id.widget_empty, if (snapshot == null) View.VISIBLE else View.GONE)
                if (snapshot == null) return@apply
                fun meter(bar: Int, number: Int, value: Int) {
                    setProgressBar(bar, 100, value, false)
                    setTextViewText(number, value.toString())
                }
                meter(R.id.widget_hunger, R.id.widget_hunger_value, snapshot.hunger)
                meter(R.id.widget_energy, R.id.widget_energy_value, snapshot.energy)
                meter(R.id.widget_clean, R.id.widget_clean_value, snapshot.cleanliness)
                val time = Instant.ofEpochMilli(updated).atZone(ZoneId.systemDefault())
                setTextViewText(R.id.widget_updated, time.format(DateTimeFormatter.ofPattern("MM/dd HH:mm 更新")))
            }
    }
}

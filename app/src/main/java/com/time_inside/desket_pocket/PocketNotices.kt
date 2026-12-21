package com.time_inside.desket_pocket

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

internal object PocketNotices {
    private const val channelId = "important-events"
    private const val careChannel = "proactive-care"

    fun careAllowed(context: Context): Boolean = allowed(context) &&
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(careChannel)?.importance != NotificationManager.IMPORTANCE_NONE

    fun care(context: Context, character: String, name: String, text: String) {
        if (!careAllowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(careChannel, "主动关心", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java)
            .setData(Uri.fromParts("desket-care", character, null))
            .putExtra("careCharacter", character).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val message = Notification.Builder(context, careChannel).setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(name).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build()
        manager.notify(careChannel, character.hashCode(), message)
    }

    fun allowed(context: Context): Boolean = (Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun update(context: Context, character: String, entries: List<JSONObject>) {
        if (character.isBlank()) return
        val storage = context.getSharedPreferences("pocket-reminders", Context.MODE_PRIVATE)
        val previous = storage.getString(character, "[]") ?: "[]"
        val next = JSONArray(entries).toString()
        fun alarmKey(entry: JSONObject) = entry.getString("id") + ":" + entry.getLong("revision") + ":" + entry.getLong("occurrence")
        fun iterate(raw: String) = JSONArray(raw).let { rows -> List(rows.length(), rows::getJSONObject) }
        val before = iterate(previous).associateBy(::alarmKey)
        val after = entries.associateBy(::alarmKey)
        val manager = context.getSystemService(AlarmManager::class.java)
        for ((key, _) in before) if (key !in after) manager.cancel(alarm(context, character, key))
        storage.edit().putString(character, next).apply()
        for ((key, row) in after) {
            val done = storage.getBoolean("done:$character:$key", false)
            if (!done && allowed(context)) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, row.getLong("time"), alarm(context, character, key))
        }
    }

    fun restored(context: Context) {
        val storage = context.getSharedPreferences("pocket-reminders", Context.MODE_PRIVATE)
        for ((character, value) in storage.all) {
            if (value !is String || character.startsWith("done:")) continue
            val rows = JSONArray(value)
            val upcoming = (0 until rows.length()).map(rows::getJSONObject).filter { it.getLong("occurrence") >= System.currentTimeMillis() }
            update(context, character, upcoming)
        }
    }

    fun deliver(context: Context, character: String, key: String) {
        if (!allowed(context)) return
        val storage = context.getSharedPreferences("pocket-reminders", Context.MODE_PRIVATE)
        if (storage.getBoolean("done:$character:$key", false)) return
        val rows = JSONArray(storage.getString(character, "[]"))
        val event = (0 until rows.length()).map(rows::getJSONObject).firstOrNull {
            it.getString("id") + ":" + it.getLong("revision") + ":" + it.getLong("occurrence") == key
        } ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channelId, "重要事件", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(event.getString("title"))
            .setContentText("Desket Pocket · 重要事件提醒")
            .setContentIntent(openPocket(context)).setAutoCancel(true).build()
        manager.notify((character + key).hashCode(), notification)
        storage.edit().putBoolean("done:$character:$key", true).apply()
    }

    private fun alarm(context: Context, character: String, key: String): PendingIntent {
        val uri = Uri.Builder().scheme("desket-pocket").authority("event").appendPath(character).appendPath(key).build()
        val intent = Intent(context, ImportantEventReceiver::class.java).setData(uri)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

class ImportantEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) PocketNotices.restored(context)
        else intent.data?.pathSegments?.takeIf { it.size == 2 }?.let { PocketNotices.deliver(context, it[0], it[1]) }
    }
}

private fun openPocket(context: Context): PendingIntent = PendingIntent.getActivity(context, 0,
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

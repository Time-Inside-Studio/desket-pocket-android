package app.desket.pocket

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

internal data class GithubAnnouncement(val id: String, val revision: Int, val title: String, val body: String)

internal class GithubAnnouncements(private val app: Application) {
    private val prefs = app.getSharedPreferences("github-announcements", 0)
    suspend fun fetch(): GithubAnnouncement? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = GithubAccess(app).open("https://raw.githubusercontent.com/Time-Inside-Studio/desket/master/announcements/v1.json", mapOf("User-Agent" to "Desket-Pocket", "Accept" to "application/json"))
            val root = try { JSONObject(connection.inputStream.bufferedReader().use { it.readText() }) } finally { connection.disconnect() }
            if (root.optInt("schemaVersion") != 1) return@runCatching null
            val items = root.optJSONArray("announcements") ?: return@runCatching null
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                if (!item.optBoolean("enabled", true)) continue
                val platforms = item.optJSONArray("platforms")
                if (platforms != null && !(0 until platforms.length()).any { platforms.optString(it) == "android" }) continue
                val id = item.optString("id")
                val revision = item.optInt("revision")
                if (id.isBlank() || prefs.getInt(id, 0) == revision) continue
                val allContent = item.optJSONObject("content") ?: continue
                val language = Locale.getDefault().toLanguageTag()
                val content = allContent.optJSONObject(language) ?: allContent.optJSONObject(language.substringBefore('-')) ?: allContent.optJSONObject("zh-CN") ?: continue
                prefs.edit().putInt(id, revision).apply()
                return@runCatching GithubAnnouncement(id, revision, content.optString("title"), content.optString("body"))
            }
            null
        }.getOrNull()
    }
}

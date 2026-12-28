package app.desket.pocket

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONObject

internal data class InboxPreview(val session: String, val text: String, val time: Long)
internal fun JSONObject.groupTime(): Long = rows("lines").lastOrNull()?.optLong("time") ?: optLong("started")

internal class InboxPreferences(private val store: SharedPreferences) {
    var pins by mutableStateOf(store.getStringSet("pins", null).orEmpty().toSet())
        private set
    private var marks by mutableStateOf(store.all.filterKeys { it != "pins" })

    fun togglePin(id: String) {
        pins = if (id in pins) pins - id else pins + id
        store.edit { putStringSet("pins", pins) }
    }
    fun mark(id: String, stamp: String?) {
        marks = if (stamp == null) marks - id else marks + (id to stamp)
        store.edit { putString(id, stamp) }
    }
    fun trashed(id: String, stamp: String) = marks[id] == stamp
    fun hidden(id: String) = marks[id] == "hidden"
    fun purge(id: String, direct: Boolean) {
        if (id in pins) togglePin(id)
        mark(id, if (direct) "hidden" else null)
    }
}

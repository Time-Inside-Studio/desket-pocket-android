package app.desket.pocket

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

// The process owns one connection pool. Each bridge owns its revision and retry state.
private class TranscriptDatabase(context: Context) : SQLiteOpenHelper(context, "pocket-history.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE profiles(owner TEXT PRIMARY KEY, revision INTEGER NOT NULL, header TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE messages(position INTEGER PRIMARY KEY, owner TEXT NOT NULL, session TEXT NOT NULL,
            mid TEXT NOT NULL, event INTEGER NOT NULL, payload TEXT NOT NULL, UNIQUE(owner, session, mid))""")
        db.execSQL("CREATE INDEX transcript ON messages(owner, session, position)")
        db.execSQL("CREATE INDEX recent ON messages(owner, session, event, position)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("不支持的聊天记录版本")

    companion object {
        private var instance: TranscriptDatabase? = null
        @Synchronized fun get(context: Context) = instance ?: TranscriptDatabase(context.applicationContext).also { instance = it }
    }
}

internal class TranscriptStore(context: Context, private val owner: String) {
    private val legacy = PocketProfile(context, owner)
    private val helper = TranscriptDatabase.get(context)
    private var active = ""
    private var totals = emptyMap<String, Int>()
    private var pending: JSONObject? = null
    var revision = 0L
        private set

    private fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = helper.writableDatabase
        db.beginTransaction()
        return try { block(db).also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    // A large multi-session directory may exceed Android's CursorWindow. Read UTF-8 bytes in pieces.
    private fun header(db: SQLiteDatabase): Pair<Long, JSONObject>? {
        val chunkBytes = 256 * 1024
        val bytes = java.io.ByteArrayOutputStream()
        var version: Long
        do {
            db.rawQuery("SELECT revision, substr(CAST(header AS BLOB), ?, ?) FROM profiles WHERE owner=?",
                arrayOf((bytes.size() + 1).toString(), chunkBytes.toString(), owner)).use {
                if (!it.moveToFirst()) return null
                version = it.getLong(0)
                val part = it.getBlob(1)
                bytes.write(part)
                if (part.size < chunkBytes) return version to JSONObject(bytes.toString("UTF-8"))
            }
        } while (true)
    }

    private fun id(entry: JSONObject) = entry.getJSONObject("info").getString("id")
    private fun counts(data: JSONObject) = data.rows("sessions").associate { id(it) to it.getInt("total") }

    // Two independent windows keep event traffic from displacing ordinary messages.
    fun load(preview: Boolean = false): JSONObject? = transaction { db ->
        val (version, data) = header(db) ?: return@transaction legacy.load()
        check(data.getString("characterId") == owner)
        revision = version
        active = data.getString("activeSessionId")
        totals = counts(data)
        for (entry in data.rows("sessions")) {
            val session = id(entry)
            if (preview) {
                if (session == active) entry.put("messages", page(db, session, 0, 1))
                continue
            }
            val recent = "SELECT position, payload FROM messages WHERE owner=? AND session=? AND event=? ORDER BY position DESC LIMIT ?"
            val rows = JSONArray()
            db.rawQuery("SELECT payload FROM (SELECT * FROM ($recent) UNION ALL SELECT * FROM ($recent)) ORDER BY position", arrayOf(owner, session, "0", "500", owner, session, "1", "30")).use {
                while (it.moveToNext()) rows.put(JSONObject(it.getString(0)))
            }
            entry.put("messages", rows)
        }
        data
    }

    private fun page(db: SQLiteDatabase, session: String, offset: Int, limit: Int): JSONArray {
        val rows = mutableListOf<JSONObject>()
        db.rawQuery("SELECT payload FROM messages WHERE owner=? AND session=? ORDER BY position DESC LIMIT ? OFFSET ?",
            arrayOf(owner, session, limit.toString(), offset.toString())).use {
            while (it.moveToNext()) rows.add(JSONObject(it.getString(0)))
        }
        return JSONArray(rows.asReversed())
    }

    // Read in bounded batches. Render and write files outside the SQLite transaction.
    fun export(selected: String?, consume: (String, String, JSONObject) -> Unit) =
        export(selected?.let(::setOf), consume)

    fun export(selected: Set<String>?, consume: (String, String, JSONObject) -> Unit) {
        val (revision, data) = transaction { checkNotNull(header(it)) }
        for (entry in data.rows("sessions")) {
            val session = id(entry)
            if (selected != null && session !in selected) continue
            val title = entry.getJSONObject("info").optString("title")
            var cursor = 0L
            while (true) {
                val batch = transaction { db ->
                    db.rawQuery("SELECT revision FROM profiles WHERE owner=?", arrayOf(owner)).use {
                        check(it.moveToFirst() && it.getLong(0) == revision)
                    }
                    val rows = mutableListOf<JSONObject>()
                    db.rawQuery("SELECT position,payload FROM messages WHERE owner=? AND session=? AND position>? ORDER BY position LIMIT 128",
                        arrayOf(owner, session, cursor.toString())).use {
                        while (it.moveToNext()) {
                            cursor = it.getLong(0)
                            rows.add(JSONObject(it.getString(1)))
                        }
                    }
                    rows
                }
                if (batch.isEmpty()) break
                for (row in batch) {
                    if (row.optString("role") !in listOf("user", "assistant") || row.optBoolean("localMemory") ||
                        row.optBoolean("incomplete") || row.optString("kind") == "event" || row.optString("channel") == "qq" ||
                        row.optString("text").isBlank()) continue
                    consume(session, title, json("role" to row.getString("role"), "time" to row.getLong("time"), "text" to row.getString("text")))
                }
                if (batch.size < 128) break
            }
        }
    }

    fun history(offset: Int): JSONObject = transaction { db ->
        check(offset in 1 until totals.getValue(active) && header(db)?.first == revision) { "消息位置已改变" }
        json("sessionId" to active, "offset" to offset, "page" to page(db, active, offset, 24))
    }

    fun decorate(view: JSONObject?) {
        val session = view?.optJSONObject("session")?.optString("id") ?: return
        totals[session]?.let { view.put("historyTotal", it) }
    }

    private fun checkSyncRow(db: SQLiteDatabase, session: String, row: JSONObject): Boolean {
        val key = arrayOf(owner, session, row.getString("id"))
        val existing = db.rawQuery("SELECT payload FROM messages WHERE owner=? AND session=? AND mid=?", key).use {
            if (it.moveToFirst()) JSONObject(it.getString(0)) else return false
        }
        if (existing.getLong("time") != row.getLong("time") || listOf("role", "text").any { existing.get(it) != row.get(it) }) {
            throw CommandRejected("同一条消息内容不同，已保留手机记录")
        }
        return true
    }

    // Check IDs outside the recent window before allowing the JS runtime to mutate its state.
    fun validateSync(method: String, params: JSONObject) {
        val (session, value) = when (method) {
            "sync.apply" -> params.optJSONObject("scope")?.takeIf { it.optString("kind") == "messages" }?.optString("sessionId") to params.optJSONObject("value")
            "sync.peer" -> params.optJSONObject("body")?.optString("id") to params.optJSONObject("body")?.takeIf { params.optString("route") == "messages" && it.optString("op") == "append" }
            else -> return
        }
        if (session.isNullOrEmpty() || value == null) return
        val rows = value.rows("rows")
        if (rows.isEmpty() || rows.size > 500) return
        transaction { db -> for (row in rows) if (row.has("id")) checkSyncRow(db, session, row) }
    }

    fun backupRecords(): JSONArray = transaction { db ->
        val (version, data) = checkNotNull(header(db))
        check(version == revision)
        // Bound the raw bridge input as well as the final archive (16 MiB in Core).
        var remaining = 32 * 1024 * 1024
        for (entry in data.rows("sessions")) {
            val messages = JSONArray()
            db.rawQuery("SELECT payload FROM messages WHERE owner=? AND session=? ORDER BY position", arrayOf(owner, id(entry))).use {
                while (it.moveToNext()) {
                    val raw = it.getString(0)
                    remaining -= raw.toByteArray().size
                    check(remaining >= 0) { "角色备份超过大小限制" }
                    messages.put(JSONObject(raw))
                }
            }
            entry.put("messages", messages)
        }
        data.getJSONArray("sessions")
    }

    fun retry() { pending?.let { save(it) } }

    fun save(snapshot: JSONObject) {
        check(snapshot.getString("storage") == "sqlite-v1" && snapshot.getString("characterId") == owner)
        check(snapshot.getLong("revision") == revision)
        val replacing = snapshot.optBoolean("replace")
        if (!replacing) pending = snapshot
        val next = transaction { db ->
            val before = header(db)
            check((before?.first ?: 0L) == revision) { "角色资料已改变，请重新打开" }
            if (replacing) db.delete("messages", "owner=?", arrayOf(owner))
            val previous = if (replacing) emptyMap() else before?.second?.let(::counts).orEmpty()
            val directory = JSONArray()
            val seen = mutableSetOf<String>()
            for (entry in snapshot.rows("sessions")) {
                val session = id(entry)
                check(seen.add(session))
                var total = previous[session] ?: 0
                val order = entry.optJSONArray("order")
                for (row in entry.rows("additions")) {
                    val mid = row.getString("id")
                    if (order != null && checkSyncRow(db, session, row)) continue
                    db.execSQL("INSERT INTO messages(owner,session,mid,event,payload) VALUES(?,?,?,?,?)",
                        arrayOf(owner, session, mid, if (row.optString("kind") == "event") 1 else 0, row.toString()))
                    total++
                }
                if (order != null) for (index in 0 until order.length()) {
                    db.execSQL("UPDATE messages SET position=(SELECT MAX(position)+1 FROM messages) WHERE owner=? AND session=? AND mid=?",
                        arrayOf(owner, session, order.getString(index)))
                }
                directory.put(json("info" to entry.getJSONObject("info"), "history" to entry.getJSONArray("history"), "total" to total))
            }
            check(snapshot.getString("activeSessionId") in seen)
            for (removed in previous.keys - seen) db.delete("messages", "owner=? AND session=?", arrayOf(owner, removed))
            val data = json("sessions" to directory)
            for (key in listOf("version", "characterId", "state", "activeSessionId", "companion", "book")) data.put(key, snapshot.get(key))
            db.execSQL("INSERT OR REPLACE INTO profiles(owner, revision, header) VALUES(?,?,?)", arrayOf(owner, revision + 1, data.toString()))
            data
        }
        active = next.getString("activeSessionId")
        totals = counts(next)
        revision++
        pending = null
    }
}

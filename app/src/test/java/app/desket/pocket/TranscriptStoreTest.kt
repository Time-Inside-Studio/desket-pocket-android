package app.desket.pocket

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TranscriptStoreTest {
    @Test fun migratePageRollbackAndDelete() {
        val context = RuntimeEnvironment.getApplication()
        val owner = "example.history"
        fun open() = TranscriptStore(context, owner)
        fun row(index: Int) = json("id" to "m-$index", "text" to "测试🙂$index", "time" to index, "role" to "user")
        fun entry(id: String, rows: List<JSONObject>) = json("info" to json("id" to id), "history" to JSONArray(), "additions" to JSONArray(rows))
        fun write(version: Int, vararg entries: JSONObject) = json("version" to 2, "storage" to "sqlite-v1", "characterId" to owner,
            "revision" to version, "activeSessionId" to entries.first().getJSONObject("info").getString("id"), "sessions" to JSONArray(entries.toList()),
            "state" to JSONObject(), "companion" to JSONObject(), "book" to JSONObject())
        val old = PocketProfile(context, owner)
        old.save(json("version" to 1))
        val initial = open()
        assertEquals(1, initial.load()!!.getInt("version"))
        initial.save(write(0, entry("default", (0..499).map(::row))))
        val stale = open().apply { load() }
        val duplicate = write(1, entry("default", listOf(row(500), row(0))))
        assertTrue(runCatching { initial.save(duplicate) }.isFailure)
        assertEquals(1L, initial.revision)
        val writer = open().apply { load() }
        writer.save(write(1, entry("default", listOf(row(500), row(501)))))
        assertTrue(runCatching { stale.save(write(1, entry("default", emptyList()))) }.isFailure)
        val reader = open()
        val restored = reader.load()!!.rows("sessions").single()
        assertEquals(502, restored.getInt("total"))
        assertEquals(500, restored.rows("messages").size)
        assertEquals("测试🙂0", reader.history(480).rows("page").first().getString("text"))
        val colliding = row(0).put("text", "冲突")
        val params = json("scope" to json("kind" to "messages", "sessionId" to "default"),
            "value" to json("rows" to JSONArray().put(colliding)))
        assertTrue(runCatching { reader.validateSync("sync.apply", params) }.exceptionOrNull() is CommandRejected)
        reader.retry()
        val exported = JSONObject(chatArchive(reader, owner).decodeToString()).rows("sessions").single().rows("messages")
        assertEquals(502, exported.size)
        assertEquals("测试🙂0", exported.first().getString("text"))
        assertFalse(exported.first().has("id"))
        val pages = mutableListOf<Int>()
        ChatPages { index, image ->
            assertEquals(1080, image.width)
            pages.add(index)
        }.render(reader, "default", "我", "测试")
        assertTrue(pages.size > 1)
        val large = write(2, entry("other", listOf(row(0))), entry("second", listOf(row(1)))).put("state", json("fixture" to "汉🙂".repeat(320_000)))
        reader.save(large)
        val subset = JSONObject(chatArchive(reader, owner, setOf("second")).decodeToString()).rows("sessions")
        assertEquals(1, subset.size)
        assertEquals("测试🙂1", subset.single().rows("messages").single().getString("text"))
        val loaded = open().load()!!.rows("sessions")
        assertEquals("other", loaded.first().getJSONObject("info").getString("id"))
        assertEquals(1, old.load()!!.getInt("version"))
    }
}

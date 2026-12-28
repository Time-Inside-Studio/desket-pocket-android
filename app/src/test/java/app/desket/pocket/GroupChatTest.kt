package app.desket.pocket

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupChatTest {
    private val members = listOf("alpha", "beta").map { CharacterEntry(it, "demo.$it", it, "1.0") }
    private fun beat(text: String, id: String = "demo.beta", delay: Int = 0) =
        json("speaker" to id, "text" to text, "delayMs" to delay)
    private fun completion(text: String) = json("choices" to JSONArray().put(json("message" to json("content" to text))))
    private suspend fun settle(chat: GroupChat) = withTimeout(5000L) { while (chat.generating) delay(5) }
    private fun settings() = json("enabled" to true, "model" to "test", "baseUrl" to "test")

    @Test fun correctionsWhileGeneratingAreSavedAndReplaceOldReplies() = runBlocking {
        var saved: JSONObject? = null
        val history = GroupHistory({ saved }, { saved = it })
        val first = CompletableDeferred<Unit>()
        val targets = mutableListOf<String>()
        val chat = GroupChat(this, history, ::settings,
            { body, _, _, kind ->
                if (kind == "group-memory") completion("一起出游") else {
                    if (first.complete(Unit)) delay(10000)
                    assertEquals(listOf("一起去", "明天吧"), body.rows("lines").map { it.getString("text") })
                    completion("明天见")
                }
            }, { method, params ->
                when (method) {
                    "group.prompt" -> json("lines" to params.getJSONObject("record").getJSONArray("lines"))
                    "group.delivery" -> json("beats" to JSONArray().put(beat(params.getString("content"))))
                    else -> { targets.add(params.getString("characterId")); JSONObject() }
                }
            }, { error(it) }, {})
        chat.start(members, "看海")
        withTimeout(5000L) { first.await() }
        assertTrue(chat.send("一起去"))
        assertTrue(chat.send("明天吧"))
        assertEquals(2, chat.record!!.rows("lines").size)
        settle(chat)
        val record = checkNotNull(chat.record)
        validateGroup(record)
        assertEquals("completed", record.getString("status"))
        assertEquals(listOf("一起去", "明天吧", "明天见"), record.rows("lines").map { it.getString("text") })
        chat.summarize()
        settle(chat)
        assertTrue(targets.isEmpty())
        val candidate = checkNotNull(chat.record).getString("candidate")
        repeat(2) { chat.remember(candidate, setOf("demo.beta")); settle(chat) }
        assertEquals(listOf("demo.beta"), targets)
        val reopened = GroupHistory({ saved }, { saved = it })
        reopened.load()
        assertEquals(3, reopened.records.single().rows("lines").size)
        reopened.remove(record.getString("id"))
        assertTrue(reopened.records.isEmpty())
    }

    @Test fun emptyGroupReopensAndInterruptionPreservesOnlyDeliveredSpeech() = runBlocking {
        var saved: JSONObject? = null
        val history = GroupHistory({ saved }, { saved = it })
        var requests = 0
        val drafts = mutableListOf<List<String>>()
        val chat = GroupChat(this, history, ::settings, { _, _, _, _ -> completion("消息") }, { method, params ->
            if (method == "group.prompt") drafts.add(params.rows("unsent").map { it.getString("text") })
            if (method == "group.delivery") {
                requests++
                val beats = if (requests == 1) JSONArray().put(beat("好")).put(beat("过期", "demo.alpha", 10000))
                    else JSONArray().put(beat("收到"))
                json("beats" to beats)
            } else JSONObject()
        }, { error(it) }, {})
        chat.start(members, "")
        settle(chat)
        val id = chat.current
        val reopened = GroupHistory({ saved }, {})
        reopened.load()
        assertEquals(id, reopened.records.single().getString("id"))
        assertEquals(0, requests)
        chat.send("散步")
        withTimeout(5000L) { while (chat.typing != "alpha") delay(5) }
        chat.send("改天吧")
        settle(chat)
        chat.open("")
        chat.open(id)
        chat.send("还有人吗")
        settle(chat)
        assertEquals(listOf(emptyList(), listOf("过期"), emptyList()), drafts)
        assertEquals(listOf("散步", "好", "改天吧", "收到", "还有人吗", "收到"), chat.record!!.rows("lines").map { it.getString("text") })
    }

    @Test fun stoppingDoesNotDeleteUserMessages() = runBlocking {
        val history = GroupHistory({ null }, {})
        val chat = GroupChat(this, history, ::settings, { _, _, _, _ -> delay(10000); completion("迟到") },
            { _, _ -> JSONObject() }, { error(it) }, {})
        chat.start(members, "")
        settle(chat)
        chat.send("等一下")
        delay(10)
        chat.stop()
        settle(chat)
        assertEquals("interrupted", chat.record!!.getString("status"))
        assertEquals("等一下", chat.record!!.rows("lines").single().getString("text"))
    }

    @Test fun sendingDuringDelayedFollowUpCancelsTheOldPlanAndRetainsTheName() = runBlocking {
        val history = GroupHistory({ null }, {})
        var calls = 0
        val chat = GroupChat(this, history, ::settings, { _, _, _, _ -> completion("ok") }, { method, _ ->
            if (method != "group.delivery") JSONObject() else {
                calls++
                json("beats" to JSONArray().put(beat(if (calls == 1) "我去看看" else "明天见")),
                    "continue" to (calls == 1), "followUpMs" to 30000)
            }
        }, { error(it) }, {})
        chat.start(members, "")
        settle(chat)
        chat.rename("出行")
        settle(chat)
        chat.send("今天有空吗")
        withTimeout(5000L) { while (!chat.waiting) delay(5) }
        assertTrue(chat.send("改明天吧"))
        settle(chat)
        assertEquals(2, calls)
        assertEquals("出行", chat.record!!.getString("topic"))
        assertEquals(listOf("今天有空吗", "我去看看", "改明天吧", "明天见"), chat.record!!.rows("lines").map { it.getString("text") })
    }
}

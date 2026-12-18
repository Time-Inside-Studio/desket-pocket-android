package com.time_inside.desket_pocket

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

    @Test fun roundsInterjectionAndConfirmedTargets() = runBlocking {
        var saved: JSONObject? = null
        val history = GroupHistory({ saved }, { saved = it })
        val first = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val targets = mutableListOf<String>()
        val chat = GroupChat(this, history, { json("enabled" to true, "model" to "test", "baseUrl" to "test") },
            { _, _, id, _ ->
                first.complete(Unit)
                resume.await()
                json("choices" to JSONArray().put(json("message" to json("content" to id.ifEmpty { "一起出游" }))))
            }, { method, params ->
                if (method == "group.remember") targets.add(params.getString("characterId"))
                JSONObject()
            }, { error(it) }, {})
        suspend fun settle() = withTimeout(5000L) { while (chat.generating) delay(5) }
        chat.start(members, "看海")
        withTimeout(5000L) { first.await() }
        chat.interject("一起去")
        resume.complete(Unit)
        settle()
        val record = checkNotNull(chat.record)
        validateGroup(record)
        assertEquals("completed", record.getString("status"))
        val lines = record.rows("lines")
        assertEquals(9, lines.size)
        assertEquals("一起去", lines[1].getString("text"))
        assertEquals("demo.beta", lines[2].getString("speaker"))
        chat.summarize()
        settle()
        assertTrue(targets.isEmpty())
        val candidate = checkNotNull(chat.record).getString("candidate")
        repeat(2) {
            chat.remember(candidate, setOf("demo.beta"))
            settle()
        }
        assertEquals(listOf("demo.beta"), targets)
        val reopened = GroupHistory({ saved }, { saved = it })
        reopened.load()
        assertEquals(9, reopened.records.single().rows("lines").size)
        reopened.remove(record.getString("id"))
        assertTrue(reopened.records.isEmpty())
    }

    @Test fun interruptionPreservesCompletedSpeech() = runBlocking {
        val history = GroupHistory({ null }, {})
        val second = CompletableDeferred<Unit>()
        val chat = GroupChat(this, history, { json("enabled" to true, "model" to "test", "baseUrl" to "test") },
            { _, _, id, _ ->
                if (id == "demo.beta") { second.complete(Unit); delay(10000) }
                json("choices" to JSONArray().put(json("message" to json("content" to id))))
            }, { _, _ -> JSONObject() }, { error(it) }, {})
        chat.start(members, "散步")
        withTimeout(5000L) { second.await() }
        chat.stop()
        withTimeout(5000L) { while (chat.generating) delay(5) }
        val record = checkNotNull(chat.record)
        assertEquals("interrupted", record.getString("status"))
        assertEquals("demo.alpha", record.rows("lines").single().getString("speaker"))
    }
}

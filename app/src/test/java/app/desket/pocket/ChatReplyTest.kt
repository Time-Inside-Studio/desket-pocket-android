package app.desket.pocket

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReplyTest {
    @Test fun messageUsageKeepsExactCountsAndCompactsLongLabels() {
        val row = JSONObject("""{"id":"reply","role":"assistant","text":"Hi","usage":{"prompt_tokens":12345,"completion_tokens":1234}}""")
        val message = chatLineFromJson(row)
        assertEquals(13_579L, message.totalTokens)
        assertEquals("1,234", formatChatTokens(message.outputTokens!!))
        assertEquals("12.3k", formatChatTokens(message.inputTokens!!))
        assertEquals("9,999", formatChatTokens(9_999))
        assertEquals("10k", formatChatTokens(10_000))
        assertEquals("1m", formatChatTokens(999_950))
        assertEquals("1.2m", formatChatTokens(1_234_567))
        row.put("usage", JSONObject().put("total_tokens", 3_450_000_000L))
        assertEquals("3.5b", formatChatTokens(chatLineFromJson(row).totalTokens!!))
    }

    @Test fun onlyANewAssistantLineReplacesTheStreamAndConsumesTheDraft() {
        val old = ChatLine("first", false, "old")
        val sent = ChatLine("second", true, "hello")
        val reply = ChatLine("third", false, "new")
        assertFalse(hasCommittedReply(old.id, null))
        assertFalse(hasCommittedReply(old.id, emptyList()))
        assertFalse(hasCommittedReply(old.id, listOf(old)))
        assertFalse(hasCommittedReply(old.id, listOf(old, sent)))
        assertTrue(hasCommittedReply(old.id, listOf(old, sent, reply)))
        assertTrue(hasCommittedReply(null, listOf(sent, reply)))
    }
}

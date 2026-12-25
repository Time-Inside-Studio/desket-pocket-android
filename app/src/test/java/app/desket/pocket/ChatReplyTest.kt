package app.desket.pocket

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReplyTest {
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

package com.time_inside.desket_pocket

import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelStreamTest {
    @Test fun emitsOnlyVisibleContentAcrossUtf8Boundaries() = runBlocking {
        val response = listOf(
            ": heartbeat",
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"thinking\"}}]}",
            "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"},\"finish_reason\":null}]}",
            "data: {\"choices\":\r\ndata: [{\"delta\":{\"content\":\"🌙\"}}]}",
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}",
            "data: {\"choices\":[],\"usage\":{}}",
            "data: [DONE]",
        ).joinToString("\r\n\r\n")
        val input = object : ByteArrayInputStream(response.toByteArray()) {
            override fun read(buffer: ByteArray, offset: Int, length: Int) = super.read(buffer, offset, minOf(length, 1))
        }
        val drafts = mutableListOf<String>()
        val result = readChatStream(input) { drafts.add(it) }
        assertEquals(listOf("你好", "🌙"), drafts)
        assertEquals("你好🌙", result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"))
    }

    @Test fun rejectsPartialRepliesAndProviderErrors() {
        val prefix = "data: {\"choices\":[{\"delta\":{\"content\":\"部分正文\"}}]}\n\n"
        for (ending in listOf("", "data: {\"error\":{}}", "data: broken", "data: {\"choices\":[{\"finish_reason\":\"length\"}]}\n\ndata: [DONE]")) {
            assertThrows(IllegalStateException::class.java) {
                runBlocking { readChatStream((prefix + ending).byteInputStream()) {} }
            }
        }
    }
}

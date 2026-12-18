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
            "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":4}}",
            "data: [DONE]",
        ).joinToString("\r\n\r\n")
        val input = object : ByteArrayInputStream(response.toByteArray()) {
            override fun read(buffer: ByteArray, offset: Int, length: Int) = super.read(buffer, offset, minOf(length, 1))
        }
        val drafts = mutableListOf<String>()
        val result = readChatStream(input) { drafts.add(it) }
        assertEquals(listOf("你好", "🌙"), drafts)
        val body = json("model" to "demo", "messages" to org.json.JSONArray().put(json("content" to "测试🌙")))
        val row = usageRecord(1, 250, "example.com", "role.demo", "chat.send", "success", body, result)
        assertEquals(14L, row.getLong("total"))
        assertEquals(10L, row.getLong("input"))
        assertEquals(4L, row.getLong("output"))
        assertEquals(3, row.getInt("inputLength"))
        assertEquals(3, row.getInt("outputLength"))
        assertEquals(false, row.toString().contains("你好"))
        val directory = java.nio.file.Files.createTempDirectory("usage").toFile()
        try {
            val log = UsageJournal(directory)
            log.append(row)
            log.append(usageRecord(2, 300, "example.com", "role.demo", "suggest", "failed", body, null))
            val (rows, unsaved) = UsageJournal(directory).read()
            assertEquals(false, unsaved)
            assertEquals(2, rows.size)
            assertEquals(true, rows.first().isNull("total"))
            assertEquals("suggest", rows.first().getString("feature"))
            assertEquals(250, rows.last().getInt("durationMs"))
        } finally { directory.deleteRecursively() }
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

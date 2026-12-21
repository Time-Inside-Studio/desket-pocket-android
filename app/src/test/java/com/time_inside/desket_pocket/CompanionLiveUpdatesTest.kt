package com.time_inside.desket_pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionLiveUpdatesTest {
    @Test fun snippetNormalizesWhitespaceAndTruncates() {
        assertEquals("你好 世界", LiveProgressFormat.snippet("  你好\n\t 世界  ", 20))
        val truncated = LiveProgressFormat.snippet("这是一段非常长的角色台词内容用来测试截断", 8)
        assertEquals(8, truncated.length)
        assertTrue(truncated.endsWith("…"))
    }

    @Test fun chipPrioritizesCompletionStepPercentAndKind() {
        val chatThinking = LiveProgressPayload(LiveActivityKind.CHAT, "文治", "正在思考回复…")
        assertEquals("思考中", LiveProgressFormat.chip(chatThinking))
        assertEquals("已回复", LiveProgressFormat.chip(chatThinking.copy(completed = true)))

        val groupTurn = LiveProgressPayload(LiveActivityKind.GROUP, "午饭吃什么", "文治发言中", step = 3, totalSteps = 8)
        assertEquals("3/8", LiveProgressFormat.chip(groupTurn))
        assertEquals("已完成", LiveProgressFormat.chip(groupTurn.copy(completed = true)))

        val syncChunk = LiveProgressPayload(LiveActivityKind.SYNC, "设备同步", "下载资源包", percent = 64)
        assertEquals("64%", LiveProgressFormat.chip(syncChunk))
        assertEquals("已同步", LiveProgressFormat.chip(syncChunk.copy(completed = true)))
    }

    @Test fun normalizedPercentDerivesFromPercentOrSteps() {
        val indeterminate = LiveProgressPayload(LiveActivityKind.CHAT, "文治", "思考中", indeterminate = true)
        assertNull(LiveProgressFormat.normalizedPercent(indeterminate))
        assertEquals(100, LiveProgressFormat.normalizedPercent(indeterminate.copy(completed = true)))

        val group = LiveProgressPayload(LiveActivityKind.GROUP, "话题", "发言中", step = 4, totalSteps = 8)
        assertEquals(50, LiveProgressFormat.normalizedPercent(group))

        val clamped = LiveProgressPayload(LiveActivityKind.SYNC, "设备同步", "传输", percent = 140)
        assertEquals(100, LiveProgressFormat.normalizedPercent(clamped))
    }
}

package com.time_inside.desket_pocket

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestionCacheTest {
    @Test fun leavingTheChatKeepsPendingAndCompletedRecommendations() = runBlocking {
        val cache = SuggestionCache<String>(this)
        val started = CompletableDeferred<Unit>()
        val response = CompletableDeferred<List<String>>()
        val first = async { cache.get("a") { started.complete(Unit); response.await() } }
        started.await()
        first.cancelAndJoin()
        val returned = async { cache.get("a") { error("duplicate request") } }
        response.complete(listOf("你好"))
        assertEquals(listOf("你好"), returned.await())
        assertEquals(listOf("下一轮"), cache.get("b") { listOf("下一轮") })
        assertEquals(listOf("你好"), cache.get("a") { error("lost cached response") })
    }

    @Test fun failedRequestsCanBeRetried() = runBlocking {
        supervisorScope {
            val cache = SuggestionCache<String>(this)
            val failure = runCatching { cache.get("turn") { error("offline") } }.exceptionOrNull()
            assertEquals("offline", failure?.message)
            assertEquals(listOf("重试"), cache.get("turn") { listOf("重试") })
        }
    }
}

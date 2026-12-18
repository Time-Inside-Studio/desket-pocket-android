package com.time_inside.desket_pocket

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

internal class SuggestionCache<Key>(private val scope: CoroutineScope) {
    private val requests = LinkedHashMap<Key, Deferred<List<String>>>(32, 0.75f, true)

    suspend fun get(key: Key, generate: suspend () -> List<String>): List<String> {
        val request = synchronized(requests) {
            requests[key]?.takeUnless { it.isCancelled } ?: scope.async(start = CoroutineStart.LAZY) { generate() }.also {
                requests[key] = it
                if (requests.size > 32) requests.remove(requests.keys.first())
            }
        }
        return request.await()
    }
}

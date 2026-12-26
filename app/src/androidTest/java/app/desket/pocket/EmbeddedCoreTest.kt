package app.desket.pocket

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddedCoreTest {
    @Test
    fun packagedHostAwaitsPromisesAndPreservesUnicodeAcrossChunks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        CoreSandbox(context).use { sandbox ->
            EmbeddedIsolate().use { js ->
                val connection = ModelConnection(context, sandbox)
                val bridge = CoreBridge.prepare(context, js, connection, "model")
                assertEquals("[0,1,3,5]", js.evaluate("pocketGraphemeEnds('你🙂e\u0301')"))
                val text = "你好🙂".repeat(10_000)
                val request = json("protocol" to "chat", "body" to json("text" to text))
                assertEquals(text, bridge.wire("encode", request).getString("text"))
            }
        }
    }
}

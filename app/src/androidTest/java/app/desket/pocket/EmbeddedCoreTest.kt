package app.desket.pocket

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedCoreTest {
    @Test
    fun dailyContextRequiresLocalConsentAndSeparateCareConsent() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = PocketReality(context)
        val role = "test.reality"
        try {
            assertNull(source.snapshot(role, "daily", false, false))
            source.update(role, RealityOption.TIME, true)
            source.update(role, RealityOption.IMPORTANT, true)
            val chat = checkNotNull(PocketReality(context).snapshot(role, "daily", false, false))
            assertEquals("daily", chat.getString("sessionId"))
            assertTrue(chat.getBoolean("important"))
            assertTrue(chat.getString("timezone").isNotBlank())
            assertTrue(chat.getLong("generatedAt") > 0L)
            assertNull(source.snapshot(role, "daily", false, true))
            assertNull(source.snapshot("test.other", "daily", false, false))
            source.update(role, RealityOption.CARE, true)
            assertNull(source.snapshot(role, "", false, true))
            assertTrue(checkNotNull(source.snapshot(role, "daily", false, true)).getBoolean("care"))
            source.update(role, RealityOption.TIME, false)
            assertNull(source.snapshot(role, "daily", false, true))
        } finally {
            for (option in RealityOption.entries) source.update(role, option, false)
        }
    }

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

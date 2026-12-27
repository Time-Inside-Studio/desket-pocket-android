package app.desket.pocket

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelGuidanceTest {
    @Test fun samplingPreservesZeroAndOmittedValuesAndValidatesRanges() {
        val clean = validateSamplingDraft(JSONObject("""{"temperature":"0","top_k":"42","top_p":"","presence_penalty":"-1"}"""))
        assertEquals(0.0, clean.getDouble("temperature"), 0.0)
        assertEquals(42, clean.getInt("top_k"))
        assertEquals(-1.0, clean.getDouble("presence_penalty"), 0.0)
        assertFalse(clean.has("top_p"))
        assertEquals(0, validateSamplingDraft(JSONObject()).length())
        for (invalid in listOf("""{"top_k":"1.5"}""", """{"temperature":"NaN"}""", """{"top_p":"2"}""")) {
            assertThrows(IllegalArgumentException::class.java) { validateSamplingDraft(JSONObject(invalid)) }
        }
    }
    @Test fun oneModelCanEnableOrDisableTheTwoFeaturesWithoutChangingCompletion() {
        val previous = JSONObject("""{"complete":{"enabled":true,"model":"existing"}}""")
        for (enabled in listOf(true, false)) {
            val next = guidedAssistSettings(previous, enabled, "")
            for (kind in listOf("title", "suggest")) {
                assertEquals(enabled, next.getJSONObject(kind).getBoolean("enabled"))
                assertEquals("", next.getJSONObject(kind).getString("model"))
            }
            assertTrue(next.getJSONObject("complete").getBoolean("enabled"))
            assertEquals("existing", next.getJSONObject("complete").getString("model"))
        }
        assertFalse(previous.has("title"))
    }

    @Test fun secondModelIsAppliedToBothFeaturesAndInvalidNamesAreRejected() {
        val next = guidedAssistSettings(JSONObject(), true, "  small-model  ")
        assertEquals("small-model", next.getJSONObject("title").getString("model"))
        assertEquals("small-model", next.getJSONObject("suggest").getString("model"))
        assertThrows(IllegalArgumentException::class.java) { guidedAssistSettings(JSONObject(), true, "bad\nmodel") }
    }
}

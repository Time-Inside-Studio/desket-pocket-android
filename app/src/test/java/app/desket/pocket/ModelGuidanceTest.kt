package app.desket.pocket

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelGuidanceTest {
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

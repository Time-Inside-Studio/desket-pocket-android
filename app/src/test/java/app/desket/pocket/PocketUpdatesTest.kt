package app.desket.pocket

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PocketUpdatesTest {
    private fun release(version: String) = JSONObject()
        .put("tag_name", "v$version")
        .put("prerelease", '-' in version)
        .put("assets", JSONArray().put(JSONObject()
            .put("state", "uploaded")
            .put("name", "Desket-Pocket-$version-universal.apk")
            .put("digest", "sha256:" + "a".repeat(64))))

    @Test fun selectsHighestCompatibleVersion() {
        val versions = JSONArray().put(release("0.1.10-dev")).put(release("0.1.9"))
            .put(release("0.2.0").put("draft", true))
        assertEquals("0.1.9", selectPocketRelease(versions, "0.1.8")?.version)
        assertEquals("0.1.10-dev", selectPocketRelease(versions, "0.1.8-dev")?.version)
        assertNull(selectPocketRelease(versions, "0.1.10-dev"))
    }

    @Test fun requiresDigestAndUniversalAsset() {
        val invalid = release("0.1.9")
        val asset = invalid.getJSONArray("assets").getJSONObject(0)
        asset.put("digest", "")
        assertNull(selectPocketRelease(JSONArray().put(invalid), "0.1.8"))
        asset.put("digest", "sha256:" + "a".repeat(64)).put("name", "other.apk")
        assertNull(selectPocketRelease(JSONArray().put(invalid), "0.1.8"))
    }
}

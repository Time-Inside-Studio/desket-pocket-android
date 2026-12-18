package com.time_inside.desket_pocket

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketVoiceTest {
    @Test fun voiceRhythmUsesTheDesktopEmotionTableAndSkipsPunctuation() {
        assertTrue(speechCues("……！", null).isEmpty())
        val segments = JSONArray().put(json("start" to 0, "end" to 4, "emotion" to "amused"))
            .put(json("start" to 4, "end" to 9, "emotion" to "tired"))
        val cues = speechCues("今天真好有点累了。", json("segments" to segments))
        assertEquals(VoiceCue(0, 1.07f, 1f), cues.first())
        assertEquals(VoiceCue(420, .92f, .75f), cues[1])
        assertTrue(cues.zipWithNext().all { (first, second) -> second.at - first.at >= 370 })
        assertTrue(speechCues("你好".repeat(1000), null).last().at < 5000)
    }
}

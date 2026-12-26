package app.desket.pocket

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresentationPlayerTest {
    @Test
    fun eventOnlyRendererWakesOnGenerationChangeWithSameSequence() {
        val player = PresentationPlayer()
        player.receive(scene(1), 0)
        val initial = player.revision
        player.receive(scene(1), 10)
        assertEquals(initial, player.revision)
        player.receive(scene(1).put("generation", "replacement"), 20)
        assertEquals(initial + 1, player.revision)
    }

    @Test
    fun staticIdleSleepsUntilVisualEventsAndStopsWhenInactive() {
        val player = PresentationPlayer()
        player.activity(true, 0)
        player.receive(scene(1), 0)
        fun wait(now: Long, deep: Boolean = true, touching: Boolean = false) = player.nextFrameDelay(
            checkNotNull(player.sample(now, deep)), MotionMode.Balanced, deep, touching)
        assertEquals(125L, wait(0, deep = false))
        assertEquals(null, wait(0))
        assertEquals(16L, wait(0, touching = true))
        assertEquals(1f, player.sample(1300, deep = true)!!.scaleY)
        val blinking = scene(2)
        blinking.getJSONObject("payload").apply {
            getJSONArray("pool").put(json("assetId" to "eyes", "x" to 0, "y" to 0, "opacity" to 1))
            put("blinkLayers", JSONArray("[1]"))
            put("gazeLayers", JSONArray("[[0,1],[1,0]]"))
        }
        player.receive(blinking, 0)
        assertEquals(4950L, wait(0))
        assertEquals(150L, wait(4950))
        assertEquals(1800L, wait(10200))
        assertEquals(600L, wait(12000))
        var elapsed = 0L
        var draws = 0
        while (elapsed < 3600000L) {
            elapsed += checkNotNull(wait(elapsed))
            draws++
        }
        assertTrue(draws in 1800..2050)
        player.activity(false, 12000)
        assertEquals(null, wait(20000, deep = false))
        player.activity(true, 20000)
        assertEquals(600L, wait(20000))
    }

    @Test
    fun deepIdleKeepsMotionAndFrameSequenceBoundaries() {
        val player = PresentationPlayer()
        player.activity(true, 0)
        player.receive(scene(1), 0)
        player.receive(plan(2, 1), 0)
        fun wait(now: Long) = player.nextFrameDelay(player.sample(now, true)!!, MotionMode.Balanced, true, false)
        assertEquals(41L, wait(50))
        assertEquals(10L, wait(190))
        assertEquals(null, wait(200))
        val step = plan(3, 1)
        step.getJSONObject("payload").getJSONArray("tracks").getJSONObject(0).apply {
            put("mode", "loop").put("durationMs", 500).put("interpolation", "step")
        }
        player.receive(step, 200)
        assertEquals(200L, wait(200))
        assertEquals(300L, wait(400))
        assertEquals(200L, wait(700))
        val frames = scene(4)
        frames.getJSONObject("payload").getJSONArray("pool").getJSONObject(0)
            .put("frames", JSONArray("[\"first\",\"second\"]")).put("fps", 24)
        player.receive(frames, 1000)
        assertEquals(42L, wait(1000))
        assertEquals(1L, wait(1041))
        assertEquals("second", player.sample(1042)!!.layers.first().assetAt(1042))
        assertEquals(41L, wait(1084))
    }

    @Test
    fun speechBounceAndSleepReplaceStaticDeadlines() {
        val player = PresentationPlayer()
        player.activity(true, 0)
        fun wait(now: Long) = player.nextFrameDelay(player.sample(now, true)!!, MotionMode.Saver, true, false)
        val speech = scene(1)
        speech.getJSONObject("payload").put("nativeAnimation", json("expression" to json("id" to "speech", "version" to 1,
            "speaking" to true, "segments" to JSONArray().put(json("end" to 12, "emotion" to "neutral")))))
        player.receive(speech, 0)
        assertEquals(83L, wait(100))
        assertEquals(null, wait(2600))
        val bounce = scene(2)
        bounce.getJSONObject("payload").put("nativeAnimation", json("speechAnimation" to "bounce"))
        player.receive(bounce, 3000)
        assertEquals(66L, wait(3000))
        assertEquals(null, wait(9000))
        val sleep = scene(3)
        sleep.getJSONObject("payload").put("nativeAnimation", json("sleeping" to true)).put("blinkLayers", JSONArray("[0]"))
        player.receive(sleep, 9000)
        assertEquals(null, wait(9000))
    }

    @Test
    fun automaticModePreservesSelectionAndPrioritizesPowerSaving() {
        val settings = MotionSettings()
        val charging = PowerState(unlocked = true, charging = true, saving = false)
        assertEquals(MotionMode.Balanced, settings.effective(charging))
        assertEquals(MotionMode.Smooth, settings.copy(boostCharging = true).effective(charging))
        assertEquals(MotionMode.Saver, settings.copy(boostCharging = true).effective(charging.copy(saving = true)))
        assertEquals(MotionMode.Balanced, settings.copy(followSaver = false).effective(charging.copy(saving = true)))
    }

    @Test
    fun planSamplesLocallyAndFreezesWhileInactive() {
        val player = PresentationPlayer()
        player.activity(true, 0)
        assertTrue(player.receive(scene(1), 0))
        assertTrue(player.receive(plan(2, 1), 0))
        assertEquals(4f, player.sample(100)!!.y, 0.001f)
        assertTrue(player.sample(100)!!.mirror)

        player.activity(false, 100)
        assertEquals(4f, player.sample(700)!!.y, 0.001f)
        player.activity(true, 700)
        assertEquals(6f, player.sample(750)!!.y, 0.001f)
        assertEquals(8f, player.sample(900)!!.y, 0.001f)
    }

    @Test
    fun resumePlanKeepsTextureRequirementsUntilTheSceneIsRestored() {
        val player = PresentationPlayer()
        val initial = scene(1)
        initial.getJSONObject("payload").put("assets", JSONArray(listOf("body", "blink")))
        assertTrue(player.receive(initial, 0))
        player.activity(false, 5)
        player.activity(true, 100)
        assertTrue(player.receive(plan(2, 1), 100))
        assertEquals(2, player.missingTextures(emptySet()))
        assertEquals(1, player.missingTextures(setOf("body")))
        assertEquals(0, player.missingTextures(setOf("body", "blink")))
        assertTrue(player.receive(scene(3, "resync"), 120))
        assertEquals(0, player.missingTextures(setOf("body")))
    }

    @Test
    fun resyncSupersedesMissingSequenceAndRejectsOldPlans() {
        val player = PresentationPlayer()
        assertTrue(player.receive(scene(1), 0))
        assertFalse(player.receive(plan(3, 1), 0))
        assertFalse(player.receive(plan(2, 10), 0))
        assertTrue(player.receive(scene(4, "resync"), 0))
        assertTrue(player.receive(plan(3, 1), 0))
        assertFalse(player.sample(0)!!.mirror)
        assertTrue(player.receive(plan(5, 4), 0))
        assertTrue(player.sample(0)!!.mirror)
    }

    @Test
    fun breathingUsesDesktopPeriodAndKeepsPhaseWhenSleeping() {
        val player = PresentationPlayer()
        player.activity(true, 0)
        assertTrue(player.receive(scene(1), 0))
        val before = player.sample(1300)!!.scaleY
        assertEquals(1 + kotlin.math.sin(1.0) * .0025, before.toDouble(), .000001)
        val asleep = scene(2)
        asleep.getJSONObject("payload").put("nativeAnimation", json("sleeping" to true))
        assertTrue(player.receive(asleep, 1300))
        assertEquals(before, player.sample(1300)!!.scaleY, .000001f)
        assertEquals(1 + kotlin.math.sin(2.0) * .0025, player.sample(2200)!!.scaleY.toDouble(), .000001)
    }

    @Test
    fun originalArtworkLimitPreservesBunjiTouchCoordinatesAndSmallScreenFit() {
        val player = PresentationPlayer()
        assertTrue(player.receive(scene(1), 0))
        val sample = player.sample(0)!!
        val body = sample.layers.single().copy(width = 502f / 7.6f, height = 100f)
        val frame = sample.copy(scene = sample.scene.copy(width = 66, height = 100), layers = listOf(body))
        val stage = SpritePlacement()
        stage.place(frame, 1080, 1920)
        assertTrue(stage.scaleX > 15f)
        stage.place(frame, 1080, 1920, 7.6f)
        assertEquals(502f, stage.scaleX * body.width, .001f)
        assertEquals(760f, stage.scaleY * body.height, .001f)
        val hit = checkNotNull(stage.hit(stage.left + 33 * stage.scaleX, stage.top + 190f) { _, _, _ -> 255 })
        assertEquals(.5f, hit.first, .001f)
        assertEquals(.25f, hit.second, .001f)
        stage.place(frame, 320, 480, 7.6f)
        assertTrue(stage.scaleX * body.width <= 320 && stage.scaleY * body.height <= 480)
    }

    @Test
    fun mirroredHitUsesDrawnPixelsAndDesktopOpacityThreshold() {
        val player = PresentationPlayer()
        assertTrue(player.receive(scene(1), 0))
        val frame = player.sample(0)!!.copy(mirror = true, scaleX = .85f, scaleY = .95f, y = -2f)
        for ((width, height) in listOf(1080 to 1920, 184 to 220)) {
            val placement = SpritePlacement().apply { place(frame, width, height) }
            val screenX = placement.left + 25 * placement.scaleX
            val screenY = placement.top + 12 * placement.scaleY
            assertEquals(null, placement.hit(screenX, screenY) { _, _, _ -> 20 })
            val hit = checkNotNull(placement.hit(screenX, screenY) { id, horizontal, vertical ->
                assertEquals("body", id)
                assertEquals(.25f, horizontal, .0001f)
                assertEquals(.1f, vertical, .0001f)
                21
            })
            assertEquals(.25f, hit.first, .0001f)
            assertEquals(.1f, hit.second, .0001f)
        }
    }

    @Test
    fun rotatedFrameUsesTheVisibleAnimationAssetForHitTesting() {
        val player = PresentationPlayer()
        assertTrue(player.receive(scene(1), 0))
        val frame = player.sample(0)!!
        val layer = frame.layers.single().copy(rotation = 90f, scale = .5f, frames = listOf("first", "second"), fps = 10)
        val placement = SpritePlacement().apply { place(frame.copy(elapsed = 100L, layers = listOf(layer)), 200, 240) }
        val hit = placement.hit(placement.left + 65 * placement.scaleX, placement.top + 60 * placement.scaleY) { id, horizontal, vertical ->
            assertEquals("second", id)
            assertEquals(.5f, horizontal, .0001f)
            assertEquals(.25f, vertical, .0001f)
            255
        }
        assertTrue(hit != null)
    }

    private fun scene(seq: Int, kind: String = "describe"): JSONObject {
        val frame = JSONObject("""{
            "version":1,"width":100,"height":120,"mirror":false,"tracks":[],"layers":[0],
            "pool":[{"assetId":"body","x":0,"y":0,"width":100,"height":120,"opacity":1}]
        }""")
        return event(seq, kind, if (kind == "resync") json("frame" to frame, "active" to true) else frame)
    }

    private fun plan(seq: Int, base: Int) = event(seq, "plan", JSONObject("""{
        "version":1,"baseSeq":$base,"mirror":true,"tracks":[{
            "id":"nod","revision":1,"property":"y","priority":"action","mode":"hold",
            "interpolation":"linear","durationMs":200,"elapsedMs":0,
            "keyframes":[{"timeMs":0,"value":0},{"timeMs":200,"value":8}]
        }]
    }"""))

    private fun event(seq: Int, kind: String, payload: JSONObject) = json(
        "protocolVersion" to 1, "generation" to "plan-v1", "seq" to seq, "kind" to kind, "payload" to payload,
    )
}

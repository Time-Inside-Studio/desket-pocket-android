package app.desket.pocket

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

internal data class Layer(
    val asset: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val opacity: Float,
    val scale: Float,
    val rotation: Float,
    val frames: List<String?>,
    val fps: Int,
)

internal data class ExpressionLayers(val resting: List<Layer>, val blink: List<Layer>, val speaking: List<Layer>,
    val speakingBlink: List<Layer>, val mouth: List<List<Layer>>, val blinkMouth: List<List<Layer>>)
internal data class Scene(val width: Int, val height: Int, val layers: List<Layer>, val blink: List<Layer>,
    val expressions: Map<String, ExpressionLayers>, val gaze: List<List<Layer>>)

internal data class MotionFrame(
    val scene: Scene,
    val mirror: Boolean,
    val x: Float,
    val y: Float,
    val scaleX: Float,
    val scaleY: Float,
    val elapsed: Long,
    val sleeping: Boolean,
    val layers: List<Layer>,
)

private val priorities = listOf("base", "expression", "action", "presentation")
private val properties = setOf("x", "y", "scale", "breath", "squashX", "squashY")
private data class Keyframe(val at: Double, val value: Float)

private data class Track(
    val id: String,
    val revision: Long,
    val property: String,
    val priority: Int,
    val mode: String,
    val linear: Boolean,
    val duration: Double,
    val elapsed: Double,
    val keys: List<Keyframe>,
) {
    fun nextChange(time: Double, interval: Long): Long {
        if (mode != "loop" && time >= duration) return Long.MAX_VALUE
        if (mode == "loop" && keys.first().at == 0.0 && keys.all { it.value == keys.first().value }) return Long.MAX_VALUE
        val offset = if (mode == "loop") time % duration else time
        val next = keys.indexOfFirst { it.at > offset }
        if (next < 0 && mode == "hold") return Long.MAX_VALUE
        val boundary = if (next < 0) duration else keys[next].at
        val wait = ceil(boundary - offset).toLong().coerceAtLeast(1)
        return if (linear && next > 0 && keys[next - 1].value != keys[next].value) minOf(interval, wait) else wait
    }

    fun sample(time: Double): Float? {
        if (time < keys.first().at || mode == "once" && time >= duration) return null
        val offset = if (mode == "loop") time % duration else time.coerceAtMost(duration)
        if (offset < keys.first().at) return null
        val next = keys.indexOfFirst { it.at > offset }
        if (next < 0) return keys.last().value
        val previous = keys[next - 1]
        val following = keys[next]
        if (!linear) return previous.value
        val fraction = ((offset - previous.at) / (following.at - previous.at)).toFloat()
        return previous.value + (following.value - previous.value) * fraction
    }
}

private data class RunningTrack(val track: Track, val startedAt: Double)
private data class Cue(val end: Int, val emotion: String)
internal fun speechDuration(length: Int) = (length * 105L).coerceIn(650L, 5000L)
private data class Speech(val id: String, val version: Long, val start: Long, val offset: Int, val cues: List<Cue>,
    val enter: String, val settle: String, val speaking: Boolean) {
    val length = cues.lastOrNull()?.end ?: 0
    val duration = speechDuration(length)
    val hold = (length * 120L).coerceIn(2600L, 6500L)
}
private val mouthCycle = listOf(0, 1, 0, 2, 0, 0, 1, 0)

internal class PresentationPlayer {
    var pose = ""
        private set
    private var generation = ""
    private var sequence = 0L
    var revision by mutableLongStateOf(0L)
        private set
    private var base = 0L
    private var scene by mutableStateOf<Scene?>(null)
    private var requiredAssets = emptySet<String>()
    private var mirror by mutableStateOf(false)
    private var tracks by mutableStateOf(emptyList<RunningTrack>())
    private var frozenTime = 0L
    private var resumedAt = 0L
    private var active by mutableStateOf(false)
    private var sleeping by mutableStateOf(false)
    private var speech by mutableStateOf<Speech?>(null)
    private var phase = 0.0
    private var phaseStart = 0L
    private var bounceStart: Long? = null
    private var idleSince = 0L

    fun missingTextures(loaded: Set<String>): Int = requiredAssets.count { it !in loaded }

    private fun phaseAt(at: Long) = phase + (at - phaseStart).coerceAtLeast(0) / if (sleeping) 900.0 else 1300.0

    private fun time(now: Long) = frozenTime + if (active) (now - resumedAt).coerceAtLeast(0L) else 0L

    fun activity(running: Boolean, now: Long) {
        if (active == running) return
        frozenTime = time(now)
        resumedAt = now
        active = running
    }

    fun receive(message: JSONObject, now: Long): Boolean {
        if (message.getInt("protocolVersion") != 1) return false
        val source = message.getString("generation")
        val next = message.getLong("seq")
        val kind = message.getString("kind")
        if (source == generation && next <= sequence) return true
        val reset = kind == "describe" || kind == "resync"
        if (!reset && (generation != source || next != sequence + 1)) return false
        val payload = message.getJSONObject("payload")
        when (kind) {
            "describe", "state", "resync" -> {
                val frame = if (kind == "resync") payload.getJSONObject("frame") else payload
                val decoded = decodeScene(frame)
                pose = frame.optString("pose")
                val motion = decodeTracks(frame.getJSONArray("tracks"))
                scene = decoded
                requiredAssets = frame.optJSONArray("assets")?.strings()?.toSet()
                    ?: decoded.layers.mapTo(mutableSetOf()) { it.asset }
                mirror = frame.getBoolean("mirror")
                if (source != generation) speech = null
                animation(frame.optJSONObject("nativeAnimation"), false, now)
                base = next
                if (source != generation) tracks = emptyList()
                install(motion, now)
                if (kind == "resync") activity(payload.getBoolean("active"), now)
            }
            "plan" -> {
                if (base != payload.getLong("baseSeq") || payload.getInt("version") != 1) return false
                val motion = decodeTracks(payload.getJSONArray("tracks"))
                mirror = payload.getBoolean("mirror")
                animation(payload.optJSONObject("animation"), payload.optBoolean("baseSegments"), now)
                install(motion, now)
            }
            "activity" -> activity(payload.getBoolean("active"), now)
            else -> return false
        }
        generation = source
        sequence = next
        revision++
        return true
    }

    private fun animation(animation: JSONObject?, reuse: Boolean, now: Long) {
        val at = time(now)
        val asleep = animation?.optBoolean("sleeping") == true
        if (sleeping != asleep) {
            phase = phaseAt(at)
            phaseStart = at
            sleeping = asleep
            idleSince = at
        }
        bounceStart = if (animation?.optString("speechAnimation") == "bounce") at else null
        val track = animation?.optJSONObject("expression")
        if (track == null || track.optBoolean("ended")) {
            if (speech != null) idleSince = at
            speech = null
            return
        }
        val id = track.getString("id")
        val version = track.getLong("version")
        val old = speech?.takeIf { it.id == id && it.version == version }
        val cues = if (reuse) old?.cues.orEmpty() else track.rows("segments").map { Cue(it.getInt("end"), it.getString("emotion")) }
        val next = Speech(id, version, at - track.optLong("elapsed"), track.optInt("offset"), cues,
            track.optString("enter", "neutral"), track.optString("settle", "neutral"), track.optBoolean("speaking") && !track.optBoolean("silent"))
        speech = next
        idleSince = next.start + next.hold
    }

    private fun install(next: List<Track>, now: Long) {
        val previous = tracks.associateBy { it.track.id }
        tracks = next.map { track ->
            previous[track.id]?.takeIf { it.track == track } ?: RunningTrack(track, time(now) - track.elapsed)
        }.sortedBy { it.track.priority }
    }

    fun nextFrameDelay(frame: MotionFrame, mode: MotionMode, deep: Boolean, touching: Boolean): Long? {
        if (!active) return null
        val time = frame.elapsed
        val interval = 1000L / mode.actionFps
        var wait = when {
            touching -> 1000L / mode.gestureFps
            deep -> Long.MAX_VALUE
            else -> 1000L / mode.breathingFps
        }
        val bounce = bounceStart
        if (bounce != null && time - bounce in 0L until 6000L) wait = minOf(wait, interval, bounce + 6000 - time)
        for ((track, startedAt) in tracks) wait = minOf(wait, track.nextChange(time - startedAt, interval))
        for (layer in frame.layers) {
            if (layer.frames.size < 2 || layer.opacity <= 0) continue
            val remaining = 1000 - time * layer.fps % 1000
            wait = minOf(wait, (remaining + layer.fps - 1) / layer.fps)
        }
        if (!sleeping) {
            val line = speech
            val talking = line != null && time < line.start + line.hold
            if (talking) wait = minOf(wait, 1000L / mode.speechFps)
            if (frame.scene.blink.isNotEmpty() || talking) {
                val blink = time % 5100
                wait = minOf(wait, if (blink < 4950) 4950 - blink else 5100 - blink)
            }
            if (frame.scene.gaze.size == 2) {
                val idle = time - idleSince
                val gaze = idle % 12000
                wait = minOf(wait, when {
                    idle < 12000 -> 12000 - idle
                    gaze < 600 -> 600 - gaze
                    else -> 12000 - gaze
                })
            }
        }
        return wait.takeUnless { it == Long.MAX_VALUE }
    }

    fun sample(now: Long, deep: Boolean = false): MotionFrame? {
        val baseScene = scene ?: return null
        var x = 0f
        var y = 0f
        var scale = 1f
        val time = time(now)
        var breath = if (deep) 1f else 1f + sin(phaseAt(time)).toFloat() * .0025f
        var squashX = 1f
        var squashY = 1f
        if (bounceStart?.let { time - it in 0L until 6000L } == true) y = -5f * abs(sin(time / 150.0)).toFloat()
        for ((track, startedAt) in tracks) {
            val value = track.sample(time - startedAt) ?: continue
            when (track.property) {
                "x" -> x = value
                "y" -> y = value
                "scale" -> scale = value
                "breath" -> breath = value
                "squashX" -> squashX = 1f - value.coerceIn(0f, .9f)
                "squashY" -> squashY = 1f - value.coerceIn(0f, .9f)
            }
        }
        val blink = !sleeping && time % 5100 >= 4950
        val line = speech
        val elapsed = if (line == null) 0 else (time - line.start).coerceAtLeast(0)
        val emotion = if (line == null || sleeping || elapsed >= line.hold) null else if (elapsed < 500) line.enter else {
            val offset = line.offset + elapsed * line.length / line.duration
            line.cues.firstOrNull { it.end > offset }?.emotion ?: line.settle
        }
        val expression = emotion?.let { baseScene.expressions[it] ?: baseScene.expressions["neutral"] }
        val idle = time - idleSince
        val layers = if (expression != null) {
            val mouth = mouthCycle[((elapsed - 130).coerceAtLeast(0) / 115 % mouthCycle.size).toInt()]
            if (line == null || !line.speaking || elapsed !in 130L until line.duration) (if (blink) expression.blink else expression.resting)
            else if (mouth == 0) (if (blink) expression.speakingBlink else expression.speaking)
            else (if (blink) expression.blinkMouth else expression.mouth).getOrNull(mouth - 1) ?: expression.resting
        } else if (blink && baseScene.blink.isNotEmpty()) baseScene.blink
        else if (!sleeping && idle >= 12000 && idle % 12000 < 600 && baseScene.gaze.size == 2) baseScene.gaze[((idle / 12000 - 1) % 2).toInt()]
        else baseScene.layers
        return MotionFrame(baseScene, mirror, x, y, scale * squashX, scale * breath * squashY, time, sleeping, layers)
    }
}

internal fun decodeScene(frame: JSONObject): Scene {
    check(frame.getInt("version") == 1) { "当前 Player 需要 Presentation IR v1" }
    val width = frame.getInt("width")
    val height = frame.getInt("height")
    check(width in 1..4096 && height in 1..4096)
    val pool = frame.getJSONArray("pool")
    fun group(ordered: JSONArray) = List(ordered.length()) { index ->
        val layer = pool.getJSONObject(ordered.getInt(index))
        val frames = layer.optJSONArray("frames")
        Layer(layer.getString("assetId"), layer.getDouble("x").toFloat(), layer.getDouble("y").toFloat(),
            layer.optDouble("width", width.toDouble()).toFloat(), layer.optDouble("height", height.toDouble()).toFloat(),
            layer.getDouble("opacity").toFloat(), layer.optDouble("scale", 1.0).toFloat(), layer.optDouble("rotation", 0.0).toFloat(),
            if (frames == null) emptyList() else List(frames.length()) { if (frames.isNull(it)) null else frames.getString(it) },
            layer.optInt("fps", 8).coerceIn(1, 24))
    }
    fun groups(arrays: JSONArray) = List(arrays.length()) { group(arrays.getJSONArray(it)) }
    val expressions = frame.optJSONObject("expressions")?.let { variants ->
        variants.keys().asSequence().associateWith { id ->
            val option = variants.getJSONObject(id)
            ExpressionLayers(group(option.getJSONArray("layers")), group(option.getJSONArray("blinkLayers")),
                group(option.getJSONArray("speakingLayers")), group(option.getJSONArray("speakingBlinkLayers")),
                groups(option.getJSONArray("mouthLayers")), groups(option.getJSONArray("blinkMouthLayers")))
        }
    }.orEmpty()
    return Scene(width, height, group(frame.getJSONArray("layers")), frame.optJSONArray("blinkLayers")?.let(::group).orEmpty(),
        expressions, frame.optJSONArray("gazeLayers")?.let(::groups).orEmpty())
}

private fun decodeTracks(array: JSONArray): List<Track> = List(array.length()) { index ->
    val item = array.getJSONObject(index)
    val property = item.getString("property")
    val priority = priorities.indexOf(item.getString("priority"))
    val mode = item.getString("mode")
    val duration = item.getDouble("durationMs")
    val keyframes = item.getJSONArray("keyframes")
    val keys = List(keyframes.length()) { keyIndex ->
        val key = keyframes.getJSONObject(keyIndex)
        Keyframe(key.getDouble("timeMs"), key.getDouble("value").toFloat())
    }
    require(property in properties && priority >= 0 && mode in setOf("loop", "once", "hold") && duration > 0)
    require(keys.isNotEmpty() && keys.first().at >= 0 && keys.last().at <= duration &&
        keys.zipWithNext().all { (previous, next) -> next.at > previous.at })
    Track(item.getString("id"), item.getLong("revision"), property, priority, mode,
        item.getString("interpolation") == "linear", duration, item.getDouble("elapsedMs"), keys)
}

package com.time_inside.desket_pocket

import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class VoiceCue(val at: Long, val rate: Float, val gain: Float)

internal fun speechCues(text: String, expression: JSONObject?): List<VoiceCue> = buildList {
    val segments = expression?.rows("segments").orEmpty()
    val duration = speechDuration(text.length)
    var next = 0L
    text.forEachIndexed { index, character ->
        val at = index.toLong() * duration / text.length
        if (at < next || !character.isLetterOrDigit()) return@forEachIndexed
        val emotion = segments.firstOrNull { index >= it.optInt("start") && index < it.optInt("end") }
            ?.optString("emotion") ?: expression?.optString("enter")
        val (rate, gain) = when (emotion) {
            "amused" -> 1.07f to 1f
            "comic" -> 1.1f to .9f
            "surprised" -> 1.13f to 1f
            "puzzled" -> 1.02f to .9f
            "shy", "flushed" -> .96f to .8f
            "concern" -> .96f to .85f
            "tired" -> .92f to .75f
            "displeased" -> .94f to .9f
            "angry" -> .96f to 1f
            "crying" -> .94f to .75f
            "comicCry" -> 1.03f to .8f
            else -> 1f to 1f
        }
        add(VoiceCue(at, rate, gain))
        next = at + maxOf(370L, (332 / rate).toLong() + 35)
    }
}

internal class PocketVoice(private val scope: CoroutineScope) {
    private var pool: SoundPool? = null
    private var sample = 0
    private var stream = 0
    private var playback: Job? = null
    private var source: File? = null

    fun prepare(file: File?) {
        if (file == source) return
        release()
        if (file == null || !file.isFile) return
        source = file
        runCatching {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val audio = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attributes).build()
            pool = audio
            audio.setOnLoadCompleteListener { current, id, status ->
                if (pool === current && status == 0) sample = id
            }
            audio.load(file.path, 1)
        }.onFailure { release() }
    }

    fun play(text: String, expression: JSONObject?, volume: Int) {
        stop()
        val audio = pool ?: return
        if (volume <= 0 || expression?.optBoolean("silent") == true) return
        playback = scope.launch {
            var previous = 0L
            for (cue in speechCues(text, expression)) {
                delay(cue.at - previous)
                previous = cue.at
                if (sample == 0) continue
                val gain = cue.gain * volume / 100f
                stream = audio.play(sample, gain, gain, 1, 0, cue.rate)
            }
        }
    }

    fun stop() {
        playback?.cancel()
        playback = null
        if (stream != 0) pool?.stop(stream)
        stream = 0
    }

    fun release() {
        stop()
        val previous = pool
        pool = null
        sample = 0
        source = null
        previous?.release()
    }
}

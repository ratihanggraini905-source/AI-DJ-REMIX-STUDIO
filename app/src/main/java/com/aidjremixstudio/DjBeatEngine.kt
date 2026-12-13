package com.aidjremixstudio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** Procedural drum generator; no bundled recordings or network assets are used. */
object DjBeatEngine {
    fun sample(frame: Long, sampleRate: Int, bpm: Float, style: String): Float {
        if (frame < 0L || sampleRate <= 0) return 0f
        val safeBpm = bpm.coerceIn(70f, 180f).toDouble()
        val beatPosition = frame.toDouble() * safeBpm / (60.0 * sampleRate)
        val beatIndex = floor(beatPosition).toInt()
        val withinBeat = beatPosition - floor(beatPosition)
        val step = beatIndex % 4
        val mode = style.lowercase()
        val kickOn = when (mode) {
            "breakbeat" -> step == 0 || step == 2
            "house" -> step == 0 || step == 2
            else -> true
        }
        var out = 0.0
        if (kickOn && withinBeat < 0.22) {
            val t = withinBeat * 60.0 / safeBpm
            out += sin(2.0 * PI * (48.0 + 95.0 * exp(-t * 28.0)) * t) * exp(-t * 18.0) * 0.78
        }
        if ((step == 1 || step == 3) && withinBeat < 0.16) {
            val t = withinBeat * 60.0 / safeBpm
            val noise = noiseAt(frame)
            out += (noise * 0.72 + sin(2.0 * PI * 185.0 * t) * 0.28) * exp(-t * 25.0) * 0.34
        }
        val halfBeat = beatPosition * 2.0
        val halfFraction = halfBeat - floor(halfBeat)
        val hatT = halfFraction * 30.0 / safeBpm
        val hatAllowed = when (mode) {
            "house" -> floor(halfBeat).toInt() % 2 == 1
            "funkot" -> true
            "breakbeat" -> floor(halfBeat).toInt() % 2 == 1
            else -> true
        }
        if (hatAllowed && hatT < 0.035) {
            val accent = if (mode == "funkot" && floor(halfBeat).toInt() % 2 == 0) 1.25 else 1.0
            out += noiseAt(frame + 17L) * exp(-hatT * 95.0) * 0.13 * accent
        }
        return out.coerceIn(-1.0, 1.0).toFloat()
    }

    private fun noiseAt(frame: Long): Double {
        var x = frame + 0x9E3779B97F4A7C15UL.toLong()
        x = (x xor (x ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
        x = (x xor (x ushr 27)) * 0x94D049BB133111EBUL.toLong()
        x = x xor (x ushr 31)
        return ((x ushr 40).toInt() / 8388608.0) - 1.0
    }
}

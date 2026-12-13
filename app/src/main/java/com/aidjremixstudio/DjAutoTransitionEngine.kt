package com.aidjremixstudio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Offline, beat-aligned transition shaping for a single remixed track.
 * Smoothly fades the intro/outro and adds a subtle dip around arrangement
 * section changes. This is not a two-track crossfade.
 */
object DjAutoTransitionEngine {
    fun gainAt(frame: Long, totalFrames: Long, sampleRate: Int, bpm: Float, genre: String): Float {
        if (totalFrames <= 0L || sampleRate <= 0) return 1f
        val safeBpm = bpm.coerceIn(70f, 180f)
        val beatFrames = (sampleRate * 60.0 / safeBpm).toLong().coerceAtLeast(1L)
        val fadeFrames = (beatFrames * 8L).coerceAtMost(totalFrames / 2L).coerceAtLeast(1L)
        val position = frame.coerceIn(0L, totalFrames).toDouble()
        val total = totalFrames.toDouble()
        fun smooth(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return x * x * (3.0 - 2.0 * x)
        }
        val fadeIn = smooth(position / fadeFrames)
        val fadeOut = smooth((total - position) / fadeFrames)
        var gain = min(fadeIn, fadeOut)
        val boundaries = DjArrangementTimeline.forGenre(genre).drop(1).map { it.start }
        val window = (beatFrames * 4L).toDouble().coerceAtLeast(1.0)
        val dipDepth = if (genre in listOf("Funkot", "Breakbeat", "EDM", "Techno", "Trance", "Dangdut Koplo")) 0.10 else 0.07
        for (boundary in boundaries) {
            val center = total * (boundary / 100.0)
            val distance = kotlin.math.abs(position - center)
            if (distance < window) {
                val pulse = 0.5 + 0.5 * cos(PI * (1.0 - distance / window))
                gain *= (1.0 - dipDepth * pulse)
            }
        }
        return gain.toFloat().coerceIn(0f, 1f)
    }
}

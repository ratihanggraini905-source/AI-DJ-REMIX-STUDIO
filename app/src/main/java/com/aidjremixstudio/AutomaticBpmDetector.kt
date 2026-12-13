package com.aidjremixstudio

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Lightweight offline tempo estimator for stereo PCM16 44.1 kHz drum stems.
 * Uses short-time energy novelty and autocorrelation; returns an estimate, not a guaranteed beat grid.
 */
object AutomaticBpmDetector {
    data class Result(val bpm: Float, val confidence: Float)

    fun detect(pcmFile: File, sampleRate: Int = 44100): Result {
        require(pcmFile.exists() && pcmFile.length() >= sampleRate * 4L) {
            "Audio terlalu pendek atau stem drum belum tersedia."
        }
        require(sampleRate > 0)
        val framesPerHop = sampleRate / 100 // 10 ms envelope
        val maxFrames = minOf(pcmFile.length() / 4L, sampleRate * 180L)
        val hopCount = (maxFrames / framesPerHop).toInt()
        require(hopCount >= 800) { "Diperlukan minimal sekitar 8 detik audio." }
        val energy = FloatArray(hopCount)
        RandomAccessFile(pcmFile, "r").use { input ->
            val bytesPerHop = framesPerHop * 4
            val bytes = ByteArray(bytesPerHop)
            for (i in 0 until hopCount) {
                val count = minOf(bytesPerHop.toLong(), input.length() - input.filePointer).toInt()
                if (count <= 0) break
                input.readFully(bytes, 0, count)
                var sum = 0.0
                var samples = 0
                var p = 0
                while (p + 3 < count) {
                    val left = ((bytes[p + 1].toInt() shl 8) or (bytes[p].toInt() and 0xff)).toShort().toInt()
                    val right = ((bytes[p + 3].toInt() shl 8) or (bytes[p + 2].toInt() and 0xff)).toShort().toInt()
                    val mono = (left + right) * 0.5
                    sum += mono * mono
                    samples++
                    p += 4
                }
                energy[i] = if (samples > 0) sqrt(sum / samples).toFloat() else 0f
            }
        }
        // Positive spectral-flux-like energy changes emphasize drum attacks over sustained notes.
        val novelty = FloatArray(hopCount)
        var mean = 0.0
        for (i in 1 until hopCount) {
            val value = max(0f, energy[i] - energy[i - 1])
            novelty[i] = value
            mean += value
        }
        mean /= hopCount
        var variance = 0.0
        for (v in novelty) {
            val d = v - mean.toFloat()
            variance += d * d
        }
        val std = sqrt(variance / hopCount).toFloat().coerceAtLeast(1e-6f)
        for (i in novelty.indices) novelty[i] = ((novelty[i] - mean.toFloat()) / std).coerceIn(-3f, 8f)

        val minLag = (6000f / 200f).toInt()
        val maxLag = (6000f / 60f).toInt()
        val scores = FloatArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            var sum = 0.0
            var count = 0
            var i = lag
            while (i < hopCount) {
                sum += novelty[i].toDouble() * novelty[i - lag]
                count++
                i++
            }
            val base = if (count > 0) (sum / count).toFloat() else 0f
            val halfLag = lag / 2
            val doubleLag = lag * 2
            val half = if (halfLag >= minLag) scores.getOrNull(halfLag) ?: 0f else 0f
            // Favor a tempo whose subdivisions also show periodic energy, without over-weighting it.
            scores[lag] = base + half * 0.12f
            if (doubleLag <= maxLag) scores[lag] += 0f
        }
        var bestLag = minLag
        for (lag in minLag..maxLag) if (scores[lag] > scores[bestLag]) bestLag = lag
        // A common ambiguity is half/double tempo; select a musically plausible octave when nearly tied.
        val candidates = listOf(bestLag, bestLag / 2, bestLag * 2).filter { it in minLag..maxLag }
        val chosen = candidates.maxByOrNull { lag ->
            scores[lag] + if (6000f / lag in 85f..160f) 0.015f else 0f
        } ?: bestLag
        val maxScore = scores.maxOrNull() ?: 0f
        val confidence = if (maxScore > 0f) (scores[chosen] / maxScore).coerceIn(0f, 1f) else 0f
        return Result((6000f / chosen).coerceIn(60f, 200f), confidence)
    }
}

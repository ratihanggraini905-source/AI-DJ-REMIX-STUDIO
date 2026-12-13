package com.aidjremixstudio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln

class DjFilterEngine {
    private var lowPassState = 0f
    fun process(input: Float, frame: Long, totalFrames: Long, sampleRate: Int, bpm: Float, mode: String, depth: Float): Float {
        if (mode == "Off" || depth <= 0f || sampleRate <= 0) return input
        val amount = depth.coerceIn(0f, 1f)
        val safeBpm = bpm.coerceIn(70f, 180f)
        val beat = frame.toDouble() * safeBpm / (60.0 * sampleRate)
        val cutoff = when (mode) {
            "Low-pass" -> 18000.0 * (1.0 - amount) + 450.0 * amount
            "High-pass" -> 35.0 * (1.0 - amount) + 1800.0 * amount
            "Filter Sweep" -> {
                val phase = (beat % 8.0) / 8.0
                val sweep = 0.5 - 0.5 * cos(phase * 2.0 * PI)
                val low = 180.0 + 900.0 * (1.0 - amount)
                val high = 16000.0 - 5000.0 * (1.0 - amount)
                exp(ln(low) + (ln(high) - ln(low)) * sweep)
            }
            else -> 18000.0
        }.coerceIn(20.0, sampleRate * 0.48)
        val rc = 1.0 / (2.0 * PI * cutoff)
        val dt = 1.0 / sampleRate
        val alpha = (dt / (rc + dt)).toFloat()
        lowPassState += alpha * (input - lowPassState)
        return when (mode) {
            "Low-pass", "Filter Sweep" -> input + (lowPassState - input) * amount
            "High-pass" -> input - lowPassState * amount
            "Fade In" -> {
                val fadeFrames = (sampleRate * 60.0 / safeBpm * 16.0).toLong().coerceAtLeast(1L)
                val gain = (frame.toDouble() / fadeFrames).coerceIn(0.0, 1.0)
                input * (1.0 - amount + amount * gain).toFloat()
            }
            "Fade Out" -> {
                val fadeFrames = (sampleRate * 60.0 / safeBpm * 16.0).toLong().coerceAtLeast(1L)
                val remaining = (totalFrames - frame).coerceAtLeast(0L)
                val gain = (remaining.toDouble() / fadeFrames).coerceIn(0.0, 1.0)
                input * (1.0 - amount + amount * gain).toFloat()
            }
            else -> input
        }
    }
}
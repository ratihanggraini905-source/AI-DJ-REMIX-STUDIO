package com.aidjremixstudio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/**
 * Lightweight per-channel compressor and peak limiter for PCM16 audio.
 * This is a real-time dynamics stage, not a broadcast loudness normalizer.
 */
class DjMasteringEngine {
    private var envelope = 0f
    private var limiterGain = 1f

    fun process(
        input: Float,
        sampleRate: Int,
        compressorAmount: Float,
        limiterEnabled: Boolean,
        ceilingDb: Float,
        outputGainDb: Float
    ): Float {
        if (sampleRate <= 0) return input
        val amount = compressorAmount.coerceIn(0f, 100f) / 100f
        val peak = abs(input)
        val attack = exp((-1.0 / (sampleRate * 0.008)).toFloat())
        val release = exp((-1.0 / (sampleRate * 0.120)).toFloat())
        val detectorCoeff = if (peak > envelope) attack else release
        envelope = detectorCoeff * envelope + (1f - detectorCoeff) * peak

        // Increasing amount lowers the threshold and raises the compression ratio.
        val threshold = 0.82f - amount * 0.62f
        val ratio = 1f + amount * 7f
        var compressed = input
        if (amount > 0f && envelope > threshold) {
            val over = envelope - threshold
            val compressedEnvelope = threshold + over / ratio
            val gain = compressedEnvelope / envelope.coerceAtLeast(1f)
            compressed = input * gain
        }

        val outputGain = 10.0.pow(outputGainDb.coerceIn(-6f, 6f) / 20.0).toFloat()
        var result = compressed * outputGain

        if (limiterEnabled) {
            val ceiling = 32767f * 10.0.pow(ceilingDb.coerceIn(-6f, -1f) / 20.0).toFloat()
            val magnitude = abs(result)
            val desiredGain = if (magnitude > ceiling) ceiling / magnitude else 1f
            // Fast gain reduction, smooth recovery to avoid pumping and clicks.
            limiterGain = if (desiredGain < limiterGain) desiredGain
                else minOf(1f, limiterGain + (1f - limiterGain) * (1f - exp((-1.0 / (sampleRate * 0.090)).toFloat())))
            result *= limiterGain
        } else {
            limiterGain = 1f
        }
        return result.coerceIn(-32768f, 32767f)
    }
}
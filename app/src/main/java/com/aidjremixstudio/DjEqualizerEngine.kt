package com.aidjremixstudio

import kotlin.math.exp
import kotlin.math.pow

/**
 * Lightweight three-band equalizer. Low and high shelves are formed by
 * splitting the signal with two one-pole low-pass filters.
 * Gain range is -12 dB to +12 dB per band.
 */
class DjEqualizerEngine {
    private var lowState = 0f
    private var midState = 0f

    fun process(input: Float, sampleRate: Int, lowDb: Float, midDb: Float, highDb: Float): Float {
        if (sampleRate <= 0) return input
        val lowAlpha = 1f - exp((-2.0 * Math.PI * 180.0 / sampleRate).toFloat())
        val midAlpha = 1f - exp((-2.0 * Math.PI * 3200.0 / sampleRate).toFloat())
        lowState += lowAlpha * (input - lowState)
        midState += midAlpha * (input - midState)
        val lowBand = lowState
        val midBand = midState - lowState
        val highBand = input - midState
        fun gain(db: Float) = 10.0.pow(db.coerceIn(-12f, 12f) / 20.0).toFloat()
        return lowBand * gain(lowDb) + midBand * gain(midDb) + highBand * gain(highDb)
    }
}
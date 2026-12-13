package com.aidjremixstudio

import kotlin.math.roundToInt

/**
 * Lightweight tempo-synchronised echo and algorithmic room/hall reverb.
 * Create one engine per output channel; processing is stateful.
 */
class DjEchoEngine {
    private val delayBuffer = FloatArray(192000)
    private var writeIndex = 0
    private val combSizes = intArrayOf(1323, 1777, 2137, 2531)
    private val combBuffers = Array(combSizes.size) { FloatArray(combSizes[it]) }
    private val combIndices = IntArray(combSizes.size)

    fun process(input: Float, sampleRate: Int, bpm: Float, mode: String, depth: Float): Float {
        if (mode == "Off" || depth <= 0f || sampleRate <= 0) return input
        val amount = depth.coerceIn(0f, 1f)
        val safeBpm = bpm.coerceIn(70f, 180f)
        if (mode.startsWith("Echo")) {
            val beats = when (mode) {
                "Echo 1/4" -> 1.0
                "Echo 1/2" -> 2.0
                "Echo 1/1" -> 4.0
                else -> 1.0
            }
            val delayFrames = (sampleRate * 60.0 / safeBpm * beats).roundToInt()
                .coerceIn(1, delayBuffer.size - 1)
            val readIndex = (writeIndex - delayFrames + delayBuffer.size) % delayBuffer.size
            val delayed = delayBuffer[readIndex]
            val feedback = 0.18f + amount * 0.62f
            delayBuffer[writeIndex] = (input + delayed * feedback).coerceIn(-65536f, 65536f)
            writeIndex = (writeIndex + 1) % delayBuffer.size
            return input + delayed * (0.15f + amount * 0.75f)
        }
        if (mode == "Reverb Room" || mode == "Reverb Hall") {
            val feedback = if (mode == "Reverb Hall") 0.78f else 0.62f
            var wet = 0f
            for (i in combBuffers.indices) {
                val buffer = combBuffers[i]
                val index = combIndices[i]
                val delayed = buffer[index]
                buffer[index] = (input + delayed * feedback).coerceIn(-65536f, 65536f)
                combIndices[i] = (index + 1) % buffer.size
                wet += delayed
            }
            val wetGain = if (mode == "Reverb Hall") 0.16f else 0.22f
            return input + wet * (wetGain * amount / combBuffers.size)
        }
        return input
    }
}
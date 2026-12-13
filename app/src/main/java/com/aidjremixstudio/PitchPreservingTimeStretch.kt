package com.aidjremixstudio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Streaming WSOLA time-stretch for interleaved stereo PCM16.
 * Changes duration while retaining the source sample rate and approximate pitch.
 * Uses bounded windows/search; memory use is independent of track duration.
 */
object PitchPreservingTimeStretch {
    private const val WINDOW = 2048
    private const val OVERLAP = 1024
    private const val SEARCH = 128
    private const val CHANNELS = 2

    fun process(input: File, output: File, speed: Double, sampleRate: Int = 44100) {
        require(input.exists() && input.length() >= 4L && input.length() % (CHANNELS * 2L) == 0L) {
            "Input harus berupa PCM stereo 16-bit lengkap."
        }
        require(speed in 0.5..2.0) { "Rasio time-stretch di luar batas aman (0,5–2,0)." }
        require(sampleRate > 0)
        val inputFrames = input.length() / (CHANNELS * 2L)
        val outputFrames = ceil(inputFrames / speed).toLong().coerceAtLeast(1L)
        require(outputFrames <= Long.MAX_VALUE / (CHANNELS * 2L)) { "Hasil time-stretch terlalu panjang." }
        val analysisHop = max(1, (OVERLAP * speed).toInt())
        RandomAccessFile(input, "r").use { src ->
            RandomAccessFile(output, "rw").use { dst ->
                dst.setLength(0L)
                val first = readWindow(src, 0L, inputFrames)
                writeFrames(dst, first, min(WINDOW.toLong(), outputFrames).toInt())
                var written = min(WINDOW.toLong(), outputFrames).toLong()
                var previousStart = 0L
                while (written < outputFrames) {
                    val expected = previousStart + analysisHop
                    val candidateStart = findBestStart(src, dst, expected, inputFrames)
                    val grain = readWindow(src, candidateStart, inputFrames)
                    val crossFrames = min(OVERLAP.toLong(), outputFrames - written).toInt()
                    val tailStart = max(0L, written - OVERLAP)
                    val tail = readOutputTail(dst, tailStart, crossFrames)
                    val blended = ShortArray(crossFrames * CHANNELS)
                    for (f in 0 until crossFrames) {
                        val t = (f + 1f) / (crossFrames + 1f)
                        for (ch in 0 until CHANNELS) {
                            val old = tail[f * CHANNELS + ch].toFloat()
                            val fresh = grain[f * CHANNELS + ch].toFloat()
                            blended[f * CHANNELS + ch] = (old * (1f - t) + fresh * t).toInt()
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                    // Replace the overlap tail with the crossfade, then append the non-overlap part.
                    dst.seek(tailStart * CHANNELS * 2L)
                    writeFrames(dst, blended, crossFrames)
                    val appendFrames = min((WINDOW - OVERLAP).toLong(), outputFrames - (tailStart + crossFrames)).toInt()
                    if (appendFrames > 0) {
                        val append = ShortArray(appendFrames * CHANNELS)
                        System.arraycopy(grain, OVERLAP * CHANNELS, append, 0, append.size)
                        dst.seek((tailStart + crossFrames) * CHANNELS * 2L)
                        writeFrames(dst, append, appendFrames)
                    }
                    written = min(outputFrames, tailStart + crossFrames + appendFrames)
                    previousStart = candidateStart
                    if (candidateStart >= inputFrames - 1L) break
                }
                // Ensure the output has exactly the expected number of frames.
                dst.setLength(outputFrames * CHANNELS * 2L)
            }
        }
    }

    private fun findBestStart(src: RandomAccessFile, dst: RandomAccessFile, expected: Long, inputFrames: Long): Long {
        val low = max(0L, expected - SEARCH)
        val high = min(max(0L, inputFrames - WINDOW), expected + SEARCH)
        val referenceStart = max(0L, dst.length() / (CHANNELS * 2L) - OVERLAP)
        val reference = readOutputTail(dst, referenceStart, OVERLAP)
        var best = low
        var bestScore = Double.NEGATIVE_INFINITY
        var candidate = low
        while (candidate <= high) {
            val test = readWindow(src, candidate, inputFrames)
            var dot = 0.0
            var refEnergy = 1.0
            var testEnergy = 1.0
            // Decimate the correlation calculation to keep CPU bounded.
            for (f in 0 until OVERLAP step 4) {
                val r = (reference[f * 2].toDouble() + reference[f * 2 + 1]) * 0.5
                val x = (test[f * 2].toDouble() + test[f * 2 + 1]) * 0.5
                dot += r * x
                refEnergy += r * r
                testEnergy += x * x
            }
            val score = dot / kotlin.math.sqrt(refEnergy * testEnergy)
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
            candidate += 8L
        }
        return best
    }

    private fun readWindow(src: RandomAccessFile, start: Long, totalFrames: Long): ShortArray {
        val result = ShortArray(WINDOW * CHANNELS)
        val available = min(WINDOW.toLong(), max(0L, totalFrames - start)).toInt()
        if (available <= 0) return result
        val bytes = ByteArray(available * CHANNELS * 2)
        src.seek(start * CHANNELS * 2L)
        src.readFully(bytes)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until available * CHANNELS) result[i] = buffer.short
        if (available < WINDOW) {
            val lastL = result[(available - 1) * 2]
            val lastR = result[(available - 1) * 2 + 1]
            for (f in available until WINDOW) {
                result[f * 2] = lastL
                result[f * 2 + 1] = lastR
            }
        }
        return result
    }

    private fun readOutputTail(file: RandomAccessFile, start: Long, frames: Int): ShortArray {
        val result = ShortArray(frames * CHANNELS)
        val bytes = ByteArray(result.size * 2)
        file.seek(start * CHANNELS * 2L)
        val count = min(bytes.size.toLong(), file.length() - start * CHANNELS * 2L).toInt().coerceAtLeast(0)
        if (count > 0) {
            file.readFully(bytes, 0, count)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count / 2) result[i] = buffer.short
        }
        return result
    }

    private fun writeFrames(file: RandomAccessFile, samples: ShortArray, frames: Int) {
        val count = min(samples.size, frames * CHANNELS)
        val bytes = ByteArray(count * 2)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) buffer.putShort(samples[i])
        file.write(bytes)
    }
}

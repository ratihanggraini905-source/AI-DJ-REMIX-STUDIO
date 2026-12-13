package com.aidjremixstudio

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Beat-aligned two-track transition renderer.
 * Inputs must be interleaved stereo PCM16 at 44.1 kHz (not WAV headers).
 * The engine time-stretches both tracks to the requested BPM, then performs
 * an equal-power crossfade over the final N bars of track A.
 */
object DualTrackAutoMixEngine {
    private const val BYTES_PER_FRAME = 4L

    suspend fun export(
        context: Context,
        trackA: File,
        trackB: File,
        destination: Uri,
        sourceBpmA: Float,
        sourceBpmB: Float,
        targetBpm: Float,
        transitionBars: Int = 4,
        sampleRate: Int = 44100
    ) = withContext(Dispatchers.IO) {
        require(sampleRate in setOf(44100, 48000, 96000)) { "Sample rate output tidak didukung." }
        require(trackA.exists() && trackA.length() >= BYTES_PER_FRAME && trackA.length() % BYTES_PER_FRAME == 0L) {
            "PCM lagu A harus berupa stereo 16-bit lengkap."
        }
        require(trackB.exists() && trackB.length() >= BYTES_PER_FRAME && trackB.length() % BYTES_PER_FRAME == 0L) {
            "PCM lagu B harus berupa stereo 16-bit lengkap."
        }
        val target = targetBpm.coerceIn(70f, 180f)
        val aSpeed = (target / sourceBpmA.coerceIn(70f, 180f)).toDouble().coerceIn(0.5, 2.0)
        val bSpeed = (target / sourceBpmB.coerceIn(70f, 180f)).toDouble().coerceIn(0.5, 2.0)
        val aRateTemp = File.createTempFile("dj_auto_a_rate_", ".pcm", context.cacheDir)
        val bRateTemp = File.createTempFile("dj_auto_b_rate_", ".pcm", context.cacheDir)
        val aTemp = File.createTempFile("dj_auto_a_", ".pcm", context.cacheDir)
        val bTemp = File.createTempFile("dj_auto_b_", ".pcm", context.cacheDir)
        try {
            // Imported dual-deck PCM is normalized to 44.1 kHz. Convert it before
            // time-stretch so the WAV header and actual PCM sample rate always agree.
            val rateA = if (sampleRate == 44100) trackA else aRateTemp.also {
                AudioPcmDecoder.resamplePcm16StereoFile(trackA, it, 44100, sampleRate)
            }
            val rateB = if (sampleRate == 44100) trackB else bRateTemp.also {
                AudioPcmDecoder.resamplePcm16StereoFile(trackB, it, 44100, sampleRate)
            }
            PitchPreservingTimeStretch.process(rateA, aTemp, aSpeed, sampleRate)
            PitchPreservingTimeStretch.process(rateB, bTemp, bSpeed, sampleRate)
            val aFrames = aTemp.length() / BYTES_PER_FRAME
            val bFrames = bTemp.length() / BYTES_PER_FRAME
            require(aFrames > 0L && bFrames > 0L) { "Salah satu track kosong." }
            val beatFrames = (sampleRate * 60.0 / target).toLong().coerceAtLeast(1L)
            val requestedTransition = beatFrames * 4L * transitionBars.coerceIn(1, 16)
            val transitionFrames = min(requestedTransition, min(aFrames, bFrames) / 2L).coerceAtLeast(1L)
            val totalFrames = aFrames + bFrames - transitionFrames
            require(totalFrames * BYTES_PER_FRAME <= 0xFFFFFFFFL - 36L) { "Durasi mix terlalu panjang untuk WAV standar." }
            val output = context.contentResolver.openOutputStream(destination, "w")
                ?: error("Tidak dapat membuka lokasi ekspor.")
            BufferedOutputStream(output).use { out ->
                writeHeader(out, totalFrames, sampleRate)
                RandomAccessFile(aTemp, "r").use { a ->
                    RandomAccessFile(bTemp, "r").use { b ->
                        val blockFrames = 8192
                        val bytes = ByteArray(blockFrames * 4)
                        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        var frame = 0L
                        while (frame < totalFrames) {
                            val count = min(blockFrames.toLong(), totalFrames - frame).toInt()
                            buffer.clear()
                            val crossStart = aFrames - transitionFrames
                            val aStart = frame.coerceAtMost(aFrames - 1L)
                            val bStart = (frame - crossStart).coerceIn(0L, bFrames - 1L)
                            val aSamples = readStereoRange(a, aStart, count, aFrames)
                            val bSamples = readStereoRange(b, bStart, count, bFrames)
                            for (i in 0 until count) {
                                val absolute = frame + i
                                val inTransition = absolute >= crossStart
                                val t = if (inTransition) ((absolute - crossStart).toDouble() / transitionFrames).coerceIn(0.0, 1.0) else 0.0
                                val gainA = if (inTransition) cos(t * PI / 2.0).toFloat() else if (absolute < aFrames) 1f else 0f
                                val gainB = if (inTransition) sin(t * PI / 2.0).toFloat() else if (absolute >= aFrames) 1f else 0f
                                val aIndex = (absolute - aStart).coerceIn(0L, count.toLong() - 1L).toInt() * 2
                                val bIndex = (absolute - crossStart - bStart).coerceIn(0L, count.toLong() - 1L).toInt() * 2
                                for (channel in 0..1) {
                                    val mixed = aSamples[aIndex + channel] * gainA + bSamples[bIndex + channel] * gainB
                                    buffer.putShort(mixed.coerceIn(-32768f, 32767f).toInt().toShort())
                                }
                            }
                            out.write(bytes, 0, count * 4)
                            frame += count
                        }
                    }
                }
            }
        } finally {
            aTemp.delete()
            bTemp.delete()
            aRateTemp.delete()
            bRateTemp.delete()
        }
    }

    private fun readStereoRange(file: RandomAccessFile, start: Long, count: Int, totalFrames: Long): FloatArray {
        val result = FloatArray(count * 2)
        val available = min(count.toLong(), (totalFrames - start).coerceAtLeast(0L)).toInt()
        if (available <= 0) return result
        val bytes = ByteArray(available * 4)
        file.seek(start * BYTES_PER_FRAME)
        file.readFully(bytes)
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until available * 2) result[i] = input.short.toFloat()
        if (available < count) {
            val left = result[(available - 1) * 2]
            val right = result[(available - 1) * 2 + 1]
            for (i in available until count) {
                result[i * 2] = left
                result[i * 2 + 1] = right
            }
        }
        return result
    }

    private fun writeHeader(out: java.io.OutputStream, frames: Long, sampleRate: Int) {
        val dataBytes = frames * BYTES_PER_FRAME
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(le32(36L + dataBytes))
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.write(le32(16))
        out.write(le16(1))
        out.write(le16(2))
        out.write(le32(sampleRate.toLong()))
        out.write(le32(sampleRate * 4L))
        out.write(le16(4))
        out.write(le16(16))
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(le32(dataBytes))
    }

    private fun le16(value: Int) = byteArrayOf((value and 255).toByte(), ((value shr 8) and 255).toByte())
    private fun le32(value: Long) = byteArrayOf(
        (value and 255).toByte(), ((value shr 8) and 255).toByte(),
        ((value shr 16) and 255).toByte(), ((value shr 24) and 255).toByte()
    )
}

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
    private const val SAMPLE_RATE = 44100
    private const val BYTES_PER_FRAME = 4L

    suspend fun export(
        context: Context,
        trackA: File,
        trackB: File,
        destination: Uri,
        sourceBpmA: Float,
        sourceBpmB: Float,
        targetBpm: Float,
        transitionBars: Int = 4
    ) = withContext(Dispatchers.IO) {
        require(trackA.exists() && trackA.length() >= BYTES_PER_FRAME) { "PCM lagu A tidak valid." }
        require(trackB.exists() && trackB.length() >= BYTES_PER_FRAME) { "PCM lagu B tidak valid." }
        val target = targetBpm.coerceIn(70f, 180f)
        val aSpeed = (target / sourceBpmA.coerceIn(70f, 180f)).toDouble().coerceIn(0.5, 2.0)
        val bSpeed = (target / sourceBpmB.coerceIn(70f, 180f)).toDouble().coerceIn(0.5, 2.0)
        val aTemp = File.createTempFile("dj_auto_a_", ".pcm", context.cacheDir)
        val bTemp = File.createTempFile("dj_auto_b_", ".pcm", context.cacheDir)
        try {
            PitchPreservingTimeStretch.process(trackA, aTemp, aSpeed, SAMPLE_RATE)
            PitchPreservingTimeStretch.process(trackB, bTemp, bSpeed, SAMPLE_RATE)
            val aFrames = aTemp.length() / BYTES_PER_FRAME
            val bFrames = bTemp.length() / BYTES_PER_FRAME
            require(aFrames > 0L && bFrames > 0L) { "Salah satu track kosong." }
            val beatFrames = (SAMPLE_RATE * 60.0 / target).toLong().coerceAtLeast(1L)
            val requestedTransition = beatFrames * 4L * transitionBars.coerceIn(1, 16)
            val transitionFrames = min(requestedTransition, min(aFrames, bFrames) / 2L).coerceAtLeast(1L)
            val totalFrames = aFrames + bFrames - transitionFrames
            require(totalFrames * BYTES_PER_FRAME <= 0xFFFFFFFFL - 36L) { "Durasi mix terlalu panjang untuk WAV standar." }
            val output = context.contentResolver.openOutputStream(destination, "w")
                ?: error("Tidak dapat membuka lokasi ekspor.")
            BufferedOutputStream(output).use { out ->
                writeHeader(out, totalFrames)
                RandomAccessFile(aTemp, "r").use { a ->
                    RandomAccessFile(bTemp, "r").use { b ->
                        val blockFrames = 8192
                        val bytes = ByteArray(blockFrames * 4)
                        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        var frame = 0L
                        while (frame < totalFrames) {
                            val count = min(blockFrames.toLong(), totalFrames - frame).toInt()
                            buffer.clear()
                            for (i in 0 until count) {
                                val absolute = frame + i
                                val aFrame = absolute.coerceAtMost(aFrames - 1L)
                                val bFrame = (absolute - (aFrames - transitionFrames)).coerceIn(0L, bFrames - 1L)
                                val inTransition = absolute >= aFrames - transitionFrames
                                val t = if (inTransition) ((absolute - (aFrames - transitionFrames)).toDouble() / transitionFrames).coerceIn(0.0, 1.0) else 0.0
                                val gainA = if (inTransition) cos(t * PI / 2.0).toFloat() else 1f
                                val gainB = if (inTransition) sin(t * PI / 2.0).toFloat() else if (absolute >= aFrames) 1f else 0f
                                val sa = readStereoFrame(a, aFrame)
                                val sb = readStereoFrame(b, bFrame)
                                for (channel in 0..1) {
                                    val mixed = sa[channel] * gainA + sb[channel] * gainB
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
        }
    }

    private fun readStereoFrame(file: RandomAccessFile, frame: Long): FloatArray {
        val bytes = ByteArray(4)
        file.seek(frame * BYTES_PER_FRAME)
        file.readFully(bytes)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return floatArrayOf(b.short.toFloat(), b.short.toFloat())
    }

    private fun writeHeader(out: java.io.OutputStream, frames: Long) {
        val dataBytes = frames * BYTES_PER_FRAME
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(le32(36L + dataBytes))
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.write(le32(16))
        out.write(le16(1))
        out.write(le16(2))
        out.write(le32(SAMPLE_RATE.toLong()))
        out.write(le32(SAMPLE_RATE * 4L))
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

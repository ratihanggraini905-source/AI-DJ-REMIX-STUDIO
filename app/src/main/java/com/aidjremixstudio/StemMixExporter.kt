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

/** Offline WAV renderer for the current four-stem mixer levels. */
object StemMixExporter {
    suspend fun export(
        context: Context,
        files: List<File>,
        destination: Uri,
        volumes: List<Float>,
        mutes: List<Boolean>,
        solo: Int,
        masterVolume: Float = 1f,
        limiterEnabled: Boolean = true
    ) = withContext(Dispatchers.IO) {
        require(files.size == 4 && files.all { it.exists() && it.length() >= 4L }) { "Empat stem belum tersedia." }
        val frames = files.minOf { it.length() / 4L }
        require(frames > 0L && frames * 4L <= 0xFFFFFFFFL - 36L) { "Durasi terlalu panjang untuk WAV standar." }
        val output = context.contentResolver.openOutputStream(destination, "w") ?: error("Tidak dapat membuka lokasi ekspor.")
        BufferedOutputStream(output).use { out ->
            writeHeader(out, frames)
            val readers = files.map { RandomAccessFile(it, "r") }
            try {
                val framesPerBlock = 4096
                val samplesPerBlock = framesPerBlock * 2
                val source = Array(4) { ShortArray(samplesPerBlock) }
                val bytes = ByteArray(samplesPerBlock * 2)
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                var remaining = frames
                val gains = FloatArray(4) { volumes.getOrElse(it) { 0f }.coerceIn(0f, 1f) }
                val muted = BooleanArray(4) { mutes.getOrElse(it) { false } }
                while (remaining > 0L) {
                    val blockFrames = minOf(framesPerBlock.toLong(), remaining).toInt()
                    for (stem in 0 until 4) {
                        val raw = ByteArray(blockFrames * 4)
                        readers[stem].readFully(raw)
                        val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until blockFrames * 2) source[stem][i] = input.short
                    }
                    buffer.clear()
                    for (frame in 0 until blockFrames) {
                        for (channel in 0..1) {
                            var mixed = 0f
                            for (stem in 0 until 4) {
                                if (!muted[stem] && (solo < 0 || solo == stem)) {
                                    mixed += source[stem][frame * 2 + channel] * gains[stem]
                                }
                            }
                            val mastered = mixed * masterVolume.coerceIn(0f, 1f)
                            val ceiling = 32700f
                            val finalSample = if (limiterEnabled) mastered.coerceIn(-ceiling, ceiling) else mastered.coerceIn(-32768f, 32767f)
                            buffer.putShort(finalSample.toInt().toShort())
                        }
                    }
                    out.write(bytes, 0, blockFrames * 4)
                    remaining -= blockFrames
                }
            } finally {
                readers.forEach { try { it.close() } catch (_: Exception) {} }
            }
        }
    }

    private fun writeHeader(out: java.io.OutputStream, frames: Long) {
        val dataBytes = frames * 4L
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(le32(36L + dataBytes))
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.write(le32(16))
        out.write(le16(1))
        out.write(le16(2))
        out.write(le32(44100))
        out.write(le32(176400))
        out.write(le16(4))
        out.write(le16(16))
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(le32(dataBytes))
    }

    private fun le16(v: Int) = byteArrayOf((v and 255).toByte(), ((v shr 8) and 255).toByte())
    private fun le32(v: Long) = byteArrayOf(
        (v and 255).toByte(), ((v shr 8) and 255).toByte(),
        ((v shr 16) and 255).toByte(), ((v shr 24) and 255).toByte()
    )
}

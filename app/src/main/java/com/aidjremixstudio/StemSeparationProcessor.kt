package com.aidjremixstudio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * First integration milestone: decode and separate one 7.8-second segment.
 * Deliberately rejects non-44.1-kHz input rather than silently feeding the
 * model audio at the wrong sample rate. Full-track chunk stitching is a later step.
 */
object StemSeparationProcessor {
    private val names = listOf("vocals.wav", "drums.wav", "bass.wav", "other-instruments.wav")

    suspend fun exportFirstSegmentZip(
        context: Context,
        source: Uri,
        destination: Uri
    ) = withContext(Dispatchers.IO) {
        val model = StemModelManager.modelFile(context)
        check(model.exists() && model.length() == StemModelManager.MODEL_BYTES) {
            "Unduh dan periksa model SCNet terlebih dahulu."
        }
        val (left, right) = decodeFirstSegment(context, source)
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        val session = env.createSession(model.absolutePath, options)
        try {
            val separated = ScNetSpectralProcessor.runSegment(env, session, left, right)
            val stream = context.contentResolver.openOutputStream(destination, "w")
                ?: error("Tidak dapat membuka lokasi ekspor.")
            ZipOutputStream(BufferedOutputStream(stream)).use { zip ->
                names.forEachIndexed { index, name ->
                    zip.putNextEntry(ZipEntry(name))
                    writeWav(zip, separated.stems[index][0], separated.stems[index][1])
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("README.txt"))
                zip.write(("AI DJ REMIX STUDIO - SCNet stem preview\n" +
                    "Hasil ini hanya segmen pertama sepanjang 7.8 detik, bukan seluruh lagu.\n" +
                    "Stem order: vocals, drums, bass, other instruments.\n" +
                    "Source audio is processed locally on this device.\n").toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        } finally {
            session.close()
            options.close()
        }
    }

    private fun decodeFirstSegment(context: Context, uri: Uri): Pair<FloatArray, FloatArray> {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                if ((candidate.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    track = i
                    format = candidate
                    break
                }
            }
            require(track >= 0 && format != null) { "Audio tidak memiliki track yang dapat dibaca." }
            val inputRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            require(inputRate == ScNetSpectralProcessor.SAMPLE_RATE) {
                "Untuk tahap uji ini, audio harus 44.1 kHz. Konversi sample rate akan ditambahkan pada tahap berikutnya."
            }
            extractor.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(channels in 1..2) { "Audio harus mono atau stereo." }
            val left = FloatArray(ScNetSpectralProcessor.SEGMENT_SAMPLES)
            val right = FloatArray(ScNetSpectralProcessor.SEGMENT_SAMPLES)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var count = 0
            while (!outputDone && count < left.size) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val input = codec.getInputBuffer(inputIndex)!!
                        input.clear()
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outputIndex = codec.dequeueOutputBuffer(info, 10_000)
                if (outputIndex >= 0) {
                    val output = codec.getOutputBuffer(outputIndex)!!
                    if (info.size > 0 && count < left.size) {
                        val encoding = if (codec.outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING))
                            codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                        require(encoding == android.media.AudioFormat.ENCODING_PCM_16BIT) {
                            "Decoder menghasilkan PCM selain 16-bit; format ini belum didukung."
                        }
                        output.position(info.offset)
                        output.limit(info.offset + info.size)
                        output.order(ByteOrder.LITTLE_ENDIAN)
                        val frameBytes = channels * 2
                        while (output.remaining() >= frameBytes && count < left.size) {
                            val l = output.short / 32768f
                            val r = if (channels == 2) output.short / 32768f else l
                            left[count] = l
                            right[count] = r
                            count++
                        }
                    }
                    outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                }
            }
            require(count > 0) { "Tidak ada audio yang berhasil didekode." }
            // A short track is zero-padded to the fixed SCNet input length.
            return left to right
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    private fun writeWav(zip: ZipOutputStream, left: FloatArray, right: FloatArray) {
        val samples = minOf(left.size, right.size)
        val dataBytes = samples.toLong() * 4L
        zip.write("RIFF".toByteArray(Charsets.US_ASCII))
        zip.write(le32(36L + dataBytes))
        zip.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        zip.write(le32(16))
        zip.write(le16(1))
        zip.write(le16(2))
        zip.write(le32(44100))
        zip.write(le32(44100L * 4L))
        zip.write(le16(4))
        zip.write(le16(16))
        zip.write("data".toByteArray(Charsets.US_ASCII))
        zip.write(le32(dataBytes))
        val buffer = ByteBuffer.allocate(32 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0
        while (i < samples) {
            buffer.clear()
            val end = minOf(samples, i + buffer.capacity() / 4)
            while (i < end) {
                buffer.putShort((left[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
                buffer.putShort((right[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
                i++
            }
            zip.write(buffer.array(), 0, buffer.position())
        }
    }

    private fun le16(v: Int) = byteArrayOf((v and 255).toByte(), ((v shr 8) and 255).toByte())
    private fun le32(v: Long) = byteArrayOf(
        (v and 255).toByte(), ((v shr 8) and 255).toByte(),
        ((v shr 16) and 255).toByte(), ((v shr 24) and 255).toByte()
    )
}

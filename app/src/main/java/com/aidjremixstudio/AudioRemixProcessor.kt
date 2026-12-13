package com.aidjremixstudio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes a supported Android audio file and exports processed PCM16 WAV.
 * This is a real-time-independent tonal processing pass, not source separation
 * or full AI genre re-arrangement.
 */
object AudioRemixProcessor {
    suspend fun exportWav(
        context: Context,
        source: Uri,
        destination: Uri,
        genre: String,
        intensity: Int,
        outputSampleRate: Int = 44100
    ) = withContext(Dispatchers.IO) {
        require(outputSampleRate in setOf(44100, 48000, 96000)) { "Unsupported output sample rate" }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val pcmFile = File.createTempFile("aidj_pcm_", ".raw", context.cacheDir)
        val stereoFile = File.createTempFile("aidj_stereo_", ".pcm", context.cacheDir)
        val resampledFile = File.createTempFile("aidj_rate_", ".pcm", context.cacheDir)
        try {
            extractor.setDataSource(context, source, null)
            var track = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { track = i; inputFormat = f; break }
            }
            require(track >= 0 && inputFormat != null) { "No supported audio track found" }
            extractor.selectTrack(track)
            val format = inputFormat!!
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var inputDone = false
            var outputDone = false
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var lowState = FloatArray(channels.coerceIn(1, 2))
            val strength = intensity.coerceIn(0, 100) / 100f
            val bass = when (genre) {
                "Slow Bass", "House", "Techno", "Trance", "Funkot", "Breakbeat", "DJ Remix", "EDM" -> 0.32f
                "Dangdut Koplo" -> 0.20f
                else -> 0.08f
            } * strength
            val brightness = when (genre) {
                "Lo-fi" -> -0.16f
                "Dangdut Koplo", "EDM", "Trance" -> 0.10f
                else -> 0.02f
            } * strength
            val out = BufferedOutputStream(FileOutputStream(pcmFile))
            val info = MediaCodec.BufferInfo()
            try {
                while (!outputDone) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10000)
                        if (inIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inIndex)!!
                            inputBuffer.clear()
                            val size = extractor.readSampleData(inputBuffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    when (val outIndex = codec.dequeueOutputBuffer(info, 10000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                                lowState = FloatArray(channels)
                            }
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (outIndex >= 0) {
                            val buffer = codec.getOutputBuffer(outIndex)!!
                            if (info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val pcm = ByteArray(info.size)
                                buffer.get(pcm)
                                // Android decoders normally emit signed 16-bit PCM.
                                // Apply a gentle low-frequency shelf and soft limiter.
                                var p = 0
                                while (p + 1 < pcm.size) {
                                    val channel = ((p / 2) % channels).coerceAtMost(lowState.lastIndex)
                                    val raw = ((pcm[p].toInt() and 0xff) or (pcm[p + 1].toInt() shl 8)).toShort().toInt()
                                    val x = raw / 32768f
                                    lowState[channel] += 0.055f * (x - lowState[channel])
                                    val high = x - lowState[channel]
                                    val shaped = x + lowState[channel] * bass + high * brightness
                                    val limited = (shaped / (1f + abs(shaped) * 0.18f)).coerceIn(-1f, 1f)
                                    val v = (limited * 32767f).toInt().coerceIn(-32768, 32767)
                                    pcm[p] = (v and 0xff).toByte()
                                    pcm[p + 1] = (v shr 8).toByte()
                                    p += 2
                                }
                                out.write(pcm)
                            }
                            outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            codec.releaseOutputBuffer(outIndex, false)
                        }
                    }
                }
            } finally { out.close() }

            val pcmBytes = pcmFile.length()
            require(pcmBytes > 0) { "Decoded audio is empty or unsupported" }
            if (channels == 1) {
                FileInputStream(pcmFile).use { input ->
                    FileOutputStream(stereoFile).use { output ->
                        val block = ByteArray(8192)
                        while (true) {
                            val count = input.read(block)
                            if (count < 0) break
                            val evenCount = count - (count % 2)
                            val stereo = ByteArray(evenCount * 2)
                            var src = 0
                            var dst = 0
                            while (src < evenCount) {
                                stereo[dst++] = block[src]
                                stereo[dst++] = block[src + 1]
                                stereo[dst++] = block[src]
                                stereo[dst++] = block[src + 1]
                                src += 2
                            }
                            output.write(stereo)
                        }
                    }
                }
            } else {
                pcmFile.copyTo(stereoFile, overwrite = true)
            }
            val finalPcm = if (sampleRate == outputSampleRate) stereoFile else {
                AudioPcmDecoder.resamplePcm16StereoFile(stereoFile, resampledFile, sampleRate, outputSampleRate)
                resampledFile
            }
            val finalBytes = finalPcm.length()
            require(finalBytes > 0L && finalBytes <= 0xffffffffL - 36L) { "WAV size is not supported." }
            val stream = context.contentResolver.openOutputStream(destination, "w")
                ?: error("Cannot open destination file")
            BufferedOutputStream(stream).use { wav ->
                wav.write("RIFF".toByteArray(Charsets.US_ASCII))
                wav.write(le32(36L + finalBytes))
                wav.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
                wav.write(le32(16))
                wav.write(le16(1))
                wav.write(le16(2))
                wav.write(le32(outputSampleRate.toLong()))
                wav.write(le32(outputSampleRate.toLong() * 4L))
                wav.write(le16(4))
                wav.write(le16(16))
                wav.write("data".toByteArray(Charsets.US_ASCII))
                wav.write(le32(finalBytes))
                FileInputStream(finalPcm).use { input -> input.copyTo(wav) }
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
            pcmFile.delete()
            stereoFile.delete()
            resampledFile.delete()
        }
    }

    private fun le16(v: Int) = byteArrayOf((v and 255).toByte(), ((v shr 8) and 255).toByte())
    private fun le32(v: Long) = byteArrayOf(
        (v and 255).toByte(), ((v shr 8) and 255).toByte(),
        ((v shr 16) and 255).toByte(), ((v shr 24) and 255).toByte()
    )
}

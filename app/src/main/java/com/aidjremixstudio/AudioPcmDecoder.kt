package com.aidjremixstudio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.min

/** Decodes a URI to interleaved stereo PCM16 at 44.1 kHz for offline DJ processing. */
object AudioPcmDecoder {
    fun decodeToStereoPcm16(context: Context, uri: Uri, destination: File, targetSampleRate: Int = 44100) {
        require(targetSampleRate in setOf(44100, 48000, 96000)) { "Sample rate output tidak didukung." }
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val nativePcm = File.createTempFile("dj_native_", ".pcm", context.cacheDir)
        try {
            extractor.setDataSource(context, uri, null)
            var selected = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { selected = i; inputFormat = format; break }
            }
            require(selected >= 0 && inputFormat != null) { "File tidak memiliki track audio." }
            extractor.selectTrack(selected)
            val sourceFormat = inputFormat!!
            val mime = sourceFormat.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(sourceFormat, null, null, 0)
            codec.start()
            var inputDone = false
            var outputDone = false
            var sampleRate = sourceFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            var pcmEncoding = android.media.AudioFormat.ENCODING_PCM_16BIT
            RandomAccessFile(nativePcm, "rw").use { out ->
                out.setLength(0L)
                val info = MediaCodec.BufferInfo()
                while (!outputDone) {
                    if (!inputDone) {
                        val inputIndex = codec.dequeueInputBuffer(10000)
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
                    when (val outputIndex = codec.dequeueOutputBuffer(info, 10000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val format = codec.outputFormat
                            if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) pcmEncoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            require(pcmEncoding in setOf(
                                android.media.AudioFormat.ENCODING_PCM_8BIT,
                                android.media.AudioFormat.ENCODING_PCM_16BIT,
                                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,
                                android.media.AudioFormat.ENCODING_PCM_32BIT,
                                android.media.AudioFormat.ENCODING_PCM_FLOAT
                            )) { "Format PCM decoder belum didukung: $pcmEncoding" }
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (outputIndex >= 0) {
                            val buffer = codec.getOutputBuffer(outputIndex)!!
                            if (info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val data = ByteArray(info.size)
                                buffer.get(data)
                                out.write(convertToStereoPcm16(data, channels, pcmEncoding))
                            }
                            outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }
            val nativeFrames = nativePcm.length() / 4L
            require(nativeFrames > 0L && sampleRate > 0) { "Audio kosong atau format tidak didukung." }
            if (sampleRate == targetSampleRate) {
                nativePcm.copyTo(destination, overwrite = true)
            } else {
                resample(nativePcm, destination, sampleRate, targetSampleRate)
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
            nativePcm.delete()
        }
    }

    /** Converts PCM 8/16/24/32-bit integer or float and any channel count to stereo PCM16. */
    internal fun convertToStereoPcm16(data: ByteArray, channels: Int, encoding: Int): ByteArray {
        require(channels > 0) { "Jumlah kanal PCM tidak valid." }
        val bytesPerSample = when (encoding) {
            android.media.AudioFormat.ENCODING_PCM_8BIT -> 1
            android.media.AudioFormat.ENCODING_PCM_16BIT -> 2
            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            android.media.AudioFormat.ENCODING_PCM_32BIT,
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> error("Format PCM tidak didukung: $encoding")
        }
        val bytesPerFrame = channels.toLong() * bytesPerSample
        require(data.size.toLong() % bytesPerFrame == 0L) { "Data PCM terpotong di tengah frame." }
        val frames = (data.size.toLong() / bytesPerFrame).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val output = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        fun readSample(): Float = when (encoding) {
            android.media.AudioFormat.ENCODING_PCM_8BIT -> ((input.get().toInt() and 0xFF) - 128) / 128f
            android.media.AudioFormat.ENCODING_PCM_16BIT -> input.short / 32768f
            android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                val b0 = input.get().toInt() and 0xFF
                val b1 = input.get().toInt() and 0xFF
                val b2 = input.get().toInt()
                val value = (b2 shl 16) or (b1 shl 8) or b0
                (if (value and 0x800000 != 0) value or -0x1000000 else value) / 8388608f
            }
            android.media.AudioFormat.ENCODING_PCM_32BIT -> (input.int / 2147483648.0).toFloat()
            android.media.AudioFormat.ENCODING_PCM_FLOAT -> input.float.coerceIn(-1f, 1f)
            else -> 0f
        }
        fun toPcm16(value: Float): Short =
            (value.coerceIn(-1f, 1f) * 32768f).toInt().coerceIn(-32768, 32767).toShort()
        repeat(frames) {
            var left = 0f; var right = 0f
            var leftCount = 0; var rightCount = 0
            repeat(channels) { channel ->
                val value = readSample()
                if (channel % 2 == 0) { left += value; leftCount++ }
                else { right += value; rightCount++ }
            }
            left = if (leftCount > 0) left / leftCount else 0f
            right = if (rightCount > 0) right / rightCount else left
            output.putShort(toPcm16(left))
            output.putShort(toPcm16(right))
        }
        return output.array()
    }

    internal fun resamplePcm16StereoFile(source: File, destination: File, sourceRate: Int, targetRate: Int) {
        require(sourceRate > 0 && targetRate in setOf(44100, 48000, 96000))
        require(source.exists() && source.length() >= 4L && source.length() % 4L == 0L) {
            "File PCM stereo kosong atau terpotong."
        }
        resample(source, destination, sourceRate, targetRate)
    }

    private fun resample(source: File, destination: File, sourceRate: Int, targetRate: Int) {
        require(sourceRate > 0 && targetRate > 0)
        val sourceFrames = source.length() / 4L
        require(sourceFrames > 0L) { "File PCM tidak memiliki frame audio." }
        val targetFrames = (sourceFrames.toDouble() * targetRate / sourceRate).toLong().coerceAtLeast(1L)
        RandomAccessFile(source, "r").use { input ->
            RandomAccessFile(destination, "rw").use { output ->
                output.setLength(0L)
                val block = 4096
                var outFrame = 0L
                while (outFrame < targetFrames) {
                    val count = min(block.toLong(), targetFrames - outFrame).toInt()
                    val firstSource = floor(outFrame.toDouble() * sourceRate / targetRate).toLong()
                    val lastSource = floor((outFrame + count - 1L).toDouble() * sourceRate / targetRate).toLong() + 1L
                    val sourceCount = (lastSource - firstSource + 1L).coerceAtLeast(1L).toInt()
                    val raw = ByteArray(sourceCount * 4)
                    input.seek(firstSource * 4L)
                    val available = min(raw.size.toLong(), source.length() - firstSource * 4L).toInt()
                    if (available > 0) input.readFully(raw, 0, available)
                    val samples = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                    val pcm = ShortArray(sourceCount * 2)
                    for (i in 0 until sourceCount * 2) pcm[i] = samples.short
                    val result = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until count) {
                        val position = (outFrame + i).toDouble() * sourceRate / targetRate - firstSource
                        val index = position.toInt().coerceIn(0, sourceCount - 1)
                        val globalIndex = firstSource + index
                        val next = if (globalIndex >= sourceFrames - 1L) index else (index + 1).coerceAtMost(sourceCount - 1)
                        val fraction = if (globalIndex >= sourceFrames - 1L) 0f else (position - index).toFloat()
                        for (channel in 0..1) {
                            val a = pcm[index * 2 + channel].toFloat()
                            val b = pcm[next * 2 + channel].toFloat()
                            result.putShort((a + (b - a) * fraction).toInt().coerceIn(-32768, 32767).toShort())
                        }
                    }
                    output.write(result.array())
                    outFrame += count
                }
            }
        }
    }
}

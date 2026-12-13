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
    fun decodeTo44100Stereo(context: Context, uri: Uri, destination: File) {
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
            var channels = sourceFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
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
                            if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                            val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                            require(encoding == android.media.AudioFormat.ENCODING_PCM_16BIT) { "Decoder mengeluarkan PCM bukan 16-bit." }
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (outputIndex >= 0) {
                            val buffer = codec.getOutputBuffer(outputIndex)!!
                            if (info.size > 0) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val data = ByteArray(info.size)
                                buffer.get(data)
                                val input = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                                val output = ByteBuffer.allocate((data.size / (channels * 2)) * 4).order(ByteOrder.LITTLE_ENDIAN)
                                while (input.remaining() >= channels * 2) {
                                    val left = input.short
                                    val right = if (channels == 2) input.short else left
                                    output.putShort(left)
                                    output.putShort(right)
                                }
                                out.write(output.array(), 0, output.position())
                            }
                            outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }
            val nativeFrames = nativePcm.length() / 4L
            require(nativeFrames > 0L && sampleRate > 0) { "Audio kosong atau format tidak didukung." }
            if (sampleRate == 44100) {
                nativePcm.copyTo(destination, overwrite = true)
            } else {
                resample(nativePcm, destination, sampleRate, 44100)
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
            nativePcm.delete()
        }
    }

    private fun resample(source: File, destination: File, sourceRate: Int, targetRate: Int) {
        val sourceFrames = source.length() / 4L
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
                        val next = (index + 1).coerceAtMost(sourceCount - 1)
                        val fraction = (position - index).toFloat()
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

package com.aidjremixstudio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-track, bounded-memory SCNet separation.
 * Input is decoded to a temporary PCM file, then processed in fixed 7.8 s
 * model windows with a 1 s overlap/crossfade. Model input is always 44.1 kHz.
 */
object StemSeparationProcessor {
     // Keep this order aligned with official SCNet default sources: drums, bass, other, vocals.
    private val names = listOf("drums.wav", "bass.wav", "other-instruments.wav", "vocals.wav")
    private const val OVERLAP_SECONDS = 1.0

    private data class Decoded(val file: File, val sampleRate: Int, val channels: Int, val frames: Long)

    fun mixerStemFiles(context: Context): List<File> {
        val dir = File(context.filesDir, "stem_mixer")
        return listOf("drums.pcm", "bass.pcm", "other-instruments.pcm", "vocals.pcm").map { File(dir, it) }
    }

    suspend fun exportFullTrackZip(
        context: Context,
        source: Uri,
        destination: Uri,
        onProgress: (Int) -> Unit = {}
    ) = withContext(Dispatchers.IO) {
            val model = StemModelManager.modelFile(context)
            check(model.exists() && model.length() == StemModelManager.MODEL_BYTES) {
                "Unduh dan periksa model SCNet terlebih dahulu."
            }
            val decoded = decodeToPcmFile(context, source)
            val stemFiles = Array(4) { File.createTempFile("aidj_stem_$it", ".pcm", context.cacheDir) }
            try {
                val env = OrtEnvironment.getEnvironment()
                val options = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setInterOpNumThreads(1)
                }
                val session = env.createSession(model.absolutePath, options)
                try {
                    separateWholeTrack(decoded, stemFiles, env, session, onProgress)
                    // Keep a local copy for the four-channel mixer after ZIP export.
                    val mixerDir = File(context.filesDir, "stem_mixer").apply { mkdirs() }
                    names.forEachIndexed { index, name ->
                        stemFiles[index].copyTo(File(mixerDir, name.removeSuffix(".wav") + ".pcm"), overwrite = true)
                    }
                    File(mixerDir, "duration_frames.txt").writeText(decoded.frames.toString())
                    val output = context.contentResolver.openOutputStream(destination, "w")
                        ?: error("Tidak dapat membuka lokasi ekspor.")
                    ZipOutputStream(BufferedOutputStream(output)).use { zip ->
                        names.forEachIndexed { index, name ->
                            zip.putNextEntry(ZipEntry(name))
                            writeWavHeader(zip, decoded.frames)
                            FileInputStream(stemFiles[index]).use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                        zip.putNextEntry(ZipEntry("README.txt"))
                        zip.write(("AI DJ REMIX STUDIO - SCNet full-track stems\n" +
                            "Seluruh lagu diproses per segmen dengan overlap crossfade 1 detik.\n" +
                            "Input: ${decoded.sampleRate} Hz, ${decoded.channels} channel; model internal: 44100 Hz stereo.\n" +
                            "Stem order follows official SCNet: drums, bass, other instruments, vocals.\n" +
                            "Pemrosesan dilakukan lokal di perangkat.\n").toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                } finally {
                    session.close()
                    options.close()
                }
            } finally {
                decoded.file.delete()
                stemFiles.forEach { it.delete() }
            }
        }

    private suspend fun decodeToPcmFile(context: Context, uri: Uri): Decoded {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val pcmFile = File.createTempFile("aidj_source_", ".pcm", context.cacheDir)
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                if ((candidate.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                    track = i
                    inputFormat = candidate
                    break
                }
            }
            require(track >= 0 && inputFormat != null) { "Audio tidak memiliki track yang dapat dibaca." }
            val declaredRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            require(declaredRate in 8000..192000) { "Sample rate tidak didukung: $declaredRate Hz." }
            extractor.selectTrack(track)
            codec = MediaCodec.createDecoderByType(inputFormat.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var sampleRate = declaredRate
            var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(channels in 1..2) { "Audio harus mono atau stereo." }
            var formatSeen = false
            var inputDone = false
            var outputDone = false
            FileOutputStream(pcmFile).use { pcmOut ->
                val info = MediaCodec.BufferInfo()
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()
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
                    when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFormat = codec.outputFormat
                            if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val encoding = if (outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            require(encoding == AudioFormat.ENCODING_PCM_16BIT && sampleRate in 8000..192000 && channels in 1..2) {
                                "Format hasil decoder tidak didukung: $sampleRate Hz, $channels channel, PCM=$encoding."
                            }
                            formatSeen = true
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (outputIndex >= 0) {
                            val buffer = codec.getOutputBuffer(outputIndex)!!
                            if (info.size > 0) {
                                val encoding = if (codec.outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                    codec.outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                                require(encoding == AudioFormat.ENCODING_PCM_16BIT) {
                                    "Decoder menghasilkan PCM selain 16-bit; belum didukung."
                                }
                                val frameBytes = channels * 2
                                require(info.size % frameBytes == 0) { "Data PCM decoder tidak sejajar per frame." }
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                buffer.get(bytes)
                                pcmOut.write(bytes)
                            }
                            outputDone = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
            }
            require(pcmFile.length() > 0L) { "Audio hasil decode kosong." }
            val frameBytes = channels * 2
            require(pcmFile.length() % frameBytes == 0L) { "Ukuran audio PCM tidak valid." }
            val frames = pcmFile.length() / frameBytes
            return Decoded(pcmFile, sampleRate, channels, frames)
        } catch (e: Exception) {
            pcmFile.delete()
            throw e
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    private suspend fun separateWholeTrack(
        decoded: Decoded,
        stemFiles: Array<File>,
        env: OrtEnvironment,
        session: OrtSession,
        onProgress: (Int) -> Unit
    ) {
        val segment = ScNetSpectralProcessor.SEGMENT_SAMPLES
        val overlap = (ScNetSpectralProcessor.SAMPLE_RATE * OVERLAP_SECONDS).toInt()
        val stride = segment - overlap
        val totalTargetFrames = (decoded.frames.toDouble() * ScNetSpectralProcessor.SAMPLE_RATE / decoded.sampleRate).roundToInt().toLong()
        require(totalTargetFrames > 0L) { "Durasi audio kosong." }

        RandomAccessFile(decoded.file, "r").use { input ->
            val outputs = Array(4) { FileOutputStream(stemFiles[it]) }
            try {
                var start = 0L
                var first = true
                var pending: Array<Array<FloatArray>>? = null
                while (start < totalTargetFrames) {
                    val (left, right) = readResampledSegment(input, decoded, start, segment)
                    val result = ScNetSpectralProcessor.runSegment(env, session, left, right)
                    val hasNext = start + stride < totalTargetFrames
                    val valid = minOf(segment.toLong(), totalTargetFrames - start).toInt()

                    if (first) {
                        val direct = if (hasNext) stride else valid
                        for (stem in 0 until 4) writeFrames(outputs[stem], result.stems[stem], 0, direct)
                        if (hasNext) pending = Array(4) { stem ->
                            Array(2) { channel -> result.stems[stem][channel].copyOfRange(stride, segment) }
                        }
                        first = false
                    } else {
                        val old = pending ?: error("Buffer crossfade tidak tersedia.")
                        val blendCount = minOf(overlap, valid)
                        val writeUntil = if (hasNext) stride else valid
                        for (stem in 0 until 4) {
                            writeCrossfade(outputs[stem], old[stem], result.stems[stem], blendCount)
                            if (writeUntil > overlap) writeFrames(outputs[stem], result.stems[stem], overlap, writeUntil)
                        }
                        if (hasNext) {
                            pending = Array(4) { stem ->
                                Array(2) { channel -> result.stems[stem][channel].copyOfRange(stride, segment) }
                            }
                        } else {
                            pending = null
                        }
                    }
                    start += stride
                    val percent = ((minOf(start, totalTargetFrames) * 100L) / totalTargetFrames).toInt()
                    onProgress(percent.coerceIn(0, 100))
                    currentCoroutineContext().ensureActive()
                }
            } finally {
                outputs.forEach { it.flush(); it.close() }
            }
        }
    }

    /**
     * Windowed-sinc resampler with anti-alias low-pass filtering.
     * A 32-tap Hann-windowed kernel is used for both up- and down-sampling.
     * Extra source context is read on both sides of each segment to avoid
     * introducing filter discontinuities at chunk boundaries.
     */
    private fun readResampledSegment(
        input: RandomAccessFile,
        decoded: Decoded,
        targetStart: Long,
        targetLength: Int
    ): Pair<FloatArray, FloatArray> {
        val ratio = decoded.sampleRate.toDouble() / ScNetSpectralProcessor.SAMPLE_RATE
        val radius = 16
        val firstSourcePosition = targetStart * ratio
        val sourceStart = (kotlin.math.floor(firstSourcePosition).toLong() - radius).coerceAtLeast(0L)
        val sourceEndExclusive = ceil(firstSourcePosition + targetLength * ratio).toLong() + radius + 2L
        val available = (minOf(sourceEndExclusive, decoded.frames) - sourceStart).coerceAtLeast(0L).toInt()
        val leftSource = FloatArray(available)
        val rightSource = FloatArray(available)
        if (available > 0) {
            val bytes = ByteArray(available * decoded.channels * 2)
            input.seek(sourceStart * decoded.channels * 2L)
            input.readFully(bytes)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until available) {
                val l = buffer.short / 32768f
                val r = if (decoded.channels == 2) buffer.short / 32768f else l
                leftSource[i] = l
                rightSource[i] = r
            }
        }

        val outL = FloatArray(targetLength)
        val outR = FloatArray(targetLength)
        val cutoff = minOf(1.0, 1.0 / ratio) * 0.94
        val firstPositionInBuffer = firstSourcePosition - sourceStart
        for (i in 0 until targetLength) {
            val position = firstPositionInBuffer + i * ratio
            val center = kotlin.math.floor(position).toInt()
            var sumWeight = 0.0
            var sumL = 0.0
            var sumR = 0.0
            val from = center - radius + 1
            val until = center + radius
            for (sampleIndex in from..until) {
                val distance = position - sampleIndex
                val normalized = distance / radius
                if (kotlin.math.abs(normalized) >= 1.0) continue
                val window = 0.5 + 0.5 * cos(PI * normalized)
                val x = cutoff * distance
                val sinc = if (kotlin.math.abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                val weight = cutoff * sinc * window
                val localIndex = sampleIndex
                if (localIndex in 0 until available) {
                    sumL += leftSource[localIndex] * weight
                    sumR += rightSource[localIndex] * weight
                    sumWeight += weight
                }
            }
            if (kotlin.math.abs(sumWeight) > 1e-9) {
                outL[i] = (sumL / sumWeight).toFloat()
                outR[i] = (sumR / sumWeight).toFloat()
            }
        }
        return outL to outR
    }

    private fun writeFrames(out: FileOutputStream, stem: Array<FloatArray>, from: Int, until: Int) {
        val bytes = ByteArray((until - from) * 4)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in from until until) {
            buffer.putShort((stem[0][i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
            buffer.putShort((stem[1][i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        }
        out.write(bytes)
    }

    private fun writeCrossfade(out: FileOutputStream, old: Array<FloatArray>, current: Array<FloatArray>, count: Int) {
        val bytes = ByteArray(count * 4)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            val t = if (count <= 1) 1f else i.toFloat() / (count - 1)
            for (channel in 0..1) {
                val mixed = old[channel][i] * (1f - t) + current[channel][i] * t
                buffer.putShort((mixed.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
            }
        }
        out.write(bytes)
    }

    private fun writeWavHeader(zip: ZipOutputStream, frames: Long) {
        val dataBytes = frames * 4L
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
    }

    private fun le16(v: Int) = byteArrayOf((v and 255).toByte(), ((v shr 8) and 255).toByte())
    private fun le32(v: Long) = byteArrayOf(
        (v and 255).toByte(), ((v shr 8) and 255).toByte(),
        ((v shr 16) and 255).toByte(), ((v shr 24) and 255).toByte()
    )
}

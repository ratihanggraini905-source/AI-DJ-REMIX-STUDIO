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
        limiterEnabled: Boolean = true,
        sourceBpm: Float = 120f,
        targetBpm: Float = 120f,
        beatEnabled: Boolean = false,
        beatStyle: String = "Basic",
        beatLevel: Float = 0.55f,
        performanceMode: String = "Off",
        performanceAmount: Float = 0.75f,
        filterMode: String = "Off",
        filterDepth: Float = 0.65f,
        echoMode: String = "Off",
        echoDepth: Float = 0.35f,
        eqLowDb: Float = 0f,
        eqMidDb: Float = 0f,
        eqHighDb: Float = 0f,
        compressorAmount: Float = 0f,
        limiterCeilingDb: Float = -1f,
        outputGainDb: Float = 0f,
        arrangementGenre: String = "DJ Remix",
        outputSampleRate: Int = 44100
    ) = withContext(Dispatchers.IO) {
        require(outputSampleRate in setOf(44100, 48000, 96000)) { "Sample rate output tidak didukung." }
        require(files.size == 4 && files.all { it.exists() && it.length() >= 4L && it.length() % 4L == 0L }) {
            "Empat stem harus berupa PCM stereo 16-bit lengkap."
        }
        val originalFrames = files.minOf { it.length() / 4L }
        require(originalFrames > 0L) { "Stem kosong." }
        val speed = (targetBpm.coerceIn(70f, 180f) / sourceBpm.coerceIn(70f, 180f)).toDouble().coerceIn(0.5, 2.0)
        val temporaryStems = mutableListOf<File>()
        val mixFiles = try {
            val normalized = if (outputSampleRate == 44100) files else files.mapIndexed { index, input ->
                val converted = File.createTempFile("dj_export_rate_${index}_", ".pcm", context.cacheDir)
                temporaryStems.add(converted)
                AudioPcmDecoder.resamplePcm16StereoFile(input, converted, 44100, outputSampleRate)
                converted
            }
            if (kotlin.math.abs(speed - 1.0) <= 0.005) normalized else normalized.mapIndexed { index, input ->
                val stretched = File.createTempFile("dj_export_wsola_${index}_", ".pcm", context.cacheDir)
                temporaryStems.add(stretched)
                PitchPreservingTimeStretch.process(input, stretched, speed, outputSampleRate)
                stretched
            }
        } catch (error: Throwable) {
            temporaryStems.forEach { it.delete() }
            throw error
        }
        try {
        val sourceFrames = mixFiles.minOf { it.length() / 4L }
        val frames = sourceFrames
        require(frames > 0L && frames * 4L <= 0xFFFFFFFFL - 36L) { "Durasi terlalu panjang untuk WAV standar." }
        val output = context.contentResolver.openOutputStream(destination, "w") ?: error("Tidak dapat membuka lokasi ekspor.")
        BufferedOutputStream(output).use { out ->
            writeHeader(out, frames, outputSampleRate)
            val readers = mixFiles.map { RandomAccessFile(it, "r") }
            try {
                val framesPerBlock = 4096
                val samplesPerBlock = framesPerBlock * 2
                val source = Array(4) { ShortArray(samplesPerBlock * 3 + 8) }
                val bytes = ByteArray(samplesPerBlock * 2)
                val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                var outputFrame = 0L
                val filterLeft = DjFilterEngine()
                val filterRight = DjFilterEngine()
                val echoLeft = DjEchoEngine()
                val echoRight = DjEchoEngine()
                val eqLeft = DjEqualizerEngine()
                val eqRight = DjEqualizerEngine()
                val masteringLeft = DjMasteringEngine()
                val masteringRight = DjMasteringEngine()
                var remaining = frames
                val gains = FloatArray(4) { volumes.getOrElse(it) { 0f }.coerceIn(0f, 1f) }
                val muted = BooleanArray(4) { mutes.getOrElse(it) { false } }
                while (remaining > 0L) {
                    val blockFrames = minOf(framesPerBlock.toLong(), remaining).toInt()
                    val sourceStart = outputFrame
                    val sourceEnd = minOf(sourceFrames, outputFrame + blockFrames + 1L)
                    val sourceFramesNeeded = (sourceEnd - sourceStart).coerceAtLeast(0L).toInt()
                    for (stem in 0 until 4) {
                        val raw = ByteArray(sourceFramesNeeded * 4)
                        readers[stem].seek(sourceStart * 4L)
                        readers[stem].readFully(raw)
                        val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until sourceFramesNeeded * 2) source[stem][i] = input.short
                    }
                    buffer.clear()
                    for (frame in 0 until blockFrames) {
                        val progress = ((outputFrame + frame).toFloat() / frames.toFloat()).coerceIn(0f, 1f)
                        val section = DjArrangementTimeline.at(progress, arrangementGenre)
                        val sourcePosition = (outputFrame + frame) - sourceStart
                        val sourceIndex = sourcePosition.toInt().coerceIn(0, (sourceFramesNeeded - 1).coerceAtLeast(0))
                        val fraction = (sourcePosition - sourceIndex).toFloat()
                        val nextIndex = (sourceIndex + 1).coerceAtMost((sourceFramesNeeded - 1).coerceAtLeast(0))
                        for (channel in 0..1) {
                            var mixed = 0f
                            for (stem in 0 until 4) {
                                if (!muted[stem] && (solo < 0 || solo == stem)) {
                                    val a = source[stem][sourceIndex * 2 + channel].toFloat()
                                    val b = source[stem][nextIndex * 2 + channel].toFloat()
                                    mixed += (a + (b - a) * fraction) * gains[stem]
                                }
                            }
                            if (beatEnabled) mixed += DjBeatEngine.sample(outputFrame + frame, outputSampleRate, targetBpm, beatStyle) * (beatLevel.coerceIn(0f, 1f) * section.beatMultiplier) * 32767f
                            mixed = DjBeatEngine.applyPerformance(mixed, outputFrame + frame, outputSampleRate, targetBpm, performanceMode, performanceAmount)
                            val filter = if (channel == 0) filterLeft else filterRight
                            mixed = filter.process(mixed, outputFrame + frame, frames, outputSampleRate, targetBpm, filterMode, filterDepth)
                            val echo = if (channel == 0) echoLeft else echoRight
                            mixed = echo.process(mixed, outputSampleRate, targetBpm, echoMode, echoDepth)
                            val eq = if (channel == 0) eqLeft else eqRight
                            mixed = eq.process(mixed, outputSampleRate, eqLowDb, eqMidDb, eqHighDb)
                            val mastering = if (channel == 0) masteringLeft else masteringRight
                            val transitionGain = DjAutoTransitionEngine.gainAt(outputFrame + frame, frames, outputSampleRate, targetBpm, arrangementGenre)
                            val finalSample = mastering.process(mixed * masterVolume.coerceIn(0f, 1f) * section.mixGain * transitionGain, outputSampleRate, compressorAmount, limiterEnabled, limiterCeilingDb, outputGainDb)
                            buffer.putShort(finalSample.toInt().toShort())
                        }
                    }
                    out.write(bytes, 0, blockFrames * 4)
                    outputFrame += blockFrames
                    remaining -= blockFrames
                }
            } finally {
                readers.forEach { try { it.close() } catch (_: Exception) {} }
            }
        }
        } finally {
            temporaryStems.forEach { try { it.delete() } catch (_: Exception) {} }
        }
    }

    private fun writeHeader(out: java.io.OutputStream, frames: Long, sampleRate: Int) {
        val dataBytes = frames * 4L
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(le32(36L + dataBytes))
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.write(le32(16))
        out.write(le16(1))
        out.write(le16(2))
        out.write(le32(sampleRate.toLong()))
        out.write(le32(sampleRate.toLong() * 4L))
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

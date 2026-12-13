package com.aidjremixstudio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Local four-stem PCM mixer. Controls can be changed while playback is running. */
class StemMixerPlayer {
    private val stopped = AtomicBoolean(false)
    @Volatile private var volumes = floatArrayOf(0.85f, 0.85f, 0.85f, 0.85f)
    @Volatile private var mutes = booleanArrayOf(false, false, false, false)
    @Volatile private var solo = -1
    @Volatile private var masterVolume = 0.90f
    @Volatile private var limiterEnabled = true
    @Volatile private var speedRatio = 1.0
    @Volatile private var targetTempo = 120f
    @Volatile private var beatEnabled = false
    @Volatile private var beatStyle = "Basic"
    @Volatile private var beatLevel = 0.55f
    @Volatile private var performanceMode = "Off"
    @Volatile private var performanceAmount = 0.75f
    @Volatile private var filterMode = "Off"
    @Volatile private var filterDepth = 0.65f
    @Volatile private var echoMode = "Off"
    @Volatile private var echoDepth = 0.35f
    @Volatile private var eqLowDb = 0f
    @Volatile private var eqMidDb = 0f
    @Volatile private var eqHighDb = 0f
    @Volatile private var compressorAmount = 0f
    @Volatile private var limiterCeilingDb = -1f
    @Volatile private var outputGainDb = 0f
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    fun updateMix(volumeValues: List<Float>, muteValues: List<Boolean>, soloIndex: Int, masterVolume: Float = 0.90f, limiterEnabled: Boolean = true, sourceBpm: Float = 120f, targetBpm: Float = 120f) {
        volumes = FloatArray(4) { volumeValues.getOrElse(it) { 0f }.coerceIn(0f, 1f) }
        mutes = BooleanArray(4) { muteValues.getOrElse(it) { false } }
        solo = soloIndex
        this.masterVolume = masterVolume.coerceIn(0f, 1f)
        this.limiterEnabled = limiterEnabled
        this.speedRatio = targetBpm.coerceIn(70f, 180f).toDouble() / sourceBpm.coerceIn(70f, 180f).toDouble()
        this.targetTempo = targetBpm.coerceIn(70f, 180f)
    }

    fun start(files: List<File>, volumeValues: List<Float>, muteValues: List<Boolean>, soloIndex: Int, masterVolume: Float = 0.90f, limiterEnabled: Boolean = true, sourceBpm: Float = 120f, targetBpm: Float = 120f, beatEnabled: Boolean = false, beatStyle: String = "Basic", beatLevel: Float = 0.55f, performanceMode: String = "Off", performanceAmount: Float = 0.75f, filterMode: String = "Off", filterDepth: Float = 0.65f, echoMode: String = "Off", echoDepth: Float = 0.35f, eqLowDb: Float = 0f, eqMidDb: Float = 0f, eqHighDb: Float = 0f, compressorAmount: Float = 0f, limiterCeilingDb: Float = -1f, outputGainDb: Float = 0f, arrangementGenre: String = "DJ Remix", onFinished: () -> Unit) {
        require(files.size == 4 && files.all { it.exists() && it.length() >= 4L }) { "Empat file stem belum lengkap." }
        updateMix(volumeValues, muteValues, soloIndex, masterVolume, limiterEnabled, sourceBpm, targetBpm)
        updateBeat(beatEnabled, beatStyle, beatLevel)
        updatePerformance(performanceMode, performanceAmount)
        updateFilter(filterMode, filterDepth)
        updateEcho(echoMode, echoDepth)
        updateEqualizer(eqLowDb, eqMidDb, eqHighDb)
        updateMastering(compressorAmount, limiterCeilingDb, outputGainDb)
        stopped.set(false)
        val minBuffer = AudioTrack.getMinBufferSize(
            44100,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        require(minBuffer > 0) { "Perangkat tidak mendukung output audio 44.1 kHz." }
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minBuffer * 2, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = audioTrack
        audioTrack.play()
        worker = Thread {
            val temporaryStems = mutableListOf<File>()
            var readers: List<RandomAccessFile> = emptyList()
            try {
                // Render WSOLA stems once before playback. This keeps the pitch stable at the selected BPM.
                val requestedSpeed = speedRatio.coerceIn(0.5, 2.0)
                val playbackFiles = if (kotlin.math.abs(requestedSpeed - 1.0) > 0.005) {
                    files.mapIndexed { index, input ->
                        if (stopped.get()) throw InterruptedException("Playback dihentikan.")
                        val stretched = File.createTempFile("dj_wsola_${index}_", ".pcm", input.parentFile)
                        temporaryStems.add(stretched)
                        PitchPreservingTimeStretch.process(input, stretched, requestedSpeed, 44100)
                        stretched
                    }
                } else files
                readers = playbackFiles.map { RandomAccessFile(it, "r") }
                val framesPerBlock = 4096
                val shortsPerBlock = framesPerBlock * 2
                val source = Array(4) { ShortArray(shortsPerBlock * 3 + 8) }
                val output = ShortArray(shortsPerBlock)
                val sourceFrames = playbackFiles.minOf { it.length() / 4L }
                var outputFrame = 0L
                val filterLeft = DjFilterEngine()
                val filterRight = DjFilterEngine()
                val echoLeft = DjEchoEngine()
                val echoRight = DjEchoEngine()
                val eqLeft = DjEqualizerEngine()
                val eqRight = DjEqualizerEngine()
                val masteringLeft = DjMasteringEngine()
                val masteringRight = DjMasteringEngine()
                val totalOutputFrames = sourceFrames
                while (!stopped.get() && outputFrame < totalOutputFrames) {
                    val currentSpeed = 1.0
                    val remainingOutputFrames = totalOutputFrames - outputFrame
                    if (remainingOutputFrames <= 0L) break
                    val readFrames = minOf(framesPerBlock.toLong(), remainingOutputFrames).toInt()
                    val sourceStart = outputFrame
                    val sourceEnd = minOf(sourceFrames, outputFrame + readFrames + 1L)
                    val sourceCount = (sourceEnd - sourceStart).coerceAtLeast(0L).toInt()
                    for (i in 0 until 4) {
                        val bytes = ByteArray(sourceCount * 4)
                        readers[i].seek(sourceStart * 4L)
                        readers[i].readFully(bytes)
                        for (j in 0 until sourceCount * 2) {
                            val lo = bytes[j * 2].toInt() and 0xff
                            val hi = bytes[j * 2 + 1].toInt()
                            source[i][j] = ((hi shl 8) or lo).toShort()
                        }
                    }
                    val gains = volumes
                        val mutedNow = mutes
                        val soloNow = solo
                        val masterNow = masterVolume
                        val limiterNow = limiterEnabled
                        for (frame in 0 until readFrames) {
                            val sourcePosition = (outputFrame + frame) * currentSpeed - sourceStart
                            val sourceIndex = sourcePosition.toInt().coerceIn(0, (sourceCount - 1).coerceAtLeast(0))
                            val fraction = (sourcePosition - sourceIndex).toFloat()
                            val nextIndex = (sourceIndex + 1).coerceAtMost((sourceCount - 1).coerceAtLeast(0))
                            for (channel in 0..1) {
                                var mixed = 0f
                                for (stem in 0 until 4) {
                                    if (!mutedNow[stem] && (soloNow < 0 || soloNow == stem)) {
                                        val a = source[stem][sourceIndex * 2 + channel].toFloat()
                                        val b = source[stem][nextIndex * 2 + channel].toFloat()
                                        mixed += (a + (b - a) * fraction) * gains[stem]
                                    }
                                }
                                if (beatEnabled) mixed += DjBeatEngine.sample(outputFrame + frame, 44100, targetTempo, beatStyle) * beatLevel * 32767f
                                mixed = DjBeatEngine.applyPerformance(mixed, outputFrame + frame, 44100, targetTempo, performanceMode, performanceAmount)
                                val filter = if (channel == 0) filterLeft else filterRight
                                mixed = filter.process(mixed, outputFrame + frame, totalOutputFrames, 44100, targetTempo, filterMode, filterDepth)
                                val echo = if (channel == 0) echoLeft else echoRight
                                mixed = echo.process(mixed, 44100, targetTempo, echoMode, echoDepth)
                                val eq = if (channel == 0) eqLeft else eqRight
                                mixed = eq.process(mixed, 44100, eqLowDb, eqMidDb, eqHighDb)
                                val mastering = if (channel == 0) masteringLeft else masteringRight
                                val mastered = mastering.process(mixed * masterNow, 44100, this@StemMixerPlayer.compressorAmount, limiterNow, limiterCeilingDb, outputGainDb)
                                val transitionGain = DjAutoTransitionEngine.gainAt(outputFrame + frame, totalOutputFrames, 44100, targetTempo, arrangementGenre)
                                val finalSample = mastered * transitionGain
                                output[frame * 2 + channel] = finalSample.roundToInt().toShort()
                            }
                        }
                        var offset = 0
                        val totalShorts = readFrames * 2
                        while (offset < totalShorts && !stopped.get()) {
                            val written = audioTrack.write(output, offset, totalShorts - offset)
                            if (written <= 0) break
                            offset += written
                        }
                    outputFrame += readFrames
                }
            } catch (_: Exception) {
                // The UI owns status; stop and release safely on any device audio failure.
            } finally {
                readers.forEach { try { it.close() } catch (_: Exception) {} }
                temporaryStems.forEach { try { it.delete() } catch (_: Exception) {} }
                try { audioTrack.pause(); audioTrack.flush(); audioTrack.stop() } catch (_: Exception) {}
                audioTrack.release()
                track = null
                onFinished()
            }
        }.apply { name = "StemMixerPlayback"; start() }
    }

    fun updateBeat(enabled: Boolean, style: String, level: Float) {
        beatEnabled = enabled
        beatStyle = style
        beatLevel = level.coerceIn(0f, 1f)
    }

    fun updatePerformance(mode: String, amount: Float) {
        performanceMode = mode
        performanceAmount = amount.coerceIn(0f, 1f)
    }

    fun updateFilter(mode: String, depth: Float) {
        filterMode = mode
        filterDepth = depth.coerceIn(0f, 1f)
    }

    fun updateEcho(mode: String, depth: Float) {
        echoMode = mode
        echoDepth = depth.coerceIn(0f, 1f)
    }

    fun updateEqualizer(lowDb: Float, midDb: Float, highDb: Float) {
        eqLowDb = lowDb.coerceIn(-12f, 12f)
        eqMidDb = midDb.coerceIn(-12f, 12f)
        eqHighDb = highDb.coerceIn(-12f, 12f)
    }

    fun updateMastering(compressor: Float, ceilingDb: Float, outputGain: Float) {
        compressorAmount = compressor.coerceIn(0f, 100f)
        limiterCeilingDb = ceilingDb.coerceIn(-6f, -1f)
        outputGainDb = outputGain.coerceIn(-6f, 6f)
    }

    fun stop() {
        stopped.set(true)
        try { track?.pause() } catch (_: Exception) {}
        try { track?.flush() } catch (_: Exception) {}
        try { worker?.join(500) } catch (_: Exception) {}
        worker = null
    }
}

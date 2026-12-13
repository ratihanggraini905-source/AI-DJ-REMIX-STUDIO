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
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    fun updateMix(volumeValues: List<Float>, muteValues: List<Boolean>, soloIndex: Int, masterVolume: Float = 0.90f, limiterEnabled: Boolean = true) {
        volumes = FloatArray(4) { volumeValues.getOrElse(it) { 0f }.coerceIn(0f, 1f) }
        mutes = BooleanArray(4) { muteValues.getOrElse(it) { false } }
        solo = soloIndex
        this.masterVolume = masterVolume.coerceIn(0f, 1f)
        this.limiterEnabled = limiterEnabled
    }

    fun start(files: List<File>, volumeValues: List<Float>, muteValues: List<Boolean>, soloIndex: Int, masterVolume: Float = 0.90f, limiterEnabled: Boolean = true, onFinished: () -> Unit) {
        require(files.size == 4 && files.all { it.exists() && it.length() >= 4L }) { "Empat file stem belum lengkap." }
        updateMix(volumeValues, muteValues, soloIndex, masterVolume, limiterEnabled)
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
            val readers = files.map { RandomAccessFile(it, "r") }
            try {
                val framesPerBlock = 4096
                val shortsPerBlock = framesPerBlock * 2
                val source = Array(4) { ShortArray(shortsPerBlock) }
                val output = ShortArray(shortsPerBlock)
                var remainingFrames = files.minOf { it.length() / 4L }
                while (!stopped.get() && remainingFrames > 0L) {
                    val readFrames = minOf(framesPerBlock.toLong(), remainingFrames).toInt()
                    for (i in 0 until 4) {
                        val bytes = ByteArray(readFrames * 4)
                        readers[i].readFully(bytes)
                        for (j in 0 until readFrames * 2) {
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
                            for (channel in 0..1) {
                                var mixed = 0f
                                for (stem in 0 until 4) {
                                    if (!mutedNow[stem] && (soloNow < 0 || soloNow == stem)) {
                                        mixed += source[stem][frame * 2 + channel] * gains[stem]
                                    }
                                }
                                val mastered = mixed * masterNow
                                val finalSample = if (limiterNow) mastered.coerceIn(-32700f, 32700f) else mastered.coerceIn(-32768f, 32767f)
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
                    remainingFrames -= readFrames
                }
            } catch (_: Exception) {
                // The UI owns status; stop and release safely on any device audio failure.
            } finally {
                readers.forEach { try { it.close() } catch (_: Exception) {} }
                try { audioTrack.pause(); audioTrack.flush(); audioTrack.stop() } catch (_: Exception) {}
                audioTrack.release()
                track = null
                onFinished()
            }
        }.apply { name = "StemMixerPlayback"; start() }
    }

    fun stop() {
        stopped.set(true)
        try { track?.pause() } catch (_: Exception) {}
        try { track?.flush() } catch (_: Exception) {}
        try { worker?.join(500) } catch (_: Exception) {}
        worker = null
    }
}

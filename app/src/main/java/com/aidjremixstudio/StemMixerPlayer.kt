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
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    fun updateMix(volumeValues: List<Float>, muteValues: List<Boolean>, soloIndex: Int) {
        volumes = FloatArray(4) { volumeValues.getOrElse(it) { 0f }.coerceIn(0f, 1f) }
        mutes = BooleanArray(4) { muteValues.getOrElse(it) { false } }
        solo = soloIndex
    }

    fun start(files: List<File>, volumeValues: List<Float>, muteValues: List<Boolean>, soloIndex: Int, onFinished: () -> Unit) {
        require(files.size == 4 && files.all { it.exists() && it.length() >= 4L }) { "Empat file stem belum lengkap." }
        updateMix(volumeValues, muteValues, soloIndex)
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
                var done = false
                while (!stopped.get() && !done) {
                    var readFrames = Int.MAX_VALUE
                    for (i in 0 until 4) {
                        val bytes = ByteArray(shortsPerBlock * 2)
                        val count = readers[i].read(bytes)
                        if (count < 0) {
                            readFrames = 0
                            break
                        }
                        val usable = count / 4
                        readFrames = minOf(readFrames, usable)
                        for (j in 0 until usable * 2) {
                            val lo = bytes[j * 2].toInt() and 0xff
                            val hi = bytes[j * 2 + 1].toInt()
                            source[i][j] = ((hi shl 8) or lo).toShort()
                        }
                    }
                    if (readFrames <= 0) {
                        done = true
                    } else {
                        val gains = volumes
                        val mutedNow = mutes
                        val soloNow = solo
                        for (frame in 0 until readFrames) {
                            for (channel in 0..1) {
                                var mixed = 0f
                                for (stem in 0 until 4) {
                                    if (!mutedNow[stem] && (soloNow < 0 || soloNow == stem)) {
                                        mixed += source[stem][frame * 2 + channel] * gains[stem]
                                    }
                                }
                                output[frame * 2 + channel] = mixed.coerceIn(-32768f, 32767f).roundToInt().toShort()
                            }
                        }
                        var offset = 0
                        val totalShorts = readFrames * 2
                        while (offset < totalShorts && !stopped.get()) {
                            val written = audioTrack.write(output, offset, totalShorts - offset)
                            if (written <= 0) { done = true; break }
                            offset += written
                        }
                    }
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

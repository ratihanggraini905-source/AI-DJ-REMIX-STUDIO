package com.aidjremixstudio

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri

/**
 * Two-deck live preview. Both decks are prepared before playback and mixed
 * with equal-power crossfader gains. This is real-time playback, not file export.
 */
class LiveDualTrackPlayer(
    private val context: Context,
    private val trackA: Uri,
    private val trackB: Uri
) {
    private var deckA: MediaPlayer? = null
    private var deckB: MediaPlayer? = null
    var isPrepared: Boolean = false
        private set
    var isPlaying: Boolean = false
        private set
    private var crossfade: Float = 0f

    fun prepare() {
        release()
        val a = MediaPlayer()
        val b = MediaPlayer()
        try {
            a.setDataSource(context, trackA)
            b.setDataSource(context, trackB)
            a.setVolume(1f, 1f)
            b.setVolume(0f, 0f)
            a.isLooping = false
            b.isLooping = false
            a.prepare()
            b.prepare()
            deckA = a
            deckB = b
            isPrepared = true
            applyCrossfade(0f)
        } catch (error: Exception) {
            try { a.release() } catch (_: Exception) {}
            try { b.release() } catch (_: Exception) {}
            deckA = null
            deckB = null
            isPrepared = false
            throw error
        }
    }

    fun play() {
        check(isPrepared) { "Kedua deck belum siap." }
        val a = deckA ?: error("Deck A tidak tersedia.")
        val b = deckB ?: error("Deck B tidak tersedia.")
        if (a.isPlaying) a.pause()
        if (b.isPlaying) b.pause()
        if (a.currentPosition >= a.duration) a.seekTo(0)
        if (b.currentPosition >= b.duration) b.seekTo(0)
        a.start()
        b.start()
        isPlaying = true
    }

    fun pause() {
        try { deckA?.pause() } catch (_: Exception) {}
        try { deckB?.pause() } catch (_: Exception) {}
        isPlaying = false
    }

    fun applyCrossfade(value: Float) {
        crossfade = value.coerceIn(0f, 1f)
        val angle = crossfade * (Math.PI / 2.0)
        val gainA = kotlin.math.cos(angle).toFloat()
        val gainB = kotlin.math.sin(angle).toFloat()
        deckA?.setVolume(gainA, gainA)
        deckB?.setVolume(gainB, gainB)
    }

    fun stop() {
        pause()
        try { deckA?.seekTo(0) } catch (_: Exception) {}
        try { deckB?.seekTo(0) } catch (_: Exception) {}
    }

    fun release() {
        try { deckA?.release() } catch (_: Exception) {}
        try { deckB?.release() } catch (_: Exception) {}
        deckA = null
        deckB = null
        isPrepared = false
        isPlaying = false
    }
}

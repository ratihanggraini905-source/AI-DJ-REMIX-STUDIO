package com.aidjremixstudio

import android.media.AudioFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPcmDecoderTest {
    @Test
    fun monoPcm16IsDuplicatedToStereo() {
        val mono = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(12000).putShort((-12000).toShort()).array()

        val stereo = AudioPcmDecoder.convertToStereoPcm16(
            mono, 1, AudioFormat.ENCODING_PCM_16BIT
        )
        val samples = ByteBuffer.wrap(stereo).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(8, stereo.size)
        assertEquals(12000.toShort(), samples.short)
        assertEquals(12000.toShort(), samples.short)
        assertEquals((-12000).toShort(), samples.short)
        assertEquals((-12000).toShort(), samples.short)
    }

    @Test
    fun stereoPcm16PreservesLeftAndRightChannels() {
        val input = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1000).putShort((-2000).toShort()).array()

        val output = AudioPcmDecoder.convertToStereoPcm16(
            input, 2, AudioFormat.ENCODING_PCM_16BIT
        )
        val samples = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(1000.toShort(), samples.short)
        assertEquals((-2000).toShort(), samples.short)
    }

    @Test
    fun incompletePcmFrameIsRejected() {
        try {
            AudioPcmDecoder.convertToStereoPcm16(
                byteArrayOf(1, 2, 3), 2, AudioFormat.ENCODING_PCM_16BIT
            )
            throw AssertionError("Expected incomplete PCM frame to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: stereo PCM16 requires four bytes per frame.
        }
    }

    @Test
    fun floatPcmIsConvertedToStereoPcm16() {
        val input = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0.5f).putFloat(-0.5f).array()
        val output = AudioPcmDecoder.convertToStereoPcm16(
            input, 2, AudioFormat.ENCODING_PCM_FLOAT
        )
        val samples = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16384.toShort(), samples.short)
        assertEquals((-16384).toShort(), samples.short)
    }

    @Test
    fun resamplerWritesExpectedFrameCountFor96Khz() {
        val source = File.createTempFile("dj_pcm_96_test_", ".pcm")
        val target = File.createTempFile("dj_pcm_96_out_", ".pcm")
        try {
            val data = ByteBuffer.allocate(441 * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(441) { data.putShort(2000).putShort((-2000).toShort()) }
            source.writeBytes(data.array())

            AudioPcmDecoder.resamplePcm16StereoFile(source, target, 44100, 96000)

            assertEquals(960L * 4L, target.length())
            val first = ByteBuffer.wrap(target.readBytes(), 0, 4).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(2000.toShort(), first.short)
            assertEquals((-2000).toShort(), first.short)
        } finally {
            source.delete()
            target.delete()
        }
    }

    @Test
    fun resamplerRejectsIncompleteStereoFrame() {
        val source = File.createTempFile("dj_pcm_bad_", ".pcm")
        val target = File.createTempFile("dj_pcm_bad_out_", ".pcm")
        try {
            source.writeBytes(byteArrayOf(1, 2, 3))
            try {
                AudioPcmDecoder.resamplePcm16StereoFile(source, target, 44100, 48000)
                throw AssertionError("Expected incomplete PCM frame to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected: stereo PCM16 frame is exactly four bytes.
            }
        } finally {
            source.delete()
            target.delete()
        }
    }

    @Test
    fun timeStretchProducesExpectedDurationForFasterTempo() {
        val source = File.createTempFile("dj_wsola_source_", ".pcm")
        val target = File.createTempFile("dj_wsola_target_", ".pcm")
        try {
            val data = ByteBuffer.allocate(4410 * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(4410) { frame ->
                val sample = (12000.0 * kotlin.math.sin(2.0 * Math.PI * frame / 100.0)).toInt().toShort()
                data.putShort(sample).putShort(sample)
            }
            source.writeBytes(data.array())

            PitchPreservingTimeStretch.process(source, target, 1.25, 44100)

            assertEquals(3528L * 4L, target.length())
        } finally {
            source.delete()
            target.delete()
        }
    }

    @Test
    fun resamplerWritesExpectedFrameCountFor48Khz() {
        val source = File.createTempFile("dj_pcm_test_", ".pcm")
        val target = File.createTempFile("dj_pcm_out_", ".pcm")
        try {
            val data = ByteBuffer.allocate(441 * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(441) { data.putShort(1000).putShort((-1000).toShort()) }
            source.writeBytes(data.array())

            AudioPcmDecoder.resamplePcm16StereoFile(source, target, 44100, 48000)

            assertEquals(480L * 4L, target.length())
            assertTrue(target.length() > 0L)
            val lastFrame = ByteBuffer.wrap(target.readBytes(), (480 - 1) * 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(1000.toShort(), lastFrame.short)
            assertEquals((-1000).toShort(), lastFrame.short)
        } finally {
            source.delete()
            target.delete()
        }
    }
}

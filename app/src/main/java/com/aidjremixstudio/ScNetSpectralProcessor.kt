package com.aidjremixstudio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * SCNet spectral front/back end matching export_scnet_core.py.
 * One fixed model segment only; caller is responsible for chunking long tracks.
 */
internal object ScNetSpectralProcessor {
    const val SAMPLE_RATE = 44100
    const val SEGMENT_SAMPLES = 343980
    private const val FFT_SIZE = 4096
    private const val HOP = 1024
    private const val BINS = 2049
    private const val FRAMES = 338
    private const val EPS = 1e-5f
    private val WINDOW = DoubleArray(FFT_SIZE) { i -> 0.5 - 0.5 * cos(2.0 * PI * i / FFT_SIZE) }

    data class Result(val stems: Array<Array<FloatArray>>, val padding: Int)

    fun runSegment(
        env: OrtEnvironment,
        session: OrtSession,
        left: FloatArray,
        right: FloatArray
    ): Result {
        require(left.size == SEGMENT_SAMPLES && right.size == SEGMENT_SAMPLES) {
            "SCNet memerlukan segmen stereo sepanjang $SEGMENT_SAMPLES sampel."
        }
        val padding = paddingFor(SEGMENT_SAMPLES)
        val spec = FloatArray(4 * BINS * FRAMES)
        stftChannel(left, spec, 0, padding)
        stftChannel(right, spec, 2 * BINS * FRAMES, padding)

        var sum = 0.0
        for (v in spec) sum += v
        val mean = (sum / spec.size).toFloat()
        var squares = 0.0
        for (v in spec) {
            val d = v - mean
            squares += d * d
        }
        val std = sqrt(squares / (spec.size - 1)).toFloat()
        val divisor = EPS + std
        for (i in spec.indices) spec[i] = (spec[i] - mean) / divisor

        val input = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(spec), longArrayOf(1, 4, BINS.toLong(), FRAMES.toLong())
        )
        val output = try {
            session.run(mapOf("mix_spec" to input)).use { result ->
                val tensor = result.get("stems_spec") as? OnnxTensor
                    ?: error("SCNet tidak menghasilkan stems_spec.")
                try {
                    val shape = (tensor.info as ai.onnxruntime.TensorInfo).shape
                    check(shape.contentEquals(longArrayOf(1, 4, 4, BINS.toLong(), FRAMES.toLong()))) {
                        "Dimensi output SCNet tidak cocok: ${shape.contentToString()}"
                    }
                    val buffer = tensor.floatBuffer
                    val values = FloatArray(4 * 4 * BINS * FRAMES)
                    buffer.get(values)
                    values
                } finally { tensor.close() }
            }
        } finally { input.close() }

        val stems = Array(4) { stem ->
            Array(2) { channel ->
                val base = (stem * 4 + channel * 2) * BINS * FRAMES
                val imagBase = base + BINS * FRAMES
                val frames = Array(FRAMES) { frame ->
                    val re = DoubleArray(FFT_SIZE)
                    val im = DoubleArray(FFT_SIZE)
                    for (bin in 0 until BINS) {
                        val r = output[base + bin * FRAMES + frame] * divisor + mean
                        val q = output[imagBase + bin * FRAMES + frame] * divisor + mean
                        re[bin] = r.toDouble()
                        im[bin] = q.toDouble()
                        if (bin in 1 until FFT_SIZE / 2) {
                            re[FFT_SIZE - bin] = r.toDouble()
                            im[FFT_SIZE - bin] = -q.toDouble()
                        }
                    }
                    fft(re, im, inverse = true)
                    DoubleArray(FFT_SIZE) { i ->
                        re[i] / sqrt(FFT_SIZE.toDouble()) * WINDOW[i]
                    }
                }
                val paddedLength = SEGMENT_SAMPLES + padding
                val accum = DoubleArray(paddedLength + FFT_SIZE)
                val envelope = DoubleArray(paddedLength + FFT_SIZE)
                for (f in 0 until FRAMES) {
                    val start = f * HOP
                    val frame = frames[f]
                    for (i in 0 until FFT_SIZE) {
                        accum[start + i] += frame[i]
                        val w = WINDOW[i]
                        envelope[start + i] += w * w
                    }
                }
                val centered = FloatArray(paddedLength)
                for (i in centered.indices) {
                    val index = i + FFT_SIZE / 2
                    centered[i] = (accum[index] / envelope[index].coerceAtLeast(1e-10)).toFloat()
                }
                centered.copyOf(SEGMENT_SAMPLES)
            }
        }
        return Result(stems, padding)
    }

    private fun paddingFor(length: Int): Int {
        var padding = HOP - length % HOP
        if (((length + padding) / HOP) % 2 == 0) padding += HOP
        check((length + padding) / HOP + 1 == FRAMES) {
            "Panjang segmen tidak menghasilkan $FRAMES frame."
        }
        return padding
    }

    private fun stftChannel(input: FloatArray, target: FloatArray, base: Int, padding: Int) {
        val paddedLength = input.size + padding
        val padded = FloatArray(paddedLength)
        input.copyInto(padded)
        // Match torch.stft(center=True, pad_mode='reflect').
        val centered = FloatArray(paddedLength + FFT_SIZE)
        for (i in centered.indices) {
            val source = i - FFT_SIZE / 2
            val reflected = when {
                source < 0 -> -source
                source >= paddedLength -> 2 * paddedLength - 2 - source
                else -> source
            }.coerceIn(0, paddedLength - 1)
            centered[i] = padded[reflected]
        }
        val re = DoubleArray(FFT_SIZE)
        val im = DoubleArray(FFT_SIZE)
        val scale = 1.0 / sqrt(FFT_SIZE.toDouble())
        for (frame in 0 until FRAMES) {
            val start = frame * HOP
            for (i in 0 until FFT_SIZE) {
                re[i] = centered[start + i] * WINDOW[i]
                im[i] = 0.0
            }
            fft(re, im, inverse = false)
            for (bin in 0 until BINS) {
                val index = base + bin * FRAMES + frame
                target[index] = (re[bin] * scale).toFloat()
                target[base + BINS * FRAMES + bin * FRAMES + frame] =
                    (im[bin] * scale).toFloat()
            }
        }
    }

    /** In-place radix-2 FFT. Forward is negative phase; inverse is positive phase. */
    private fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val angle = (if (inverse) 2.0 else -2.0) * PI / len
            val wLenR = cos(angle)
            val wLenI = kotlin.math.sin(angle)
            var start = 0
            while (start < n) {
                var wr = 1.0
                var wi = 0.0
                for (k in 0 until len / 2) {
                    val even = start + k
                    val odd = even + len / 2
                    val vr = re[odd] * wr - im[odd] * wi
                    val vi = re[odd] * wi + im[odd] * wr
                    re[odd] = re[even] - vr
                    im[odd] = im[even] - vi
                    re[even] += vr
                    im[even] += vi
                    val nextWr = wr * wLenR - wi * wLenI
                    wi = wr * wLenI + wi * wLenR
                    wr = nextWr
                }
                start += len
            }
            len = len shl 1
        }
    }
}

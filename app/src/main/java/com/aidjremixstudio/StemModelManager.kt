package com.aidjremixstudio

import android.content.Context
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.TensorInfo
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads and verifies the SCNet ONNX model.
 * The model is stored locally; no audio is uploaded.
 * Includes an end-to-end synthetic waveform test for STFT/ONNX/iSTFT.
 */
object StemModelManager {
    const val MODEL_BYTES = 52_271_228L
    private const val MODEL_URL =
        "https://github.com/demixr/scnet-executorch/releases/download/v0.1.2/scnet_cpu.onnx"
    private const val MODEL_SHA256 =
        "f2c050b7264d2b2401497beb712c26a50e6162dfb951041060f23f84929d600e"

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "ai_models"), "scnet_cpu.onnx")

    fun isDownloaded(context: Context): Boolean {
        val file = modelFile(context)
        return file.exists() && file.length() == MODEL_BYTES
    }

    suspend fun download(
        context: Context,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val target = modelFile(context)
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            requestMethod = "GET"
            instanceFollowRedirects = true
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) {
                "Download server returned HTTP ${connection.responseCode}"
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: MODEL_BYTES
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        onProgress(((copied * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
            check(partial.length() == MODEL_BYTES) {
                "Ukuran model tidak sesuai. Unduhan mungkin terputus."
            }
            val digest = MessageDigest.getInstance("SHA-256")
            partial.inputStream().buffered().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual.equals(MODEL_SHA256, ignoreCase = true)) {
                "Pemeriksaan keamanan model gagal (SHA-256 tidak cocok)."
            }
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) { "Tidak dapat menyimpan model ke penyimpanan aplikasi." }
            target
        } catch (error: Exception) {
            partial.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    suspend fun verifyRuntime(context: Context): String = withContext(Dispatchers.IO) {
        val file = modelFile(context)
        check(file.exists() && file.length() == MODEL_BYTES) { "Model belum diunduh." }
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        val session = env.createSession(file.absolutePath, options)
        try {
            check(session.inputInfo.containsKey("mix_spec")) {
                "Nama input model tidak sesuai: mix_spec tidak ditemukan."
            }
            check(session.outputInfo.containsKey("stems_spec")) {
                "Nama output model tidak sesuai: stems_spec tidak ditemukan."
            }

            // End-to-end synthetic audio probe: waveform -> STFT -> ONNX -> iSTFT.
            // This checks the integrated pipeline, not separation quality on real songs.
            val segmentLength = ScNetSpectralProcessor.SEGMENT_SAMPLES
            val left = FloatArray(segmentLength)
            val right = FloatArray(segmentLength)
            for (i in 0 until segmentLength) {
                val time = i.toDouble() / ScNetSpectralProcessor.SAMPLE_RATE
                left[i] = (0.06 * kotlin.math.sin(2.0 * Math.PI * 440.0 * time) +
                    0.02 * kotlin.math.sin(2.0 * Math.PI * 880.0 * time)).toFloat()
                right[i] = (0.05 * kotlin.math.sin(2.0 * Math.PI * 330.0 * time) +
                    0.015 * kotlin.math.sin(2.0 * Math.PI * 660.0 * time)).toFloat()
            }
            val probe = ScNetSpectralProcessor.runSegment(env, session, left, right)
            check(probe.stems.size == 4 && probe.stems.all { it.size == 2 }) {
                "Pipeline tidak menghasilkan empat stem stereo."
            }
            var totalEnergy = 0.0
            for (stem in probe.stems) for (channel in stem) for (sample in channel) {
                check(sample.isFinite()) { "Pipeline menghasilkan nilai NaN atau tak hingga." }
                totalEnergy += sample.toDouble() * sample
            }
            check(totalEnergy > 1e-8) { "Hasil pipeline audio kosong." }
            "Model SCNet dan pipeline STFT/ONNX/iSTFT lulus uji audio sintetis. Kualitas pemisahan lagu nyata tetap perlu diuji di perangkat."
        } finally {
            session.close()
            options.close()
        }
    }
}

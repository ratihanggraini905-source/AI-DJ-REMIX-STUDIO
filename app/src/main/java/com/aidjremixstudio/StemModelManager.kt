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
 * Model inference + STFT/ISTFT separation pipeline is a separate integration step.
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

            // Deterministic non-zero spectral probe validates graph execution,
            // output dimensions, and numerical stability.
            val inputData = FloatArray(4 * 2049 * 338) { index ->
                val phase = (index % 2049).toFloat() / 2049f
                (kotlin.math.sin(index * 0.0017) * 0.03 +
                    kotlin.math.cos(phase * 6.28318f) * 0.01).toFloat()
            }
            val input = OnnxTensor.createTensor(
                env, FloatBuffer.wrap(inputData), longArrayOf(1, 4, 2049, 338)
            )
            try {
                session.run(mapOf("mix_spec" to input)).use { result ->
                    val output = result.get("stems_spec") as? OnnxTensor
                        ?: error("Model tidak menghasilkan tensor stems_spec.")
                    try {
                        val shape = (output.info as TensorInfo).shape
                        check(shape.contentEquals(longArrayOf(1, 4, 4, 2049, 338))) {
                            "Bentuk output model tidak sesuai: ${shape.contentToString()}"
                        }
                        val values = output.floatBuffer
                        var nonZero = 0
                        while (values.hasRemaining()) {
                            val value = values.get()
                            check(value.isFinite()) { "Model menghasilkan nilai NaN atau tak hingga." }
                            if (kotlin.math.abs(value) > 1e-8f) nonZero++
                        }
                        check(nonZero > 0) { "Keluaran inferensi kosong." }
                    } finally { output.close() }
                }
            } finally { input.close() }
            "Model SCNet lulus uji inferensi numerik ONNX. Pipeline STFT/ISTFT audio masih perlu diintegrasikan."
        } finally {
            session.close()
            options.close()
        }
    }
}

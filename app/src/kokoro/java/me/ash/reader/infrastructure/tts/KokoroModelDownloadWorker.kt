package me.ash.reader.infrastructure.tts

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import timber.log.Timber

@HiltWorker
class KokoroModelDownloadWorker
@AssistedInject
constructor(
    @Assisted private val context: Context,
    @Assisted params: WorkerParameters,
    private val okHttpClient: OkHttpClient,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val modelDir = File(context.filesDir, SherpaKokoroTtsBackend.MODEL_DIR)
            val archive = File(context.cacheDir, "kokoro-model.tar.bz2")
            val staging = File(context.cacheDir, "kokoro-model-staging")
            try {
                if (availableBytes(context.filesDir) < MIN_FREE_BYTES) {
                    return@withContext failure("Not enough free storage (need about 800 MB)")
                }
                staging.deleteRecursively()
                staging.mkdirs()
                download(archive)
                extract(archive, staging)
                if (!validate(staging)) {
                    return@withContext failure("Kokoro model files are incomplete")
                }
                modelDir.deleteRecursively()
                modelDir.parentFile?.mkdirs()
                if (!staging.renameTo(modelDir)) {
                    staging.copyRecursively(modelDir, overwrite = true)
                    staging.deleteRecursively()
                }
                archive.delete()
                Result.success()
            } catch (th: Throwable) {
                if (th is kotlinx.coroutines.CancellationException) throw th
                Timber.tag(TAG).e(th, "Kokoro model download failed")
                staging.deleteRecursively()
                failure(th.message ?: "Download failed")
            }
        }

    private suspend fun download(archive: File) {
        setProgress(workDataOf(STAGE to STAGE_DOWNLOADING, PROGRESS to 0))
        val request =
            Request.Builder()
                .url(SherpaKokoroTtsBackend.MODEL_URL)
                .header("User-Agent", "ReadYou-Kokoro-Model")
                .build()
        val call = okHttpClient.newCall(request)
        val job = coroutineContext[Job]
        val cancelHandle = job?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 } ?: MODEL_SIZE
                archive.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastProgress = -1
                FileOutputStream(archive).use { output ->
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        if (isStopped) throw IllegalStateException("Cancelled")
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                        if (percent != lastProgress) {
                            lastProgress = percent
                            setProgress(
                                workDataOf(STAGE to STAGE_DOWNLOADING, PROGRESS to percent)
                            )
                        }
                    }
                }
                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (sha256 != SherpaKokoroTtsBackend.MODEL_SHA256) {
                    throw IllegalStateException("Model checksum mismatch")
                }
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend fun extract(archive: File, staging: File) {
        setProgress(workDataOf(STAGE to STAGE_EXTRACTING))
        var extracted = 0
        TarArchiveInputStream(
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)))
            )
            .use { tar ->
                while (true) {
                    coroutineContext.ensureActive()
                    if (isStopped) throw IllegalStateException("Cancelled")
                    val entry = tar.nextEntry ?: break
                    val relative = entry.name.substringAfter('/', "")
                    if (relative.isBlank()) continue
                    val target = File(staging, relative)
                    if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                        throw IllegalStateException("Invalid model archive path")
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var read: Int
                            while (true) {
                                coroutineContext.ensureActive()
                                read = tar.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                        extracted++
                        if (extracted % 30 == 0) {
                            setProgress(
                                workDataOf(STAGE to STAGE_EXTRACTING, PROGRESS to extracted)
                            )
                        }
                    }
                }
            }
    }

    private fun validate(dir: File): Boolean {
        val required =
            listOf(
                "model.onnx",
                "tokens.txt",
                "voices.bin",
                "lexicon-us-en.txt",
                "espeak-ng-data/en_dict",
            )
        return required.all { File(dir, it).isFile }
    }

    private fun availableBytes(dir: File): Long {
        return runCatching { dir.usableSpace }.getOrDefault(Long.MAX_VALUE)
    }

    private fun failure(message: String): Result =
        Result.failure(workDataOf(ERROR to message))

    private companion object {
        const val TAG = "KokoroModelWorker"
        const val STAGE = "stage"
        const val PROGRESS = "progress"
        const val ERROR = "error"
        const val STAGE_DOWNLOADING = "downloading"
        const val STAGE_EXTRACTING = "extracting"
        const val MODEL_SIZE = 349_886_476L
        const val MIN_FREE_BYTES = 800L * 1024 * 1024
    }
}

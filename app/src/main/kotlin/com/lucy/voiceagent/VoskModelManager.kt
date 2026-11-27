package com.lucy.voiceagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import java.util.concurrent.TimeUnit

object VoskModelManager {

    private const val MODEL_NAME = "vosk-model-small-en-in-0.4"
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"

    suspend fun getOrFetchModelDir(
        context: Context,
        onProgress: (String) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val targetDir = File(context.filesDir, MODEL_NAME)
        if (targetDir.exists() && targetDir.isDirectory && targetDir.listFiles()?.isNotEmpty() == true) {
            return@withContext targetDir
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        val zipFile = File(context.filesDir, "$MODEL_NAME.zip")
        try {
            onProgress("Downloading offline model... 0%")
            val req = Request.Builder().url(MODEL_URL).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    onProgress("Model download error: HTTP ${resp.code}")
                    return@withContext null
                }

                val body = resp.body ?: return@withContext null
                val totalBytes = body.contentLength()
                val inputStream: InputStream = body.byteStream()
                val outputStream = FileOutputStream(zipFile)

                val buffer = ByteArray(8192)
                var bytesRead: Int
                var downloadedBytes: Long = 0
                var lastProgressPercent = -1

                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                    downloadedBytes += bytesRead
                    if (totalBytes > 0) {
                        val pct = ((downloadedBytes * 100) / totalBytes).toInt()
                        if (pct != lastProgressPercent) {
                            lastProgressPercent = pct
                            onProgress("Downloading offline model... $pct%")
                        }
                    }
                }
                outputStream.flush()
                outputStream.close()
                inputStream.close()
            }

            onProgress("Extracting offline model...")
            unzip(zipFile, context.filesDir)

            if (zipFile.exists()) {
                zipFile.delete()
            }

            if (targetDir.exists() && targetDir.isDirectory) {
                onProgress("Offline model ready")
                return@withContext targetDir
            }
        } catch (e: Exception) {
            Timber.e(e, "Error downloading or unzipping Vosk model")
            onProgress("Model setup error: ${e.message}")
            if (zipFile.exists()) {
                zipFile.delete()
            }
        }
        return@withContext null
    }

    private fun unzip(zipFile: File, targetDirectory: File) {
        val zipInputStream = ZipInputStream(zipFile.inputStream().buffered())
        zipInputStream.use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val file = File(targetDirectory, entry.name)
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    val outputStream = FileOutputStream(file).buffered()
                    outputStream.use { out ->
                        zis.copyTo(out)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}

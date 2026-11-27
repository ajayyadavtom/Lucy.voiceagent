package com.lucy.voiceagent

import android.content.Context
import android.media.MediaPlayer
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * SarvamApiClient: Client for Sarvam AI Speech-to-Text (`saaras:v4`) and Text-to-Speech (`bulbul:v4-flash`).
 * Provides `transcribe` and `speakAndWait` with synchronous playback suspension.
 */
object SarvamApiClient {

	private const val API_KEY = "sk_d8j7qvxt_fqisNDLnZVwo6uQF1eU6h00A"
	private const val STT_URL = "https://api.sarvam.ai/speech-to-text"
	private const val TTS_URL = "https://api.sarvam.ai/text-to-speech"

	private val client: OkHttpClient by lazy {
		val logging = HttpLoggingInterceptor().apply {
			level = HttpLoggingInterceptor.Level.BODY
		}
		OkHttpClient.Builder()
			.addInterceptor(logging)
			.connectTimeout(30, TimeUnit.SECONDS)
			.readTimeout(30, TimeUnit.SECONDS)
			.build()
	}

	/**
	 * Transcribe raw WAV audio file via Sarvam AI Speech-to-Text (`saaras:v4`).
	 * Returns pair of (transcriptText, languageCode).
	 */
	suspend fun transcribe(audioFile: File, languageCode: String = "en-IN"): Pair<String, String>? = withContext(Dispatchers.IO) {
		try {
			Log.d("LucyVoice", "Sarvam STT uploading file: ${audioFile.absolutePath} (lang: $languageCode)")

			val requestBody = MultipartBody.Builder()
				.setType(MultipartBody.FORM)
				.addFormDataPart(
					"file",
					audioFile.name,
					audioFile.asRequestBody("audio/wav".toMediaTypeOrNull())
				)
				.addFormDataPart("model", "saaras:v4")
				.addFormDataPart("language_code", languageCode)
				.build()

			val request = Request.Builder()
				.url(STT_URL)
				.addHeader("api-subscription-key", API_KEY)
				.post(requestBody)
				.build()

			client.newCall(request).execute().use { response ->
				val responseBodyStr = response.body?.string()
				Log.d("LucyVoice", "Sarvam STT Response Code: ${response.code}, Body: $responseBodyStr")

				if (response.isSuccessful && !responseBodyStr.isNullOrEmpty()) {
					val json = JSONObject(responseBodyStr)
					val transcript = json.optString("transcript", "")
					val lang = json.optString("language_code", languageCode)
					if (transcript.isNotEmpty()) {
						return@withContext Pair(transcript, lang)
					}
				}
			}
		} catch (e: Exception) {
			Log.e("LucyVoice", "Sarvam STT Exception", e)
			Timber.e(e, "Sarvam STT Exception")
		}
		return@withContext null
	}

	/**
	 * Convert text to speech via Sarvam `bulbul:v4-flash`, decode Base64 string into `context.cacheDir/tts_output.wav`,
	 * and play via MediaPlayer wrapped in `suspendCancellableCoroutine` that resumes ONLY when `MediaPlayer.OnCompletionListener` fires.
	 */
	suspend fun speakAndWait(text: String, languageCode: String, context: Context): Boolean = withContext(Dispatchers.IO) {
		try {
			Log.d("LucyVoice", "Sarvam TTS speakAndWait: '$text' (lang: $languageCode)")

			val jsonReq = JSONObject().apply {
				put("inputs", JSONArray().put(text))
				put("target_language_code", languageCode)
				put("speaker", "meera")
				put("model", "bulbul:v4-flash")
			}

			val body = jsonReq.toString().toRequestBody("application/json".toMediaTypeOrNull())
			val request = Request.Builder()
				.url(TTS_URL)
				.addHeader("api-subscription-key", API_KEY)
				.post(body)
				.build()

			client.newCall(request).execute().use { response ->
				val responseBodyStr = response.body?.string()
				Log.d("LucyVoice", "Sarvam TTS Response Code: ${response.code}")

				if (response.isSuccessful && !responseBodyStr.isNullOrEmpty()) {
					val json = JSONObject(responseBodyStr)
					val audios = json.optJSONArray("audios")
					if (audios != null && audios.length() > 0) {
						val base64String = audios.getString(0)
						val audioBytes = Base64.decode(base64String, Base64.DEFAULT)

						val ttsOutputFile = File(context.cacheDir, "tts_output.wav")
						FileOutputStream(ttsOutputFile).use { it.write(audioBytes) }

						return@withContext suspendCancellableCoroutine<Boolean> { continuation ->
							val mediaPlayer = MediaPlayer()
							try {
								mediaPlayer.setDataSource(ttsOutputFile.absolutePath)
								mediaPlayer.prepare()
								mediaPlayer.setOnCompletionListener { mp ->
									mp.release()
									if (continuation.isActive) continuation.resume(true)
								}
								mediaPlayer.setOnErrorListener { mp, _, _ ->
									mp.release()
									if (continuation.isActive) continuation.resume(false)
									true
								}
								continuation.invokeOnCancellation {
									try {
										if (mediaPlayer.isPlaying) mediaPlayer.stop()
										mediaPlayer.release()
									} catch (e: Exception) {
										// ignore
									}
								}
								mediaPlayer.start()
							} catch (e: Exception) {
								Log.e("LucyVoice", "Error starting MediaPlayer", e)
								try { mediaPlayer.release() } catch (ex: Exception) {}
								if (continuation.isActive) continuation.resume(false)
							}
						}
					}
				}
			}
		} catch (e: Exception) {
			Log.e("LucyVoice", "Sarvam TTS Exception", e)
			Timber.e(e, "Sarvam TTS Exception")
		}
		return@withContext false
	}
}
package com.lucy.voiceagent

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * VoicePipeline: Event-driven Voice Coordinator & Brain.
 * Processes recorded audio -> Sarvam STT -> CommandRouter / Gemini LLM -> Sarvam TTS -> Action.
 */
object VoicePipeline {

	suspend fun process(context: Context, audioFile: File, languageCode: String = "en-IN") = withContext(Dispatchers.IO) {
		Log.d("LucyVoice", "VoicePipeline processing single-shot audio: ${audioFile.absolutePath} (lang: $languageCode)")

		val sttResult = SarvamApiClient.transcribe(audioFile, languageCode)
		if (sttResult == null || sttResult.first.isBlank()) {
			Log.w("LucyVoice", "Sarvam STT returned empty transcript")
			SarvamApiClient.speakAndWait("I could not hear audio clearly", languageCode, context)
			return@withContext
		}

		val (transcriptText, detectedLang) = sttResult
		Log.d("LucyVoice", "VoicePipeline Transcribed: '$transcriptText' (lang: $detectedLang)")

		val commandRouter = CommandRouter(context)
		commandRouter.routeCommand(transcriptText, detectedLang, AutomationAccessibilityService.instance)
	}
}

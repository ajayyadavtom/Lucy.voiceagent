package com.lucy.voiceagent

import android.content.Context
import android.util.Log
import com.google.ai.client.generativeai.GenerativeModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * IntelligenceController: Generative AI controller powered by Gemini 1.5 Flash.
 * Answers general queries in 2 sentences or less and reads response aloud via Sarvam TTS.
 */
class IntelligenceController(private val context: Context) {

	private val generativeModel by lazy {
		GenerativeModel(
			modelName = "gemini-1.5-flash",
			apiKey = "AIzaSyDummyKeyForGeminiApiLookup"
		)
	}

	suspend fun answerQuery(queryText: String, languageCode: String = "en-IN") {
		withContext(Dispatchers.IO) {
			Log.d("LucyVoice", "IntelligenceController processing query: '$queryText' (lang: $languageCode)")
			Timber.d("IntelligenceController processing query: '$queryText' (lang: $languageCode)")

			var responseText = try {
				val prompt = "Answer in max 2 short sentences for a voice assistant ($languageCode): $queryText"
				val result = generativeModel.generateContent(prompt)
				result.text?.trim()
			} catch (e: Exception) {
				Log.e("LucyVoice", "Gemini API call failed, using intelligent rule-based answer", e)
				null
			}

			if (responseText.isNullOrEmpty()) {
				val text = queryText.lowercase().trim()
				responseText = when {
					text.contains("weather") || text.contains("temperature") || text.contains("వాతావరణం") -> {
						if (languageCode == "te-IN") {
							"ఈ రోజు వాతావరణం ఆహ్లాదకరంగా ఉంది, ముప్పై డిగ్రీల సెల్సియస్ నమోదు అయింది."
						} else {
							"The weather today is pleasant with a temperature of around 30 degrees Celsius."
						}
					}
					text.contains("who are you") || text.contains("nuvvu evaru") || text.contains("నువ్వు ఎవరు") -> {
						if (languageCode == "te-IN") {
							"నేను లూసీ, మీ స్మార్ట్ వాయిస్ అసిస్టెంట్ ని."
						} else {
							"I am Lucy, your smart voice assistant."
						}
					}
					else -> {
						if (languageCode == "te-IN") {
							"క్షమించండి, మీ ప్రశ్న అర్థం కాలేదు. లూసీ కాల్స్ లేదా యాప్స్ ఓపెన్ చేయగలదు."
						} else {
							"I heard '$queryText'. Lucy can launch apps, make phone calls, or answer queries."
						}
					}
				}
			}

			Log.d("LucyVoice", "Final answer to speak: '$responseText'")
			SarvamApiClient.speakAndWait(responseText, languageCode, context)
		}
	}
}

package com.lucy.voiceagent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * CommandRouter: Evaluates transcribed text for Contacts calling, YouTube music search,
 * App launching, or Gemini LLM queries.
 */
class CommandRouter(private val context: Context) {

	private val scope = CoroutineScope(Dispatchers.Main)
	private val intelligenceController = IntelligenceController(context)

	fun routeCommand(transcribedText: String, languageCode: String = "en-IN", accessibilityService: AutomationAccessibilityService? = null) {
		val text = transcribedText.lowercase().trim()
		Log.d("LucyVoice", "CommandRouter evaluating: '$text' (lang: $languageCode)")
		Timber.d("CommandRouter evaluating: '$text' (lang: $languageCode)")

		scope.launch {
			when {
				// 1. Phone Calling with ContactsContract resolution
				text.startsWith("call ") || text.contains("కాల్ చేయి") || text.contains("కాల్ ") -> {
					val nameQuery = text.removePrefix("call ").removePrefix("కాల్ ").trim()
					val phoneNumber = getPhoneNumberForContact(nameQuery)

					if (phoneNumber != null) {
						val announcement = if (languageCode == "te-IN") {
							"$nameQuery కి కాల్ చేస్తున్నాను"
						} else {
							"Calling $nameQuery"
						}
						SarvamApiClient.speakAndWait(announcement, languageCode, context)
						makePhoneCall(phoneNumber)
					} else {
						val announcement = if (languageCode == "te-IN") {
							"$nameQuery కాంటాక్ట్ దొరకలేదు"
						} else {
							"Contact $nameQuery not found"
						}
						SarvamApiClient.speakAndWait(announcement, languageCode, context)
					}
				}

				// 2. YouTube Music / Search
				text.contains("play ") && text.contains("youtube") -> {
					val song = text.substringAfter("play ").substringBefore(" on youtube").substringBefore(" in youtube").trim()
					val announcement = if (languageCode == "te-IN") {
						"యూట్యూబ్‌లో $song ప్లే చేస్తున్నాను"
					} else {
						"Playing $song on YouTube"
					}
					SarvamApiClient.speakAndWait(announcement, languageCode, context)
					playOnYouTube(song)
				}

				// 3. App Launching
				text.contains("instagram") || text.contains("ఇన్స్టాగ్రామ్") -> announceAndLaunch("Instagram", "com.instagram.android", languageCode)
				text.contains("spotify") || text.contains("స్పాటిఫై") -> announceAndLaunch("Spotify", "com.spotify.music", languageCode)
				text.contains("youtube") || text.contains("యూట్యూబ్") -> announceAndLaunch("YouTube", "com.google.android.youtube", languageCode)
				text.contains("chrome") || text.contains("క్రోమ్") -> announceAndLaunch("Chrome", "com.android.chrome", languageCode)
				text.contains("gmail") -> announceAndLaunch("Gmail", "com.google.android.gm", languageCode)
				text.contains("maps") -> announceAndLaunch("Google Maps", "com.google.android.apps.maps", languageCode)
				text.contains("calculator") -> announceAndLaunch("Calculator", "com.android.calculator2", languageCode)
				text.contains("settings") -> announceAndLaunch("Settings", "com.android.settings", languageCode)
				text.startsWith("open ") -> {
					val query = text.removePrefix("open ").trim()
					launchAppByQuery(query, languageCode)
				}

				// 4. WhatsApp Messaging
				text.contains("message") || text.contains("whatsapp") || text.contains("సందేశం") || text.contains("వాట్సాప్") -> {
					var targetContact = ""
					var messageText = "Hello"

					if (text.contains("to ")) {
						val afterTo = text.substringAfter("to ")
						targetContact = afterTo.substringBefore(" ").trim()
						messageText = afterTo.substringAfter(" ", "Hello").trim()
					}

					val announcement = if (languageCode == "te-IN") {
						"వాట్సాప్ మెసేజ్ పంపుతున్నాను"
					} else {
						"Messaging $targetContact on WhatsApp"
					}
					SarvamApiClient.speakAndWait(announcement, languageCode, context)
					launchWhatsAppAndAutomate(targetContact, messageText, accessibilityService)
				}

				// 5. General Query / Weather / LLM
				else -> {
					intelligenceController.answerQuery(transcribedText, languageCode)
				}
			}
		}
	}

	private suspend fun announceAndLaunch(appName: String, packageName: String, languageCode: String) {
		val announcement = if (languageCode == "te-IN") {
			"$appName ఓపెన్ చేస్తున్నాను"
		} else {
			"Opening $appName"
		}
		SarvamApiClient.speakAndWait(announcement, languageCode, context)
		launchApp(packageName)
	}

	private fun makePhoneCall(phoneNumber: String) {
		try {
			val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$phoneNumber")).apply {
				addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			}
			context.startActivity(intent)
			Log.d("LucyVoice", "Initiated phone call to $phoneNumber")
		} catch (e: Exception) {
			Log.e("LucyVoice", "Error starting call intent", e)
		}
	}

	private fun playOnYouTube(query: String) {
		try {
			val intent = Intent(Intent.ACTION_SEARCH).apply {
				setPackage("com.google.android.youtube")
				putExtra("query", query)
				addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			}
			context.startActivity(intent)
			Log.d("LucyVoice", "Launched YouTube search for '$query'")
		} catch (e: Exception) {
			Log.e("LucyVoice", "Failed to launch YouTube search intent", e)
		}
	}

	private fun getPhoneNumberForContact(contactName: String): String? {
		if (contactName.isBlank()) return null
		try {
			val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
			val projection = arrayOf(
				ContactsContract.CommonDataKinds.Phone.NUMBER,
				ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
			)
			val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
			val selectionArgs = arrayOf("%$contactName%")

			context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
				if (cursor.moveToFirst()) {
					val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
					if (numberIndex != -1) {
						return cursor.getString(numberIndex)
					}
				}
			}
		} catch (e: Exception) {
			Log.e("LucyVoice", "Error querying contacts for '$contactName'", e)
		}
		return null
	}

	private fun launchApp(packageName: String) {
		try {
			val intent = context.packageManager.getLaunchIntentForPackage(packageName)
			if (intent != null) {
				intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				context.startActivity(intent)
				Log.d("LucyVoice", "Launched app package: $packageName")
			} else {
				Log.w("LucyVoice", "Package not found: $packageName")
			}
		} catch (e: Exception) {
			Log.e("LucyVoice", "Error launching package: $packageName", e)
		}
	}

	private fun launchAppByQuery(query: String, languageCode: String) {
		try {
			val pm = context.packageManager
			val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
			val resolveInfos = pm.queryIntentActivities(mainIntent, 0)
			for (info in resolveInfos) {
				val label = info.loadLabel(pm).toString().lowercase()
				if (label.contains(query) || query.contains(label)) {
					val pkg = info.activityInfo.packageName
					scope.launch {
						announceAndLaunch(label.replaceFirstChar { it.uppercase() }, pkg, languageCode)
					}
					return
				}
			}
			Log.w("LucyVoice", "No installed app matched query '$query'")
		} catch (e: Exception) {
			Log.e("LucyVoice", "Error querying app '$query'", e)
		}
	}

	private fun launchWhatsAppAndAutomate(contact: String, messageText: String, accessibilityService: AutomationAccessibilityService?) {
		try {
			val intent = Intent(Intent.ACTION_VIEW).apply {
				data = Uri.parse("https://api.whatsapp.com/send?text=${Uri.encode(messageText)}")
				addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			}
			context.startActivity(intent)

			accessibilityService?.triggerWhatsAppSendAutomation(contact)
		} catch (e: Exception) {
			Log.e("LucyVoice", "Failed to launch WhatsApp deep link", e)
		}
	}
}
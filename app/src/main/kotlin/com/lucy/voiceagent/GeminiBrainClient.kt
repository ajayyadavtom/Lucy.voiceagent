package com.lucy.voiceagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.TimeUnit

sealed interface BrainResult {
    data class TextResponse(val text: String) : BrainResult
    data class FunctionCallResponse(val name: String, val args: Map<String, Any?>) : BrainResult
    data class ErrorResponse(val message: String) : BrainResult
}

class GeminiBrainClient(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    // Rolling history (user and model turns)
    private val history = mutableListOf<JSONObject>()

    fun getApiKey(): String {
        return LucyPrefs.getApiKey(context)
    }

    fun setApiKey(key: String) {
        LucyPrefs.setApiKey(context, key)
    }

    fun getSelectedModel(): String {
        return LucyPrefs.getSelectedModel(context)
    }

    fun setSelectedModel(model: String) {
        LucyPrefs.setSelectedModel(context, model)
    }

    fun clearHistory() {
        history.clear()
    }

    suspend fun testApiKey(rawKey: String): String = withContext(Dispatchers.IO) {
        val trimmedKey = rawKey.replace("\n", "").replace("\r", "").trim()
        if (trimmedKey.isBlank()) {
            return@withContext "Error: API Key is empty."
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"
        val bodyJson = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", "Reply OK")))
            }))
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", trimmedKey)
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val json = JSONObject(bodyString)
                    val text = json.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")
                    return@withContext "Connected! Response: ${text?.trim() ?: "OK"}"
                } else {
                    val errJson = try { JSONObject(bodyString) } catch (e: Exception) { null }
                    val errMsg = errJson?.optJSONObject("error")?.optString("message") ?: bodyString.take(200)
                    return@withContext "HTTP ${response.code}: $errMsg"
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Test API Key Network Error")
            return@withContext "Network Exception: ${e.localizedMessage}"
        }
    }

    suspend fun generateResponse(userPrompt: String): BrainResult = withContext(Dispatchers.IO) {
        val apiKey = getApiKey()
        if (apiKey.isBlank()) {
            return@withContext BrainResult.ErrorResponse("Gemini API key is not set. Please open Lucy dashboard and save your API key.")
        }

        val userTurn = JSONObject().apply {
            put("role", "user")
            put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
        }
        history.add(userTurn)

        while (history.size > 8) {
            history.removeAt(0)
        }

        val modelName = getSelectedModel()
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent"

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply {
                    put("text", "You are Lucy, a fast, sharp, natural, and friendly voice assistant for Android. " +
                            "Respond in 1 to 2 short, spoken sentences maximum. " +
                            "NEVER use markdown formatting, asterisks (*), hashtags (#), or bullet points in speech output. " +
                            "Understand English, Telugu, Kannada, and Hinglish naturally and reply in the user's spoken language. " +
                            "When the user requests a device action (like opening an app, setting timer/alarm, making calls, sending whatsapp, searching/playing, controlling device, clicking screen elements, or checking battery/time), ALWAYS invoke the appropriate function call tool.")
                }))
            })

            val contentsArray = JSONArray()
            for (turn in history) {
                contentsArray.put(turn)
            }
            put("contents", contentsArray)

            // Generation config with low temperature for reliable tool selection
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
            })

            // Tool config with AUTO mode
            put("toolConfig", JSONObject().apply {
                put("functionCallingConfig", JSONObject().apply {
                    put("mode", "AUTO")
                })
            })

            put("tools", JSONArray().put(JSONObject().apply {
                put("functionDeclarations", getFunctionDeclarations())
            }))
        }

        val requestBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(requestBody)
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string() ?: ""
                if (!response.isSuccessful) {
                    Timber.e("Gemini API HTTP Error %d: %s", response.code, bodyString)
                    if (response.code == 404 && modelName != "gemini-1.5-flash") {
                        setSelectedModel("gemini-1.5-flash")
                        return@withContext generateResponse(userPrompt)
                    }
                    val errJson = try { JSONObject(bodyString) } catch (e: Exception) { null }
                    val errMsg = errJson?.optJSONObject("error")?.optString("message") ?: "HTTP ${response.code}: ${bodyString.take(150)}"
                    return@withContext BrainResult.ErrorResponse("Gemini Error: $errMsg")
                }

                val jsonResponse = JSONObject(bodyString)
                val candidates = jsonResponse.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    return@withContext BrainResult.ErrorResponse("No response generated from Gemini")
                }

                val firstCandidate = candidates.getJSONObject(0)
                val content = firstCandidate.optJSONObject("content")
                val parts = content?.optJSONArray("parts")

                if (parts == null || parts.length() == 0) {
                    return@withContext BrainResult.ErrorResponse("Empty response from Gemini")
                }

                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.has("functionCall")) {
                        val fnObj = part.getJSONObject("functionCall")
                        val fnName = fnObj.getString("name")
                        val fnArgsObj = fnObj.optJSONObject("args") ?: JSONObject()
                        val argsMap = mutableMapOf<String, Any?>()
                        val keys = fnArgsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            argsMap[k] = fnArgsObj.get(k)
                        }

                        val modelTurn = JSONObject().apply {
                            put("role", "model")
                            put("parts", JSONArray().put(JSONObject().put("functionCall", fnObj)))
                        }
                        history.add(modelTurn)

                        return@withContext BrainResult.FunctionCallResponse(fnName, argsMap)
                    } else if (part.has("text")) {
                        val rawText = part.getString("text")
                        val cleanedText = stripMarkdown(rawText)

                        val modelTurn = JSONObject().apply {
                            put("role", "model")
                            put("parts", JSONArray().put(JSONObject().put("text", cleanedText)))
                        }
                        history.add(modelTurn)

                        return@withContext BrainResult.TextResponse(cleanedText)
                    }
                }

                return@withContext BrainResult.ErrorResponse("Unrecognized response format")
            }
        } catch (e: Exception) {
            Timber.e(e, "Gemini API Network Exception")
            return@withContext BrainResult.ErrorResponse("Network Error: ${e.localizedMessage}")
        }
    }

    private fun stripMarkdown(text: String): String {
        return text.replace(Regex("[*#_`~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun buildFunctionDeclaration(
        name: String,
        description: String,
        properties: JSONObject,
        required: JSONArray
    ): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("description", description)
            put("parameters", JSONObject().apply {
                put("type", "OBJECT")
                put("properties", properties)
                put("required", required)
            })
        }
    }

    private fun getFunctionDeclarations(): JSONArray {
        val list = JSONArray()

        // 1. open_app
        list.put(buildFunctionDeclaration(
            name = "open_app",
            description = "Fuzzy-matches installed apps via PackageManager and launches them instantly.",
            properties = JSONObject().apply {
                put("app_name", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Name of the app to launch (e.g. instagram, whatsapp, youtube, chrome, spotify, settings)")
                })
            },
            required = JSONArray().put("app_name")
        ))

        // 2. set_timer
        list.put(buildFunctionDeclaration(
            name = "set_timer",
            description = "Sets a countdown timer on the device.",
            properties = JSONObject().apply {
                put("seconds", JSONObject().apply {
                    put("type", "INTEGER")
                    put("description", "Duration in seconds (e.g., 5 minutes = 300, 10 seconds = 10)")
                })
                put("label", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Label for the timer")
                })
            },
            required = JSONArray().put("seconds")
        ))

        // 3. set_alarm
        list.put(buildFunctionDeclaration(
            name = "set_alarm",
            description = "Sets an alarm for a specific hour and minute.",
            properties = JSONObject().apply {
                put("hour", JSONObject().apply {
                    put("type", "INTEGER")
                    put("description", "Hour in 24-hour format (0 to 23)")
                })
                put("minutes", JSONObject().apply {
                    put("type", "INTEGER")
                    put("description", "Minute (0 to 59)")
                })
                put("label", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Alarm label or note")
                })
            },
            required = JSONArray().put("hour").put("minutes")
        ))

        // 4. make_phone_call
        list.put(buildFunctionDeclaration(
            name = "make_phone_call",
            description = "Resolves contact phone number and places a phone call.",
            properties = JSONObject().apply {
                put("contact_name", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Name of contact to call")
                })
            },
            required = JSONArray().put("contact_name")
        ))

        // 5. send_whatsapp_message
        list.put(buildFunctionDeclaration(
            name = "send_whatsapp_message",
            description = "Resolves contact phone number and opens WhatsApp deep link with message.",
            properties = JSONObject().apply {
                put("contact_name", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Name of the contact from address book")
                })
                put("message", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Message text to send")
                })
            },
            required = JSONArray().put("contact_name").put("message")
        ))

        // 6. search_or_play
        list.put(buildFunctionDeclaration(
            name = "search_or_play",
            description = "Searches or opens content on Google, YouTube, Google Maps navigation, or Spotify.",
            properties = JSONObject().apply {
                put("query", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Search query or destination")
                })
                put("platform", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "'google', 'youtube', 'maps_navigate', or 'spotify'")
                })
            },
            required = JSONArray().put("query").put("platform")
        ))

        // 7. device_control
        list.put(buildFunctionDeclaration(
            name = "device_control",
            description = "Controls device hardware, system settings, or global actions.",
            properties = JSONObject().apply {
                put("action", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "'flashlight_on', 'flashlight_off', 'volume_up', 'volume_down', 'mute', 'home', 'back', 'recents', 'notifications', 'screenshot', 'wifi_settings', 'bluetooth_settings', 'brightness_settings'")
                })
            },
            required = JSONArray().put("action")
        ))

        // 8. click_screen_element
        list.put(buildFunctionDeclaration(
            name = "click_screen_element",
            description = "Clicks a visible screen button or element matching specified target text.",
            properties = JSONObject().apply {
                put("target_text", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "Text or content description of the button/element to click")
                })
            },
            required = JSONArray().put("target_text")
        ))

        // 9. get_device_info
        list.put(buildFunctionDeclaration(
            name = "get_device_info",
            description = "Gets current device battery percentage or current time and date.",
            properties = JSONObject().apply {
                put("info_type", JSONObject().apply {
                    put("type", "STRING")
                    put("description", "'battery' or 'time_and_date'")
                })
            },
            required = JSONArray().put("info_type")
        ))

        return list
    }
}

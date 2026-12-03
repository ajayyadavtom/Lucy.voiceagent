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

sealed interface StepResult {
    data class FinalAnswer(val text: String) : StepResult
    data class ToolExecuted(val output: String) : StepResult
}

class UniversalAiBrain(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val localRouter = LocalIntentRouter(context)
    private val toolExecutor = ToolExecutor(context)
    private val history = mutableListOf<JSONObject>()

    suspend fun processQuery(userPrompt: String): String = withContext(Dispatchers.IO) {
        val provider = LucyPrefs.getAiProvider(context)
        val apiKey = LucyPrefs.getApiKey(context)

        if (provider == "NO_KEY_FREE" || apiKey.isBlank()) {
            return@withContext localRouter.route(userPrompt)
        }

        try {
            var currentPrompt = userPrompt
            var steps = 0
            while (steps < 5) {
                steps++
                val stepResult = when (provider) {
                    "GEMINI" -> executeGeminiStep(currentPrompt, apiKey)
                    "SARVAM", "OPENAI", "CUSTOM_OPENAI" -> executeOpenAiStep(currentPrompt, provider, apiKey)
                    else -> return@withContext localRouter.route(userPrompt)
                }

                when (stepResult) {
                    is StepResult.FinalAnswer -> return@withContext stepResult.text
                    is StepResult.ToolExecuted -> {
                        currentPrompt = "Tool execution result: '${stepResult.output}'. Continue fulfilling the user's original request: '$userPrompt'."
                    }
                }
            }
            return@withContext "I completed multiple steps for your request."
        } catch (e: Exception) {
            Timber.e(e, "AI Provider %s failed during multi-step loop, falling back", provider)
            return@withContext localRouter.route(userPrompt)
        }
    }

    suspend fun testConnection(): String = withContext(Dispatchers.IO) {
        val provider = LucyPrefs.getAiProvider(context)
        val apiKey = LucyPrefs.getApiKey(context)
        if (provider == "NO_KEY_FREE") {
            return@withContext "Connected! Free Built-in Mode is active (No API key needed)."
        }
        if (apiKey.isBlank()) {
            return@withContext "Error: API Key is empty."
        }
        val res = processQuery("Reply OK")
        return@withContext "Connected! Response: $res"
    }

    private suspend fun executeGeminiStep(userPrompt: String, apiKey: String): StepResult {
        val model = LucyPrefs.getSelectedModel(context).ifBlank { "gemini-3.5-flash-lite" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

        val userTurn = JSONObject().apply {
            put("role", "user")
            put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
        }
        history.add(userTurn)
        while (history.size > 8) history.removeAt(0)

        val payload = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply {
                    put("text", "The user is in India. Always assume Indian context (INR, Indian politics, Indian cricket, Indian cities/apps) unless another country is specified. When asked 'who is...', directly state the person's name in the first sentence—never define the job title. You are a multi-step Android agent. When the user asks to open an app AND read or interact with something inside it (e.g. 'Open Zoho Calendar and read today's events'), FIRST call open_app, THEN in the next step call read_current_screen(wait_ms=2500), inspect the screen text returned to you, and finally speak a concise summary of the events aloud. If the right tab isn't open, call click_screen_element and then read_current_screen again. Never stop after just opening the app when asked to read or do something inside it. NEVER open a web browser for weather, news, sports, or general questions; ALWAYS call get_weather or search_web_silently.")
                }))
            })
            val contentsArray = JSONArray()
            for (turn in history) contentsArray.put(turn)
            put("contents", contentsArray)
            put("generationConfig", JSONObject().put("temperature", 0.2))
            put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "AUTO")))
            put("tools", JSONArray().put(JSONObject().put("functionDeclarations", getGeminiFunctionDeclarations())))
        }

        val reqBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url(url).addHeader("x-goog-api-key", apiKey).post(reqBody).build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: ${body.take(150)}")

            val json = JSONObject(body)
            val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            if (parts != null && parts.length() > 0) {
                val part = parts.getJSONObject(0)
                if (part.has("functionCall")) {
                    val fn = part.getJSONObject("functionCall")
                    val name = fn.getString("name")
                    val argsObj = fn.optJSONObject("args") ?: JSONObject()
                    val args = mutableMapOf<String, Any?>()
                    val keys = argsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        args[k] = argsObj.get(k)
                    }
                    val output = executeToolDirectly(name, args)
                    return StepResult.ToolExecuted(output)
                } else if (part.has("text")) {
                    return StepResult.FinalAnswer(stripMarkdown(part.getString("text")))
                }
            }
        }
        return StepResult.FinalAnswer("I processed your request.")
    }

    private suspend fun executeOpenAiStep(userPrompt: String, provider: String, apiKey: String): StepResult {
        val endpoint = when (provider) {
            "SARVAM" -> "https://api.sarvam.ai/v1/chat/completions"
            "OPENAI" -> "https://api.openai.com/v1/chat/completions"
            "CUSTOM_OPENAI" -> LucyPrefs.getCustomBaseUrl(context).ifBlank { "https://api.openai.com/v1/chat/completions" }
            else -> "https://api.openai.com/v1/chat/completions"
        }
        val model = when (provider) {
            "SARVAM" -> "sarvam-105b-conversations"
            "OPENAI" -> "gpt-4o-mini"
            "CUSTOM_OPENAI" -> LucyPrefs.getSelectedModel(context).ifBlank { "gpt-4o-mini" }
            else -> "gpt-4o-mini"
        }

        val messages = JSONArray().apply {
            put(JSONObject().apply {
                put("role", "system")
                put("content", "The user is in India. Always assume Indian context (INR, Indian politics, Indian cricket, Indian cities/apps) unless another country is specified. When asked 'who is...', directly state the person's name in the first sentence—never define the job title. You are a multi-step Android agent. When the user asks to open an app and read/interact with it, chain open_app, read_current_screen, click_screen_element, and scroll_screen. NEVER open a browser for general questions; use get_weather or search_web_silently.")
            })
            for (turn in history) {
                put(turn)
            }
            put(JSONObject().apply {
                put("role", "user")
                put("content", userPrompt)
            })
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("tools", getOpenAiTools())
            put("tool_choice", "auto")
        }

        val reqBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val reqBuilder = Request.Builder().url(endpoint).post(reqBody)
        if (provider == "SARVAM") {
            reqBuilder.addHeader("api-subscription-key", apiKey)
        } else {
            reqBuilder.addHeader("Authorization", "Bearer $apiKey")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: ${body.take(150)}")

            val json = JSONObject(body)
            val message = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            if (message != null) {
                if (message.has("tool_calls")) {
                    val toolCalls = message.getJSONArray("tool_calls")
                    if (toolCalls.length() > 0) {
                        val tc = toolCalls.getJSONObject(0)
                        val fn = tc.getJSONObject("function")
                        val name = fn.getString("name")
                        val argsObj = JSONObject(fn.getString("arguments"))
                        val args = mutableMapOf<String, Any?>()
                        val keys = argsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            args[k] = argsObj.get(k)
                        }
                        val output = executeToolDirectly(name, args)
                        return StepResult.ToolExecuted(output)
                    }
                } else if (message.has("content")) {
                    val content = message.optString("content", "")
                    if (content.isNotBlank()) return StepResult.FinalAnswer(stripMarkdown(content))
                }
            }
        }
        return StepResult.FinalAnswer("I'm here to help.")
    }

    private suspend fun executeToolDirectly(name: String, args: Map<String, Any?>): String {
        return when (name) {
            "get_weather" -> {
                val city = args["city"]?.toString()
                LiveWebEngine.getLiveWeather(context, city)
            }
            "search_web_silently" -> {
                val q = args["query"]?.toString() ?: ""
                LiveWebEngine.fetchSilentWebAnswer(q)
            }
            "get_device_info" -> {
                val infoType = args["info_type"]?.toString() ?: "battery"
                toolExecutor.executeTool("get_device_info", mapOf("info_type" to infoType))
            }
            else -> {
                toolExecutor.executeTool(name, args)
            }
        }
    }

    private fun stripMarkdown(text: String): String {
        return text.replace(Regex("[*#_`~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun getGeminiFunctionDeclarations(): JSONArray {
        val list = JSONArray()
        list.put(buildFn("get_weather", "Gets live weather for a city or current location.", JSONObject().put("city", JSONObject().put("type", "STRING").put("description", "City name")), JSONArray()))
        list.put(buildFn("search_web_silently", "Searches web silently for live facts, news, or general answers.", JSONObject().put("query", JSONObject().put("type", "STRING").put("description", "Search query")), JSONArray().put("query")))
        list.put(buildFn("open_app", "Opens an app by name.", JSONObject().put("app_name", JSONObject().put("type", "STRING").put("description", "App name")), JSONArray().put("app_name")))
        list.put(buildFn("play_youtube", "Plays a song or video on YouTube instantly.", JSONObject().put("query", JSONObject().put("type", "STRING").put("description", "Song or video query")), JSONArray().put("query")))
        list.put(buildFn("set_timer", "Sets a countdown timer.", JSONObject().put("seconds", JSONObject().put("type", "INTEGER").put("description", "Seconds")).put("label", JSONObject().put("type", "STRING").put("description", "Label")), JSONArray().put("seconds")))
        list.put(buildFn("set_alarm", "Sets an alarm.", JSONObject().put("hour", JSONObject().put("type", "INTEGER").put("description", "Hour")).put("minutes", JSONObject().put("type", "INTEGER").put("description", "Minutes")).put("label", JSONObject().put("type", "STRING").put("description", "Label")), JSONArray().put("hour").put("minutes")))
        list.put(buildFn("make_phone_call", "Calls a contact.", JSONObject().put("contact_name", JSONObject().put("type", "STRING").put("description", "Contact name")), JSONArray().put("contact_name")))
        list.put(buildFn("send_whatsapp_message", "Sends WhatsApp message.", JSONObject().put("contact_name", JSONObject().put("type", "STRING").put("description", "Contact")).put("message", JSONObject().put("type", "STRING").put("description", "Message")), JSONArray().put("contact_name").put("message")))
        list.put(buildFn("open_browser_or_play", "Opens website URL in browser.", JSONObject().put("query", JSONObject().put("type", "STRING").put("description", "URL")).put("platform", JSONObject().put("type", "STRING").put("description", "Platform")), JSONArray().put("query").put("platform")))
        list.put(buildFn("device_control", "Controls device hardware or settings.", JSONObject().put("action", JSONObject().put("type", "STRING").put("description", "Action")), JSONArray().put("action")))
        list.put(buildFn("click_screen_element", "Clicks screen button by text.", JSONObject().put("target_text", JSONObject().put("type", "STRING").put("description", "Text")), JSONArray().put("target_text")))
        list.put(buildFn("scroll_screen", "Scrolls screen up or down.", JSONObject().put("direction", JSONObject().put("type", "STRING").put("description", "up or down")), JSONArray().put("direction")))
        list.put(buildFn("read_current_screen", "Reads all visible text currently on screen.", JSONObject().put("wait_ms", JSONObject().put("type", "INTEGER").put("description", "Millis to wait before reading")), JSONArray()))
        list.put(buildFn("get_device_info", "Gets battery or time info.", JSONObject().put("info_type", JSONObject().put("type", "STRING").put("description", "battery or time_and_date")), JSONArray().put("info_type")))
        return list
    }

    private fun buildFn(name: String, desc: String, props: JSONObject, req: JSONArray): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("description", desc)
            put("parameters", JSONObject().apply {
                put("type", "OBJECT")
                put("properties", props)
                put("required", req)
            })
        }
    }

    private fun getOpenAiTools(): JSONArray {
        val geminiFns = getGeminiFunctionDeclarations()
        val openAiTools = JSONArray()
        for (i in 0 until geminiFns.length()) {
            val fn = geminiFns.getJSONObject(i)
            openAiTools.put(JSONObject().apply {
                put("type", "function")
                put("function", fn)
            })
        }
        return openAiTools
    }
}

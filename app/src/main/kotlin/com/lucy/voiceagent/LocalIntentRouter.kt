package com.lucy.voiceagent

import android.content.Context
import timber.log.Timber

data class LucyReply(
    val spokenText: String,
    val expectFollowUp: Boolean = false,
    val pendingAction: String? = null
)

class LocalIntentRouter(private val context: Context) {

    private val toolExecutor = ToolExecutor(context)

    suspend fun route(query: String): String {
        return routeReply(context, query).spokenText
    }

    suspend fun routeReply(context: Context, query: String, pendingAction: String? = null): LucyReply {
        var text = query.lowercase().trim()
        val wakeWordRegex = Regex("^(hey|hi|ok|okay|a|oh|hello)?\\s*(lucy|luci|lusi|loci|loc|lucie|lose|lousy|losy)[,.\\s]*")
        while (wakeWordRegex.containsMatchIn(text)) {
            text = text.replaceFirst(wakeWordRegex, "").trim()
        }
        Timber.d("LocalIntentRouter routing cleaned query: '%s' (pendingAction: '%s', raw: '%s')", text, pendingAction, query)

        if (pendingAction != null) {
            when (pendingAction) {
                "WEATHER_CITY" -> {
                    var city = text.removePrefix("in ").removePrefix("for ").removePrefix("at ").removePrefix("of ").trim()
                    city = city.split(" ").firstOrNull() ?: city
                    if (city.isNotBlank()) {
                        val weatherRes = LiveWebEngine.getLiveWeather(context, city)
                        return LucyReply(weatherRes, expectFollowUp = false, pendingAction = null)
                    }
                }
                "CALL_CONTACT" -> {
                    if (text.isNotBlank()) {
                        val callRes = toolExecutor.executeTool("make_phone_call", mapOf("contact_name" to text))
                        return LucyReply(callRes, expectFollowUp = false, pendingAction = null)
                    }
                }
                "AI_FOLLOW_UP" -> {
                    val ans = LiveWebEngine.fetchSilentWebAnswer(text)
                    val expectMore = ans.trim().endsWith("?")
                    return LucyReply(ans, expectFollowUp = expectMore, pendingAction = if (expectMore) "AI_FOLLOW_UP" else null)
                }
            }
        }

        return when {
            // Priority 1: Math & Calculations
            MathEvaluator.tryEvaluate(text) != null -> {
                LucyReply(MathEvaluator.tryEvaluate(text)!!, expectFollowUp = false)
            }

            // Priority 2: YouTube Play / Search
            text.contains("youtube") && (text.contains("play") || text.contains("search")) || text.startsWith("play ") || text.startsWith("youtube play") || text.contains("on youtube") -> {
                var song = text
                    .removePrefix("open youtube and").removePrefix("open youtube").removePrefix("youtube").trim()
                    .removePrefix("play").removePrefix("search").removeSuffix("on youtube").removeSuffix("in youtube").trim()
                if (song.startsWith("this ")) {
                    song = song.removePrefix("this").trim()
                }
                val res = toolExecutor.executeTool("play_youtube", mapOf("query" to song))
                LucyReply(res, expectFollowUp = false)
            }

            // Priority 3: WhatsApp Messaging
            text.contains("whatsapp") || text.contains("message") || text.contains("సందేశం") || text.contains("వాట్సాప్") -> {
                var contact = "Friend"
                var msg = "Hello"

                val cleanedWap = text.removePrefix("open whatsapp and").removePrefix("whatsapp").trim()
                if (cleanedWap.contains("to ")) {
                    val afterTo = cleanedWap.substringAfter("to ")
                    contact = afterTo.substringBefore(" saying ").substringBefore(" that ").substringBefore(": ").trim()
                    if (afterTo.contains(" saying ")) {
                        msg = afterTo.substringAfter(" saying ").trim()
                    } else if (afterTo.contains(" that ")) {
                        msg = afterTo.substringAfter(" that ").trim()
                    } else if (afterTo.contains(": ")) {
                        msg = afterTo.substringAfter(": ").trim()
                    } else if (afterTo.contains(" ")) {
                        msg = afterTo.substringAfter(" ").trim()
                    }
                } else if (cleanedWap.startsWith("message ")) {
                    val afterMsg = cleanedWap.removePrefix("message ").trim()
                    contact = afterMsg.substringBefore(" ").trim()
                    msg = afterMsg.substringAfter(" ", "Hello").trim()
                } else if (cleanedWap.contains("send")) {
                    val afterSend = cleanedWap.substringAfter("send").trim()
                    if (afterSend.contains("to ")) {
                        val afterTo = afterSend.substringAfter("to ")
                        contact = afterTo.substringBefore(" saying ").trim()
                        if (afterTo.contains(" saying ")) {
                            msg = afterTo.substringAfter(" saying ").trim()
                        } else if (afterTo.contains(" ")) {
                            msg = afterTo.substringAfter(" ").trim()
                        }
                    } else {
                        val parts = afterSend.split(" ")
                        if (parts.size >= 2) {
                            contact = parts[0]
                            msg = parts.drop(1).joinToString(" ")
                        }
                    }
                }
                val res = toolExecutor.executeTool("send_whatsapp_message", mapOf("contact_name" to contact, "message" to msg))
                LucyReply(res, expectFollowUp = false)
            }

            // Priority 4: Phone Calls
            text.startsWith("call ") || text.startsWith("dial ") || text.startsWith("ring ") || text.contains("phone call to ") || text.contains("make a call to ") || text.contains("make a phone call to ") || text == "make a phone call" || text == "make a call" -> {
                val contact = text
                    .removePrefix("make a phone call to").removePrefix("make a call to")
                    .removePrefix("phone call to").removePrefix("call")
                    .removePrefix("dial").removePrefix("ring").trim()
                if (contact.isBlank()) {
                    LucyReply("Who would you like me to call?", expectFollowUp = true, pendingAction = "CALL_CONTACT")
                } else {
                    val res = toolExecutor.executeTool("make_phone_call", mapOf("contact_name" to contact))
                    LucyReply(res, expectFollowUp = false)
                }
            }

            // Priority 5: Timers & Alarms
            text.contains("timer") -> {
                val seconds = extractSeconds(text)
                val res = toolExecutor.executeTool("set_timer", mapOf("seconds" to seconds, "label" to "Timer"))
                LucyReply(res, expectFollowUp = false)
            }
            text.contains("alarm") -> {
                val timePair = extractAlarmTime(text)
                val res = toolExecutor.executeTool("set_alarm", mapOf("hour" to timePair.first, "minutes" to timePair.second, "label" to "Alarm"))
                LucyReply(res, expectFollowUp = false)
            }

            // Priority 6: Live Weather
            text.contains("weather") || text.contains("temperature") || text.contains("rain") || text.contains("forecast") || text.contains("వాతావరణం") -> {
                val city = extractCityName(text)
                if (city == null && (text.contains("what's the weather") || text.contains("weather today") || text.contains("how's the weather") || text == "weather")) {
                    LucyReply("Which city's weather would you like to know?", expectFollowUp = true, pendingAction = "WEATHER_CITY")
                } else {
                    val weatherRes = LiveWebEngine.getLiveWeather(context, city)
                    LucyReply(weatherRes, expectFollowUp = false)
                }
            }

            // Priority 7: Device Info & Controls
            text.contains("flashlight on") || text.contains("torch on") -> LucyReply(toolExecutor.executeTool("device_control", mapOf("action" to "flashlight_on")), false)
            text.contains("flashlight off") || text.contains("torch off") -> LucyReply(toolExecutor.executeTool("device_control", mapOf("action" to "flashlight_off")), false)
            text.contains("volume up") -> LucyReply(toolExecutor.executeTool("device_control", mapOf("action" to "volume_up")), false)
            text.contains("volume down") -> LucyReply(toolExecutor.executeTool("device_control", mapOf("action" to "volume_down")), false)
            text.contains("mute") -> LucyReply(toolExecutor.executeTool("device_control", mapOf("action" to "mute")), false)
            text.contains("screenshot") -> LucyReply(toolExecutor.executeTool("device_control", mapOf("action" to "screenshot")), false)
            text.contains("battery") -> LucyReply(toolExecutor.executeTool("get_device_info", mapOf("info_type" to "battery")), false)
            text.contains("what time") || text.contains("current time") || text.contains("today's date") -> LucyReply(toolExecutor.executeTool("get_device_info", mapOf("info_type" to "time_and_date")), false)

            // Priority 8: Compound "Open <app> and read <something>" / "Read screen"
            text.contains("read screen") || (text.startsWith("open ") && text.contains("read")) -> {
                val appName = if (text.startsWith("open ")) text.substringAfter("open ").substringBefore(" and").trim() else null
                if (!appName.isNullOrBlank()) {
                    toolExecutor.executeTool("open_app", mapOf("app_name" to appName))
                }
                val res = toolExecutor.executeTool("read_current_screen", mapOf("wait_ms" to 2500L))
                LucyReply(res, false)
            }

            // Priority 9: Generic "Open <app>"
            text.startsWith("open ") || text.startsWith("launch ") -> {
                val appName = text.removePrefix("open ").removePrefix("launch ").trim()
                val res = toolExecutor.executeTool("open_app", mapOf("app_name" to appName))
                LucyReply(res, false)
            }

            // Priority 10: General Knowledge / Web Answer
            else -> {
                val webAns = LiveWebEngine.fetchSilentWebAnswer(text)
                val isQuestion = webAns.trim().endsWith("?")
                LucyReply(webAns, expectFollowUp = isQuestion, pendingAction = if (isQuestion) "AI_FOLLOW_UP" else null)
            }
        }
    }

    private fun extractCityName(text: String): String? {
        val keywords = listOf("in ", "for ", "at ", "of ")
        for (kw in keywords) {
            val idx = text.indexOf(kw)
            if (idx != -1) {
                val city = text.substring(idx + kw.length).trim().split(" ").firstOrNull()
                if (!city.isNullOrBlank() && city != "today" && city != "now" && city != "tomorrow") {
                    return city
                }
            }
        }
        return null
    }

    private fun extractSeconds(text: String): Int {
        val numMatch = Regex("\\d+").find(text)?.value?.toIntOrNull() ?: 5
        return if (text.contains("min") || text.contains("minute")) {
            numMatch * 60
        } else if (text.contains("hour")) {
            numMatch * 3600
        } else {
            numMatch
        }
    }

    private fun extractAlarmTime(text: String): Pair<Int, Int> {
        val match = Regex("(\\d{1,2}):(\\d{2})").find(text)
        if (match != null) {
            val h = match.groupValues[1].toIntOrNull() ?: 7
            val m = match.groupValues[2].toIntOrNull() ?: 0
            return Pair(h, m)
        }
        return Pair(7, 0)
    }
}

package com.lucy.voiceagent

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object LiveWebEngine {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun getLiveWeather(context: Context, cityName: String?): String = withContext(Dispatchers.IO) {
        try {
            var city = cityName?.trim()
            var lat: Double? = null
            var lon: Double? = null

            if (city.isNullOrBlank()) {
                val coords = detectApproxLocation(context)
                if (coords != null) {
                    lat = coords.first
                    lon = coords.second
                    city = coords.third
                } else {
                    lat = 12.9716
                    lon = 77.5946
                    city = "Bengaluru"
                }
            } else {
                val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(city, "UTF-8")}&count=1&language=en&format=json"
                val geoReq = Request.Builder().url(geoUrl).build()
                client.newCall(geoReq).execute().use { resp ->
                    val body = resp.body?.string()
                    if (resp.isSuccessful && !body.isNullOrBlank()) {
                        val json = JSONObject(body)
                        val results = json.optJSONArray("results")
                        if (results != null && results.length() > 0) {
                            val r = results.getJSONObject(0)
                            lat = r.getDouble("latitude")
                            lon = r.getDouble("longitude")
                            city = r.optString("name", city)
                        }
                    }
                }
            }

            if (lat == null || lon == null) {
                lat = 12.9716
                lon = 77.5946
                city = "Bengaluru"
            }

            val weatherUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min&timezone=auto"
            val weatherReq = Request.Builder().url(weatherUrl).build()
            client.newCall(weatherReq).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    val current = json.optJSONObject("current")
                    val daily = json.optJSONObject("daily")

                    val temp = current?.optDouble("temperature_2m", 25.0) ?: 25.0
                    val apparent = current?.optDouble("apparent_temperature", temp) ?: temp
                    val code = current?.optInt("weather_code", 0) ?: 0
                    val maxT = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, temp + 4) ?: (temp + 4)
                    val minT = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, temp - 4) ?: (temp - 4)

                    val conditionDesc = decodeWmoWeatherCode(code)
                    return@withContext "Right now in $city it is ${temp.toInt()} degrees and $conditionDesc, feels like ${apparent.toInt()}, with a high of ${maxT.toInt()} and low of ${minT.toInt()} today."
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Error fetching live weather")
        }
        return@withContext "I couldn't fetch the live weather right now, but it generally looks pleasant."
    }

    @SuppressLint("MissingPermission")
    private fun detectApproxLocation(context: Context): Triple<Double, Double, String>? {
        try {
            val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (hasFine || hasCoarse) {
                val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                val loc = locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                if (loc != null) {
                    return Triple(loc.latitude, loc.longitude, "your location")
                }
            }

            val req = Request.Builder().url("https://ipwho.is/").build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    if (json.optBoolean("success", false)) {
                        val lat = json.getDouble("latitude")
                        val lon = json.getDouble("longitude")
                        val city = json.optString("city", "your location")
                        return Triple(lat, lon, city)
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Error detecting approx location")
        }
        return null
    }

    private fun decodeWmoWeatherCode(code: Int): String {
        return when (code) {
            0 -> "clear sky"
            1, 2 -> "partly cloudy"
            3 -> "overcast"
            45, 48 -> "foggy"
            51, 53, 55, 56, 57 -> "drizzling"
            61, 63, 65, 66, 67 -> "rainy"
            71, 73, 75, 77 -> "snowy"
            80, 81, 82 -> "rain showers"
            95, 96, 99 -> "thunderstorms"
            else -> "pleasant"
        }
    }

    private fun extractKeywords(query: String): String {
        var q = query.lowercase()
        val stopWords = listOf(
            "how many", "what is", "whats", "what's", "who is", "where is", "when was",
            "tell me", "are there", "there in", "in the", "in", "the", "a", "an",
            "of", "is", "are", "continent", "country", "countries"
        )
        for (sw in stopWords) {
            q = q.replace(sw, " ")
        }
        return q.replace(Regex("\\s+"), " ").trim()
    }

    suspend fun fetchSilentWebAnswer(query: String): String = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val keywords = extractKeywords(query).ifBlank { query }
        val encodedKeywords = URLEncoder.encode(keywords, "UTF-8")
        val userAgent = "LucyVoiceAgent/1.0 (Android)"

        // Step A: Wikipedia Full-Text Search Snippets
        try {
            val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=3&srprop=snippet&format=json&utf8=1"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    val search = json.optJSONObject("query")?.optJSONArray("search")
                    if (search != null && search.length() > 0) {
                        val snippet = search.getJSONObject(0).optString("snippet", "")
                        if (snippet.isNotBlank()) {
                            val clean = cleanSnippet(snippet)
                            if (clean.isNotBlank()) return@withContext clean
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Wikipedia search API error")
        }

        // Step B: Wikipedia Article Intro Extract
        try {
            val url = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encodedKeywords&gsrlimit=1&prop=extracts&exintro=1&explaintext=1&exsentences=2&format=json"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    val pages = json.optJSONObject("query")?.optJSONObject("pages")
                    if (pages != null) {
                        val keys = pages.keys()
                        if (keys.hasNext()) {
                            val pageId = keys.next()
                            val page = pages.optJSONObject(pageId)
                            val extract = page?.optString("extract", "") ?: ""
                            if (extract.isNotBlank()) {
                                val clean = cleanSnippet(extract)
                                if (clean.isNotBlank()) return@withContext clean
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Wikipedia extracts API error")
        }

        // Step C: DuckDuckGo Instant Answer API
        try {
            val url = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    val abstractText = json.optString("AbstractText", "")
                    if (abstractText.isNotBlank()) return@withContext cleanSnippet(abstractText)
                    val answer = json.optString("Answer", "")
                    if (answer.isNotBlank()) return@withContext cleanSnippet(answer)
                    val definition = json.optString("Definition", "")
                    if (definition.isNotBlank()) return@withContext cleanSnippet(definition)
                    val topics = json.optJSONArray("RelatedTopics")
                    if (topics != null && topics.length() > 0) {
                        val firstTopicText = topics.optJSONObject(0)?.optString("Text", "") ?: ""
                        if (firstTopicText.isNotBlank()) return@withContext cleanSnippet(firstTopicText)
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "DuckDuckGo API exception")
        }

        // Step D: DuckDuckGo Lite HTML Scraper
        try {
            val liteUrl = "https://lite.duckduckgo.com/lite/"
            val formBody = okhttp3.FormBody.Builder()
                .add("q", query)
                .build()
            val req = Request.Builder()
                .url(liteUrl)
                .post(formBody)
                .header("User-Agent", userAgent)
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val snippet = extractDuckDuckGoLiteSnippets(body)
                    if (snippet.isNotBlank()) {
                        return@withContext cleanSnippet(snippet)
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "DuckDuckGo Lite scraper exception")
        }

        return@withContext "I searched the web for '$query', but couldn't find a direct summary answer."
    }

    private fun extractDuckDuckGoLiteSnippets(html: String): String {
        val snippets = mutableListOf<String>()
        val marker = "class=\"result-snippet\""
        var idx = 0
        while (true) {
            idx = html.indexOf(marker, idx)
            if (idx == -1) break
            idx = html.indexOf(">", idx)
            if (idx == -1) break
            val endIdx = html.indexOf("</td>", idx)
            if (endIdx == -1) break
            val raw = html.substring(idx + 1, endIdx)
            val cleaned = raw.replace(Regex("<[^>]*>"), "").trim()
            if (cleaned.isNotBlank()) {
                snippets.add(cleaned)
            }
            idx = endIdx
        }
        return snippets.joinToString(" ")
    }

    private fun cleanSnippet(text: String): String {
        val unescaped = text.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("<span[^>]*>|</span>"), "")
            .replace(Regex("\\[\\d+\\]"), "")
        val cleaned = unescaped.replace(Regex("[*#_`~]"), "").replace(Regex("\\s+"), " ").trim()
        if (cleaned.length > 250) {
            val cut = cleaned.take(250)
            val lastPeriod = cut.lastIndexOf('.')
            return if (lastPeriod > 100) cut.take(lastPeriod + 1) else "$cut..."
        }
        return cleaned
    }
}

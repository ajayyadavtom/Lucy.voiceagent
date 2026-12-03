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
        val userAgent = "LucyVoiceAgent/1.0 (Android)"
        val lowerQuery = query.lowercase().trim()
        val isWhoIs = lowerQuery.startsWith("who is") || lowerQuery.startsWith("who's")

        var searchQuery = lowerQuery
            .replace("our prime minister", "current India prime minister")
            .replace("our president", "current India president")
            .replace("our cricket captain", "current India cricket captain")
            .replace("our captain", "current India cricket captain")
            .replace(Regex("^our\\s+"), "current India ")

        if (isWhoIs && !searchQuery.contains("current")) {
            searchQuery += " current"
        }

        val encodedSearch = URLEncoder.encode(searchQuery, "UTF-8")

        // STEP 1 FOR "WHO IS": DuckDuckGo Lite India Region (kl=in-en) FIRST!
        if (isWhoIs) {
            try {
                val liteUrl = "https://lite.duckduckgo.com/lite/?q=$encodedSearch&kl=in-en"
                val req = Request.Builder()
                    .url(liteUrl)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string()
                    if (resp.isSuccessful && !body.isNullOrBlank()) {
                        val snippet = extractDuckDuckGoLiteSnippets(body)
                        if (snippet.isNotBlank()) {
                            val clean = cleanSnippet(snippet, lowerQuery)
                            if (clean.isNotBlank()) return@withContext clean
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "DDG Lite India search failed for Who Is query")
            }
        }

        // STEP 2: Wikipedia Full-Text Search Snippets
        try {
            val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encodedSearch&srlimit=3&srprop=snippet&format=json&utf8=1"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    val search = json.optJSONObject("query")?.optJSONArray("search")
                    if (search != null && search.length() > 0) {
                        val snippet = search.getJSONObject(0).optString("snippet", "")
                        if (snippet.isNotBlank()) {
                            val clean = cleanSnippet(snippet, lowerQuery)
                            if (clean.isNotBlank()) return@withContext clean
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Wikipedia search API error")
        }

        // STEP 3: Wikipedia Article Intro Extract & Infobox Inspect
        try {
            val keywords = extractKeywords(searchQuery).ifBlank { searchQuery }
            val encodedKeywords = URLEncoder.encode(keywords, "UTF-8")
            val url = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encodedKeywords&gsrlimit=1&prop=extracts|revisions&exintro=1&explaintext=1&exsentences=2&rvprop=content&rvsection=0&format=json"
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

                            val revisions = page?.optJSONArray("revisions")
                            if (revisions != null && revisions.length() > 0) {
                                val content = revisions.getJSONObject(0).optString("*", "")
                                val incumbentMatch = Regex("(?:incumbent|captain|leader|prime_minister|president)\\s*=\\s*\\[\\[([^\\]|]+)", RegexOption.IGNORE_CASE).find(content)
                                if (incumbentMatch != null) {
                                    val name = incumbentMatch.groupValues[1]
                                    return@withContext "The current $searchQuery is $name."
                                }
                            }

                            val extract = page?.optString("extract", "") ?: ""
                            if (extract.isNotBlank() && !extract.contains("refer to:", ignoreCase = true)) {
                                val clean = cleanSnippet(extract, lowerQuery)
                                if (clean.isNotBlank()) return@withContext clean
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Wikipedia extracts API error")
        }

        // STEP 4: DuckDuckGo Instant Answer API
        try {
            val url = "https://api.duckduckgo.com/?q=$encodedSearch&format=json&no_html=1&skip_disambig=1"
            val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val json = JSONObject(body)
                    val abstractText = json.optString("AbstractText", "")
                    if (abstractText.isNotBlank()) return@withContext cleanSnippet(abstractText, lowerQuery)
                    val answer = json.optString("Answer", "")
                    if (answer.isNotBlank()) return@withContext cleanSnippet(answer, lowerQuery)
                    val definition = json.optString("Definition", "")
                    if (definition.isNotBlank()) return@withContext cleanSnippet(definition, lowerQuery)
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "DuckDuckGo API exception")
        }

        // STEP 5: DuckDuckGo Lite HTML Scraper (kl=in-en)
        try {
            val liteUrl = "https://lite.duckduckgo.com/lite/?q=$encodedSearch&kl=in-en"
            val req = Request.Builder()
                .url(liteUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string()
                if (resp.isSuccessful && !body.isNullOrBlank()) {
                    val snippet = extractDuckDuckGoLiteSnippets(body)
                    if (snippet.isNotBlank()) {
                        return@withContext cleanSnippet(snippet, lowerQuery)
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

    private fun cleanSnippet(text: String, originalQuery: String = ""): String {
        var unescaped = text.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("<span[^>]*>|</span>"), "")
            .replace(Regex("\\[\\d+\\]"), "")

        if (!originalQuery.contains("movie") && !originalQuery.contains("film")) {
            unescaped = unescaped.replace(Regex("\\((?:\\d{4}\\s+)?(?:film|movie|series|album|song)\\)", RegexOption.IGNORE_CASE), "")
        }

        val cleaned = unescaped.replace(Regex("[*#_`~]"), "").replace(Regex("\\s+"), " ").trim()
        if (cleaned.length > 250) {
            val cut = cleaned.take(250)
            val lastPeriod = cut.lastIndexOf('.')
            return if (lastPeriod > 100) cut.take(lastPeriod + 1) else "$cut..."
        }
        return cleaned
    }
}

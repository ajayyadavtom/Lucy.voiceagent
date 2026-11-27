package com.lucy.voiceagent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.URLEncoder

class ToolExecutor(private val context: Context) {

    companion object {
        private val APP_ALIASES = mapOf(
            "instagram" to "com.instagram.android",
            "insta" to "com.instagram.android",
            "whatsapp" to "com.whatsapp",
            "youtube" to "com.google.android.youtube",
            "yt" to "com.google.android.youtube",
            "chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            "maps" to "com.google.android.apps.maps",
            "google maps" to "com.google.android.apps.maps",
            "spotify" to "com.spotify.music",
            "settings" to "com.android.settings",
            "calculator" to "com.android.calculator2",
            "clock" to "com.android.deskclock",
            "camera" to "com.android.camera",
            "zoho calendar" to "com.zoho.calendar",
            "calendar" to "com.google.android.calendar"
        )
    }

    suspend fun executeTool(name: String, args: Map<String, Any?>): String = withContext(Dispatchers.IO) {
        Timber.d("ToolExecutor executing '%s' with args: %s", name, args)
        return@withContext try {
            when (name) {
                "open_app" -> {
                    val appName = args["app_name"]?.toString() ?: ""
                    openApp(appName)
                }
                "play_youtube", "search_or_play" -> {
                    val query = args["query"]?.toString() ?: ""
                    playYouTube(query)
                }
                "set_timer" -> {
                    val seconds = (args["seconds"] as? Number)?.toInt() ?: args["seconds"]?.toString()?.toIntOrNull() ?: 300
                    val label = args["label"]?.toString() ?: "Timer"
                    setTimer(seconds, label)
                }
                "set_alarm" -> {
                    val hour = (args["hour"] as? Number)?.toInt() ?: args["hour"]?.toString()?.toIntOrNull() ?: 7
                    val minutes = (args["minutes"] as? Number)?.toInt() ?: args["minutes"]?.toString()?.toIntOrNull() ?: 0
                    val label = args["label"]?.toString() ?: "Alarm"
                    setAlarm(hour, minutes, label)
                }
                "make_phone_call" -> {
                    val contactName = args["contact_name"]?.toString() ?: ""
                    makePhoneCall(contactName)
                }
                "send_whatsapp_message" -> {
                    val contactName = args["contact_name"]?.toString() ?: ""
                    val message = args["message"]?.toString() ?: ""
                    sendWhatsAppMessage(contactName, message)
                }
                "open_browser_or_play" -> {
                    val query = args["query"]?.toString() ?: ""
                    val platform = args["platform"]?.toString() ?: "browser"
                    openBrowserOrPlay(query, platform)
                }
                "device_control" -> {
                    val action = args["action"]?.toString() ?: "home"
                    deviceControl(action)
                }
                "click_screen_element" -> {
                    val targetText = args["target_text"]?.toString() ?: ""
                    clickScreenElement(targetText)
                }
                "scroll_screen" -> {
                    val direction = args["direction"]?.toString() ?: "down"
                    scrollScreen(direction)
                }
                "read_current_screen" -> {
                    val waitMs = (args["wait_ms"] as? Number)?.toLong() ?: 2000L
                    readCurrentScreen(waitMs)
                }
                "get_device_info" -> {
                    val infoType = args["info_type"]?.toString() ?: "battery"
                    getDeviceInfo(infoType)
                }
                else -> "Unknown tool: $name"
            }
        } catch (e: Exception) {
            Timber.e(e, "Error executing tool %s", name)
            "Failed to execute $name: ${e.localizedMessage}"
        }
    }

    private fun openApp(appName: String): String {
        if (appName.isBlank()) return "Application name is empty."
        val pm = context.packageManager
        val query = appName.lowercase().trim()

        val aliasedPkg = APP_ALIASES[query] ?: APP_ALIASES.entries.firstOrNull { query.contains(it.key) }?.value
        if (aliasedPkg != null) {
            val intent = pm.getLaunchIntentForPackage(aliasedPkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(intent)
                return "Opening $appName."
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(mainIntent, 0)

        var bestPkg: String? = null
        var bestLabel: String? = null

        for (info in resolveInfos) {
            val label = info.loadLabel(pm).toString().lowercase()
            val pkg = info.activityInfo.packageName.lowercase()

            if (label == query || pkg.endsWith(query)) {
                bestPkg = info.activityInfo.packageName
                bestLabel = info.loadLabel(pm).toString()
                break
            } else if (label.contains(query) || query.contains(label)) {
                bestPkg = info.activityInfo.packageName
                bestLabel = info.loadLabel(pm).toString()
            }
        }

        if (bestPkg != null) {
            val intent = pm.getLaunchIntentForPackage(bestPkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                context.startActivity(intent)
                return "Opening ${bestLabel ?: appName}."
            }
        }
        return "Could not find app matching '$appName'."
    }

    private suspend fun playYouTube(query: String): String = withContext(Dispatchers.IO) {
        val cleanSong = query.removePrefix("this").trim()
            .removeSuffix("on youtube").removeSuffix("in youtube").trim()
        try {
            val encoded = URLEncoder.encode(cleanSong, "UTF-8")
            val url = "https://www.youtube.com/results?search_query=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+667")
                .build()

            OkHttpClient().newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                val vrMatch = Regex("\"videoRenderer\":\\s*\\{\\s*\"videoId\":\\s*\"([a-zA-Z0-9_-]{11})\"").find(body)
                val videoId = vrMatch?.groupValues?.get(1) ?: Regex("\"videoId\":\"([a-zA-Z0-9_-]{11})\"").find(body)?.groupValues?.get(1)

                if (!videoId.isNullOrBlank()) {
                    val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(ytIntent)
                    return@withContext "Playing $cleanSong on YouTube."
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Error extracting YouTube videoId")
        }

        try {
            val webFallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${URLEncoder.encode(cleanSong, "UTF-8")}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webFallback)

            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                AutomationAccessibilityService.instance?.clickFirstVideoResult()
            }, 2500L)

            return@withContext "Playing $cleanSong on YouTube."
        } catch (e: Exception) {
            "Could not play $cleanSong on YouTube."
        }
    }

    private suspend fun readCurrentScreen(waitMs: Long): String {
        if (waitMs > 0) {
            kotlinx.coroutines.delay(waitMs)
        }
        val service = AutomationAccessibilityService.instance
        return service?.readCurrentScreenText() ?: "Accessibility service is not available."
    }

    private fun setTimer(seconds: Int, label: String): String {
        val minutes = seconds / 60
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            if (minutes > 0) "Timer set for $minutes minutes." else "Timer set for $seconds seconds."
        } catch (e: Exception) {
            try {
                val fallbackIntent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
                "Timer set for $seconds seconds."
            } catch (ex: Exception) {
                "Failed to set timer: ${ex.localizedMessage}"
            }
        }
    }

    private fun setAlarm(hour: Int, minutes: Int, label: String): String {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minutes)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val formattedTime = String.format(Locale.getDefault(), "%02d:%02d", hour, minutes)
            "Alarm set for $formattedTime."
        } catch (e: Exception) {
            try {
                val fallbackIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minutes)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
                val formattedTime = String.format(Locale.getDefault(), "%02d:%02d", hour, minutes)
                "Alarm set for $formattedTime."
            } catch (ex: Exception) {
                "Failed to set alarm: ${ex.localizedMessage}"
            }
        }
    }

    private fun makePhoneCall(contactName: String): String {
        val cleanName = contactName.removeSuffix("please").removeSuffix("now").trim()
        var phoneNumber = resolvePhoneNumber(cleanName)
        var matchedName = cleanName

        if (phoneNumber.isNullOrBlank() && cleanName.startsWith("my ")) {
            val fallbackName = cleanName.removePrefix("my ").trim()
            phoneNumber = resolvePhoneNumber(fallbackName)
            if (!phoneNumber.isNullOrBlank()) {
                matchedName = fallbackName
            }
        }

        if (phoneNumber.isNullOrBlank()) {
            return "I couldn't find $contactName in your contacts."
        }

        val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val action = if (hasCall) Intent.ACTION_CALL else Intent.ACTION_DIAL

        val intent = Intent(action, Uri.parse("tel:$phoneNumber")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Calling $matchedName."
    }

    private fun sendWhatsAppMessage(contactName: String, message: String): String {
        val cleanName = contactName.removeSuffix("please").removeSuffix("now").trim()
        var phoneNumber = resolvePhoneNumber(cleanName)
        if (phoneNumber.isNullOrBlank() && cleanName.startsWith("my ")) {
            val fallbackName = cleanName.removePrefix("my ").trim()
            phoneNumber = resolvePhoneNumber(fallbackName)
        }

        val rawDigits = phoneNumber?.replace(Regex("[^0-9]"), "") ?: ""
        val digits = when {
            rawDigits.length == 10 -> "+91$rawDigits"
            rawDigits.length > 10 && !rawDigits.startsWith("+") -> "+$rawDigits"
            rawDigits.startsWith("+") -> rawDigits
            else -> rawDigits
        }

        val url = if (digits.isNotBlank()) {
            "https://api.whatsapp.com/send?phone=$digits&text=${Uri.encode(message)}"
        } else {
            "https://api.whatsapp.com/send?text=${Uri.encode(message)}"
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)

        AutomationAccessibilityService.instance?.triggerWhatsAppSendAutomation(cleanName)
        return if (cleanName.isNotBlank()) "Messaging $cleanName on WhatsApp" else "Opening WhatsApp."
    }

    private fun openBrowserOrPlay(query: String, platform: String): String {
        val intent = when (platform.lowercase()) {
            "youtube" -> {
                Intent(Intent.ACTION_SEARCH).apply {
                    setPackage("com.google.android.youtube")
                    putExtra("query", query)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            "maps_navigate" -> {
                Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(query)}")).apply {
                    setPackage("com.google.android.apps.maps")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            "spotify" -> {
                Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(query)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            else -> {
                val url = if (query.startsWith("http://") || query.startsWith("https://")) query else "https://www.google.com/search?q=${Uri.encode(query)}"
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
        }
        return try {
            context.startActivity(intent)
            "Opened $platform."
        } catch (e: Exception) {
            "Could not open $platform."
        }
    }

    private fun deviceControl(action: String): String {
        val service = AutomationAccessibilityService.instance
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        return when (action.lowercase()) {
            "flashlight_on" -> {
                setFlashlight(true)
                "Flashlight turned on."
            }
            "flashlight_off" -> {
                setFlashlight(false)
                "Flashlight turned off."
            }
            "volume_up" -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Volume increased."
            }
            "volume_down" -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Volume decreased."
            }
            "mute" -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "Media muted."
            }
            "home" -> {
                service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                "Going to Home screen."
            }
            "back" -> {
                service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                "Going back."
            }
            "recents" -> {
                service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)
                "Opening recent apps."
            }
            "notifications" -> {
                service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                "Opening notifications."
            }
            "screenshot" -> {
                service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                "Taking screenshot."
            }
            "wifi_settings" -> {
                val intent = Intent(Settings.ACTION_WIFI_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(intent)
                "Opening Wi-Fi settings."
            }
            "bluetooth_settings" -> {
                val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(intent)
                "Opening Bluetooth settings."
            }
            "brightness_settings" -> {
                val intent = Intent(Settings.ACTION_DISPLAY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(intent)
                "Opening display settings."
            }
            else -> "Action '$action' completed."
        }
    }

    private fun setFlashlight(enabled: Boolean) {
        try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (cameraId != null) {
                cameraManager.setTorchMode(cameraId, enabled)
            }
        } catch (e: Exception) {
            Timber.e(e, "Flashlight error")
        }
    }

    private fun clickScreenElement(targetText: String): String {
        val service = AutomationAccessibilityService.instance
        if (service != null) {
            val success = service.clickElementByText(targetText)
            return if (success) "Clicked '$targetText'." else "Could not find '$targetText' on screen."
        }
        return "Accessibility service is not enabled."
    }

    private fun scrollScreen(direction: String): String {
        val service = AutomationAccessibilityService.instance
        if (service != null) {
            val success = service.scrollScreen(direction)
            return if (success) "Scrolled $direction." else "Could not scroll."
        }
        return "Accessibility service is not enabled."
    }

    private fun getDeviceInfo(infoType: String): String {
        return if (infoType.equals("battery", ignoreCase = true)) {
            val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
            val isCharging = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_CHARGING
            if (pct >= 0) {
                "Battery is at $pct percent${if (isCharging) " and charging" else ""}."
            } else {
                "Could not retrieve battery level."
            }
        } else {
            val dateStr = SimpleDateFormat("EEEE, MMMM d, 'at' h:mm a", Locale.getDefault()).format(Date())
            "It is $dateStr."
        }
    }

    private fun resolvePhoneNumber(contactName: String): String? {
        if (contactName.isBlank()) return null
        return try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            )
            val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            val selectionArgs = arrayOf("%$contactName%")

            context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    if (idx != -1) cursor.getString(idx) else null
                } else null
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to resolve contact '%s'", contactName)
            null
        }
    }
}

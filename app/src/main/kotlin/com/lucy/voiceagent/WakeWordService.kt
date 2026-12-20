package com.lucy.voiceagent

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import timber.log.Timber
import java.util.Locale

class WakeWordService : Service() {

    companion object {
        const val NOTIFICATION_ID = 6001
        private const val CHANNEL_ID = "lucy_wake_word_channel"
        const val ACTION_TOGGLE_PAUSE = "com.lucy.voiceagent.TOGGLE_PAUSE"
        const val ACTION_TOGGLE_ACCESSIBILITY = "com.lucy.voiceagent.TOGGLE_ACCESSIBILITY"

        @Volatile
        var isServiceRunning = false
            private set

        private var instance: WakeWordService? = null

        fun startService(context: Context) {
            try {
                val intent = Intent(context, WakeWordService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e("LUCY_DEBUG", "Error starting WakeWordService", e)
            }
        }

        fun stopService(context: Context) {
            try {
                val intent = Intent(context, WakeWordService::class.java)
                context.stopService(intent)
            } catch (e: Exception) {
                Log.e("LUCY_DEBUG", "Error stopping WakeWordService", e)
            }
        }

        fun resumeAfterCommand() {
            instance?.mainHandler?.postDelayed({
                instance?.isAssistantOpen = false
                instance?.startOrResumeVosk()
            }, 500L)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private lateinit var audioManager: AudioManager

    private var voskModel: Model? = null
    private var voskRecognizer: Recognizer? = null
    private var speechService: SpeechService? = null
    private var isVoskInitializing = false

    private var isAssistantOpen = false
    private var isScreenOff = false
    private var isManualPaused = false

    private val restartRunnable = Runnable {
        if (!isAssistantOpen && !isScreenOff && !isManualPaused) {
            startOrResumeVosk()
        }
    }

    private val mediaCheckRunnable = Runnable {
        checkMonitoringState()
    }

    private val watchdogRunnable = Runnable {
        if (isAssistantOpen && !BottomDomeOverlayController.isOverlayShowing()) {
            Log.w("LUCY_DEBUG", "15-second Watchdog triggered: isAssistantOpen=true but overlay not showing. Resetting state.")
            isAssistantOpen = false
            startOrResumeVosk()
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOff = true
                    pauseVosk()
                    Log.d("LUCY_DEBUG", "WakeWordService paused due to screen off")
                }
                Intent.ACTION_USER_PRESENT -> {
                    isScreenOff = false
                    mainHandler.postDelayed({
                        if (!isAssistantOpen) {
                            startOrResumeVosk()
                            Log.d("LUCY_DEBUG", "WakeWordService resumed on USER_PRESENT")
                        }
                    }, 600L)
                }
                Intent.ACTION_SCREEN_ON -> {
                    val keyguardManager = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
                    val isLocked = keyguardManager?.isKeyguardLocked ?: false
                    if (!isLocked) {
                        isScreenOff = false
                        mainHandler.postDelayed({
                            if (!isAssistantOpen) {
                                startOrResumeVosk()
                                Log.d("LUCY_DEBUG", "WakeWordService resumed on SCREEN_ON (unlocked)")
                            }
                        }, 600L)
                    }
                }
            }
        }
    }

    private val voskRecognitionListener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {
            handleVoskHypothesis(hypothesis, isPartial = true)
        }

        override fun onResult(hypothesis: String?) {
            handleVoskHypothesis(hypothesis, isPartial = false)
        }

        override fun onFinalResult(hypothesis: String?) {
            handleVoskHypothesis(hypothesis, isPartial = false)
        }

        override fun onError(exception: Exception?) {
            Timber.e(exception, "Vosk RecognitionListener error")
            mainHandler.post {
                updateNotificationStatus("Vosk Error: ${exception?.message}")
                if (!isAssistantOpen && !isScreenOff && !isManualPaused) {
                    mainHandler.postDelayed({ startOrResumeVosk() }, 1500L)
                }
            }
        }

        override fun onTimeout() {
            Log.d("LUCY_DEBUG", "Vosk RecognitionListener onTimeout")
            mainHandler.post {
                if (!isAssistantOpen && !isScreenOff && !isManualPaused) {
                    startOrResumeVosk()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        isServiceRunning = true
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        try {
            createNotificationChannel()
            val notification = createNotification("Listening silently for 'Hey Lucy'...")
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } catch (e: Exception) {
            Log.e("LUCY_DEBUG", "Failed to start foreground in onCreate", e)
            Toast.makeText(this, "Hands-Free Error: ${e.message}", Toast.LENGTH_LONG).show()
            LucyPrefs.setWakeWordEnabled(this, false)
            stopSelf()
            return
        }

        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screenStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            Log.e("LUCY_DEBUG", "Error registering screenReceiver", e)
        }

        startVoskListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TOGGLE_PAUSE) {
            isManualPaused = !isManualPaused
            if (isManualPaused) {
                pauseVosk()
                updateNotificationStatus("Hands-Free Paused (Tap Resume)")
            } else {
                updateNotificationStatus("Listening silently for 'Hey Lucy'...")
                startOrResumeVosk()
            }
            return START_STICKY
        }

        if (intent?.action == ACTION_TOGGLE_ACCESSIBILITY) {
            val currentlyOn = isAccessibilityEnabled()
            if (currentlyOn) {
                var disabledViaSecureSettings = false
                try {
                    Settings.Secure.putString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
                    disabledViaSecureSettings = true
                } catch (_: SecurityException) {
                    Timber.w("WRITE_SECURE_SETTINGS not granted, attempting disableSelf()")
                }

                if (!disabledViaSecureSettings) {
                    try {
                        AutomationAccessibilityService.instance?.disableSelf()
                    } catch (e: Exception) {
                        Timber.e(e, "Error calling disableSelf()")
                    }
                }
                Toast.makeText(this, "Accessibility OFF — Safe for UPI Payments", Toast.LENGTH_SHORT).show()
            } else {
                var enabledViaSecureSettings = false
                val serviceName = "$packageName/${AutomationAccessibilityService::class.java.canonicalName}"
                try {
                    val current = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
                    val updated = if (current.isBlank()) serviceName else "$current:$serviceName"
                    Settings.Secure.putString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, updated)
                    Settings.Secure.putInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    enabledViaSecureSettings = true
                } catch (_: SecurityException) {
                    Timber.w("WRITE_SECURE_SETTINGS not granted for re-enabling accessibility")
                }

                if (enabledViaSecureSettings) {
                    Toast.makeText(this, "Lucy Accessibility ON", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Enable Lucy Accessibility in Settings", Toast.LENGTH_LONG).show()
                    val settingsIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(settingsIntent)
                }
            }
            updateNotificationStatus(if (isManualPaused) "Hands-Free Paused (Tap Resume)" else "Listening silently for 'Hey Lucy'...")
            return START_STICKY
        }

        try {
            createNotificationChannel()
            val notification = createNotification(if (isManualPaused) "Hands-Free Paused (Tap Resume)" else "Listening silently for 'Hey Lucy'...")
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } catch (e: Exception) {
            Log.e("LUCY_DEBUG", "Failed to start foreground in onStartCommand", e)
            Toast.makeText(this, "Hands-Free Error: ${e.message}", Toast.LENGTH_LONG).show()
            LucyPrefs.setWakeWordEnabled(this, false)
            stopSelf()
        }

        if (!isManualPaused) {
            startOrResumeVosk()
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d("LUCY_DEBUG", "WakeWordService onTaskRemoved called - keeping service alive with START_STICKY")
    }

    private fun isMediaOrCallActive(): Boolean {
        return try {
            val musicActive = audioManager.isMusicActive
            val callActive = audioManager.mode == AudioManager.MODE_IN_CALL ||
                    audioManager.mode == AudioManager.MODE_IN_COMMUNICATION ||
                    audioManager.mode == AudioManager.MODE_RINGTONE
            musicActive || callActive
        } catch (e: Exception) {
            false
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expectedService = "$packageName/${AutomationAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabledServices.contains(expectedService) || AutomationAccessibilityService.instance != null
    }

    private fun checkMonitoringState() {
        if (isAssistantOpen || isScreenOff || isManualPaused) return

        if (isMediaOrCallActive()) {
            pauseVosk()
            updateNotificationStatus("Paused while media/call is active")
            scheduleMediaCheck()
        } else {
            startOrResumeVosk()
        }
    }

    private fun scheduleMediaCheck() {
        mainHandler.removeCallbacks(mediaCheckRunnable)
        mainHandler.postDelayed(mediaCheckRunnable, 3000L)
    }

    private fun updateNotificationStatus(statusText: String) {
        try {
            val notification = createNotification(statusText)
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Timber.e(e, "Error updating notification status")
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Lucy Wake Word Detection",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Hands-free 'Hey Lucy' background listening"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(channel)
    }

    private fun createNotification(contentText: String = "Listening silently for 'Hey Lucy'..."): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, WakeWordService::class.java).apply {
            action = ACTION_TOGGLE_PAUSE
        }
        val pausePendingIntent = PendingIntent.getService(
            this, 1, pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val accessIntent = Intent(this, WakeWordService::class.java).apply {
            action = ACTION_TOGGLE_ACCESSIBILITY
        }
        val accessPendingIntent = PendingIntent.getService(
            this, 2, accessIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val actionTitle = if (isManualPaused) "Resume" else "Pause"
        val actionIcon = if (isManualPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause

        val isAccessOn = isAccessibilityEnabled()
        val accessTitle = if (isAccessOn) "UPI Pay (Off)" else "Restore Access"
        val accessIcon = if (isAccessOn) android.R.drawable.ic_lock_power_off else android.R.drawable.ic_menu_edit

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Lucy Hands-Free Active")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(actionIcon, actionTitle, pausePendingIntent)
            .addAction(accessIcon, accessTitle, accessPendingIntent)
            .build()
    }

    private fun pauseVosk() {
        mainHandler.post {
            try {
                speechService?.stop()
                speechService?.shutdown()
                speechService = null
            } catch (e: Exception) {
                Log.e("LUCY_DEBUG", "Error pausing Vosk", e)
            }
        }
    }

    private fun startOrResumeVosk() {
        if (isManualPaused || isAssistantOpen || isMediaOrCallActive()) {
            if (isMediaOrCallActive()) {
                updateNotificationStatus("Paused while media/call is active")
                scheduleMediaCheck()
            }
            return
        }

        if (voskModel == null) {
            startVoskListening()
            return
        }

        mainHandler.post {
            if (speechService != null) {
                pauseVosk()
                mainHandler.postDelayed({
                    initAndStartVoskService()
                }, 350L)
            } else {
                initAndStartVoskService()
            }
        }
    }

    private fun initAndStartVoskService() {
        if (isManualPaused || isAssistantOpen || isMediaOrCallActive() || voskModel == null) return
        try {
            try {
                voskRecognizer?.close()
            } catch (_: Exception) {}

            val grammar = "[\"hey lucy\", \"hey luci\", \"hey\", \"here\", \"hear\", \"hello\", \"yes\", \"no\", \"okay\", \"the\", \"is\", \"what\", \"[unk]\"]"
            val recognizer = Recognizer(voskModel, 16000.0f, grammar)
            voskRecognizer = recognizer

            val service = SpeechService(recognizer, 16000.0f)
            speechService = service

            val success = service.startListening(voskRecognitionListener)
            if (success) {
                updateNotificationStatus("Listening silently for 'Hey Lucy'...")
                Log.d("LUCY_DEBUG", "startOrResumeVosk successfully started fresh Vosk speechService")
            } else {
                Log.e("LUCY_DEBUG", "Vosk speechService.startListening returned false")
                updateNotificationStatus("Vosk Error: Start failed")
                mainHandler.postDelayed({ startOrResumeVosk() }, 1500L)
            }
        } catch (e: Exception) {
            Log.e("LUCY_DEBUG", "Error in initAndStartVoskService", e)
            updateNotificationStatus("Vosk Error: ${e.message}")
            mainHandler.postDelayed({ startOrResumeVosk() }, 1500L)
        }
    }

    private fun startVoskListening() {
        if (isAssistantOpen || isScreenOff || isManualPaused || isVoskInitializing) return

        if (isMediaOrCallActive()) {
            updateNotificationStatus("Paused while media/call is active")
            scheduleMediaCheck()
            return
        }

        if (speechService != null) {
            try {
                val success = speechService?.startListening(voskRecognitionListener) ?: false
                if (success) {
                    updateNotificationStatus("Listening silently for 'Hey Lucy'...")
                    return
                } else {
                    pauseVosk()
                }
            } catch (e: Exception) {
                Timber.e(e, "Error starting existing Vosk speechService")
                pauseVosk()
            }
        }

        isVoskInitializing = true
        serviceScope.launch(Dispatchers.IO) {
            try {
                val modelDir = VoskModelManager.getOrFetchModelDir(this@WakeWordService) { status ->
                    mainHandler.post { updateNotificationStatus(status) }
                }

                if (modelDir == null) {
                    mainHandler.post {
                        isVoskInitializing = false
                        updateNotificationStatus("Offline model error (retrying...)")
                        mainHandler.postDelayed({ startOrResumeVosk() }, 5000L)
                    }
                    return@launch
                }

                if (voskModel == null) {
                    voskModel = Model(modelDir.absolutePath)
                }

                mainHandler.post {
                    isVoskInitializing = false
                    initAndStartVoskService()
                }
            } catch (e: Exception) {
                Timber.e(e, "Error initializing Vosk model / service")
                mainHandler.post {
                    isVoskInitializing = false
                    updateNotificationStatus("Vosk Error: ${e.message}")
                    mainHandler.postDelayed({ startOrResumeVosk() }, 1500L)
                }
            }
        }
    }

    private fun stopWakeWordListening() {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(mediaCheckRunnable)
        mainHandler.removeCallbacks(watchdogRunnable)
        pauseVosk()
    }

    private fun handleVoskHypothesis(hypothesis: String?, isPartial: Boolean) {
        if (hypothesis.isNullOrBlank() || isAssistantOpen) return
        try {
            val json = JSONObject(hypothesis)
            val text = if (isPartial) {
                json.optString("partial", "").lowercase(Locale.ROOT).trim()
            } else {
                json.optString("text", "").ifBlank { json.optString("partial", "") }.lowercase(Locale.ROOT).trim()
            }

            if (text.isBlank() || text == "[unk]") return

            updateNotificationStatus("Heard: $text")
            Log.d("LUCY_DEBUG", "Vosk hypothesis text (isPartial=$isPartial): '$text'")

            if (text.contains("hey lucy") || text.contains("hey luci")) {
                Log.d("LUCY_DEBUG", "Vosk matched 'hey lucy' / 'hey luci' in text: '$text'")
                onWakeWordDetected()
            }
        } catch (e: Exception) {
            Timber.e(e, "Error parsing Vosk hypothesis JSON")
        }
    }

    private fun onWakeWordDetected() {
        updateNotificationStatus("Wake word detected! Opening Lucy...")
        isAssistantOpen = true
        mainHandler.removeCallbacks(restartRunnable)

        pauseVosk()

        // Schedule 15-second safety watchdog
        mainHandler.removeCallbacks(watchdogRunnable)
        mainHandler.postDelayed(watchdogRunnable, 15000L)

        mainHandler.postDelayed({
            try {
                BottomDomeOverlayController.showAndListen(
                    context = applicationContext,
                    initialCommand = null,
                    onDismissed = {
                        mainHandler.removeCallbacks(watchdogRunnable)
                        mainHandler.postDelayed({
                            isAssistantOpen = false
                            startOrResumeVosk()
                        }, 500L)
                    }
                )
            } catch (e: Exception) {
                Log.e("LUCY_DEBUG", "Error showing BottomDomeOverlayController", e)
                Toast.makeText(applicationContext, "Overlay Error: ${e.javaClass.simpleName}: ${e.message}", Toast.LENGTH_LONG).show()
                mainHandler.removeCallbacks(watchdogRunnable)
                isAssistantOpen = false
                startOrResumeVosk()
            }
        }, 250L)
    }

    override fun onDestroy() {
        isServiceRunning = false
        isAssistantOpen = true
        if (instance == this) {
            instance = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(screenStateReceiver)
        } catch (_: Exception) {}

        stopWakeWordListening()

        try {
            voskRecognizer?.close()
            voskRecognizer = null
        } catch (_: Exception) {}

        try {
            voskModel?.close()
            voskModel = null
        } catch (_: Exception) {}

        super.onDestroy()
    }
}

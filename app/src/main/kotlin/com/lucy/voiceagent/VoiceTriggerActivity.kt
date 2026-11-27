package com.lucy.voiceagent

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import timber.log.Timber

/**
 * VoiceTriggerActivity: Transparent trampoline activity that brings the app to foreground
 * on Android 15 to legally initiate microphone foreground service and show Siri-like glow overlay.
 */
class VoiceTriggerActivity : Activity() {

    companion object {
        fun launch(context: Context) {
            val intent = Intent(context, VoiceTriggerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasOverlay = Settings.canDrawOverlays(this)

        if (!hasMic) {
            Toast.makeText(this, "Microphone permission required for Lucy", Toast.LENGTH_SHORT).show()
            Timber.w("VoiceTriggerActivity cancelled: RECORD_AUDIO permission missing")
            finish()
            return
        }

        if (!hasOverlay) {
            Toast.makeText(this, "Overlay permission required for Lucy", Toast.LENGTH_SHORT).show()
            Timber.w("VoiceTriggerActivity cancelled: SYSTEM_ALERT_WINDOW permission missing")
            finish()
            return
        }

        if (intent.getBooleanExtra("START_WAKE_WORD_SERVICE", false)) {
            WakeWordService.startService(this)
            Toast.makeText(this, "Hey Lucy Hands-Free Resumed", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Haptic feedback & subtle activation tone
        playActivationToneAndHaptic()

        // Start Lucy Siri-like Overlay Service with speech listening active
        LucyOverlayService.startOverlay(this, startListening = true)

        // Finish transparent activity immediately
        finish()
    }

    @SuppressLint("MissingPermission")
    private fun playActivationToneAndHaptic() {
        try {
            val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
        } catch (_: Exception) {
            // ignore
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
                val vibrator = vibratorManager.defaultVibrator
                vibrator.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                @Suppress("DEPRECATION")
                vibrator.vibrate(50)
            }
        } catch (e: Exception) {
            // ignore
        }
    }
}

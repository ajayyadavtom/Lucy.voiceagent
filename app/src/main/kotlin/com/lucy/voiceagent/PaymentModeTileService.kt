package com.lucy.voiceagent

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import timber.log.Timber

class PaymentModeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val isEnabled = isAccessibilityEnabled(this)

        if (isEnabled) {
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

            val tile = qsTile
            if (tile != null) {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Payment Safe"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Accessibility OFF"
                }
                tile.updateTile()
            }
            Toast.makeText(this, "Accessibility OFF — Safe for UPI Payments", Toast.LENGTH_LONG).show()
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
                val tile = qsTile
                if (tile != null) {
                    tile.state = Tile.STATE_ACTIVE
                    tile.label = "Lucy Active"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        tile.subtitle = "Tap to pause for UPI"
                    }
                    tile.updateTile()
                }
                Toast.makeText(this, "Lucy Accessibility ON", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Flip Lucy Accessibility ON in Settings", Toast.LENGTH_LONG).show()
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pendingIntent = PendingIntent.getActivity(
                        this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    startActivityAndCollapse(pendingIntent)
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(intent)
                }
            }
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val isEnabled = isAccessibilityEnabled(this)
        if (isEnabled) {
            tile.state = Tile.STATE_ACTIVE
            tile.label = "Lucy Active"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Tap to pause for UPI"
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Payment Safe"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Accessibility OFF"
            }
        }
        tile.updateTile()
    }

    private fun isAccessibilityEnabled(context: Context): Boolean {
        val expectedService = "${context.packageName}/${AutomationAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabledServices.contains(expectedService) || AutomationAccessibilityService.instance != null
    }
}

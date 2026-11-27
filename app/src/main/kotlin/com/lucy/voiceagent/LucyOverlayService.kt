package com.lucy.voiceagent

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

class LucyOverlayService : Service() {

    companion object {
        const val ACTION_SHOW_AND_LISTEN = "com.lucy.voiceagent.SHOW_AND_LISTEN"
        const val ACTION_START_LISTENING = "com.lucy.voiceagent.START_LISTENING"

        fun startOverlay(context: Context, startListening: Boolean = true, initialCommand: String? = null) {
            BottomDomeOverlayController.showAndListen(context.applicationContext, initialCommand)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val initialCommand = intent?.getStringExtra("INITIAL_COMMAND")
        BottomDomeOverlayController.showAndListen(applicationContext, initialCommand)
        stopSelf()
        return START_NOT_STICKY
    }
}

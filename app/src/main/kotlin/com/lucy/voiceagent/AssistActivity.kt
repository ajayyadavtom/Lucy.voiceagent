package com.lucy.voiceagent

import android.app.Activity
import android.os.Bundle

class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LucyOverlayService.startOverlay(this, startListening = true)
        finish()
    }
}

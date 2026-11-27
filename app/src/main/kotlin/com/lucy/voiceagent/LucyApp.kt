package com.lucy.voiceagent

import android.app.Application
import com.mappls.sdk.maps.Mappls
import timber.log.Timber

class LucyApp : Application() {

    override fun onCreate() {
        super.onCreate()

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        setupUncaughtExceptionHandler()

        try {
            Mappls.getInstance(this)
        } catch (e: Exception) {
            Timber.e(e, "Mappls initialization failed")
        }
    }

    private fun setupUncaughtExceptionHandler() {
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (isMapplsConfigurationException(throwable)) {
                Timber.e(
                    throwable,
                    "Caught Mappls SDK configuration exception on thread [%s]. " +
                            "Please check your Package Name ('com.lucy.voiceagent') & App Fingerprint (SHA-1) in Mappls Developer Console.",
                    thread.name,
                )
                // Suppress app crash caused by invalid Mappls OLF / configuration background thread validation
                return@setDefaultUncaughtExceptionHandler
            }
            originalHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun isMapplsConfigurationException(throwable: Throwable?): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            val message = current.message
            val stackTraceString = current.stackTrace.joinToString("\n") { it.toString() }
            val isMapplsError = (message?.contains("Invalid Configuration", ignoreCase = true) == true) ||
                    (message?.contains("Package Name / App Fingerprint", ignoreCase = true) == true) ||
                    stackTraceString.contains("com.mappls.sdk.core.MapplsInitialiser") ||
                    stackTraceString.contains("validateOlf")
            if ((current is IllegalStateException) && isMapplsError) {
                return true
            }
            current = current.cause
        }
        return false
    }
}



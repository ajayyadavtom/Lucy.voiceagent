package com.lucy.voiceagent

import android.content.Context
import android.content.SharedPreferences

object LucyPrefs {
    private const val PREFS_NAME = "lucy_prefs"
    private const val KEY_GEMINI_API_KEY = "gemini_api_key"
    private const val KEY_GEMINI_MODEL = "gemini_model"
    private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
    private const val KEY_AI_PROVIDER = "ai_provider"
    private const val KEY_CUSTOM_BASE_URL = "custom_base_url"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun getApiKey(context: Context): String {
        return getPrefs(context).getString(KEY_GEMINI_API_KEY, "") ?: ""
    }

    fun setApiKey(context: Context, key: String) {
        val cleaned = key.replace("\n", "").replace("\r", "").trim()
        getPrefs(context).edit().putString(KEY_GEMINI_API_KEY, cleaned).apply()
    }

    fun getMaskedApiKey(context: Context): String {
        val key = getApiKey(context)
        if (key.isBlank()) return "No Key Saved"
        return if (key.length > 8) {
            "Key Saved (${key.take(4)}...${key.takeLast(4)})"
        } else {
            "Key Saved"
        }
    }

    fun getSelectedModel(context: Context): String {
        return getPrefs(context).getString(KEY_GEMINI_MODEL, "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
    }

    fun setSelectedModel(context: Context, model: String) {
        getPrefs(context).edit().putString(KEY_GEMINI_MODEL, model).apply()
    }

    fun isWakeWordEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_WAKE_WORD_ENABLED, false)
    }

    fun setWakeWordEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_WAKE_WORD_ENABLED, enabled).apply()
    }

    fun getAiProvider(context: Context): String {
        return getPrefs(context).getString(KEY_AI_PROVIDER, "NO_KEY_FREE") ?: "NO_KEY_FREE"
    }

    fun setAiProvider(context: Context, provider: String) {
        getPrefs(context).edit().putString(KEY_AI_PROVIDER, provider).apply()
    }

    fun getCustomBaseUrl(context: Context): String {
        return getPrefs(context).getString(KEY_CUSTOM_BASE_URL, "") ?: ""
    }

    fun setCustomBaseUrl(context: Context, url: String) {
        getPrefs(context).edit().putString(KEY_CUSTOM_BASE_URL, url.trim()).apply()
    }
}

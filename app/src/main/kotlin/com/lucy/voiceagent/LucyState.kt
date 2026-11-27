package com.lucy.voiceagent

sealed interface LucyState {
    object Idle : LucyState
    data class Listening(val partialText: String = "", val rmsAmplitude: Float = 0f) : LucyState
    object Thinking : LucyState
    data class ExecutingTool(val toolName: String) : LucyState
    data class Speaking(val text: String) : LucyState
    data class Error(val message: String) : LucyState
}

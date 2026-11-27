package com.lucy.voiceagent

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    fun onCreate() {
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}

object BottomDomeOverlayController {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var overlayView: ComposeView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayLifecycleOwner: OverlayLifecycleOwner? = null

    private val _state = MutableStateFlow<LucyState>(LucyState.Idle)
    val state: StateFlow<LucyState> = _state.asStateFlow()

    private val controllerScope = CoroutineScope(Dispatchers.Main + Job())
    private var voiceEngine: VoiceEngine? = null
    private var universalAiBrain: UniversalAiBrain? = null
    private var activeDismissCallback: (() -> Unit)? = null
    private var currentPendingAction: String? = null

    fun isOverlayShowing(): Boolean {
        return overlayView?.isAttachedToWindow == true
    }

    fun showAndListen(context: Context, initialCommand: String? = null, onDismissed: (() -> Unit)? = null) {
        mainHandler.post {
            Log.d("LUCY_DEBUG", "BottomDomeOverlayController.showAndListen called with initialCommand: '$initialCommand'")
            val appContext = context.applicationContext

            if (!Settings.canDrawOverlays(appContext)) {
                Log.e("LUCY_DEBUG", "Overlay permission missing!")
                Toast.makeText(appContext, "Overlay permission missing", Toast.LENGTH_LONG).show()
                onDismissed?.invoke()
                return@post
            }

            activeDismissCallback = onDismissed

            if (windowManager == null) {
                windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            }
            if (universalAiBrain == null) {
                universalAiBrain = UniversalAiBrain(appContext)
            }

            if (voiceEngine == null) {
                voiceEngine = VoiceEngine(
                    context = appContext,
                    onPartialSpeech = { partial ->
                        _state.value = LucyState.Listening(
                            partialText = partial,
                            rmsAmplitude = (_state.value as? LucyState.Listening)?.rmsAmplitude ?: 0.2f
                        )
                    },
                    onFinalSpeech = { final ->
                        if (final.isNotBlank()) {
                            processUserQuery(appContext, final)
                        } else {
                            _state.value = LucyState.Idle
                        }
                    },
                    onRmsUpdated = { rms ->
                        val currentPartial = (_state.value as? LucyState.Listening)?.partialText ?: ""
                        _state.value = LucyState.Listening(partialText = currentPartial, rmsAmplitude = rms)
                    },
                    onError = { errMsg ->
                        Log.w("LUCY_DEBUG", "VoiceEngine error in overlay: $errMsg")
                        if (currentPendingAction != null && (errMsg.contains("no speech", ignoreCase = true) || errMsg.contains("timeout", ignoreCase = true) || errMsg.contains("no match", ignoreCase = true))) {
                            Log.d("LUCY_DEBUG", "Follow-up timed out -> clearing pending action and dismissing overlay")
                            currentPendingAction = null
                            dismiss(appContext)
                        } else if (errMsg.contains("busy", ignoreCase = true) || errMsg.contains("client", ignoreCase = true) || errMsg.contains("audio", ignoreCase = true)) {
                            controllerScope.launch {
                                delay(600L)
                                startListeningFlow()
                            }
                        } else {
                            _state.value = LucyState.Error(errMsg)
                            voiceEngine?.speak(errMsg) {
                                dismiss(appContext)
                            }
                        }
                    }
                )
            }

            if (overlayView?.isAttachedToWindow == true) {
                Log.d("LUCY_DEBUG", "Overlay view already attached to window, triggering listening flow")
                if (!initialCommand.isNullOrBlank()) {
                    processUserQuery(appContext, initialCommand)
                } else {
                    startListeningFlow()
                }
                return@post
            }

            overlayParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM
            }

            overlayLifecycleOwner = OverlayLifecycleOwner().apply { onCreate() }

            overlayView = ComposeView(appContext).apply {
                setViewTreeLifecycleOwner(overlayLifecycleOwner!!)
                setViewTreeSavedStateRegistryOwner(overlayLifecycleOwner!!)
                setViewTreeViewModelStoreOwner(overlayLifecycleOwner!!)
                setContent {
                    val currentState by state.collectAsState()
                    SiriGlowOverlayScreen(
                        state = currentState,
                        onOrbClick = {
                            if (currentState is LucyState.Listening) {
                                voiceEngine?.stopListening()
                            } else {
                                startListeningFlow()
                            }
                        },
                        onDismiss = {
                            dismiss(appContext)
                        }
                    )
                }
            }

            try {
                windowManager?.addView(overlayView, overlayParams)
                Log.d("LUCY_DEBUG", "BottomDomeOverlayController windowManager.addView succeeded")
            } catch (e: Exception) {
                Log.e("LUCY_DEBUG", "Error adding overlay view in BottomDomeOverlayController", e)
                Toast.makeText(appContext, "Overlay Error: ${e.javaClass.simpleName}: ${e.message}", Toast.LENGTH_LONG).show()
                dismiss(appContext)
                return@post
            }

            if (!initialCommand.isNullOrBlank()) {
                processUserQuery(appContext, initialCommand)
            } else {
                startListeningFlow()
            }
        }
    }

    private fun startListeningFlow() {
        _state.value = LucyState.Listening()
        controllerScope.launch {
            delay(200L)
            voiceEngine?.startListening()
        }
    }

    private fun processUserQuery(context: Context, query: String) {
        _state.value = LucyState.Thinking
        controllerScope.launch {
            val provider = LucyPrefs.getAiProvider(context)
            val apiKey = LucyPrefs.getApiKey(context)
            val router = LocalIntentRouter(context)

            val reply: LucyReply = if (provider != "NO_KEY_FREE" && apiKey.isNotBlank() && currentPendingAction == null) {
                val aiText = universalAiBrain?.processQuery(query) ?: "Completed."
                val expectMore = aiText.trim().endsWith("?")
                LucyReply(aiText, expectFollowUp = expectMore, pendingAction = if (expectMore) "AI_FOLLOW_UP" else null)
            } else {
                router.routeReply(context, query, currentPendingAction)
            }

            _state.value = LucyState.Speaking(reply.spokenText)

            voiceEngine?.speak(reply.spokenText) {
                if (reply.expectFollowUp) {
                    currentPendingAction = reply.pendingAction
                    Log.d("LUCY_DEBUG", "Auto follow-up expected (pendingAction=$currentPendingAction) -> re-opening mic in overlay")
                    controllerScope.launch {
                        delay(200L)
                        _state.value = LucyState.Listening()
                        voiceEngine?.startListening()
                    }
                } else {
                    currentPendingAction = null
                    controllerScope.launch {
                        delay(1200L)
                        dismiss(context)
                    }
                }
            }
        }
    }

    fun dismiss(context: Context) {
        mainHandler.post {
            Log.d("LUCY_DEBUG", "BottomDomeOverlayController.dismiss called")
            currentPendingAction = null
            voiceEngine?.stopTts()
            voiceEngine?.stopListening()
            _state.value = LucyState.Idle

            if (overlayView != null) {
                try {
                    windowManager?.removeView(overlayView)
                } catch (e: Exception) {
                    Log.e("LUCY_DEBUG", "Error removing overlay view", e)
                }
                overlayView = null
            }

            overlayLifecycleOwner?.onDestroy()
            overlayLifecycleOwner = null

            val callback = activeDismissCallback
            activeDismissCallback = null
            callback?.invoke()
        }
    }
}

@Composable
fun SiriGlowOverlayScreen(
    state: LucyState,
    onOrbClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "SiriGlowTransition")

    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseScale"
    )

    val rmsAmplitude = (state as? LucyState.Listening)?.rmsAmplitude ?: 0f
    val dynamicOrbScale = pulseScale + (rmsAmplitude * 0.4f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 24.dp, start = 16.dp, end = 16.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(Color.Black.copy(alpha = 0.88f))
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount > 30) {
                        onDismiss()
                    }
                }
            }
            .padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.3f))
            )

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                contentAlignment = Alignment.Center
            ) {
                when (state) {
                    is LucyState.Idle -> {
                        Text(
                            text = "Tap glowing orb or say 'Lucy'...",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }
                    is LucyState.Listening -> {
                        val text = if (state.partialText.isNotBlank()) state.partialText else "Listening..."
                        Text(
                            text = text,
                            color = Color(0xFF00F2FE),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                    }
                    is LucyState.Thinking -> {
                        Text(
                            text = "Thinking...",
                            color = Color(0xFFE087FF),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }
                    is LucyState.ExecutingTool -> {
                        Text(
                            text = "Executing ${state.toolName}...",
                            color = Color(0xFFFF80BF),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }
                    is LucyState.Speaking -> {
                        Text(
                            text = state.text,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Center
                        )
                    }
                    is LucyState.Error -> {
                        Text(
                            text = state.message,
                            color = Color(0xFFFF5252),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clickable { onOrbClick() },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size((72 * dynamicOrbScale).dp)) {
                    val orbGradient = Brush.sweepGradient(
                        listOf(
                            Color(0xFF00F2FE),
                            Color(0xFF7F00FF),
                            Color(0xFFFF007F),
                            Color(0xFF00F2FE)
                        )
                    )
                    drawCircle(
                        brush = orbGradient,
                        alpha = 0.85f
                    )
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                )
            }
        }
    }
}

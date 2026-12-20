package com.lucy.voiceagent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import timber.log.Timber

class MainActivity : ComponentActivity() {

    private lateinit var aiBrain: UniversalAiBrain

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        aiBrain = UniversalAiBrain(this)

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }

        setContent {
            LucyDashboardTheme {
                LucyDashboardScreen(
                    aiBrain = aiBrain,
                    onActivateClick = {
                        if (checkOverlayPermission()) {
                            LucyOverlayService.startOverlay(this, startListening = true)
                        } else {
                            requestOverlayPermission()
                        }
                    },
                    onRequestPermissions = { requestAppPermissions() },
                    onRequestOverlay = { requestOverlayPermission() },
                    onRequestAccessibility = { openAccessibilitySettings() },
                    onRequestBatteryOptimization = { requestBatteryOptimizationExemption() }
                )
            }
        }
    }

    private fun checkOverlayPermission(): Boolean {
        return Settings.canDrawOverlays(this)
    }

    private fun requestOverlayPermission() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open overlay settings", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open accessibility settings", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestBatteryOptimizationExemption() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun requestAppPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), 101)
    }
}

@Composable
fun LucyDashboardTheme(content: @Composable () -> Unit) {
    androidx.compose.material3.MaterialTheme(
        colorScheme = androidx.compose.material3.darkColorScheme(
            background = Color(0xFF0F0F14),
            surface = Color(0xFF1A1A24),
            primary = Color(0xFF00F2FE),
            secondary = Color(0xFF7F00FF)
        ),
        content = content
    )
}

@Composable
fun LucyDashboardScreen(
    aiBrain: UniversalAiBrain,
    onActivateClick: () -> Unit,
    onRequestPermissions: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestBatteryOptimization: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var selectedProvider by remember { mutableStateOf(LucyPrefs.getAiProvider(context)) }
    var apiKey by remember { mutableStateOf(LucyPrefs.getApiKey(context)) }
    var selectedModel by remember { mutableStateOf(LucyPrefs.getSelectedModel(context)) }
    var customBaseUrl by remember { mutableStateOf(LucyPrefs.getCustomBaseUrl(context)) }
    var wakeWordEnabled by remember { mutableStateOf(LucyPrefs.isWakeWordEnabled(context)) }
    var testResultText by remember { mutableStateOf("") }
    var isTestingKey by remember { mutableStateOf(false) }

    val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val hasOverlay = Settings.canDrawOverlays(context)
    val hasContacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    val hasAccessibility = isAccessibilityServiceEnabled(context)
    val hasBatteryExemption = isIgnoringBatteryOptimizations(context)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0E15))
            .verticalScroll(scrollState)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Lucy Voice Agent",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Siri-like AI Assistant for Android 15",
            color = Color(0xFF00F2FE),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.height(24.dp))

        BigGlowingOrbButton(onClick = onActivateClick)

        Spacer(modifier = Modifier.height(24.dp))

        // Hands-Free Wake Word Mode Toggle
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF181926))
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hands-Free 'Hey Lucy' Mode",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Listens for 'Lucy' in background to pop up assistant",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = wakeWordEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (!hasMic) {
                                    onRequestPermissions()
                                    Toast.makeText(context, "Microphone permission required for Hands-Free mode", Toast.LENGTH_SHORT).show()
                                    return@Switch
                                }
                                if (!Settings.canDrawOverlays(context)) {
                                    Toast.makeText(context, "Display over other apps permission required for Hey Lucy overlay", Toast.LENGTH_LONG).show()
                                    onRequestOverlay()
                                    return@Switch
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    val hasNotif = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                                    if (!hasNotif) {
                                        onRequestPermissions()
                                    }
                                }

                                wakeWordEnabled = true
                                LucyPrefs.setWakeWordEnabled(context, true)
                                try {
                                    WakeWordService.startService(context)
                                    Toast.makeText(context, "Hey Lucy Mode Turned ON", Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Timber.e(e, "Failed to start WakeWordService")
                                    Toast.makeText(context, "Hands-Free Error: ${e.message}", Toast.LENGTH_LONG).show()
                                    wakeWordEnabled = false
                                    LucyPrefs.setWakeWordEnabled(context, false)
                                }
                            } else {
                                wakeWordEnabled = false
                                LucyPrefs.setWakeWordEnabled(context, false)
                                try {
                                    WakeWordService.stopService(context)
                                    Toast.makeText(context, "Hey Lucy Mode Turned OFF", Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Timber.e(e, "Failed to stop WakeWordService")
                                }
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFF00F2FE)
                        )
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        if (!Settings.canDrawOverlays(context)) {
                            Toast.makeText(context, "Display over other apps permission required", Toast.LENGTH_LONG).show()
                            onRequestOverlay()
                        } else {
                            BottomDomeOverlayController.showAndListen(context.applicationContext, null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00F2FE))
                ) {
                    Text(text = "Test Bottom Dome", color = Color(0xFF00F2FE), fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                androidx.compose.material3.OutlinedButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            try {
                                val statusBarManager = context.getSystemService(android.app.StatusBarManager::class.java)
                                statusBarManager?.requestAddTileService(
                                    android.content.ComponentName(context, PaymentModeTileService::class.java),
                                    "Lucy Pay Mode",
                                    android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_launcher),
                                    context.mainExecutor
                                ) { resultCode ->
                                    Timber.d("requestAddTileService result: $resultCode")
                                }
                            } catch (e: Exception) {
                                Timber.e(e, "Error requesting Quick Settings tile add")
                                Toast.makeText(context, "Add 'Lucy Pay Mode' from Quick Settings edit menu", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            Toast.makeText(context, "Add 'Lucy Pay Mode' from Quick Settings edit menu", Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE087FF))
                ) {
                    Text(text = "Add Pay Mode Tile to Quick Settings", color = Color(0xFFE087FF), fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Universal AI Brain Settings Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF181926))
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "AI Brain Provider",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(10.dp))

                val providers = listOf(
                    "NO_KEY_FREE" to "Free Built-in Mode (No Key)",
                    "GEMINI" to "Google Gemini",
                    "SARVAM" to "Sarvam AI",
                    "OPENAI" to "ChatGPT (OpenAI)",
                    "CUSTOM_OPENAI" to "Custom OpenAI-Compatible"
                )

                providers.forEach { (id, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedProvider = id
                                LucyPrefs.setAiProvider(context, id)
                            }
                            .padding(vertical = 4.dp)
                    ) {
                        RadioButton(
                            selected = selectedProvider == id,
                            onClick = {
                                selectedProvider = id
                                LucyPrefs.setAiProvider(context, id)
                            },
                            colors = RadioButtonDefaults.colors(selectedColor = Color(0xFF00F2FE))
                        )
                        Text(text = label, color = Color.White, fontSize = 14.sp)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (selectedProvider == "NO_KEY_FREE") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF00E676).copy(alpha = 0.15f))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "Active: Free Built-in Mode (Live Weather + Web Reader + Device Control)",
                            color = Color(0xFF00E676),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { input ->
                            apiKey = input
                            LucyPrefs.setApiKey(context, input)
                        },
                        label = { Text("API Key", color = Color.Gray) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF00F2FE),
                            unfocusedBorderColor = Color.Gray.copy(alpha = 0.5f),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = selectedModel,
                        onValueChange = { input ->
                            selectedModel = input
                            LucyPrefs.setSelectedModel(context, input)
                        },
                        label = { Text("Model ID (e.g. gpt-4o-mini / gemini-3.5-flash-lite)", color = Color.Gray) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF00F2FE),
                            unfocusedBorderColor = Color.Gray.copy(alpha = 0.5f),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (selectedProvider == "CUSTOM_OPENAI") {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customBaseUrl,
                            onValueChange = { input ->
                                customBaseUrl = input
                                LucyPrefs.setCustomBaseUrl(context, input)
                            },
                            label = { Text("Custom Base URL (chat/completions)", color = Color.Gray) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF00F2FE),
                                unfocusedBorderColor = Color.Gray.copy(alpha = 0.5f),
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            isTestingKey = true
                            testResultText = "Testing connection..."
                            scope.launch {
                                val res = aiBrain.testConnection()
                                isTestingKey = false
                                testResultText = res
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F00FF)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isTestingKey) "Testing..." else "Save & Test Connection", color = Color.White)
                    }

                    if (testResultText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black.copy(alpha = 0.4f))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = testResultText,
                                color = if (testResultText.startsWith("Connected!")) Color(0xFF00E676) else Color(0xFFFF5252),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Permissions & Vivo Reliability Checklist
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF181926))
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "Vivo & Android 15 Reliability Checklist",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(12.dp))

                ChecklistItem(
                    title = "Microphone Permission",
                    isGranted = hasMic,
                    onClick = onRequestPermissions
                )
                ChecklistItem(
                    title = "Display Over Other Apps (Overlay)",
                    isGranted = hasOverlay,
                    onClick = onRequestOverlay
                )
                ChecklistItem(
                    title = "Accessibility Automation Service",
                    isGranted = hasAccessibility,
                    onClick = onRequestAccessibility
                )
                ChecklistItem(
                    title = "Contacts & Call Permissions",
                    isGranted = hasContacts,
                    onClick = onRequestPermissions
                )
                ChecklistItem(
                    title = "Ignore Battery Optimizations (Vivo Fix)",
                    isGranted = hasBatteryExemption,
                    onClick = onRequestBatteryOptimization
                )
            }
        }

        // Extra bottom spacing to prevent clipping over the last card when scrolling
        Spacer(modifier = Modifier.height(60.dp))
    }
}

@Composable
fun BigGlowingOrbButton(onClick: () -> Unit) {
    val infiniteTransition = rememberInfiniteTransition(label = "OrbPulse")
    val scale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "OrbScale"
    )

    Box(
        modifier = Modifier
            .size(160.dp)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size((160 * scale).dp)) {
            val gradient = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF00F2FE).copy(alpha = 0.8f),
                    Color(0xFF7F00FF).copy(alpha = 0.6f),
                    Color(0xFFFF007F).copy(alpha = 0.3f),
                    Color.Transparent
                )
            )
            drawCircle(brush = gradient)
        }

        Box(
            modifier = Modifier
                .size(110.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF00F2FE), Color(0xFF7F00FF))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Activate",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Lucy",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
fun ChecklistItem(title: String, isGranted: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(if (isGranted) Color(0xFF00E676) else Color(0xFFFF5252))
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 13.sp
            )
        }
        Text(
            text = if (isGranted) "ENABLED" else "ENABLE",
            color = if (isGranted) Color(0xFF00E676) else Color(0xFF00F2FE),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabledServices.contains(context.packageName)
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

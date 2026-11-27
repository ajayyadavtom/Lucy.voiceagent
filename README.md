# Lucy Voice Agent — Android Native AI Assistant (Android 15)

**Lucy Voice Agent** is an advanced, native Android voice assistant built with Kotlin and Jetpack Compose. Designed for Android 15 (tested on Vivo V2225), Lucy delivers a hands-free "Hey Lucy" wake-word experience, a bottom-anchored Siri/Gemini glowing dome popup, Google Assistant-style multi-turn follow-up conversations, offline math solving, instant YouTube auto-play, automated WhatsApp messaging, phone calls, live weather forecasting, device hardware controls, accessibility screen reading, and multi-provider LLM brain integration.

---

## Key Features & Highlights

### 1. Offline Hands-Free Wake-Word Detection (`WakeWordService.kt`)
- **100% Offline Wake-Word Engine**: Powered by [Vosk Android SDK](https://alphacephei.com/vosk/) (`com.alphacephei:vosk-android:0.3.75`) running in a foreground service with `foregroundServiceType="microphone"`.
- **Automatic Model Downloader (`VoskModelManager.kt`)**: Downloads and unzips the Indian-English offline model (`vosk-model-small-en-in-0.4`, ~36MB) on demand with real-time progress shown in the notification shade.
- **Constrained Grammar**: Uses constrained grammar `["hey lucy", "hey luci", "hey", "hello", "yes", "no", "okay", "[unk]"]` for ultra-fast, zero-latency, low-CPU wake-word matching.
- **Continuous Silent Listening**: Zero mic indicator blinking, zero audio ducking/beeping, and zero 5-second timeouts.
- **Media & Call Auto-Pause**: Automatically pauses background microphone monitoring when YouTube, Spotify, video reels, or phone calls are active (`audioManager.isMusicActive` or in-call modes), resuming automatically when playback or call finishes.
- **1-Tap Notification Controls**: Features a 1-tap `Pause / Resume` action button in the persistent notification shade.
- **Screen Lock Lifecycle**: Pauses Vosk on screen lock (`ACTION_SCREEN_OFF`) and cleanly recreates the audio thread on screen unlock (`ACTION_USER_PRESENT` / `ACTION_SCREEN_ON`).
- **15-Second Safety Watchdog**: Prevents stuck background states if the overlay UI ever closes unexpectedly.
- **Reboot Resilience (`BootReceiver.kt`)**: Posts a high-priority notification on phone reboot (`BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED`) to resume hands-free listening in one tap.

### 2. Siri/Gemini Bottom Glowing Dome Overlay (`BottomDomeOverlayController.kt`)
- **Direct Window Attachment**: Attaches a bottom-anchored overlay view directly via `WindowManager` (`TYPE_APPLICATION_OVERLAY`, `MATCH_PARENT` x `WRAP_CONTENT`, `Gravity.BOTTOM`) to circumvent Android 15 background service launch restrictions.
- **Jetpack Compose UI in Service**: Uses a custom `OverlayLifecycleOwner` (`LifecycleOwner`, `SavedStateRegistryOwner`, `ViewModelStoreOwner` moved to `RESUMED`) for stable Jetpack Compose rendering outside an Activity.
- **Animated Siri/Gemini Dome**: Features an animated cyan-violet-magenta glowing orb that scales dynamically with live RMS voice volume, a live speech transcription caption, and response text rendering.

### 3. Google-Style Multi-Turn Auto Follow-Up Conversations
- **Auto-Reopening Microphone**: When Lucy asks a follow-up question (e.g. *"Which city's weather would you like to know?"*, *"Who would you like me to call?"*, or any AI question ending in `?`), the bottom dome stays open, waits 200ms after TTS finishes, and automatically re-opens the microphone so the user can answer naturally without saying "Hey Lucy" again.
- **Slot Filling Engine (`LocalIntentRouter.kt`)**: Returns typed `LucyReply(spokenText, expectFollowUp, pendingAction)` data structures to handle multi-turn slot filling for weather, phone calls, WhatsApp messages, and AI responses.
- **Silence Timeout Recovery**: Automatically clears pending actions and dismisses the dome if the user remains silent during a follow-up prompt.

### 4. Strict Priority Intent Router & Tool Execution
- **Utterance Normalization**: Normalizes incoming speech and strips leading wake words or SpeechRecognizer mishearings (`hey lucy`, `luci`, `loc`, etc.).
- **Priority Intent Chain**:
  1. **Priority 1: Offline Math Solver (`MathEvaluator.kt`)**: Recursive-descent expression parser evaluating spoken numbers (`zero`..`twenty`, `hundred`, `thousand`) and operators (`plus`, `minus`, `times`, `divided by`, `into`, `to the power of`, `percent of`).
  2. **Priority 2: YouTube Auto-Play & Search (`ToolExecutor.kt`)**: Fetches video ID via OkHttp search query extraction and launches direct auto-play video intents (`https://www.youtube.com/watch?v=videoId`). Fallback automatically opens search results and uses `AutomationAccessibilityService` to tap the first video result card.
  3. **Priority 3: WhatsApp Messaging**: Resolves contacts from `ContactsContract` (with `"my <relation>"` fallback matching like `"my mom"` -> `"mom"`), normalizes digits to India `+91` format, launches WhatsApp deep links, and triggers `AutomationAccessibilityService` to auto-tap the Send button.
  4. **Priority 4: Phone Calls**: ContactsContract matching with `ACTION_CALL` and `ACTION_DIAL` permission fallback.
  5. **Priority 5: Timers & Alarms**: Direct `AlarmClock.ACTION_SET_TIMER` and `AlarmClock.ACTION_SET_ALARM` integration.
  6. **Priority 6: Live Weather (`LiveWebEngine.kt`)**: Geocodes city names or retrieves GPS/IP location, fetching live forecasts from Open-Meteo API.
  7. **Priority 7: Device Hardware Controls**: Flashlight on/off, media volume adjust/mute, screenshot capture, navigation actions (home, back, recents, notifications), battery level, and date/time info.
  8. **Priority 8: Screen Reading & Compound Actions (`AutomationAccessibilityService.kt`)**: Reads all visible text on the active screen and performs accessibility element clicks/scrolls.
  9. **Priority 9: App Launching**: Alias dictionary mapping (Instagram, Spotify, YouTube, Chrome, Maps, Calculator, Settings, etc.) + installed launcher activity query.
  10. **Priority 10: Keyless Web Search & Multi-Provider AI Brain (`UniversalAiBrain.kt`)**:
      - **Keyless Web Search (`LiveWebEngine.kt`)**: Wikipedia full-text search API, Wikipedia article extracts, DuckDuckGo instant answers, and DuckDuckGo Lite scraper.
      - **Multi-Model AI Brain**: Google Gemini 1.5 Flash, Sarvam AI (`sarvam-105b-conversations`), OpenAI `gpt-4o-mini`, or custom OpenAI-compatible endpoints.

### 5. Modern Compose Dashboard UI (`MainActivity.kt`)
- Dark neumorphic dashboard with real-time permission status checks for Microphone, Display Over Other Apps, Accessibility Service, and Battery Optimization Exemption.
- Hands-Free toggle switch and AI Brain Provider configuration.
- **"Test Bottom Dome" Button**: Instant 1-second verification button to render and test the bottom Siri/Gemini dome overlay on demand.

---

## Project Structure

```
Lucy.voiceagent/
├── app/
│   ├── src/main/
│   │   ├── kotlin/com/lucy/voiceagent/
│   │   │   ├── MainActivity.kt                      # Main Compose Dashboard UI & permissions
│   │   │   ├── WakeWordService.kt                   # Foreground Service (Vosk offline wake-word loop)
│   │   │   ├── VoskModelManager.kt                  # Auto-downloader for Vosk offline model
│   │   │   ├── BottomDomeOverlayController.kt       # In-process WindowManager bottom Siri/Gemini dome
│   │   │   ├── VoiceEngine.kt                       # Command SpeechRecognizer & TTS progress listener
│   │   │   ├── LocalIntentRouter.kt                 # Priority intent router & LucyReply slot-filling
│   │   │   ├── UniversalAiBrain.kt                  # Multi-step LLM brain (Gemini, Sarvam, OpenAI)
│   │   │   ├── ToolExecutor.kt                      # System actions (YouTube, Phone, Apps, Devices)
│   │   │   ├── LiveWebEngine.kt                     # Weather forecasts & Keyless web search
│   │   │   ├── MathEvaluator.kt                     # Offline recursive-descent math parser
│   │   │   ├── AutomationAccessibilityService.kt   # Screen reader, auto-send WhatsApp, UI automation
│   │   │   ├── BootReceiver.kt                      # Boot completion listener & resume notification
│   │   │   ├── VoiceTriggerActivity.kt              # Transparent activity for foreground transitions
│   │   │   ├── LucyPrefs.kt                         # Shared preferences storage
│   │   │   └── LucyState.kt                         # State Flow definitions (Listening, Thinking, Speaking)
│   │   ├── res/
│   │   │   ├── drawable/
│   │   │   └── layout/
│   │   └── AndroidManifest.xml                      # Services, permissions, and receivers
│   ├── build.gradle.kts
│   └── proguard-rules.pro
├── settings.gradle.kts
├── build.gradle.kts
└── README.md
```

---

## Getting Started & Build Instructions

### Prerequisites
- **Android Studio**: Jellyfish / Ladybug or newer
- **Android SDK**: `compileSdk 37`, `minSdk 28`, `targetSdk 37`
- **JDK**: Java 11
- **Gradle**: 8.x

### 1. Build the Debug APK

```bash
# Clean and build debug APK using Gradle wrapper
./gradlew assembleDebug
```

Output APK location:
`app/build/outputs/apk/debug/app-debug.apk`

### 2. Install on Device via ADB

```bash
# Check device connection
adb devices

# Install APK
adb install -r app/build/outputs/apk/debug/app-debug.apk

# Launch MainActivity
adb shell am start -n com.lucy.voiceagent/.MainActivity
```

### 3. Permissions Setup

1. Open **Lucy Voice Agent** on your phone.
2. Grant **Microphone Permission** (`RECORD_AUDIO`).
3. Enable **Display over other apps** (`SYSTEM_ALERT_WINDOW`) for the bottom dome overlay.
4. (Optional) Enable **Accessibility Service** (`AutomationAccessibilityService`) for WhatsApp auto-send and screen reading.
5. (Optional) Exempt Lucy from **Battery Optimization** for uninterrupted background listening.

---

## Usage Guide

1. Toggle **Hands-Free 'Hey Lucy' Mode** to **ON** in the app dashboard.
2. Tap **Test Bottom Dome** to verify the Siri/Gemini bottom dome renders and listens properly.
3. Minimize the app or lock/unlock your screen. Lucy continues listening silently in the background.
4. Say *"Hey Lucy"* or one-breath commands like *"Hey Lucy open YouTube and play Starboy"*.
5. When Lucy asks a follow-up question (e.g. *"Which city's weather would you like to know?"*), answer directly (*"Bangalore"*)—the dome automatically re-opens the microphone without requiring "Hey Lucy" again!

---

## Tech Stack & Dependencies

- **Language**: Kotlin 2.2.10
- **UI Framework**: Jetpack Compose (BOM `2024.02.00`) & Material 3
- **Offline Wake-Word Engine**: Vosk Android SDK (`com.alphacephei:vosk-android:0.3.75`)
- **HTTP Client**: OkHttp 4.12.0
- **Networking**: Retrofit 2.9.0 & Gson 2.10.1
- **Async & Reactive**: Kotlin Coroutines & StateFlow
- **Logging**: Timber 5.0.1
- **AndroidX Core**: WorkManager, Core-KTX, AppCompat

---

## License

Designed and developed for native Android 15 performance.

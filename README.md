# AeroPilot — Open Android Mobile Agent

An open-source Android 13+ voice-and-vision mobile agent inspired by **Joyride** and **ChatGPT Skydive**, built so you are **not** locked into a ChatGPT Pro subscription.

## What It Does
- **Hybrid Screen Understanding**: Combines `MediaProjection` JPEG screenshots with Android's `AccessibilityNodeInfo` interactive UI tree (`0..1000` normalized coordinates) for faster, more accurate taps than vision-only loops.
- **Act & Guide Modes**:
  - **Act**: Autonomously taps, long-presses, swipes, types, opens apps, and navigates.
  - **Guide**: Draws on-screen highlight rings and captions over the target button without clicking, so you can walk through steps yourself.
- **Voice + Interruptions**: Continuous Android `SpeechRecognizer` + `TextToSpeech` feedback. Say **"stop"** or **"cancel"** at any time to halt immediately.
- **Quick Settings Tile & Floating HUD**: Start or stop sessions from Android's Quick Settings shade, with an always-visible floating status pill (`Mute` / `Stop`) and a **10-minute automatic session timeout**.
- **Built-in Safety Guard**: Automatically pauses and asks for explicit confirmation before payment, purchase, transfer, password, or account-deletion actions.
- **Bring Your Own Model**:
  - **Google Gemini API** (`gemini-2.5-flash` or `gemini-2.5-pro` via Google AI Studio key)
  - **OpenAI-Compatible / Local Proxy** (works with OpenAI, OpenRouter, Ollama, or local `http://127.0.0.1:3001/v1` proxies like FreeLLMAPI)

## How to Build the APK

### Option 1: GitHub Actions (No Android Studio needed)
1. Push this folder to a new GitHub repository on branch `main`.
2. Open the **Actions** tab and wait for **Build AeroPilot Debug APK** to finish.
3. Download `aeropilot-debug-apk` from the workflow artifacts and install `app-debug.apk` on your Android 13+ phone.

### Option 2: Local Build (macOS / Linux)
Requires **JDK 17+**, **Android SDK (API 35)**, and **Gradle 8.10+**:
```bash
export ANDROID_HOME=~/Library/Android/sdk
gradle assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## First-Time Phone Setup (Android 13+)
1. Open **AeroPilot** and enter your **Gemini API key** (or switch to **OpenAI-Compatible** and enter your endpoint URL & model).
2. Tap **Enable Accessibility** → **Downloaded / Installed apps** → turn on **AeroPilot Controls**.
   - *Note for OnePlus / OxygenOS & Samsung*: If Android greys out the toggle for a sideloaded APK, open **Settings → Apps → AeroPilot → ⋮ (top-right) → Allow restricted settings**, then return to Accessibility and enable **AeroPilot Controls**.
3. Tap **Start Session**, accept the Microphone and Screen Capture prompts, and speak your command.
4. *(Optional)* Swipe down twice on your notification shade → edit tiles → drag **AeroPilot** into Quick Settings for one-tap launch.

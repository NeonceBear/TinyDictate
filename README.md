# TinyDictate (Offline Android Voice Dictation)

**100% offline** Android voice dictation app powered by Telegram's open-source [**TinyASR**](https://github.com/dkaraush/tinyasr) (Apache 2.0).

Works on **any keyboard** (Gboard, Samsung Keyboard, SwiftKey, etc.) with **no `INTERNET` permission**.

## Features
- **Floating Mic Bubble** — draggable overlay button with live partial preview pill. Tap to dictate, tap **EN / HI** badge to switch languages instantly.
- **Accessibility Auto-Type** — injects transcribed text directly at the cursor in any focused text box (with clipboard fallback if a custom app blocks `ACTION_SET_TEXT`).
- **System Voice Input (`RecognitionService`)** — select *TinyDictate (Offline)* in **Settings → Voice Input** so keyboards/apps invoking Android's system voice input use TinyASR offline.
- **Bundled English + Hindi Models** — `en-ru-uk.tzf.gz` (~32 MiB), `hi-mr-ur.tzf.gz` (~30 MiB), and `silero_vad.onnx.gz` (~1.9 MiB) are bundled inside the APK and extracted once on first launch.

## How to Build the APK (Free via GitHub Actions — No SDK install needed!)

1. Create a new repository on [GitHub](https://github.com/new) (e.g. `TinyDictate`).
2. Upload/push the contents of `d:\Anti\TinyDictate` to the `main` branch (including the `.github/workflows/build-apk.yml` folder).
3. Open the **Actions** tab in your GitHub repo.
4. Wait for **Build TinyDictate Android APK** to finish (green checkmark).
5. Click the run → scroll to **Artifacts** → download **`TinyDictate-arm64-apk`**.
6. Unzip it, transfer `app-debug.apk` to your Android phone, and install it!

## First-Time Phone Setup
1. Open **TinyDictate** (first launch extracts the offline English + Hindi models into app storage — takes ~2 seconds).
2. Tap **Grant Microphone**.
3. Tap **Allow Floating Overlay**.
4. Tap **Enable Accessibility** → turn on **TinyDictate Auto-Type**.
5. *(Optional)* Tap **Set System Voice Input** → choose **TinyDictate (Offline)**.
6. Tap **Start Floating Mic Bubble** — now open WhatsApp, Notes, Chrome, or any app with any keyboard and tap the mic bubble to dictate offline!

## Project Structure
- `app/src/main/cpp/tinyasr_jni.c` — C/JNI bridge to `tinyasr.h` (with Android big-core pinning)
- `app/src/main/java/com/tinydictate/app/`
  - `TinyAsrNative.kt` — JNI declarations
  - `ModelManager.kt` — One-time `.gz` model extractor from APK assets
  - `TinyAsrEngine.kt` — AudioRecord (16 kHz) + single-worker TinyASR streaming engine
  - `DictationAccessibilityService.kt` — Inserts text into any focused input field
  - `FloatingMicService.kt` — Draggable overlay mic bubble + live preview pill + EN/HI toggle
  - `TinyRecognitionService.kt` — Android `RecognitionService` implementation
  - `MainActivity.kt` — Setup checklist, language selector, bubble toggle & test pad
- `.github/workflows/build-apk.yml` — Automated cloud build (Rust `cargo-ndk` + models + Gradle APK)

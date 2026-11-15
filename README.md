# Sarvam Speech to Text Android app

This is a complete native Android application that records up to 30 seconds of microphone audio and sends it to Sarvam AI for transcription. It uses Kotlin, Android Views, WAV audio at 16 kHz mono, and Sarvam's recommended `saaras:v4` model.

The app supports automatic language detection and all 22 Indian language codes documented for Saaras v4, plus English. It can transcribe, translate to English, transliterate, produce code-mixed output, or return verbatim text. Results can be selected, copied, shared, and cleared.

## Requirements

- Android Studio with JDK 17
- Android SDK Platform 35 and Build Tools 35
- An Android device or emulator running Android 7.0 (API 24) or newer
- A Sarvam API subscription key

The same project works in Android Studio on macOS and Windows. Do not copy a machine-specific `local.properties` file between computers; Android Studio creates the correct `sdk.dir` value on each machine.

## Open the project

1. Start Android Studio.
2. Choose **Open** and select this project folder.
3. Let Android Studio install any requested SDK components and finish Gradle Sync.

On Windows, if Android Studio asks about Gradle's JDK, select its bundled JDK 17. On macOS, use **Android Studio > Settings > Build, Execution, Deployment > Build Tools > Gradle** and select the bundled JDK 17 if needed.

## Add the Sarvam API key

Android Studio creates `local.properties` in the project root after the first sync. Add this line to that file:

```properties
SARVAM_API_KEY=PASTE_YOUR_SARVAM_API_KEY_HERE
```

Replace the placeholder with the key from your Sarvam account, then click **Build > Rebuild Project**. You can also set a `SARVAM_API_KEY` environment variable before starting Android Studio.

`local.properties` is ignored by Git. The key is compiled into this demonstration app, so a determined person can extract it from the APK. For a production release, keep the Sarvam key on a backend you control and have the Android app call that backend instead.

## Run the app

1. Connect an Android phone with USB debugging enabled, or create an emulator in **Device Manager**.
2. Select the device in Android Studio.
3. Click **Run**.
4. Allow microphone access when Android asks.
5. Select a spoken language and output mode.
6. Tap **Start recording**, speak, and tap **Stop and transcribe**. The app stops automatically at 30 seconds because the synchronous Sarvam REST endpoint accepts clips up to 30 seconds.

An emulator can record from the computer microphone, but a physical phone usually gives more representative audio quality.

## Build from a terminal

After the Gradle wrapper is present and Android SDK is configured:

macOS or Linux:

```bash
./gradlew assembleDebug
```

Windows Command Prompt or PowerShell:

```bat
gradlew.bat assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Project structure

- `MainActivity.kt` manages permissions, recording state, language and mode choices, and copy/share actions.
- `WavRecorder.kt` records 16-bit PCM audio and writes a valid WAV header.
- `SarvamApiClient.kt` sends a multipart request to `https://api.sarvam.ai/speech-to-text` with the `api-subscription-key` header.
- `activity_main.xml` contains the responsive Material interface.

## Important behavior

- The synchronous API integration deliberately limits recordings to 30 seconds.
- Selecting a known language generally improves accuracy. Use automatic detection only when the language is unknown.
- This app transcribes ambient microphone audio. Android normally prevents ordinary apps from directly capturing the internal audio of a phone call.
- Audio is stored only in the app cache and deleted after transcription or cancellation.

## Troubleshooting

**The app says the API key is missing**

Add `SARVAM_API_KEY` to `local.properties`, then rebuild. A running app does not see changes until it is rebuilt.

**Sarvam returns 403**

Confirm the key is correct and enabled for Speech to Text in your Sarvam account.

**Gradle reports that the Android SDK cannot be found**

Open the project once in Android Studio so it writes the correct `sdk.dir` entry to `local.properties`.

**No speech is captured on an emulator**

Enable microphone input in the emulator's extended controls or test on a physical Android phone.

## API references

- [Sarvam Speech to Text REST API](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/rest-api)
- [Sarvam Speech to Text overview](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/overview)
- [Sarvam language codes](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/how-to/specify-language-codes)
- [Sarvam authentication](https://docs.sarvam.ai/api-reference/authentication)

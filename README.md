# Indic Call & Captions for Android

A native Kotlin Android demo inspired by Rylo's calling and captioning workflow. It provides:

- A phone-number field that opens the Android system dialer with the number filled in.
- Live, partial speech-to-text captions using the device speech recognizer when no Sarvam API key is configured.
- Higher-quality Sarvam AI transcription when a Sarvam key is configured.
- Sarvam automatic language detection and 22 documented Indian language codes, plus English.
- Sarvam transcription, English translation, transliteration, code-mixed, and verbatim modes.
- Copy, share, and clear transcript actions.

The project uses Android Views, Material 3, Kotlin, and API 24 or newer. The same source project opens in Android Studio on macOS and Windows.

## How transcription mode is selected

No setting is required inside the app:

- **No Sarvam key:** the app starts live device speech recognition. On Android 12 or newer it first tries an available on-device recognizer and automatically falls back to the installed speech service if the offline language model is missing. Otherwise it uses the installed service directly. The service may use the internet when an offline language model is unavailable, and supported languages still depend on the phone's recognition provider.
- **Sarvam key present:** the app records a WAV clip of up to 30 seconds and submits it to Sarvam's `saaras:v4` endpoint. Sarvam output modes become available.

The free route requires no Sarvam or OpenAI key and creates no Sarvam usage. A device's recognition provider may use the internet if it cannot honor the offline preference.

## Calling behavior and the Rylo limitation

Enter a number and tap **Open phone dialer**. The app safely hands the number to the Android phone app, where the user confirms the call. It does not request direct-call or contact permissions.

This demo cannot caption the remote side of a normal cellular call on the same phone. Android reserves cellular call-audio capture for privileged/system applications; becoming the default dialer alone does not grant access to the other caller's audio. A production Rylo-equivalent experience therefore needs a VoIP/SIP or captioned-telephone backend that carries the call audio, streaming transcription, account/number provisioning, emergency-call handling, privacy controls, and the applicable telecom compliance work.

Live captions in this demo are intended for in-person conversations, speakerphone audio that reaches the microphone, and normal speech-to-text use.

## Requirements

- Android Studio with its bundled JDK 17
- Android SDK Platform 35 and Build Tools 35
- Android phone or emulator running Android 7.0 (API 24) or newer
- Microphone access
- Sarvam API key only if Sarvam transcription is desired

Do not copy `local.properties` between Mac and Windows. Android Studio creates the correct machine-specific `sdk.dir` on each computer.

## Run on macOS

1. Install and open Android Studio.
2. Select **Open** and choose this project folder.
3. Wait for Gradle Sync and accept any prompt to install Android SDK Platform 35 or Build Tools 35.
4. If Android Studio asks for a Gradle JDK, open **Android Studio > Settings > Build, Execution, Deployment > Build Tools > Gradle** and select the bundled JDK 17.
5. Connect an Android phone with USB debugging enabled, or create an emulator in **Tools > Device Manager**.
6. Select the device and click **Run**.
7. Allow microphone access when prompted.

To build from Terminal after the SDK is configured:

```bash
./gradlew assembleDebug
```

## Run on Windows

1. Install and open Android Studio.
2. Select **Open** and choose this project folder.
3. Wait for Gradle Sync and accept any prompt to install Android SDK Platform 35 or Build Tools 35.
4. If Android Studio asks for a Gradle JDK, open **File > Settings > Build, Execution, Deployment > Build Tools > Gradle** and select the bundled JDK 17.
5. Connect an Android phone with USB debugging enabled, or create an emulator in **Tools > Device Manager**.
6. Select the device and click **Run**.
7. Allow microphone access when prompted.

To build from Command Prompt or PowerShell after the SDK is configured:

```bat
gradlew.bat assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

## Optional: add a Sarvam API key

After Android Studio's first sync, open `local.properties` in the project root and add:

```properties
SARVAM_API_KEY=PASTE_YOUR_SARVAM_API_KEY_HERE
```

Replace the placeholder, then rebuild the app. Alternatively, define a `SARVAM_API_KEY` environment variable before starting Android Studio.

`local.properties` is ignored by Git. This demo compiles the key into the APK, so it can be extracted by a determined user. A production app should store the key on a backend and have the Android app call that backend.

## Using the app

### Make a call

1. Enter a phone number, including its country code when needed.
2. Tap **Open phone dialer**.
3. Confirm the call in the Android phone app.

### Use free live captions

1. Build without `SARVAM_API_KEY` or leave the placeholder unchanged.
2. Choose the spoken language. With **Automatic detection**, newer recognition services may detect it while older services use the phone's default speech language.
3. Tap **Start live captions** and speak.
4. Tap **Stop live captions** when finished.

If a language is unavailable, install its speech-recognition language pack in the phone's system settings or try automatic detection.

### Use Sarvam transcription

1. Add the Sarvam key and rebuild.
2. Choose the spoken language and output mode.
3. Tap **Start recording**, speak, and tap **Stop and transcribe**. Recording stops automatically after 30 seconds.

## Project structure

- `MainActivity.kt` controls calling, permissions, transcription modes, and transcript actions.
- `DeviceSpeechRecognizer.kt` provides the key-free live recognition route with partial results.
- `WavRecorder.kt` records 16-bit, 16 kHz mono PCM audio and writes a WAV header.
- `SarvamApiClient.kt` submits multipart audio to the Sarvam speech-to-text endpoint.
- `activity_main.xml` contains the responsive Material interface.

Recorded Sarvam audio is stored only in the app cache and deleted after transcription or cancellation.

## Troubleshooting

**Free captions say that no recognizer is installed**

Install or enable the phone's system speech-recognition service. Google Speech Services is commonly available on Android devices with Google Play services.

**Free recognition requests a network connection**

Install the selected language's offline speech pack, or allow the device recognition provider to use the internet. Android treats the offline flag as a preference, so provider behavior varies.

**Sarvam returns 403**

Confirm that the key is correct and enabled for Speech to Text in the Sarvam account.

**Gradle cannot find the Android SDK**

Open the project once in Android Studio so it writes the correct `sdk.dir` to `local.properties`.

**No speech is captured on an emulator**

Enable microphone input in the emulator's extended controls or test on a physical phone.

## References

- [Sarvam Speech to Text REST API](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/rest-api)
- [Android SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer)
- [Android RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent)
- [Android audio-input sharing and call-capture rules](https://developer.android.com/media/platform/sharing-audio-input)
- [Android default dialer documentation](https://developer.android.com/develop/connectivity/telecom/dialer-app)

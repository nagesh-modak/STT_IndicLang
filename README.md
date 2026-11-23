# Indic Call & Captions for Android

A Kotlin Android prototype that can:

- Place an outbound phone call through Twilio Programmable Voice.
- Show live captions for the remote caller through Sarvam's realtime API.
- Fall back to strict on-device recognition if the Sarvam caption WebSocket fails during a connected Twilio call.
- Caption a normal carrier call acoustically when the user enables speakerphone and returns to the app.
- Run free device speech recognition for in-person speech when no local Sarvam key is configured.
- Record a 30-second clip and transcribe it with Sarvam when a local Sarvam key is configured.
- Copy, share, and clear transcripts.

The project uses Android Views, Material 3, Kotlin, Twilio Voice Android 6.10.6, and API 24 or newer.

## How captioned calls work

The call button no longer opens the Android system dialer. The flow is:

1. The Android app requests a short-lived Twilio access token from the included Node backend.
2. Twilio Voice connects the Android app to the backend's TwiML application.
3. Twilio dials the ordinary phone number entered by the user.
4. Twilio Media Streams sends only the remote participant's audio to the backend as μ-law/8 kHz audio.
5. The backend opens one Sarvam realtime stream for that remote audio.
6. Caption events return to the Android app over an authenticated WebSocket.
7. If that caption WebSocket fails after the call connects, the app attempts strict on-device speech recognition and asks the user to enable speakerphone.

Android still cannot directly capture the internal remote-audio stream of a carrier call made by the system Phone app. The separate speakerphone path is acoustic: the phone's microphone listens to sound played by the loudspeaker. Android or the device manufacturer may deny microphone capture while a cellular call owns the audio input, so this path is best-effort and device-dependent.

## Important Sarvam-key distinction

There are two separate Sarvam configurations:

- `SARVAM_API_KEY` in Android `local.properties` powers the existing short recording/transcription feature. It does not provide access to remote telephone audio.
- `SARVAM_API_KEY` in the backend `.env` powers realtime captions for the remote side of a Twilio call.

For captioned calls, the backend Sarvam key is required. A local Android Sarvam key by itself is not enough.

## Requirements

- Android Studio with its bundled JDK 17
- Android SDK Platform 35
- Android phone or emulator running Android 7.0 (API 24) or newer
- Node.js 20 or newer for the backend
- A Twilio account, Voice-capable Twilio number, API key, and TwiML App
- A Sarvam API key with realtime Speech to Text access
- An HTTPS backend host that supports WebSockets
- Microphone permission on Android

Twilio trial restrictions apply. In particular, trial calls generally require the destination number to be verified in Twilio. Trial branding and geographic calling restrictions may also apply.

## 1. Configure and deploy the backend

Install dependencies:

```bash
cd backend
npm install
cp .env.example .env
```

Fill in `backend/.env`:

```properties
PORT=8080
PUBLIC_BASE_URL=https://your-public-backend.example.com
BACKEND_DEMO_KEY=replace-with-a-long-random-secret

TWILIO_ACCOUNT_SID=AC...
TWILIO_API_KEY_SID=SK...
TWILIO_API_KEY_SECRET=...
TWILIO_AUTH_TOKEN=...
TWILIO_TWIML_APP_SID=AP...
TWILIO_CALLER_ID=+14155550123

SARVAM_API_KEY=...
VALIDATE_TWILIO_SIGNATURES=true
```

Use a long random `BACKEND_DEMO_KEY`. The same value is added to Android later.

Deploy the `backend` directory to any Node 20+ host that provides HTTPS and WebSocket support. Run:

```bash
npm start
```

Use one backend instance for this prototype because active caption sessions are stored in memory. The health endpoint is:

```text
https://your-public-backend.example.com/health
```

Do not commit `.env`; it is ignored by Git.

## 2. Configure Twilio

1. Create or open a Twilio account.
2. For a trial account, verify the phone number that you intend to call.
3. Obtain a Voice-capable Twilio number. Put it in `TWILIO_CALLER_ID` using E.164 format.
4. Create a Standard API key. Put its SID and secret in `TWILIO_API_KEY_SID` and `TWILIO_API_KEY_SECRET`.
5. Create a TwiML App.
6. Set the TwiML App's Voice Request URL to:

```text
https://your-public-backend.example.com/twiml/voice
```

7. Select HTTP `POST`.
8. Put the TwiML App SID in `TWILIO_TWIML_APP_SID`.
9. Copy the Account SID and Auth Token into the remaining Twilio environment values.
10. Restart or redeploy the backend after changing environment values.

The backend validates Twilio webhook signatures by default. Keep `VALIDATE_TWILIO_SIGNATURES=true` on a public deployment.

## 3. Configure Android

In the project root's `local.properties`, add:

```properties
VOIP_BACKEND_URL=https://your-public-backend.example.com
VOIP_DEMO_KEY=the-same-long-random-secret
```

Do not add a trailing slash to `VOIP_BACKEND_URL`. Rebuild the app after changing these values.

The demo key protects the prototype endpoint from casual misuse, but a value compiled into an APK can be extracted. A production app should authenticate real users and authorize calls server-side instead.

The optional local recording feature can still be enabled separately:

```properties
SARVAM_API_KEY=your-sarvam-key-for-local-recording
```

A production app should not embed a permanent Sarvam key in the APK.

## 4. Build and run Android

From Android Studio, select the phone or emulator and click **Run**.

From Terminal:

```bash
./gradlew assembleDebug
```

The APK is generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `gradlew.bat assembleDebug`.

## Using captioned calls

1. Enter the destination in international E.164 form, such as `+14155550123`.
2. Choose the spoken language and output mode.
3. Tap **Start captioned call**.
4. Allow microphone access.
5. Speak after the remote person answers.
6. The remote transcript is labeled **Caller**.
7. If Sarvam's caption connection fails, enable speakerphone when prompted so the on-device fallback can listen acoustically.
8. Tap **End call** when finished.

An emulator must have microphone input enabled. A physical phone usually gives a better echo and audio-routing test.

## Local speech and recording

When no local `SARVAM_API_KEY` is present, **Start live captions** uses the device's speech recognizer for nearby speech.

When a local `SARVAM_API_KEY` is present, the same button records up to 30 seconds and uploads the WAV file to Sarvam's REST API. Recorded audio is kept only in app cache and deleted after transcription or cancellation.

These local modes are independent of the Twilio call path.

## Speakerphone captions for a carrier call

1. Start or answer the call in the system Phone app.
2. Enable speakerphone.
3. Return to this app while keeping the call active.
4. Choose the spoken language.
5. Tap **Caption a speakerphone call**.
6. Tap **Stop speakerphone captions** when finished.

This route requires Android 12 or newer with an on-device recognizer and the selected offline language pack. It does not use Twilio or Sarvam, so there is no transcription API charge. It records only ambient microphone input; it does not bypass Android's protected call-audio path. Results depend on loudspeaker volume, echo, background noise, and whether the device allows concurrent microphone access during a call.

## Project structure

- `MainActivity.kt` coordinates permissions, Twilio call state, live captions, and local transcription.
- `TwilioCallManager.kt` wraps the Twilio Voice Android call lifecycle.
- `VoipApiClient.kt` requests short-lived access tokens and receives captions by WebSocket.
- `DeviceSpeechRecognizer.kt` provides device speech recognition.
- `WavRecorder.kt` creates 16-bit, 16 kHz mono WAV recordings.
- `SarvamApiClient.kt` uses Sarvam's REST transcription endpoint.
- `backend/src/server.js` issues Twilio tokens, serves TwiML, consumes Media Streams, and connects to Sarvam realtime STT.

## Troubleshooting

**The app says captioned calling is not configured**

Add both `VOIP_BACKEND_URL` and `VOIP_DEMO_KEY` to `local.properties`, then rebuild and reinstall the app.

**The backend returns HTTP 401**

The Android `VOIP_DEMO_KEY` does not match `BACKEND_DEMO_KEY`.

**Twilio rejects the call on a trial account**

Verify the destination number in Twilio, confirm the Twilio caller ID, and check whether Twilio permits the destination country for the account.

**Twilio reports an application error**

Confirm the TwiML App uses the public HTTPS `/twiml/voice` URL with POST. Check backend logs and verify all environment values.

**The call connects but captions do not appear**

Check that the host supports WebSockets, `PUBLIC_BASE_URL` exactly matches the public HTTPS origin, and the backend Sarvam key has realtime STT access. Inspect backend logs for Twilio Media Stream or Sarvam errors.

**Sarvam REST transcription returns 403**

Confirm the optional Android `SARVAM_API_KEY` is correct and enabled for Speech to Text.

## Security and production work

This is a trial prototype, not a production telephone service. Before production use, add user authentication, per-user authorization, rate limits, persistent session storage, abuse prevention, monitoring, consent/recording notices, emergency-call handling, privacy retention controls, and the telecom/legal requirements for each operating region.

## References

- [Twilio Voice Android SDK](https://www.twilio.com/docs/voice/sdks/android)
- [Twilio Media Streams](https://www.twilio.com/docs/voice/media-streams)
- [Sarvam realtime Speech to Text](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/realtime-streaming)
- [Sarvam REST Speech to Text](https://docs.sarvam.ai/api/api-guides-tutorials/speech-to-text/rest-api)
- [Android audio-input sharing](https://developer.android.com/media/platform/sharing-audio-input)

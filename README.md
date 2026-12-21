# SameBeat

**SameBeat** (`com.listen.samebeat`) is a native Android collaborative music-listening app built with **Kotlin + Jetpack Compose**, **Media3 (ExoPlayer)**, **Room**, and **Firebase Realtime Database (Spark free plan)**, styled in the **Warm Amber Vinyl** theme (minSdk 26 / Android 8.1+, targetSdk 35).

---

## Highlights

- **Warm Amber Vinyl UI**: Deep espresso-dark (`#120F0E`) & warm frosted card (`#1C1715`) surfaces, amber-to-coral (`#FFAD42 → #FF5F6D`) accents, spinning vinyl album art player, interactive waveform progress scrubber, and floating 3-tab room dock (`Queue`, `Discover`, `Chat`).
- **True Screen-Off Background Audio**: Media3 `ExoPlayer` inside a foreground `MediaSessionService` (`foregroundServiceType="mediaPlayback"`) with `PARTIAL_WAKE_LOCK`, `AudioFocus`, and a one-tap **Battery Optimization Exemption** helper in Settings for Android 8.1+ and OEM skins.
- **Pop-up Video Overlay → Seamless Audio-Only Handoff**: Draggable `SYSTEM_ALERT_WINDOW` floating video card (with automatic Picture-in-Picture fallback) featuring a highlighted circular amber **Music Note ("Audio-Only")** button. Tapping it disables video decoding, completely dismisses the overlay (zero floating widget left), keeps exact millisecond playback running screen-off, and hands controls to a **Palette-colorized Media3 `MediaStyle` notification** (`Previous`, `Play/Pause`, `Next`, `Video Pop-up`, `Close`).
- **Real-Time Room Sync & Drift Correction**: Syncs `/rooms/{code}` via Firebase Realtime Database and `.info/serverTimeOffset`, auto-resyncing when playback drifts past the user's **Tolerated gap** slider (`0.5s – 5.0s`).
- **Flexible Auth + In-App YouTube Music Connector**: Supports Anonymous guest joining, Email/Password (with `linkWithCredential` guest upgrade & password reset), basic Google Sign-In (`openid`, `email`, `profile`), and an in-app WebView YouTube Music connector whose cookies (`SAPISID`/`SID`/`HSID`) are encrypted strictly locally via Android Keystore / `EncryptedSharedPreferences`.

---

## Setup & Drop-In Modules

### (a) Bundled WhatsApp Emojis in Chat (No Root)

SameBeat automatically loads a bundled WhatsApp emoji font if present and falls back cleanly to system emojis if absent.

1. Place your open-source WhatsApp-style emoji `.ttf` font at either location:
   - **Recommended**: `app/src/main/res/font/whatsapp_emoji.ttf`
   - **Alternative**: `app/src/main/assets/fonts/whatsapp_emoji.ttf`
2. Rebuild the APK. `EmojiFontProvider` detects the font automatically and applies it across the Chat message list, composer input, reactions, and the in-app Emoji Picker (`Recent`, `Smileys`, `Hearts`, `Music`) with grapheme-cluster-safe (`BreakIterator`) editing so multi-codepoint emojis and skin tones never slice mid-character.

### (b) Firebase Realtime Database Rules & Auth Setup

1. Open your **Firebase Console** → **Realtime Database** → **Rules**.
2. Copy the contents of [`database.rules.json`](./database.rules.json) from the repository root and click **Publish**.
3. Enable **Anonymous**, **Email/Password**, and (optionally) **Google** sign-in providers under **Firebase Console → Authentication → Sign-in method**.
4. Register the fixed keystore's **SHA-1** and **SHA-256** fingerprints (printed automatically by the GitHub Actions workflow logs) under **Project Settings → Your Android App (`com.listen.samebeat`)** so Google Sign-In works across in-place APK updates.

### (c) Plugging In Your Audio/Video Stream Extractor Module

SameBeat ships with a clean, non-crashing `FallbackStreamExtractor` so Media3 playback, wake locks, notifications, and Audio-Only/Pop-up transitions work end-to-end immediately.

To connect a real audio/video stream resolver (e.g. NewPipeExtractor, InnerTube player client, or custom backend):

1. Implement the `StreamExtractor` interface in `app/src/main/java/com/listen/samebeat/data/stream/StreamExtractor.kt`:
   ```kotlin
   class MyStreamExtractor : StreamExtractor {
       override suspend fun resolve(
           track: Track,
           audioOnly: Boolean,
           dataSaver: Boolean
       ): Result<StreamSource> {
           // Return resolved audioUri (and videoUri when !audioOnly)
       }
   }
   ```
2. Swap the single line in `app/src/main/java/com/listen/samebeat/SameBeatApp.kt`:
   ```kotlin
   val streamExtractor: StreamExtractor = MyStreamExtractor()
   ```

---

## Building & GitHub Actions CI/CD

### Local Build (No `google-services.json` or Keystore Required)
`app/build.gradle.kts` applies the `google-services` plugin **conditionally** only if `app/google-services.json` exists, and falls back to the standard debug keystore when signing environment variables are unset:

```bash
./gradlew testDebugUnitTest assembleDebug
```

### Signed CI APK via GitHub Actions
The workflow [`.github/workflows/build-apk.yml`](./.github/workflows/build-apk.yml) uses the 5 repository secrets:

| Secret | Purpose |
| --- | --- |
| `GOOGLE_SERVICES_JSON` | Decoded to `app/google-services.json` before build |
| `KEYSTORE_BASE64` | Decoded to `app/samebeat.jks` for fixed signing |
| `KEYSTORE_PASSWORD` | Keystore password (never printed in logs) |
| `KEY_ALIAS` | Signing key alias |
| `KEY_PASSWORD` | Signing key password |

Every push to `main` (or manual workflow dispatch) prints the keystore's `SHA-1` & `SHA-256`, signs `assembleDebug` with that fixed keystore so updates install in-place, and uploads `SameBeat-debug-apk` as a downloadable workflow artifact.

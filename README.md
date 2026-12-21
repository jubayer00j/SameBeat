# SameBeat

**SameBeat** (`com.listen.samebeat`) is a native Android collaborative music-listening app built with **Kotlin + Jetpack Compose**, **Media3 (ExoPlayer)**, **Room**, and **Firebase Realtime Database (Spark free plan)**, styled in the **Midnight Aurora (OLED)** theme (`minSdk 26` / Android 8.1+, `targetSdk 35`).

---

## Highlights

- **Midnight Aurora (OLED) Theme**: Pitch-black `#000000` background, `#0E1015` frosted glass cards with `1px` `#1F242E` borders, `#F8FAFC` / `#94A3B8` crisp typography, and `#22D3EE → #10B981 → #A78BFA` aurora accents.
- **Single-Room Guard & Auto-Cleanup**: Tracks each user's active room at `/users/{uid}/activeRoomCode` (blocking multiple concurrent rooms until they leave), and automatically deletes `/rooms/{code}` when the last listener leaves or disconnects.
- **Live Server-Synced Timer & Drift Correction**: Displays `SB-7K2 • LIVE • MM:SS` in the top pill synced via Firebase `.info/serverTimeOffset` and auto-resyncs playback drift within the user's `0.5s – 5.0s` gap tolerance.
- **True Screen-Off Background Audio & Pop-up Handoff**: Foreground Media3 `MediaSessionService` (`foregroundServiceType="mediaPlayback"`), `PARTIAL_WAKE_LOCK`, `AudioFocus`, draggable `SYSTEM_ALERT_WINDOW` floating video pop-up (with PiP fallback), glowing cyan circular **Music Note ("Audio-Only")** handoff into a Palette-colorized `MediaStyle` notification, and one-tap **Battery Optimization Exemption** in Settings.
- **Private In-App YouTube Music Connector**: Captures `music.youtube.com` cookies via WebView into on-device Android Keystore `EncryptedSharedPreferences` (never uploaded to Firebase) and loads Liked songs (`FEmusic_liked_videos`), playlists (`FEmusic_library_playlists`), and history (`FEmusic_history`) via `SAPISIDHASH` InnerTube requests.
- **Bundled WhatsApp Emojis**: Ships with `app/src/main/res/font/whatsapp_emoji.ttf` (CBDT/CBLC color emoji font) rendered via grapheme-safe spans across chat bubbles, composer input, reactions, and the in-app emoji picker.

---

## Setup & Configuration

### (a) Firebase Realtime Database Rules
Paste [`database.rules.json`](./database.rules.json) into **Firebase Console → Realtime Database → Rules** and click **Publish**. It secures both `/users/$uid/activeRoomCode` (private per user) and `/rooms/$roomCode` (room-scoped with empty-room auto-cleanup).

### (b) Versioning & Signed Release Builds (R8)
- Edit [`version.properties`](./version.properties) (`VERSION_NAME` and `VERSION_CODE`) before cutting an update.
- `app/build.gradle.kts` reads `version.properties` dynamically and builds an R8-minified, resource-shrunk `release` APK (`isMinifyEnabled = true`, `isShrinkResources = true`) with complete keep rules in [`app/proguard-rules.pro`](./app/proguard-rules.pro) and [`app/src/main/res/raw/keep.xml`](./app/src/main/res/raw/keep.xml).
- Pushing to `main` triggers [`.github/workflows/build-apk.yml`](./.github/workflows/build-apk.yml), which prints the fixed keystore's `SHA-1` & `SHA-256`, runs unit tests + `./gradlew assembleRelease`, and uploads `SameBeat-v<VERSION_NAME>-b<VERSION_CODE>.apk`.

### (c) Plugging In a Custom Audio/Video Stream Extractor
Implement `StreamExtractor` in `app/src/main/java/com/listen/samebeat/data/stream/StreamExtractor.kt` and wire it in `app/src/main/java/com/listen/samebeat/SameBeatApp.kt` (`SameBeatContainer.streamExtractor`).

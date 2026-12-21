# SameBeat

**SameBeat** (`com.listen.samebeat`) is a native Android collaborative music-listening app built with **Kotlin + Jetpack Compose**, **Media3 (ExoPlayer)**, **Room**, and **Firebase Realtime Database (Spark free plan)**, styled in the **Midnight Aurora (OLED)** theme (`minSdk 26` / Android 8.1+, `targetSdk 35`).

---

## Highlights

- **Midnight Aurora (OLED) Theme & Splash**: Pitch-black `#000000` background, Android 12+ SplashScreen + smooth Compose opening transition, crisp white system bar icons, `#0E1015` frosted glass cards with `1px` `#1F242E` borders, and `#22D3EE → #10B981 → #A78BFA` aurora accents.
- **Single-Room Guard, 7-Char Room Codes & Auto-Cleanup**: Generates 7-character `SB-XXXXX` codes (excluding ambiguous `0/O/1/I`), tracks each user's active room at `/users/{uid}/activeRoomCode`, supports optional salted SHA-256 room passwords, and automatically deletes `/rooms/{code}` when the last listener leaves or disconnects.
- **Live Server-Synced Timer & Drift Correction**: Displays `SB-7K2M9 • LIVE • MM:SS` in the top pill synced via Firebase `.info/serverTimeOffset` and auto-resyncs playback drift within the user's `0.5s – 5.0s` gap tolerance.
- **Sustainable Full-Length Streaming & Background Audio**: Bounded 3 MB chunked HTTP `Range` DataSource (`ChunkedRangeHttpDataSource`), ordered multi-client fallback resolver (`ANDROID_VR` → `IOS` → `TVHTML5_SIMPLY_EMBEDDED_PLAYER` → `NewPipeExtractor`), automatic silent HTTP 403/IO retry preserving exact playback position, foreground Media3 `MediaSessionService` (`foregroundServiceType="mediaPlayback"`), `PARTIAL_WAKE_LOCK`, `AudioFocus`, draggable `SYSTEM_ALERT_WINDOW` floating video pop-up (with PiP fallback), and glowing cyan circular **Music Note ("Audio-Only")** handoff into a Palette-colorized `MediaStyle` notification.
- **Private In-App YouTube Music Connector**: Captures `music.youtube.com` cookies via WebView into on-device Android Keystore `EncryptedSharedPreferences` (never uploaded to Firebase) and loads Liked songs (`FEmusic_liked_videos`), playlists (`FEmusic_library_playlists`), and history (`FEmusic_history`) via `SAPISIDHASH` InnerTube requests.
- **Native System Emojis & Live Room Chat**: Grapheme-safe native Android system emoji rendering across chat bubbles, composer input, reactions, and the in-app emoji picker — keeping the release APK compact and lightweight.

---

## Setup & Configuration

### (a) Firebase Realtime Database Rules
Paste [`database.rules.json`](./database.rules.json) into **Firebase Console → Realtime Database → Rules** and click **Publish**. It secures `/usernames/$username` (globally unique reservation index), `/users/$uid` (private active room & username), and `/rooms/$roomCode` (`SB-XXXXX` rooms with empty-room auto-cleanup).

### (b) Versioning & Signed Release Builds (R8)
- Edit [`version.properties`](./version.properties) (`VERSION_NAME` and `VERSION_CODE`) before cutting an update.
- `app/build.gradle.kts` reads `version.properties` dynamically and builds an R8-minified, resource-shrunk `release` APK (`isMinifyEnabled = true`, `isShrinkResources = true`) with complete keep rules in [`app/proguard-rules.pro`](./app/proguard-rules.pro) and [`app/src/main/res/raw/keep.xml`](./app/src/main/res/raw/keep.xml).
- Pushing to `main` triggers [`.github/workflows/build-apk.yml`](./.github/workflows/build-apk.yml), which prints the fixed keystore's `SHA-1` & `SHA-256`, runs unit tests + `./gradlew assembleRelease`, and uploads `SameBeat-v<VERSION_NAME>-b<VERSION_CODE>.apk`.

### (c) Plugging In a Custom Audio/Video Stream Extractor
Implement `StreamExtractor` in `app/src/main/java/com/listen/samebeat/data/stream/StreamExtractor.kt` and wire it in `app/src/main/java/com/listen/samebeat/SameBeatApp.kt` (`SameBeatContainer.streamExtractor`).

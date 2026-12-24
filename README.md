<p align="center">
  <img src="docs/showcase/banner.png" alt="SameBeat — Listen together, perfectly in sync" width="100%">
</p>

<h1 align="center">SameBeat</h1>

<p align="center"><b>Listen together, perfectly in sync — pure audio, OLED dark, zero bloat.</b></p>

<p align="center">
<a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.1%2B%20(API%2026%E2%80%9335)-10B981?style=flat-square&logo=android&logoColor=white" alt="Android 8.1+"></a>
<a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin"></a>
<a href="https://developer.android.com/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-22D3EE?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose"></a>
<a href="https://developer.android.com/media/media3"><img src="https://img.shields.io/badge/Media3-ExoPlayer%201.5-A78BFA?style=flat-square" alt="Media3 ExoPlayer"></a>
<a href="https://firebase.google.com"><img src="https://img.shields.io/badge/Firebase-Realtime%20DB%20(Spark)-FFCA28?style=flat-square&logo=firebase&logoColor=black" alt="Firebase Spark"></a>
<a href="https://github.com/jubayer00j/SameBeat/actions/workflows/build-apk.yml"><img src="https://img.shields.io/badge/CI-Signed%20R8%20Release%20APK-22D3EE?style=flat-square&logo=githubactions&logoColor=white" alt="Release APK"></a>
</p>

<p align="center">
  <a href="https://github.com/jubayer00j/SameBeat/releases/latest"><b>⬇ Download the latest release</b></a>
</p>

**SameBeat** (`com.listen.samebeat`) is a lightweight, native Android collaborative music-listening app designed for private listening sessions with friends. Start a room, share a 7-character code, and enjoy real-time synchronized audio playback, live time-synced lyrics, and room chat — engineered to run smoothly even on 3 GB RAM Android 8.1+ devices.

---

## Screenshots

### Rooms & Queue

| **Start a room** | **Jump back in** | **Room privacy** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-01.png" width="220" alt="Start a room"> | <img src="docs/showcase/samebeat-13.png" width="220" alt="Jump back in"> | <img src="docs/showcase/samebeat-02.png" width="220" alt="Room privacy"> |

| **Discover your music** | **Queue it your way** | **Shared queue** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-03.png" width="220" alt="Discover your music"> | <img src="docs/showcase/samebeat-04.png" width="220" alt="Queue it your way"> | <img src="docs/showcase/samebeat-05.png" width="220" alt="Shared queue"> |

### Lyrics & Chat

| **Synced lyrics** | **Romanized lyrics** | **Room chat** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-06.png" width="220" alt="Synced lyrics"> | <img src="docs/showcase/samebeat-07.png" width="220" alt="Romanized lyrics"> | <img src="docs/showcase/samebeat-08.png" width="220" alt="Room chat"> |

### Settings & Reliability

| **Private by design** | **Automatic resync** | **Background audio** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-09.png" width="220" alt="Private by design"> | <img src="docs/showcase/samebeat-10.png" width="220" alt="Automatic resync"> | <img src="docs/showcase/samebeat-11.png" width="220" alt="Background audio"> |

| **Playback diagnostics** |
| :---: |
| <img src="docs/showcase/samebeat-12.png" width="220" alt="Playback diagnostics"> |

---

## Midnight Aurora Design (OLED Theme)

Crafted for late-night listening with true battery-saving OLED blacks and crisp legibility:

- **True OLED Pitch Black (`#000000`)** canvas paired with frosted glass surfaces (`#0E1015`) and subtle `1px` borders (`#1F242E`).
- **Aurora Accent Palette:** Cyan (`#22D3EE`), Emerald (`#10B981`), and Lavender (`#A78BFA`) highlights with high-contrast scrims over blurred album artwork.
- **Animated Opening Splash:** Native Android 12+ `SplashScreen` plus a fast Compose aurora pulse & wordmark transition across Android 8.1 through Android 15+.
- **Colorized `MediaStyle` Notification:** Dynamic album-art Palette tinting on the lock screen and notification shade with focused **Previous · Play/Pause · Next · Leave Room** controls.

---

## Key Features

### Real-Time Synced Audio-Only Rooms
- **7-Character Room Codes (`SB-XXXXX`):** Unambiguous uppercase alphanumeric codes (excluding `0`, `O`, `1`, `I`) with one-tap invite link sharing.
- **Single Active Room Guard & Auto-Cleanup:** Tracks each user's active room at `/users/{uid}/activeRoomCode` and automatically removes `/rooms/{code}` when the last listener leaves or disconnects (`onDisconnect`).
- **Optional Password Protection:** Client-side salted **SHA-256** room passwords (plaintext is never stored or transmitted).
- **Live Room Timer & Join Alerts:** Server-synced elapsed room timer (`SB-7K2M9 • LIVE • MM:SS`) via `.info/serverTimeOffset`, plus real-time **"User joined"** Android notifications, in-app banners, and chat system lines — all on Firebase's free Spark plan without Cloud Functions.

### True Screen-Off Background Audio
- **Foreground Media3 `MediaSessionService`** (`foregroundServiceType="mediaPlayback"`) with partial `WAKE_LOCK`, `AudioFocus`, and a one-tap battery-optimization helper in Settings.
- **Pooled HTTP/2 Streaming & Local Disk Cache:** Media3 `OkHttpDataSource` (persistent HTTP/2 + TLS keep-alive pool) with bounded Range chunking (512 KB initial chunk for fast start + 2 MB chunks) wrapped in a **150 MB LRU `SimpleCache`** for instant seeks and zero-rebuffer replays.
- **Resilient Multi-Client Resolver:** Adaptive `ANDROID_VR` → `NewPipeExtractor` → `TVHTML5_SIMPLY_EMBEDDED_PLAYER` fallback chain with stereo AAC priority, byte-range probing, per-stream header matching, preferred-client caching, and instant `(videoId, client)` session blacklisting on HTTP 403/410.
- **Host-Source-of-Truth Sync:** The host's `ExoPlayer` position drives the room with a lightweight 5-second heartbeat; guests auto-resync cleanly when drift exceeds their configured **Tolerated gap** (`0.5s – 5.0s`, default `2.5s`) without buffer thrashing.

### 4-Tier Time-Synced Lyrics + Optional Offline Romanization
- **4-Tier Free Engine (No API Keys) + Room DB Cache:**
  1. **LRCLIB** (`/api/get` → `/api/search` closest-duration match)
  2. **NetEase Cloud Music** (Hindi, Punjabi, and regional synced `.lrc`)
  3. **YouTube Music InnerTube** (`/youtubei/v1/next` → `/youtubei/v1/browse`)
  4. **YouTube Closed Captions** via `NewPipeExtractor` (catches Bengali & indie YouTube tracks with exact timestamps)
  5. **Manual Paste Fallback:** Paste plain text or `.lrc` timestamps locally per `videoId` if no source matches.
- **Synced Reader UI:** Active line highlighted in Aurora cyan/emerald, **tap any line to seek**, manual-scroll pause with a floating **"Sync"** snap-back pill.
- **Offline Romanization (`Aa` Toggle, OFF by Default):** Always renders the original native script first. When non-Latin text is present, tap **`Aa`** to transliterate **all non-Latin scripts** — including **Bengali (`\u0980`–`\u09FF`), Hindi/Devanagari, Urdu/Arabic, Punjabi/Gurmukhi, Tamil, Telugu, Japanese, Korean, and Cyrillic** — into readable Latin pronunciation offline (Android 10+ `android.icu.text.Transliterator` + pure-Kotlin phonetic Bengali/Devanagari fallback for Android 8.1–9) while keeping exact `.lrc` timestamps and leaving Room cache untouched.

### Social, Private Library & Diagnostics
- **Globally Unique Editable Usernames:** Atomic Firebase transaction reservations at `/usernames/{normalized}` editable anytime from Settings.
- **Real-Time Room Chat:** Warm translucent bubbles, reactions, and grapheme-safe native Android system emojis.
- **Strictly Private YouTube Music Connector:** In-app WebView captures `music.youtube.com` auth cookies strictly on-device in Android Keystore **`EncryptedSharedPreferences`** (never uploaded to Firebase) to load your Liked songs, Playlists, and Listen again into your Discover tab.
- **Built-In Playback Diagnostics:** Live card in Settings showing `ExoPlayer` state, `isPlaying`, volume, Remote Mode, `Exo vs Room Sync` position, active client, MIME type, last probe HTTP code, and last playback error with one-tap copy.

---

## Tech Stack & Architecture

| Layer | Technologies |
| :--- | :--- |
| **Language & UI** | Kotlin 2.0, Jetpack Compose (Material 3), Navigation Compose, Coil |
| **Architecture** | MVVM, Kotlin Coroutines & `StateFlow`, Room SQLite (with migrations) |
| **Audio & Streaming** | AndroidX Media3 (`ExoPlayer`, `MediaSessionService`, `OkHttpDataSource`, `SimpleCache`), OkHttp 4 (HTTP/2), `NewPipeExtractor` |
| **Backend & Auth** | Firebase Realtime Database (Spark free plan), Firebase Auth (Anonymous, Google Sign-In via Credential Manager, Email/Password with account linking) |
| **Security & Build** | AndroidX Security `EncryptedSharedPreferences`, R8 minification + resource shrinking, GitHub Actions CI |

---

## Setup & GitHub Actions Secrets

### 1. Versioning (`version.properties`)
[`version.properties`](./version.properties) is the single source of truth for app versioning:

```properties
VERSION_NAME=1.0.0
VERSION_CODE=10
```

Bump `VERSION_CODE` (and `VERSION_NAME` as needed) before pushing a release.

### 2. Firebase Realtime Database Rules
Copy [`database.rules.json`](./database.rules.json) into **Firebase Console → Realtime Database → Rules** and click **Publish**. These rules protect:
- `/usernames/$username` (globally unique lowercase reservations owned by `auth.uid`)
- `/users/$uid` (private active room pointer & username)
- `/rooms/$roomCode` (`SB-XXXXX` rooms, playback state, queue, members, chat, and auto-cleanup)

### 3. GitHub Actions Secrets
Configure these 5 repository secrets under **Settings → Secrets and variables → Actions** for fixed-keystore signed release builds (ensuring `SHA-1` / `SHA-256` never change and APK updates install in-place):

| Secret | Description |
| :--- | :--- |
| `GOOGLE_SERVICES_JSON` | Contents of your Firebase `app/google-services.json` |
| `KEYSTORE_BASE64` | Base64-encoded release `.jks` keystore file |
| `KEYSTORE_PASSWORD` | Release keystore password |
| `KEY_ALIAS` | Signing key alias inside the keystore |
| `KEY_PASSWORD` | Signing key password |

---

## Build Outputs (Release APK Only)

Every push to `main` (or manual `workflow_dispatch`) runs [`.github/workflows/build-apk.yml`](./.github/workflows/build-apk.yml), which executes unit tests, runs `./gradlew assembleRelease` with R8 minification + resource shrinking, prints the keystore `SHA-1` / `SHA-256`, and uploads a single signed APK artifact:

```text
SameBeat-v<VERSION_NAME>-b<VERSION_CODE>.apk
```

*(Example: `SameBeat-v1.0.0-b10.apk`)*

**How to download:**
1. Open the **Actions** tab in GitHub and select the latest green **Build SameBeat Release APK** run.
2. Scroll to **Artifacts** and download `SameBeat-v<VERSION_NAME>-b<VERSION_CODE>.apk`.
3. Install directly on any Android 8.1+ device (no `.aab` bundle required).

---

## Troubleshooting

- **Playback stalls or shows `HTTP 403` in Playback Diagnostics:** Shared VPN or proxy IP addresses are frequently rate-limited or blocked by YouTube's media CDN (`googlevideo.com`), causing `HTTP 403` errors even when the initial probe succeeds. **Disabling your VPN** restores instant, bufferless playback.
- **Audio pauses when the screen turns off:** Open **Settings → Battery Optimization** inside SameBeat and exempt the app from battery restrictions (especially on Samsung, Xiaomi, OnePlus, and Oppo devices).
- **YouTube Music library shows "Reconnect":** Cookies expire periodically — tap **Reconnect** in Settings to refresh your private on-device session.

---

## Disclaimer

SameBeat is an independent open-source project built strictly for **personal and private use with friends**. It is not affiliated with, endorsed by, or sponsored by YouTube, YouTube Music, Google, LRCLIB, or NetEase. All audio streams and lyrics remain the property of their respective copyright holders.

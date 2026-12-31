<p align="center">
  <img src="docs/showcase/banner.png?v=230" alt="SameBeat — Listen together, perfectly in sync" width="100%">
</p>

<h1 align="center">SameBeat</h1>

<p align="center"><b>Listen together, perfectly in sync — a solo music player with synced rooms, live karaoke lyrics and encrypted chat. Pure audio, OLED dark, zero bloat.</b></p>

<p align="center">
<a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.1%2B%20(API%2026%E2%80%9337)-10B981?style=flat-square&logo=android&logoColor=white" alt="Android 8.1+"></a>
<a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-Native-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin"></a>
<a href="https://developer.android.com/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-22D3EE?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose"></a>
<a href="https://developer.android.com/media/media3"><img src="https://img.shields.io/badge/Media3-ExoPlayer-A78BFA?style=flat-square" alt="Media3 ExoPlayer"></a>
<a href="https://firebase.google.com"><img src="https://img.shields.io/badge/Firebase-Realtime%20DB%20(Spark)-FFCA28?style=flat-square&logo=firebase&logoColor=black" alt="Firebase Spark"></a>
<a href="https://github.com/jubayer00j/SameBeat/releases/latest"><img src="https://img.shields.io/github/v/release/jubayer00j/SameBeat?style=flat-square&color=10B981" alt="Latest release"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-22D3EE?style=flat-square" alt="GPL-3.0"></a>
</p>

<p align="center">
  <a href="https://github.com/jubayer00j/SameBeat/releases/latest"><b>⬇ Download SameBeat v2.3.0</b></a>
</p>

**SameBeat** (`com.listen.samebeat`) is a native Android music player with listening together built in. Use it solo every day — personalized Home, song-first search, artist pages, playlists, offline downloads and word-by-word karaoke lyrics — then hand off to a room in one tap and keep listening with friends, perfectly in sync, with a shared queue, host controls, polls and encrypted ephemeral chat. Three full UI themes, three launcher icons, and playback engineered to run smoothly even on 3 GB RAM Android 8.1+ devices.

---

## Screenshots

### Solo player — Minimal Pro

| **Home** | **Now Playing** | **Library** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-01.png" width="220" alt="Personalized Home, Minimal Pro"> | <img src="docs/showcase/samebeat-02.png" width="220" alt="Now Playing, Minimal Pro"> | <img src="docs/showcase/samebeat-06.png" width="220" alt="Library with artists, playlists and downloads"> |

### Listen Together rooms

| **Start a room** | **Room player** | **Karaoke lyrics** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-03.png" width="220" alt="Start or join a room"> | <img src="docs/showcase/samebeat-04.png" width="220" alt="Room player in sync"> | <img src="docs/showcase/samebeat-05.png" width="220" alt="Word-by-word karaoke lyrics"> |

### Three themes

| **Liquid Glass home** | **Liquid Glass player** | **Midnight Aurora home** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-07.png" width="220" alt="Liquid Glass home"> | <img src="docs/showcase/samebeat-08.png" width="220" alt="Liquid Glass player with lyrics strip"> | <img src="docs/showcase/samebeat-09.png" width="220" alt="Midnight Aurora home"> |

| **Midnight Aurora player** | **Themes & app icons** | **Private by design** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-10.png" width="220" alt="Midnight Aurora player"> | <img src="docs/showcase/samebeat-11.png" width="220" alt="Theme and app icon picker"> | <img src="docs/showcase/samebeat-12.png" width="220" alt="Account and private music connector settings"> |

---

## Features

### 🎧 Solo-First player
- **Home / Search / Library / Rooms** tabs with a persistent mini-player everywhere — including Artist and Settings pages.
- **Personalized Home** — mood chips, quick picks, mixes, Recently Played and Listen again from your connected music account, plus notifications.
- **One-tap Listen Together handoff** — your current song, position and queue move into a room; leave the room and keep listening solo.
- Wave seekbar in your artwork's accent color, likes, autoplay, repeat, shuffle, drag-to-reorder queue with undo, sharp upscaled artwork.

### 🔍 Song-first search
- The most relevant **song is always first** — search by title, artist, or even a line of lyrics you remember.
- Artists appear only when they are established/official — no random channels crowding your results.
- **Artist pages** with top songs, albums, singles, similar artists and subscribe/unsubscribe that syncs to your account.

### ❤️ Your library, synced
- **Two-way likes** — like in SameBeat, see it in your music account, and back.
- **Local + synced playlists** — create on-device playlists or synced ones, with full liked-songs and subscribed-artists pagination.
- **Offline & smart downloads** — internal or SD card, Wi-Fi-only option, auto-downloads with storage caps, downloaded badges everywhere, and **Save to device** export.

### 🎤 Karaoke lyrics
- **Word-by-word highlight** with real word timings — every source is hunted for word-timed lyrics first, then it falls back to synced line-by-line.
- Three-line animated lyrics strip under the player, full lyrics sheet, tap a line to seek.
- Offline **romanization** for non-Latin scripts, per-track sync offset, provider switcher, manual lyrics — your edits are protected.

### 👥 Rooms, host controls & polls
- Room codes (`SB-XXXXX`), optional password rooms, one active room per user, auto-delete when empty.
- **Members sheet, host moderation, transfer host, playback permissions and polls** — the host runs the room.
- Room player with full solo parity: lyrics strip, EQ, downloads, likes. Room Discover is the Home feed; each member sees their own Library.
- Host-authoritative autoplay, join/leave banners and notifications, synced timer.

### 💬 Encrypted ephemeral chat
- **End-to-end encrypted room chat relay** with compressed WebP images and auto-wipe.
- Flagship chat: grouped bubbles, swipe-to-reply, many-emoji reactions, typing indicator, song share cards.
- **GIF & sticker panel** with live stickers, sender-only edit and delete-for-everyone, delete-for-me for anyone.

### 🎨 Three themes, three icons
- **Minimal Pro** (default) — matte black, crisp contrast, zero glow.
- **Liquid Glass** — frosted glass surfaces with ambient color and blurred artwork backdrops.
- **Midnight Aurora** — the original OLED aurora theme.
- Matching **app icon picker** with its own splash screen per icon, independent from your UI theme.

### 🔊 Sound & playback
- Built-in **equalizer** with presets, bass boost and custom bands.
- **Sleep timer** with presets and custom durations up to 480 minutes.
- One ExoPlayer in a foreground media service: stream-resolution fallbacks, cache, next-track pre-resolve, sticky winning client and dead-client cooldowns for fast, stall-free starts.
- Notification and lock-screen controls with a Like button.

### 🔒 Private by design
- The music account connector is **strictly on-device**: cookies are encrypted locally and never uploaded.
- Guest, Google, or email/password accounts with globally unique editable usernames.
- Firebase Realtime Database on the free Spark plan — no paid backend, no tracking, no ads.

---

## Install & updates

1. Download the APK from the [latest release](https://github.com/jubayer00j/SameBeat/releases/latest).
2. Install it (allow "install unknown apps" for your browser/file manager if Android asks). Existing installs update in place — your login, library and downloads stay.
3. SameBeat checks for updates in-app and asks before downloading — it never auto-downloads or downgrades.

**Requirements:** Android 8.1+ (API 26+), about 10 MB.

---

## Tech stack

Kotlin · Jetpack Compose (Material 3) · Media3 ExoPlayer · Room · Firebase Auth + Realtime Database · Coil 3 · OkHttp 5 · Gradle 9 / AGP 9 · compileSdk 37 · Signed R8 release builds via GitHub Actions.

## License

[GPL-3.0](LICENSE) — free and open source.

<p align="center">
  <img src="docs/showcase/banner.png" alt="SameBeat — Listen together, perfectly in sync" width="100%">
</p>

<h1 align="center">SameBeat</h1>

<p align="center"><b>Listen together, perfectly in sync — pure audio, OLED dark, zero bloat.</b></p>

<p align="center">
<a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-8.1%2B%20(API%2026%E2%80%9335)-10B981?style=flat-square&logo=android&logoColor=white" alt="Android 8.1+"></a>
<a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-Native-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin"></a>
<a href="https://developer.android.com/compose"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-22D3EE?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose"></a>
<a href="https://developer.android.com/media/media3"><img src="https://img.shields.io/badge/Media3-ExoPlayer-A78BFA?style=flat-square" alt="Media3 ExoPlayer"></a>
<a href="https://firebase.google.com"><img src="https://img.shields.io/badge/Firebase-Realtime%20DB%20(Spark)-FFCA28?style=flat-square&logo=firebase&logoColor=black" alt="Firebase Spark"></a>
<a href="https://github.com/jubayer00j/SameBeat/releases/latest"><img src="https://img.shields.io/github/v/release/jubayer00j/SameBeat?style=flat-square&color=10B981" alt="Latest release"></a>
<a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-22D3EE?style=flat-square" alt="GPL-3.0"></a>
</p>

<p align="center">
  <a href="https://github.com/jubayer00j/SameBeat/releases/latest"><b>⬇ Download the latest release</b></a>
</p>

**SameBeat** (`com.listen.samebeat`) is a native Android music player with listening together built in. Use it solo every day — personalized Home, song-first search, artist pages, playlists, offline downloads and word-by-word karaoke lyrics — then hand off to a room in one tap and keep listening with friends, perfectly in sync, with a shared queue and live chat. Engineered to run smoothly even on 3 GB RAM Android 8.1+ devices, in a true-black Midnight Aurora OLED theme.

---

## Screenshots

### Solo player

| **Home** | **Now Playing** | **Karaoke lyrics** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-01.png" width="220" alt="Personalized Home"> | <img src="docs/showcase/samebeat-02.png" width="220" alt="Now Playing with lyrics strip"> | <img src="docs/showcase/samebeat-03.png" width="220" alt="Word-by-word karaoke lyrics"> |

| **Library** | **Settings & privacy** |
| :---: | :---: |
| <img src="docs/showcase/samebeat-04.png" width="220" alt="Library with artists, playlists and downloads"> | <img src="docs/showcase/samebeat-05.png" width="220" alt="Settings, equalizer and sleep timer"> |

### Listen Together rooms

| **Start a room** | **Shared queue** | **Room chat** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-06.png" width="220" alt="Start a room"> | <img src="docs/showcase/samebeat-07.png" width="220" alt="Shared queue in sync"> | <img src="docs/showcase/samebeat-08.png" width="220" alt="Live room chat"> |

| **Discover & share** | **Queue it your way** | **Jump back in** |
| :---: | :---: | :---: |
| <img src="docs/showcase/samebeat-09.png" width="220" alt="Liked songs and playlists in the room"> | <img src="docs/showcase/samebeat-10.png" width="220" alt="Play now, play next, add to queue"> | <img src="docs/showcase/samebeat-11.png" width="220" alt="Recent rooms"> |

---

## Features

### 🎧 Solo-First player
- **Home / Search / Library / Rooms** tabs with a persistent mini-player everywhere — including Artist and Settings pages.
- **Personalized Home** — mood chips, quick picks, song mixes and Recently Played from your connected music account.
- **One-tap Listen Together handoff** — your current song, position and queue move into a room; leave the room and keep listening solo.
- Wave seekbar in your artwork's accent color, likes, autoplay, repeat, shuffle, drag-to-reorder queue with undo.

### 🔍 Song-first search
- The most relevant **song is always first** — search by title, artist, or even a line of lyrics you remember.
- Only **established artists** appear (no random channels); an exact artist-name search pins their hero card with top songs below.
- **Artist pages** with top songs, albums, singles, similar artists and subscribe/unsubscribe.

### ❤️ Likes & playlists
- **Two-way likes** synced with your music account — including the Like button in the playback notification.
- **Local playlists** (create, rename, reorder, play, shuffle, queue, download all) and **synced playlists** (private / unlisted / public) in your music library.

### ⬇️ Offline downloads
- Download to internal storage or SD card; downloaded songs play offline-first, with a downloaded badge on every screen.
- **Smart / Recent auto-downloads** with a storage budget, Wi-Fi-only option, and manual downloads that are never auto-pruned.

### 🎤 Word-by-word karaoke lyrics
- Real word timings are **hunted first** across every source (NetEase YRC, LRCLIB Enhanced LRC, caption word offsets) — strict title + artist + duration matching, so you never get another song's timing.
- No word timing? Clean synced line-by-line highlight instead of a fake sweep.
- Fog-blend 3-line lyrics strip, provider switcher, per-track timing offset, **romanization** for non-Latin scripts, adjustable text size, tap-a-line-to-seek, and manual lyrics that are never overwritten.

### 🎚️ Sound & comfort
- **Equalizer** with presets (Bass Boost, Vocal, Pop, Rock, Jazz, Classical, Night), custom bands and bass boost.
- **Sleep timer** (timed or end-of-track), search history, background/lock-screen playback, and a Midnight Aurora OLED theme that sips battery.

### 👥 Rooms, sync & chat
- Room codes (`SB-XXXXX`), optional password rooms, one active room per user, empty rooms auto-delete.
- Host-position sync with automatic drift correction; shared queue with play now / play next / add to queue / share.
- Real-time room chat with join/leave alerts; unique editable usernames.

### 🔒 Private by design
- Your music account connector is **strictly on-device**: sign-in happens in an in-app WebView and the session stays encrypted locally — it is never uploaded.
- Guest, Google, or email/password accounts; no ads, no trackers.

---

## Install & updates

1. Download the latest APK from [**Releases**](https://github.com/jubayer00j/SameBeat/releases/latest).
2. Allow "install unknown apps" for your browser/file manager when Android asks, then install.
3. Updates install over the top — your library, downloads and settings stay. SameBeat also checks for new versions in-app and asks before downloading; it never downgrades.

Requires **Android 8.1 (API 26)** or newer.

## Tech

Native **Kotlin + Jetpack Compose** (Material 3), MVVM with Coroutines/StateFlow, **Room**, a single **Media3 ExoPlayer** owned by a foreground `MediaSessionService`, and **Firebase Realtime Database** (Spark plan) for rooms, sync and chat. Signed R8 release APKs are built by GitHub Actions.

## License

SameBeat is free software under the [**GNU General Public License v3.0**](LICENSE).

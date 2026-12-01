# MuE-Air

### Ultra-Lightweight Music Streaming for Android

[**Download**](#download) · [**Features**](#features) · [**Screenshots**](#screenshots) · [**Contributing**](#contributing) · [**Support**](#support) · [**Disclaimer**](#disclaimer--legal-notice)

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg?style=for-the-badge&labelColor=0d1117)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=for-the-badge&labelColor=0d1117)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=for-the-badge&labelColor=0d1117)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&labelColor=0d1117)](https://developer.android.com/compose)
[![APK Size](https://img.shields.io/badge/Release%20APK-%3C%2010%20MB-0ea5e9?style=for-the-badge&labelColor=0d1117)](https://github.com/03Chinmaya/MuE-Air/releases)

![MuE-Air FullPlayer](docs/screenshots/fullplayer_dark.png)

> MuE-Air is an independent, open-source Android music client.
> Free, ad-free, no tracking SDKs, no Google Play Services.
> Not affiliated with YouTube, Google, Spotify, or any music label.

---

# Features

#### Playback
- Search and stream music from YouTube Music via InnerTube, with automatic Server / Piped / Invidious fallback.
- **Tiered queue** — `context`, `user`, and `autoplay` tiers that preserve state across app restarts.
- **Instant tap-to-play** — JioSaavn direct CDN stream start with background YouTube `videoId` resolution.
- **Crossfade** and **gapless** playback powered by Media3 / ExoPlayer.
- **Foreground media session** with lock screen and notification playback controls.
- **Offline downloads & audio cache** (auto-caching gated on `playCount >= 2`) plus local device file playback.

#### Content & Discovery
- **Indian-first Home** with regional decay — global content blends in naturally as your listening history grows.
- **Quick Picks** unlocked after 3 distinct tracks played, backed by Room LRU caching.
- **Continue Listening** row above Quick Picks for recently unfinished tracks.
- **Cache-first Home** — instant paint from Room cache with daily background refresh and pull-to-refresh.
- **Smart search** — InnerTubeX primary, hedged Server fallback, intent-aware filter chips (`All`, `Songs`, `Albums`, `Artists`, `Playlists`), "Did you mean" typo correction, and relevance gating.
- **Parallel suggestions** — InnerTube and JioSaavn autocomplete merged with local search history and track previews.
- **Multi-provider lyrics** — LRCLIB and fallback lyrics providers with a 3-dot menu to switch providers, script, and synced/plain mode.

#### Import & Accounts
- **Import playlists** from YouTube Music (public) and Spotify (including private playlists via `sp_dc` cookie).
- **Guest mode** — no account required; 5-import limit per device, with seamless merge on sign-up.
- **Listen Together** — real-time room sync over Socket.IO with chat, reactions, and host controls.

#### Experience
- **Oppo-tinted liquid glass** across all supported APIs + **Apple-style frosted glass** (Haze) on Android 12+.
- **Dynamic artwork-driven gradients** on FullPlayer, Queue, and Lyrics sheets.
- **Time-synced lyrics** with per-line highlighting and auto-scroll.
- **Light & dark mode** with Pure Black OLED, Deep Slate, and Liquid Glass palettes.

#### Architecture
- **InnerTubeX primary** — direct on-device InnerTube client for low-latency search and browsing.
- **Hedged Server fallback** (Hono + TypeScript) at `1200 ms`, cancelling the slower branch.
- **Piped + Invidious** community mirrors as tertiary fallbacks.
- **JioSaavn** direct CDN streams and **Jamendo** Creative Commons catalog as last-resort fallback.
- **Zero tracking** — no Firebase, no Google Play Services, and no analytics SDKs.

---

# Screenshots

<table>
  <tr>
    <td><img src="docs/screenshots/home_light.png" width="200"/><br/>Home (Light)</td>
    <td><img src="docs/screenshots/search_suggestions.png" width="200"/><br/>Search</td>
    <td><img src="docs/screenshots/fullplayer_light.png" width="200"/><br/>FullPlayer (Light)</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/queue_sheet.png" width="200"/><br/>Queue</td>
    <td><img src="docs/screenshots/lyrics_sheet.png" width="200"/><br/>Lyrics</td>
    <td><img src="docs/screenshots/library_list.png" width="200"/><br/>Library</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/fullplayer_dark.png" width="200"/><br/>FullPlayer (Dark)</td>
    <td><img src="docs/screenshots/fullplayer_3dot.png" width="200"/><br/>Player Menu</td>
    <td><img src="docs/screenshots/import_playlist.png" width="200"/><br/>Import Playlists</td>
  </tr>
</table>

---

# Download

Grab the latest signed APK from the [Releases page](https://github.com/03Chinmaya/MuE-Air/releases).

- Requires **Android 8.0 (API 26)** or later.
- Sideloading requires enabling **Install unknown apps** for your browser or file manager.
- No Play Store distribution — GitHub Releases only.

---

# Contributing

MuE-Air welcomes contributions. Please read [DOCUMENTATION.md](DOCUMENTATION.md) and [AGENTS.md](AGENTS.md) before submitting a pull request.

**Contribution rules:**
- Follow the Gravitas protocol (read before write, declare scope, evidence-based completion).
- Debug and release builds must pass, along with unit tests and `tools/verify_all_features.py`.
- No new dependencies without clear justification.
- PRs with UI changes must include updated screenshots.
- Room schema changes must bump `MuEDatabase` version and add an explicit `Migration`.

**Quick start for contributors:**

```bash
git clone https://github.com/03Chinmaya/MuE-Air.git
cd MuE-Air
./gradlew :app:assembleDebug
python tools/verify_all_features.py --device emulator-5556
```

Full developer guide: [DOCUMENTATION.md](DOCUMENTATION.md)

---

# Support

MuE-Air is free and will stay free. If it has earned a spot in your daily rotation, consider starring the repository or reporting issues on GitHub.

---

# Disclaimer & Legal Notice

MuE-Air is an independent, community-driven third-party audio player. It is **not** associated with Google LLC, YouTube Music, Spotify, Supabase, Render, or any of their parent companies.

- **No Media Hosting:** MuE-Air does not host, upload, or store copyrighted music files. It operates as a client interface to stream media from public endpoints and your own device storage.
- **Fair Use:** Intended for personal research, educational, and fair-use purposes only. You are responsible for ensuring your usage aligns with local copyright laws and applicable service Terms of Service.
- **No Ad-Blocking Guarantee:** No guarantee of permanent compatibility with external platform conditions.
- **Copyleft:** MuE-Air is licensed under GPLv3. Any redistribution must include the Corresponding Source under the same license.

---

# License

Licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) for details.

---

# Acknowledgments

- [BitChord](https://github.com/kushagrasinghx/BitChord) — design inspiration and README layout reference.
- [InnerTune](https://github.com/z-huang/InnerTune) — InnerTube parsing patterns.
- [ytmusicapi](https://github.com/sigma67/ytmusicapi) — Python sidecar backend.
- All upstream providers and open-source libraries that make MuE-Air possible.

# MuE-Air — Developer Documentation

> Ultra-lightweight Android music streaming client.
> Free, open-source (GPL-3.0), ad-free, no tracking SDKs.

## Table of Contents

1. [Overview](#1-overview)
2. [Architecture](#2-architecture)
3. [Module Structure](#3-module-structure)
4. [Tech Stack](#4-tech-stack)
5. [Getting Started](#5-getting-started)
6. [Building](#6-building)
7. [Testing](#7-testing)
8. [Backend Setup](#8-backend-setup)
9. [Sidecar Setup](#9-sidecar-setup)
10. [Contribution Guide](#10-contribution-guide)
11. [Code Style](#11-code-style)
12. [Release Process](#12-release-process)
13. [Troubleshooting](#13-troubleshooting)
14. [Resources](#14-resources)

---

## 1. Overview

MuE-Air is an independent, open-source Android music streaming and local playback client engineered for speed, low footprint (release APK under 10 MB, ~5.44 MB), and privacy.

- **Design philosophy:** BitChord-inspired liquid-glass UI, Indian-first discovery with gradual regional decay, and guest-friendly onboarding with zero mandatory sign-up.
- **Zero tracking:** No Firebase, no Google Play Services, and no advertising or analytics SDKs in release builds.
- **Target platforms:** Android 8.0 (API 26) through Android 17 (API 37); `compileSdk = 35`, `targetSdk = 35`, ABIs `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`.
- **Application ID:** `com.mueair.app` (internal Kotlin namespace `com.mue.app`).
- **License:** GNU General Public License v3.0 ([LICENSE](LICENSE)).

---

## 2. Architecture

MuE-Air follows a multi-module Clean/MVVM architecture with reactive `StateFlow` UI state, Hilt dependency injection, and offline-first Room + DataStore caching.

```text
┌────────────────────────────────────────────────────────────────────┐
│                    Android Client (Jetpack Compose)                │
│  :app (MuENavHost, MuELayout) ─► :feature:* ─► :core:*             │
└──────────────┬──────────────────────────────────┬──────────────────┘
               │ Direct InnerTube / JioSaavn      │ REST + Socket.IO
               ▼                                  ▼
┌──────────────────────────────┐    ┌────────────────────────────────┐
│   Upstream Music Providers   │    │   MuE-Air Server (Hono / Node) │
│ InnerTubeX / Piped / Inv.    │    │   Auth, Sync, Listen, Proxy    │
│ JioSaavn / Jamendo / LRCLIB  │    └───────┬────────────────┬───────┘
└──────────────────────────────┘            │ Drizzle ORM    │ HTTP
                                            ▼                ▼
                                   ┌────────────────┐ ┌──────────────┐
                                   │   PostgreSQL   │ │  ytmusic-    │
                                   │   (Supabase)   │ │  sidecar     │
                                   └────────────────┘ └──────────────┘
```

### Provider & Playback Chains

- **Search & Discovery Provider Chain:** `InnerTubeX` (on-device primary) → `Server` (Hono hedged fallback at 1200 ms) → `Piped` → `Invidious` → `JioSaavn` → `Jamendo`.
- **Stream Resolution Chain:** `downloaded` (local offline file) → `jiosaavn` (direct CDN stream, instant tap-to-play) → `innertubex` → `youtubei` → `ytmusicapi` (sidecar) → `jamendo` → `local`.
- **Tiered Queue (`TieredQueue`):** Three-tier queue (`context`, `user`, `autoplay`) persisted across restarts.
- **Caching Layers:**
  - **OkHttp disk cache** (50 MB HTTP response cache)
  - **Coil 3** image memory & disk cache
  - **Room (`mue.db`, schema v18)** for `songs`, `songs_fts`, `playlists`, `playlist_tracks`, `liked_songs`, `playback_history`, `home_cache`, `quick_picks_cache`, `search_history`, `audio_cache`, and `downloads`
  - **Media3 / ExoPlayer** `SimpleCache` (`exoplayer_internal.db`) for audio segment caching

---

## 3. Module Structure

Defined in [settings.gradle.kts](settings.gradle.kts):

| Module | Purpose | Key Files |
| :--- | :--- | :--- |
| `:app` | Entry point, navigation, DI assembly | `MainActivity`, `MuENavHost`, `MuELayout` |
| `:core:model` | Pure domain models | `Track`, `TieredQueue`, `QueueTier`, `PlaybackState` |
| `:core:common` | Shared utilities, cache/storage helpers | Cache directory & coroutine dispatchers |
| `:core:database` | Room database (version 18) & FTS | `MuEDatabase`, `DatabaseModule`, Entities, DAOs |
| `:core:datastore` | Preferences DataStore & search history | `SettingsDataStore`, `SearchHistoryRepository` |
| `:core:network` | Ktor HTTP clients, sync, OTA updates | `HttpClientFactory`, `SyncWorker`, `UpdateChecker` |
| `:core:providers` | Search & stream providers, quality filter | `InnerTubeXProvider`, `ServerYouTubeProvider`, `PipedProvider`, `JioSaavnProvider` |
| `:core:providerchain` | Provider fallback orchestration | `ProviderChain`, `ProviderChainExecutor` |
| `:core:player` | Media3 playback, queue, matching | `PlayerController`, `MuEPlaybackService`, `TrackMatcher`, `StreamUrlResolver` |
| `:core:lyrics` | Synced/plain lyrics pipeline & LRC parser | `LrcLibApiClient`, LRC parser |
| `:core:auth` | Auth repository, guest & token storage | `AuthRepository`, `KtorAuthService` |
| `:core:artist` | Artist metadata & discography models | Artist repositories & models |
| `:core:design` | Material 3 theme, glass & shared UI | `BitChordTrackRow`, `FloatingBottomBar`, Haze glass components |
| `:core:testing` | Shared test utilities & fakes | Unit test helpers |
| `:feature:home` | Home feed, Quick Picks, Continue Listening | `HomeViewModel`, `HomeScreen` |
| `:feature:search` | Search, autocomplete, filter chips | `SearchViewModel`, `SearchScreen`, `SearchField` |
| `:feature:player` | FullPlayer, MiniPlayer, Queue, Lyrics | `FullPlayerScreen`, `MiniPlayer`, `QueueSheet`, `LyricsBottomSheet` |
| `:feature:library` | Collections, playlists, local files, import | `LibraryScreen`, `CollectionDetailScreen`, `ImportPlaylistScreen` |
| `:feature:listen` | Real-time Listen Together rooms | `ListenTogetherScreen` |
| `:feature:artist` | Artist detail profile & discography | `ArtistProfileScreen` |
| `:feature:auth` | Sign-in, sign-up, guest onboarding | `AuthChoiceScreen` |
| `:feature:settings` | Playback, appearance, cache, OTA UI | `AppearanceSettingsScreen`, `SearchSettingsScreen` |

---

## 4. Tech Stack

Grounded in [gradle/libs.versions.toml](gradle/libs.versions.toml), [server/package.json](server/package.json), and [ytmusic-sidecar/requirements.txt](ytmusic-sidecar/requirements.txt):

- **Android / Kotlin:** Kotlin `2.0.21`, Java `17`, AGP `8.7.2`, KSP `2.0.21-1.0.27`
- **UI:** Jetpack Compose BOM `2024.10.01`, Material 3, Haze `1.5.3` (liquid glass blur), AndroidX Palette `1.0.0`
- **DI & Async:** Hilt `2.52`, Coroutines `1.9.0`, WorkManager `2.9.1`
- **Networking & Serialization:** Ktor `3.0.1` (OkHttp engine), `kotlinx.serialization` `1.7.3`, Socket.IO client `2.1.1`
- **Persistence & Media:** Room `2.6.1`, DataStore `1.1.1`, Security Crypto `1.1.0-alpha06`, Media3 `1.4.1` (ExoPlayer + MediaSession), Coil `3.0.0-rc01`
- **Testing & Quality:** JUnit 5 `5.11.3`, MockK `1.13.13`, Turbine `1.2.0`, Robolectric `4.14`, Detekt `1.23.7`, ktlint `12.1.1`
- **Backend (`server/`):** TypeScript `5.7.2`, Hono `4.13.x`, Drizzle ORM `0.45.x`, PostgreSQL (`postgres` + Supabase), `zod`, `socket.io` `4.8.x`, `youtubei.js`, `ytmusic-api`, `argon2`, `pino`
- **Sidecar (`ytmusic-sidecar/`):** Python `3.12`, FastAPI `0.162.0`, Uvicorn `0.54.0`, `ytmusicapi` `1.12.3`, `slowapi`

---

## 5. Getting Started

### Prerequisites

- **JDK 17** (e.g., Eclipse Temurin 17 or 21 targeting Java 17 bytecode)
- **Android SDK** with `compileSdk = 35` and Android 8.0+ (API 26+) device or emulator
- **Node.js 20+** and `pnpm` (for `server/`)
- **Python 3.12+** (for `ytmusic-sidecar/`)

### Clone and First Build

```bash
git clone https://github.com/03Chinmaya/MuE-Air.git
cd MuE-Air
./gradlew :app:assembleDebug
```

On Windows PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug
```

---

## 6. Building

### Debug APK

```powershell
.\gradlew.bat :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

### Signed Release APK

Release builds enable R8 minification (`isMinifyEnabled = true`), resource shrinking (`isShrinkResources = true`), and strip instrumentation tooling (`TraceHarbor` disabled in release):

```powershell
$env:MU_AIR_STORE_PW = "<store-password>"
$env:MU_AIR_KEY_PW   = "<key-password>"
$env:MU_AIR_KEYSTORE = "release.keystore"
$env:MU_AIR_KEY_ALIAS = "mueair"
.\gradlew.bat :app:assembleRelease
```

Output: `app/build/outputs/apk/release/MuE Air-v1.0.apk`

### Verify Clean Release APK

Confirm zero dev/profiling instrumentation classes leaked into the release APK and inspect the signing certificate:

```powershell
tar -tf "app/build/outputs/apk/release/MuE Air-v1.0.apk" | findstr /i "traceharbor measure"
# Expected: no output (0 matches)

keytool -printcert -jarfile "app/build/outputs/apk/release/MuE Air-v1.0.apk"
```

---

## 7. Testing

### Android Unit Tests

Run unit tests across core modules and app:

```powershell
.\gradlew.bat :core:providers:testDebugUnitTest :core:datastore:testDebugUnitTest :core:player:testDebugUnitTest :core:providerchain:testDebugUnitTest :core:network:testDebugUnitTest
```

### Dual-Emulator Integration Suite

Install the debug APK and run the automated UI & playback verification script across API 26 (`emulator-5554`) and API 37 (`emulator-5556`):

```powershell
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
python tools/verify_all_features.py --device emulator-5554
```

If emulator DNS flakes on Windows/Linux, boot with explicit DNS:

```bash
emulator -avd Android_8 -dns-server 8.8.8.8 -netdelay none -netspeed full &
```

### Backend & Sidecar Tests

```bash
cd server && pnpm test
cd ytmusic-sidecar && pytest -q
```

---

## 8. Backend Setup

```bash
cd server
cp .env.example .env
# Configure SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, JWT_SECRET,
# YTMUSIC_SIDECAR_URL, SIDECAR_SECRET, and ALLOWED_ORIGINS
pnpm install
pnpm run dev    # Listens on :4000
```

Verify health:

```bash
curl http://localhost:4000/health
# Expected: {"ok":true}
```

Database migrations & type-checking:

```bash
pnpm run db:migrate
npx tsc -p tsconfig.json --noEmit
```

---

## 9. Sidecar Setup

```bash
cd ytmusic-sidecar
pip install -r requirements.txt
# Configure SIDECAR_SECRET, ENV=prod (or dev), GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET in .env
python main.py    # Listens on :8000
```

Verify health:

```bash
curl http://localhost:8000/health
```

Docker deployment (uses port `7860` by default per [ytmusic-sidecar/Dockerfile](ytmusic-sidecar/Dockerfile)):

```bash
docker build -t mue-sidecar ytmusic-sidecar/
docker run -p 8000:7860 mue-sidecar
```

---

## 10. Contribution Guide

1. Fork the repository and create a feature or bugfix branch (`feature/<name>` or `fix/<name>`).
2. Follow the **Gravitas** engineering workflow documented in [AGENTS.md](AGENTS.md): read target files and callers before editing, declare scope, and verify with fresh build/test evidence.
3. **Pull Request requirements:**
   - `:app:assembleDebug` and `:app:assembleRelease` pass.
   - All unit tests pass.
   - `python tools/verify_all_features.py` passes on target emulators.
   - Release APK contains zero profiling/instrumentation classes (`tar -tf` check) and remains under 10 MB.
   - No new dependencies added without clear justification.
   - UI changes include updated screenshots.
4. **Commit convention:** `<type>(<scope>): <summary>` (e.g., `feat(search): parallel autocomplete`, `fix(player): preserve tiered queue on restart`).

---

## 11. Code Style

- **Kotlin formatting:** `ktlint` (`./gradlew ktlintCheck`) and `detekt` (`./gradlew detekt`).
- **Jetpack Compose:** Avoid hardcoded colors — use `MaterialTheme.colorScheme` tokens so Light and Dark themes render consistently.
- **Concurrency:** Never call `runBlocking` on the main/UI thread.
- **Room Database:** Any schema change must increment `MuEDatabase` `version` (currently `18`) and register an explicit `Migration(old, new)` in `DatabaseModule`.
- **Server (`server/`):** TypeScript strict mode (`npx tsc -p tsconfig.json --noEmit`) with `zod` request validation on API routes.

---

## 12. Release Process

1. Bump `versionCode` and `versionName` in [app/build.gradle.kts](app/build.gradle.kts).
2. Update version in [server/package.json](server/package.json) if backend changes are included.
3. Run full unit, server, and dual-emulator verification suites.
4. Build the signed release APK (`./gradlew :app:assembleRelease`) with `MU_AIR_*` environment variables set.
5. Verify release APK:
   - `tar -tf` has 0 `traceharbor`/`measure` hits
   - `keytool -printcert` matches release keystore
   - APK size < 10 MB
6. Tag the release (`git tag v1.0.x`) and attach `MuE Air-v<versionName>.apk` with release notes on GitHub Releases.
7. Deploy `server/` and `ytmusic-sidecar/` updates to Render if applicable.

---

## 13. Troubleshooting

- **Emulator DNS failures:** Launch with `-dns-server 8.8.8.8 -netdelay none -netspeed full`.
- **`adb shell` hangs:** Restart the emulator with a cold boot.
- **`mCurrentFocus=null` during UI automation:** Wake the screen via `adb shell input keyevent KEYCODE_WAKEUP` or tap the screen.
- **Release build fails signing:** Verify `MU_AIR_STORE_PW`, `MU_AIR_KEY_PW`, `MU_AIR_KEYSTORE`, and `MU_AIR_KEY_ALIAS` environment variables are set.
- **Sidecar returns `503`:** Check `SIDECAR_SECRET` and `ENV` configuration in `ytmusic-sidecar/.env`.
- **Slow search on emulator:** Usually host/emulator WAN latency rather than app regression; inspect `SearchViewModel` timings in `adb logcat`.
- **Room migration error during local dev:** Uninstall and reinstall the debug APK (`adb uninstall com.mueair.app`) if testing an unmigrated schema draft.

---

## 14. Resources

- **Architecture Overview:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **API & Backend Guide:** [docs/API_AND_BACKEND_GUIDE.md](docs/API_AND_BACKEND_GUIDE.md)
- **Audio Engine & Media Routing:** [docs/AUDIO_ENGINE_AND_MEDIA_ROUTING.md](docs/AUDIO_ENGINE_AND_MEDIA_ROUTING.md)
- **Content Filtering & Recommendations:** [docs/CONTENT_FILTERING_AND_RECOMMENDATIONS.md](docs/CONTENT_FILTERING_AND_RECOMMENDATIONS.md)
- **Build & Testing Guide:** [docs/BUILD_AND_TESTING_GUIDE.md](docs/BUILD_AND_TESTING_GUIDE.md)
- **Settings, Profile & OTA Updates:** [docs/SETTINGS_PROFILE_AND_OTA_UPDATES.md](docs/SETTINGS_PROFILE_AND_OTA_UPDATES.md)
- **Engineering Discipline:** [AGENTS.md](AGENTS.md)
- **Design Reference (BitChord):** https://github.com/kushagrasinghx/BitChord

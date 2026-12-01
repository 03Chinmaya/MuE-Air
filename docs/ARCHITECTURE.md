# MuE-Air Architecture Overview

MuE-Air is an ultra-lightweight, high-performance streaming music player engineered for Android 8.0+ (API 26+) with a release APK footprint under 10 MB (currently 5.19 MB).

---

## 1. System Layers

```
┌────────────────────────────────────────────────────────┐
│                   UI Layer (Jetpack Compose)           │
│  Home • Search • Library • Player • Listen • Settings  │
└───────────────────────────▲────────────────────────────┘
                            │ StateFlow / Actions
┌───────────────────────────┴────────────────────────────┐
│                    ViewModel Layer                     │
│    HomeViewModel, PlayerViewModel, SearchViewModel...  │
└───────────────────────────▲────────────────────────────┘
                            │ Domain Models (Track, State)
┌───────────────────────────┴────────────────────────────┐
│               Core Services & Controllers              │
│    PlayerController • MuEPlaybackService (Media3)      │
│    DownloadManager • AudioCacheManager • UpdateChecker │
└───────────────────────────▲────────────────────────────┘
                            │ Repository / DAO / Network
┌───────────────────────────┴────────────────────────────┐
│                      Data Layer                        │
│   Room Database (Songs, Playlists, Liked, History)     │
│   DataStore (User Preferences & Audio Settings)        │
│   InnerTubeXProvider • JioSaavnProvider • ServerClient │
└────────────────────────────────────────────────────────┘
```

---

## 2. Multi-Module Project Structure

### App Module
- `:app`: Application entry point, dependency injection assembly, `MainActivity`, navigation graph (`MuENavHost`), floating header and navigation bottom bars (`MuELayout`).

### Core Modules
- `:core:model`: Pure domain entities (`Track`, `PlaybackState`, `PlaybackRepeatMode`, `ProviderId`, `PlaybackSource`).
- `:core:database`: Room database, entities (`SongEntity`, `PlaylistEntity`, `LikedSongEntity`, `PlaybackHistoryEntity`, `PlaylistTrackEntity`), DAOs.
- `:core:datastore`: Reactive Preferences DataStore managing themes, audio quality, offline mode, AVRCP, and user profile state.
- `:core:design`: Design tokens, pure black OLED theme, brand logos (`MuE-1.png`), Haze liquid glass blur, and UI components.
- `:core:player`: ExoPlayer engine, Media3 `MediaSessionService`, audio routing, headset controls, queue recommendation, and prefetch logic.
- `:core:providers`: Primary on-device clients (`InnerTubeXProvider`, `JioSaavnProvider`, `ServerYouTubeProvider`), content quality filters, deduplication.
- `:core:network`: Ktor HTTP client, background sync worker (`SyncWorker`), OTA update client (`UpdateChecker`, `ApkDownloader`).
- `:core:auth`: Supabase authentication repository, guest sessions, and token persistence.
- `:core:common`: Shared utilities, storage management, cache directories.
- `:core:lyrics`: Synchronized LRC parser and lyrics rendering utilities.
- `:core:artist`: Artist metadata models and bio caching.
- `:core:providerchain`: Provider resolution orchestration and fallbacks.

### Feature Modules
- `:feature:home`: Dynamic home feed, Quick Picks recommendation engine, new releases, trending India, community playlists, skeleton shimmer states.
- `:feature:player`: Full-screen player, glass mini-player, queue management, lyrics display, native audio output switcher sheet.
- `:feature:search`: Real-time query suggestions, search result categories, search filter chips (All, Songs, Videos, Albums, Artists, Playlists).
- `:feature:library`: Local library, liked songs, collection detail view (Playlists, Albums, EPs), offline downloads, playlist creation.
- `:feature:artist`: Artist profile, top songs, discography albums, music videos, bio and social links.
- `:feature:listen`: Real-time Listen Together rooms, synchronized playback via WebSockets.
- `:feature:settings`: Granular preferences (Playback, Audio, Cache, Theme, About, Profile edit, OTA updates).
- `:feature:auth`: Sign-in, sign-up, guest mode transitions.

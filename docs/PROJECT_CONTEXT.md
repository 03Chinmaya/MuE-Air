# MuE-Air — Complete Project Context

> **Music in the air. Together.**
> Free, open-source (GPL-3.0), ad-free Android music streaming & Listen Together client with zero tracking SDKs and no Google Play Services dependency.

---

## 1. Project Identity & Build Configuration

| Property                 | Value                                                                                      |
| :----------------------- | :----------------------------------------------------------------------------------------- |
| **Application ID**       | `com.mueair.app` (`namespace = "com.mue.app"`)                                             |
| **Version**              | `1.0` (`versionCode = 1`)                                                                  |
| **SDK Levels**           | `minSdk = 26` (Android 8.0), `compileSdk = 35`, `targetSdk = 35`                           |
| **JVM Target**           | Java 17                                                                                    |
| **Supported ABIs**       | `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`                                                |
| **License**              | GNU General Public License v3.0 (`GPL-3.0`)                                                |
| **Removed Dependencies** | Firebase, Google Play Services, `libsignal-client`, Glance widgets, Biometric, UnifiedPush |

---

## 2. Tech Stack & Key Library Versions

Defined in `gradle/libs.versions.toml`:

| Layer                         | Technology / Version                                                                                                      |
| :---------------------------- | :------------------------------------------------------------------------------------------------------------------------ |
| **Language & Compiler**       | Kotlin `2.0.21`, KSP `2.0.21-1.0.27`, AGP `8.7.2`                                                                         |
| **UI**                        | Jetpack Compose (BOM `2024.10.01`), Material 3, Material Icons Extended, Haze `1.5.3` (liquid glass), Palette KTX `1.0.0` |
| **Navigation**                | AndroidX Navigation Compose `2.8.4`, Hilt Navigation Compose `1.2.0`                                                      |
| **DI & Async**                | Dagger Hilt `2.52`, Kotlinx Coroutines `1.9.0`, Kotlinx Serialization `1.7.3`                                             |
| **Audio & Media**             | AndroidX Media3 `1.4.1` (`exoplayer`, `session`, `ui`, `datasource`, `database`, `datasource-okhttp`)                     |
| **Networking & Realtime**     | Ktor `3.0.1` (`core`, `okhttp`, `content-negotiation`, `auth`, `logging`), Socket.IO Client `2.1.1`                       |
| **Image Loading**             | Coil `3.0.0-rc01` (`coil-compose`, `coil-network-okhttp`)                                                                 |
| **Persistence**               | Room `2.6.1` (`runtime`, `ktx`, `compiler`), DataStore Preferences `1.1.1`, Security Crypto `1.1.0-alpha06`               |
| **Background Work & Logging** | WorkManager `2.9.1`, Hilt Work `1.2.0`, Timber `5.0.1`                                                                    |
| **Testing & Lint**            | JUnit 5 `5.11.3`, MockK `1.13.13`, Turbine `1.2.0`, Robolectric `4.14`, Detekt `1.23.7`, ktlint `12.1.1`                  |
| **Backend (`server/`)**       | TypeScript, Hono (REST), Drizzle ORM + PostgreSQL, Socket.IO (Listen Together)                                            |

---

## 3. Multi-Module Gradle Architecture

Defined in `settings.gradle.kts`:

### App Module

- `:app` — Application entry point (`MuEApplication`), `MainActivity`, `MuENavHost`, `MuELayout`, Hilt root, Coil `SingletonImageLoader.Factory`.

### Core Modules (`:core:*`)

| Module                | Responsibility                                                                                                                                                                                                                                                                                                                                                     |
| :-------------------- | :----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `:core:model`         | Domain models (`Track`, `PlaybackState`, `ProviderId`, `TieredQueue`, `QueueTier`, `PlaybackRepeatMode`)                                                                                                                                                                                                                                                           |
| `:core:common`        | Shared utilities, `CrashHandler`, `AudioCacheManager`, `StorageUtils`                                                                                                                                                                                                                                                                                              |
| `:core:database`      | Room `MuEDatabase` (`version = 14`), entities (including FTS4), DAOs, `DatabaseWiper`                                                                                                                                                                                                                                                                              |
| `:core:datastore`     | `SettingsDataStore`, `SearchHistoryRepository`, `SecureStore` (encrypted tokens)                                                                                                                                                                                                                                                                                   |
| `:core:design`        | Theme (`MuETheme`, `PureBlack`, `PureWhite`, `SystemAccentBlue`, `AuroraDarkColorScheme`, `AuroraLightColorScheme`), `FloatingBottomBar` (liquid nav), `FrostedOverlay`, `SpecularPressEffect`, `TrackImmersiveBackground`, `TrackGradientScrim`, `HeroCard`, `CategoryCard`, `MediaCard`, `BitChordTrackRow`, `ListRow`, `LiquidGlass`, `SfIcons`, `LayoutTokens` |
| `:core:network`       | `HttpClientFactory` (OkHttp + Ktor + 401 refresh interceptor), `NetworkConfig`, `ReliableDns`, `ArtistApiClient`, `PlaylistApiClient`, `ListenApiClient`, `SyncManager`, `SyncWorker`                                                                                                                                                                              |
| `:core:player`        | `PlayerController`, `MuEPlaybackService`, `MuEMediaNotificationProvider`, `NotificationCustomActions`, `MediaCacheModule`, `CachePolicyRegistry`, `DynamicLruCacheEvictor`, `StreamUrlResolver`, `TrackLinkResolver`, `TrackMatcher`, `QueueRecommendationEngine`, `QueueShuffleStrategy`, `DownloadManager`, `DownloadService`, `ListenTogetherService`           |
| `:core:providers`     | `InnerTubeXProvider`, `JioSaavnProvider`, `ServerYouTubeProvider`, `SearchCoordinator`, `SearchSuggestionEngine`, `ContentQualityFilter`, `TrackDeduplicator`                                                                                                                                                                                                      |
| `:core:providerchain` | Provider fallback / chaining abstractions                                                                                                                                                                                                                                                                                                                          |
| `:core:lyrics`        | `LrcLibApiClient` & synced lyrics parsing/caching                                                                                                                                                                                                                                                                                                                  |
| `:core:auth`          | `AuthRepository`, `KtorAuthService` (guest & account sessions)                                                                                                                                                                                                                                                                                                     |
| `:core:artist`        | Artist domain/repository helpers                                                                                                                                                                                                                                                                                                                                   |
| `:core:testing`       | Shared test utilities                                                                                                                                                                                                                                                                                                                                              |

### Feature Modules (`:feature:*`)

| Module              | Screens & ViewModels                                                                                                                                                                                                                                                                     |
| :------------------ | :--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `:feature:home`     | `HomeScreen`, `HomeViewModel`, `HomeSectionOrchestrator`, `HomeRecommendationEngine`, `QuickPicksBackfiller`                                                                                                                                                                             |
| `:feature:search`   | `SearchScreen`, `SearchViewModel`, `SearchField`, `TopResultCard`, `DidYouMeanBanner`, `LanguageFilterChip`, `MoodGenreChip`, `SearchIntent`, `RecentSearchRow`                                                                                                                          |
| `:feature:player`   | `FullPlayerScreen`, `MiniPlayer`, `QueueSheet`, `LyricsBottomSheet`, `LyricsViewModel`, `PlayerViewModel`, `AudioOutputSheet`                                                                                                                                                            |
| `:feature:library`  | `LibraryScreen`, `LibraryViewModel`, `CollectionDetailScreen`, `CollectionDetailViewModel`, `LikedSongsScreen`, `DownloadsScreen`, `CachedSongsScreen`, `LocalFilesScreen`, `HistoryScreen`, `PlaylistListScreen`, `LibraryAlbumsScreen`, `LibraryArtistsScreen`, `ImportPlaylistScreen` |
| `:feature:listen`   | `ListenTogetherScreen`, `ListenTogetherSettingsScreen`, `ListenTogetherViewModel`                                                                                                                                                                                                        |
| `:feature:artist`   | `ArtistProfileScreen`, `ArtistSongsScreen`, `ArtistVideosScreen`, `ArtistViewModel`                                                                                                                                                                                                      |
| `:feature:auth`     | `AuthChoiceScreen` (Sign In / Sign Up tabs)                                                                                                                                                                                                                                              |
| `:feature:settings` | `GlobalSettingsScreen`, `ProfileScreen`, `PlaybackSettingsScreen`, `StorageSettingsScreen`, `PrivacySettingsScreen`, `NotificationsSettingsScreen`, `LinkedDevicesScreen`, `AppearanceSettingsScreen`, `AboutSettingsScreen`, `DangerZoneScreen`, `SettingsViewModel`                    |

---

## 4. Navigation Graph & UI Shell

Managed in `app/src/main/kotlin/com/mue/app/navigation/MuENavHost.kt`:

### Root Tabs

- `home` (start destination)
- `listen` / `listen_together`
- `search`
- `library`

### Detail & Sub-Routes

- **Library**: `library/liked`, `library/downloads`, `library/cached`, `library/local_files`, `library/history`, `library/playlists`, `library/albums`, `library/artists`
- **Collections**:
  - `collection/{type}/{id}?title={title}&art={art}&sub={sub}&isImported={isImported}`
  - `album/{albumId}?title={title}&art={art}&artist={artist}&type={type}`
  - `playlist/{playlistId}?title={title}&art={art}&author={author}&isImported={isImported}`
- **Artists**: `artist/{artistId}?name={name}&subs={subs}&art={art}`, `artist/{artistId}/songs`, `artist/{artistId}/videos`
- **Account & Settings**: `profile`, `auth`, `listen_settings`, `settings`, `settings/root`, `settings/playback`, `settings/storage`, `settings/privacy`, `settings/notifications`, `settings/devices`, `settings/appearance`, `settings/about`, `settings/danger`

### MiniPlayer & FullPlayer Overlay

- `FullPlayerScreen` renders as a modal `AnimatedVisibility` overlay (`showFullPlayer` state) on top of `MuELayout`.
- `MiniPlayer` uses the `chromeSurfaceColor` + `chromeBorderColor` + `FrostedOverlay` surface stack (matching `FloatingBottomBar` and respecting `frostedEnabled`), preventing underlying feed content from bleeding through.
- `showMiniPlayer` is `true` on all root/detail routes (including collections, albums, playlists, artists, and library sub-pages) when `playbackState.currentTrack != null`, and hidden on `auth`, `listen`, `listen_together`, `profile`, `listen_settings`, `full_player`, and `settings/*`.
- `library/cached` routes to `CachedSongsScreen` (backed by `LibraryViewModel.cachedTracks` from `AudioCacheDao`), separate from `library/downloads` (`DownloadsScreen`).

---

## 5. Audio Engine, Playback & Caching

### Playback & Notification (`:core:player`)

- **`PlayerController`**: Singleton managing `ExoPlayer` (`DefaultLoadControl`: 2500ms min buffer, 15000ms max, 500ms playback start), audio focus (`Duck` vs `Pause`), `LoudnessEnhancer`, crossfade ramps, sleep timer, lookahead audio prefetching (at 80% track progress), single-source Like state (`likedIds`, `isLiked`, `toggleLike`), and 3-tier queue management (`TieredQueue`: `CONTEXT` → `USER` → `AUTOPLAY`).
  - `syncTieredPosition(track)` keeps `currentTier` and `currentIndex` synchronized across `onMediaItemTransition` and `skipToNext`.
  - `TieredQueueSnapshot` persists with 500ms debounce + 30s periodic flush, `MAX_QUEUE_SIZE = 100` cap per tier, and 7-day TTL validation on cold-start restore.
  - `playTrack(..., initialPositionMs)` seeks immediately after `exoPlayer.prepare()` for resume playback restoration.
- **`MuEPlaybackService` & `MuEMediaNotificationProvider`**: Media3 `1.4.1` `MediaSessionService` (`START_STICKY`) with `MuEForwardingPlayer`, Bluetooth AVRCP toggle, headset hook multi-tap handling, `VISIBILITY_PUBLIC` lockscreen media card (`setSessionActivity`), custom 24dp monochrome small icon (`mue_notification_icon`), and 3 `SessionCommand` custom actions (`ACTION_TOGGLE_SHUFFLE`, `ACTION_CYCLE_REPEAT`, `ACTION_TOGGLE_LIKE`) refreshed on `Player.Listener` and `likedIds` changes.
  - Clears `FLAG_ONGOING_EVENT` and `FLAG_NO_CLEAR` on pause for swipe-dismiss, and stops foreground/service in `onTaskRemoved` when paused/idle.
- **`QueueSheet`**: Displays `Now playing` header + upcoming items filtered from `currentIndex` (`index >= currentIndex` for the active tier), auto-scrolls to the active item on tier/index change, highlights the current row, and supports swipe-to-remove with Undo Snackbar on `USER` tier items.

### Audio & Image Caching

- **Media3 `SimpleCache` & `CachePolicyRegistry`** (`MediaCacheModule`, `DynamicLruCacheEvictor`): Stored in `cacheDir/media_cache` (default `200 MB`, runtime-adjustable via `SettingsDataStore.cacheLimitMbFlow` in `StorageSettingsScreen`) with LRU eviction.
  - Songs played from **Search** (`source == "Search"`) are cached immediately on first play (`CachePolicyRegistry.markForceCache`); songs played from **Home** or other sources are cached after `playCount >= 2` (with `SongEntity` upsert and single play-count increment per play session).
  - `DynamicLruCacheEvictor` (`onResourceCached`, `onResourceTouched`, `onResourceEvicted`) keeps the Room `audio_cache` table (`AudioCacheDao`) synchronized in real time for `CachedSongsScreen` and `SettingsViewModel` cache metrics/clearing.
- **`AudioCacheManager`**: Manages legacy/direct `audio_cache` entries and cache clearing alongside `MediaCacheManager`.
- **Coil `ImageLoader`** (`MuEApplication`): `OkHttpNetworkFetcherFactory` with `ReliableDns`, 25% RAM `MemoryCache`, and 128 MB `DiskCache` in `cacheDir/image_cache`. `FullPlayerScreen` loads artwork with `Size.ORIGINAL` and `BrandDrawables.watermark` error fallback.

---

## 6. Music Providers & Content Pipeline

- **Providers (`:core:providers`)**:
  - `InnerTubeXProvider`: Direct YouTube Music InnerTube browsing, home sections, album/playlist tracklists, search suggestions, and `RDAMVM` radio candidates. Upgrades thumbnail URLs (`=w\d+-h\d+` → `=w1200-h1200`, `hqdefault.jpg` → `maxresdefault.jpg`).
  - `JioSaavnProvider`: Direct JioSaavn search & encrypted stream decryption + server fallback, upgrading `150x150.jpg` / `50x50.jpg` → `500x500.jpg`.
  - `ServerYouTubeProvider`: Server-backed search (`searchFull`, filtered `songs`/`videos`/`albums`/`playlists`), community playlists, albums & singles, and trending feeds.
- **Quality & Ranking**:
  - `ContentQualityFilter`: Rejects AI-generated tracks, karaoke, bootlegs, and low-quality rips.
  - `TrackDeduplicator`: Deduplicates across providers.
  - `QueueRecommendationEngine` & `QueueShuffleStrategy`: Session taste vector penalties for fast skips (`< 15s`) and artist spacing.

---

## 7. Local Persistence (`:core:database` & `:core:datastore`)

- **Room (`MuEDatabase` v14)**:
  - Music & Library: `songs` (`songs_fts` FTS4), `audio_cache`, `downloads`, `liked_songs`, `playlists`, `playlist_tracks`, `playback_history`, `imported_playlists`, `imported_playlist_tracks`, `followed_artists`.
  - Legacy/Sync Tables: `users`, `follows`, `blocks`, `notifications`, `chat_conversations`, `chat_messages` (`chat_messages_fts`), `chat_outbox` (chat/social UI is disabled in MuE-Air).
- **DataStore**:
  - `SettingsDataStore`: Theme (`Aurora Dark`, `Aurora Light`, etc.), liquid navigation toggle, frosted glass & reduce-dynamic-blur flags, high-performance mode, audio quality, cache limit MB, skip silence, loudness normalization, crossfade, AVRCP, guest/device IDs, and last playback state (`last_played_track_json`, `last_queue_json`, `last_tiered_queue_json`, `last_position_ms`).
  - `SearchHistoryRepository`: Persists up to 20 recent searches (`search_history` DataStore JSON) used in `SearchScreen` and `SearchSuggestionEngine`.
  - `SecureStore`: `EncryptedSharedPreferences` for access/refresh/guest tokens.

---

## 8. Backend (`server/`)

TypeScript + Hono + PostgreSQL (Drizzle ORM) + Socket.IO service under `server/src/`:

- **REST Routes (`server/src/routes/`)**: `authRoutes`, `profileRoutes`, `searchRoutes`, `youtubeRoutes`, `jiosaavnRoutes`, `artistRoutes`, `playlistRoutes`, `importRoutes`, `recommendationsRoutes`, `listenRoutes`, `settingsRoutes`, `statsRoutes`, `syncRoutes`, `updatesRoutes`.
- **Realtime (`server/src/realtime/socketServer.ts`)**: Socket.IO rooms for Listen Together (host/collaborative queue, playback sync, 6-char join codes).
- **Services (`server/src/services/`)**: `authService`, `guestMergeService`, `otpService`, `emailService`, `jiosaavnAudio`, `listenService`, `recommendationService`, `ContentQualityService`, `statsAggregator`, `trackMatcher`.

---

## 9. Existing Documentation Index

- [ARCHITECTURE.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/ARCHITECTURE.md)
- [API_AND_BACKEND_GUIDE.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/API_AND_BACKEND_GUIDE.md)
- [AUDIO_ENGINE_AND_MEDIA_ROUTING.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/AUDIO_ENGINE_AND_MEDIA_ROUTING.md)
- [CONTENT_FILTERING_AND_RECOMMENDATIONS.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/CONTENT_FILTERING_AND_RECOMMENDATIONS.md)
- [SETTINGS_PROFILE_AND_OTA_UPDATES.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/SETTINGS_PROFILE_AND_OTA_UPDATES.md)
- [BUILD_AND_TESTING_GUIDE.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/BUILD_AND_TESTING_GUIDE.md)
- [SIDECAR_SETUP.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/SIDECAR_SETUP.md)
- [SECURITY_TRUST_PROXY.md](file:///c:/Users/chinm/Desktop/MuE-Air/docs/SECURITY_TRUST_PROXY.md)
- [Rulebook.md](docs/Rulebook.md)

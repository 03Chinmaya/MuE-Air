# Changelog

All notable changes to MuE-Air are documented here.
Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).
Project adheres to [Semantic Versioning](https://semver.org/).

## [1.0.0] — 2026-12-01

### Added
- Initial public release (GPL-3.0)
- Android app (API 26–37): Home, Search, Library, Player, Listen Together, Import Playlists, Settings
- Hono/Supabase backend with Hono routes, Socket.IO rooms, guest merge service
- Python sidecar (FastAPI + ytmusicapi) with Spotify `sp_dc` support, `X-Sidecar-Secret` auth, `slowapi` rate limit
- Tiered queue (`context` / `user` / `autoplay`) with 100-track persistence, 7-day TTL
- InnerTubeX primary search + hedged Server / Piped / Invidious fallback
- JioSaavn primary playback with YouTube `videoId` resolve in background
- Multi-provider lyrics (LiriQo, LRCLIB, lyrics.ovh) with 3-dot menu + romanization
- Home cache-first with daily 4 AM refresh + 12h Trending TTL
- Oppo-tinted liquid glass (all APIs) + Apple frosted glass overlay (API 31+)
- Multi-language search intent, `didYouMean`, relevance gate
- Import playlists (YTM public + Spotify private)
- Listen Together with chat, reactions, voice ducking
- Notification controls: shuffle / repeat / like / pause-swipe-dismiss

### Security
- `TRUST_PROXY` env guard for rate limit (Phase 10.14)
- Sidecar `X-Sidecar-Secret` constant-time comparison
- Socket.IO room membership + host role check
- Gradle signing env-only (no debug fallback)
- 0 known vulnerabilities in `pnpm audit --prod`

### Known Limitations
- TLS SPKI pin-set: TODO for `mue-air-api.onrender.com`
- `REQUEST_INSTALL_PACKAGES` retained for OTA (GitHub releases only)
- Lossless audio not supported (Opus ~130–160 kbps max)
- Spotify playback not supported (import only)

[1.0.0]: https://github.com/03Chinmaya/MuE-Air/releases/tag/v1.0.0

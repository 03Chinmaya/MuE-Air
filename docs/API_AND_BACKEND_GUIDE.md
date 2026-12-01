# Backend API & Server Integration Guide

MuE-Air communicates with a high-performance backend built on Hono, Node.js, and TypeScript, deployed on Render and backed by Supabase PostgreSQL.

---

## 1. Server Architecture

- **Runtime**: Node.js / Bun with TypeScript.
- **Framework**: Hono (`@hono/node-server`) for sub-millisecond route handling.
- **Database**: Single Supabase PostgreSQL database shared with MuE, managed via Drizzle ORM.
- **Music Providers**:
  - `youtubei.js` (Innertube client with `gl: 'IN'` for Indian regional browsing).
  - `ytmusic-api` fallback.
  - Direct JioSaavn API fallback for Indian charts and high-bitrate audio.

---

## 2. Key API Endpoints

### Music & Search Routes (`/api/youtube`)
- `GET /api/youtube/search?q={query}&filter={type}&continuation={token}`: Global and Indian search.
- `GET /api/youtube/trending?region=IN`: Top trending tracks in India.
- `GET /api/youtube/new-releases/global?region=IN`: Indian new releases and albums.
- `GET /api/youtube/playlists/global?region=IN`: Featured community playlists.
- `GET /api/youtube/albums/global?region=IN`: New album drops and singles.
- `GET /api/youtube/stream/:videoId?quality={auto|high|low}`: Resolves direct M4A streaming URLs.
- `GET /api/youtube/album/:id`: Full tracklist and metadata for an album or EP.
- `GET /api/youtube/playlist/:id`: Full tracklist and metadata for a playlist.
- `GET /api/youtube/artist/:id`: Artist profile, top tracks, albums, and videos.

### Update Routes (`/api/updates`)
- `GET /api/updates/check?version={versionCode}`: Checks for app updates.
- `GET /api/updates/download/:version`: Streams the latest APK file.

### Real-Time Listen Together (`/api/listen`)
- WebSocket server handles synchronized room creation, participant joining, queue sharing, and seek/playback time alignment.

---

## 3. Database Schema & Supabase Integration

- **Single Database Strategy**:
  - MuE and MuE-Air share a single Supabase PostgreSQL instance.
  - Shared authentication tables (`auth.users`, user profiles).
  - Separate application tables with Row Level Security (RLS) policies for user data isolation.
- **Zero Extra Cost**:
  - Operates completely within the free tier quota of Supabase.

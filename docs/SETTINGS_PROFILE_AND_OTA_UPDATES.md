# Settings, User Profile & OTA Update Engine

MuE-Air provides a full suite of client settings, user customization, and in-app over-the-air (OTA) updates.

---

## 1. Settings Categories

- **Playback & Audio Settings**:
  - Audio Quality selector: Auto (M4A / 320kbps), High (320kbps), Low (160kbps).
  - Playback Speed: 0.5x to 2.0x.
  - Sleep Timer: 15, 30, 45, 60 minutes or End of Track.
  - Audio Normalization: Dynamic loudness enhancement for uniform perceived volume.
  - Gapless Playback: Lookahead prefetching at 80% progress.
- **Cache & Storage**:
  - Max cache size limit (100 MB to 2 GB).
  - One-tap Clear Cache and Clear History.
  - Download storage location and offline media browser.
- **Bluetooth & Connectivity**:
  - Bluetooth AVRCP toggle for car and earphone metadata.
  - Offline Mode toggle for zero-network playback.
- **Appearance & Theme**:
  - Pure Black OLED (default, `#000000` with high battery efficiency).
  - Light Theme and System Default.
  - High Performance Mode toggle (disables real-time blur shaders for maximum battery on older devices).
- **About & Updates**:
  - Version info, build number, changelog.
  - "Check for Updates" button triggering real-time update check against backend.

---

## 2. User Profile & Local Storage

- **User Profile Management**:
  - Configurable Display Name and Bio.
  - Persisted locally in Preferences DataStore and synchronized with Supabase user profile.
  - Room database holds liked songs, playlists, playback history, and followed artists.

---

## 3. In-App OTA Update Engine

MuE-Air features an autonomous, non-Google Play Store update mechanism:

- **Update Check Workflow**:
  1. Calls `GET /api/updates/check?version={currentVersion}` on the MuE-Air backend.
  2. If a higher version code is available, displays a liquid-glass Update Dialog showing the version name, release notes, and file size.
- **APK Download & Installation**:
  1. `ApkDownloader` streams the APK file into app-specific cache using Android's `DownloadManager` or internal HTTP stream.
  2. Creates a content URI via Android `FileProvider` (`com.mueair.app.fileprovider`).
  3. Launches an `ACTION_VIEW` intent with `FLAG_GRANT_READ_URI_PERMISSION` and MIME type `application/vnd.android.package-archive`.
  4. Triggers Android's package installer directly without leaving the app.

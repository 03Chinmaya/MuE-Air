# Build, Testing & Verification Guide

Guidelines for building, optimizing, and verifying MuE-Air across Android versions.

---

## 1. Build Commands

- **Unit Tests**:
  ```powershell
  ./gradlew testDebugUnitTest
  ```
- **Assemble Debug APK**:
  ```powershell
  ./gradlew :app:assembleDebug
  ```
  Output: `app/build/outputs/apk/debug/app-debug.apk`
- **Assemble Unsigned Release APK**:
  ```powershell
  ./gradlew :app:assembleRelease
  ```
  Output: `app/build/outputs/apk/release/app-release-unsigned.apk`

---

## 2. APK Size Budget (< 10 MB)

MuE-Air maintains a strict release APK size under 10.00 MB:
- **Current Size**: **5.19 MB** (5,440,090 bytes).
- **Optimization Techniques**:
  - Full R8 tree shaking and ProGuard code shrinking (`isMinifyEnabled = true`).
  - Resource shrinking (`isShrinkResources = true`).
  - WebP and vector drawable compression for all brand assets.
  - Minimal dependency footprint with Zero redundant third-party libraries.

---

## 3. Dual-Emulator Automated Verification

Testing is performed across Android 8.0 through Android 17:

- **Target Emulators**:
  - `emulator-5554`: Android 8.0.0 (API 26) - Baseline minimum supported version.
  - `emulator-5556`: Android 17 (API 37) - Next-generation Android version.
- **Verification Script**:
  ```powershell
  python tools/verify_all_features.py
  ```
- **Automated Checks**:
  1. Clean cold start with zero crashes in logcat.
  2. Home feed renders Quick Picks and Indian sections.
  3. Search navigation, search input, and filter chips (All, Songs, Videos, Albums, Artists, Playlists).
  4. Full player playback, repeat modes (OFF, ALL, ONE), and audio output switcher.
  5. Notification channel `mue_playback_channel` created with `actions=3` and `vis=PUBLIC`.
  6. Bluetooth AVRCP and headset hook keyevent controls.

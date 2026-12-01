# Audio Engine, Media Routing & Earphone Controls

MuE-Air features an advanced, low-latency audio playback pipeline built on top of AndroidX Media3 and ExoPlayer.

---

## 1. Playback Engine Architecture

- **Low-Latency Load Control**:
  - Buffer durations configured for instant playback start:
    - Min buffer: 2500 ms
    - Max buffer: 15000 ms
    - Initial playback buffer: 500 ms
    - Rebuffer playback buffer: 1000 ms
- **MediaSession & Service**:
  - `MuEPlaybackService` inherits from `MediaSessionService`.
  - Service is foregrounded with `foregroundServiceType="mediaPlayback"`.
  - ExoPlayer is wrapped by `MuEForwardingPlayer` to ensure player commands (`COMMAND_SEEK_TO_NEXT`, `COMMAND_SEEK_TO_PREVIOUS`, `COMMAND_PLAY_PAUSE`) always report supported, preventing next/previous buttons from disappearing or graying out in system notifications and lock screens.

---

## 2. Notification Center & Lock Screen Controls

- **Dedicated Notification Channel**:
  - Channel ID: `mue_playback_channel`
  - Name: `MuE-Air Playback`
  - Importance: `NotificationManager.IMPORTANCE_LOW`
  - Lockscreen Visibility: `Notification.VISIBILITY_PUBLIC` (ensures playback controls and artwork are fully visible on the lock screen even if sensitive notifications are hidden).
- **Transport Controls**:
  - Standard MediaStyle notification with 3 compact transport actions: Previous, Play/Pause, Next.
  - Interactive scrub bar and track metadata (Title, Artist, Album, Artwork URI) updated via MediaMetadata.
  - Session activity pending intent reopens `MainActivity` seamlessly on tap.

---

## 3. Bluetooth (v4.0+) & Wired Earphone Integration

- **Multi-Click Headset Hook Support**:
  - Standard `KEYCODE_HEADSETHOOK` and `KEYCODE_MEDIA_PLAY_PAUSE` events dispatched by wired 3.5mm headsets, USB-C headphones, and Bluetooth 4.0+ earphones are debounced over a 350ms window:
    - **Single Click**: Toggles Play / Pause.
    - **Double Click**: Skips to Next Track.
    - **Triple Click**: Skips to Previous Track.
  - Dedicated hardware buttons (`KEYCODE_MEDIA_NEXT`, `KEYCODE_MEDIA_PREVIOUS`, `KEYCODE_MEDIA_STOP`, `KEYCODE_MEDIA_PLAY`, `KEYCODE_MEDIA_PAUSE`) are executed immediately.
- **AVRCP & BLE Audio Support**:
  - Supports Bluetooth AVRCP 1.4, 1.5, 1.6 metadata publication and controller commands.
  - Bluetooth toggling in Settings allows selectively rejecting unauthorized Bluetooth controller attempts if AVRCP is disabled.
- **Audio Becoming Noisy**:
  - ExoPlayer is configured with `.setHandleAudioBecomingNoisy(true)`. Unplugging 3.5mm headphones, detaching USB-C DAC, or turning off Bluetooth earphones automatically pauses playback to prevent loud accidental speaker output.

---

## 4. Dynamic Audio Output Switcher

- **Device Enumeration**:
  - Scans `AudioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)`.
  - Identifies built-in speaker, Bluetooth headsets (A2DP, BLE Headset, BLE Speaker, SCO), wired headphones (3.5mm, headset), and USB audio devices.
  - Employs `AudioDeviceCallback` to dynamically refresh available devices on hardware connection or disconnection without UI freezes.
- **Explicit Device Binding**:
  - Tapping "This phone" explicitly forces ExoPlayer's `AudioTrack.setPreferredDevice()` to `AudioDeviceInfo.TYPE_BUILTIN_SPEAKER`, routing audio through the phone speaker even when a Bluetooth headset remains paired.
  - Tapping an external or Bluetooth device binds playback specifically to that device.

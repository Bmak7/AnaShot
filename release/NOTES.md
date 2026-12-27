# AnaShot 0.6.10 Pilot

One APK for Android phones, Android TV and Google TV, Android 7.0 or newer. Install **AnaShot-0.6.10-pilot.apk** over earlier pilots (or update in-app from earlier pilots). This prerelease uses the development signing certificate.

- **4K Live Streaming Fix**:
  - Locked live playback speed to exact `1.00x` to prevent 4K50 speed-chasing frame drops on Android phones and Android TV.
  - Raised adaptive live buffer to `64 MB` (`28 MB` on low-RAM devices) with trimming allocator and async MediaCodec queueing.
  - Added transfer-aware initial stall watchdog (`8s` fail-fast on 0 bytes, `18s` when bytes are actively flowing for large 15+ MB 4K segments) + 2 transient chunk retries.
- **Channels & Search**:
  - Added `TOD 1-6` sports channels ranked right after `beIN SPORTS`.
  - Scoped channel search to the currently selected provider tab (YacineTV, OS TV, GENRAL TV) while searching across all channels on `beIN SPORTS` / `Algeria`.
- **Bundled Catalog 13**: Includes `YacineTV v10` (synced rotated catalog cert + `xxx004` fallback), `OS TV v3`, and `GENRAL TV v2`.

The application ID is `app.anashot.pilot`, version code 16. Compare the APK digest with `SHA256SUMS`. Its certificate SHA-256 fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`.

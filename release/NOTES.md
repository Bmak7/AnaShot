# AnaShot 0.4.0 Pilot

An Android 7.0+ test build for phones, Android TV and Google TV. Install `AnaShot-0.4.0-pilot.apk` directly. The same APK works on both form factors.

**This pilot opens a simulated football schedule.** The two silent camera feeds use original local footage. External YacineTV and OS TV playback is unverified. This build uses a development certificate and a signed loopback catalog. Automatic provider updates in this pilot require the local test server described in the source README.

## Player changes

- Centered play and pause, ten-second skips, a seek bar limited to the broadcast window and a return-to-live control.
- Phone gestures for brightness and volume, touch lock and picture-in-picture on supported devices.
- TV remote navigation and a visible focus indicator.
- Screen sizing, available video, audio and caption tracks, and a choice of providers.
- Bounded retries for expired links and temporary outages, recovery at the live edge and fallback to another source for the same match.

## Installation and verification

The application ID is `app.anashot.pilot`, version code 4. An existing 0.3.0 pilot signed by the same developer key can be upgraded in place. A self-built APK may have a different signing key.

Compare the file's SHA-256 digest with `SHA256SUMS`. The APK certificate SHA-256 fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`.

## Developer files

The source archive includes the Android host, provider modules, toolchain configuration, emulator tests and dependency notices. The API v1 JAR is a compile-only dependency for provider authors. Building a separate pilot creates a separate local trust key. Keep its private key on your development system.

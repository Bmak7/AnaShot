# AnaShot

Live football matches and TV channels for Android phones, Android TV and Google TV. Arabic and English with full RTL support are built in.

**[Download AnaShot 0.6.1 pilot](https://github.com/Bmak7/AnaShot/releases/download/v0.6.1-pilot/AnaShot-0.6.1-pilot.apk)** · [Checksums and source](https://github.com/Bmak7/AnaShot/releases/tag/v0.6.1-pilot) · [Extension repository](https://github.com/Bmak7/AnaShot-Providers)

Install the same APK on Android 7.0 or newer. This prerelease uses the development signing certificate from earlier pilots and supports an in-place upgrade. See [release notes](release/NOTES.md).

## What’s included

- **YacineTV & OS TV ready out of the box** — Both extensions ship in the bundled signed catalog (`catalog-3`) and automatically discover their active service endpoints, load live matches with scores, team badges, league logos, channels, and commentators, and aggregate matching fixtures across providers under one card.
- **Channels tab** — Browse and search live TV and sports channels across providers, deduplicated across qualities and backed by multi-source fallback in the player.
- **GENRAL TV extension** — Available through the latest signed provider catalog (`catalog-4`) without reinstalling AnaShot. Adds today's matches, live channels, category artwork and supported stream variants. Use **Settings → Check for updates**. See the [extension repository](https://github.com/Bmak7/AnaShot-Providers) for supported playback capabilities.
- **Automatic signed updates** — Additional providers and parser/endpoint fixes are delivered independently from [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers) without reinstalling the APK. You can also disable/enable providers or optionally set a custom HTTPS endpoint override in **Settings**.

## Automatic updates

The APK ships with [catalog 3](https://github.com/Bmak7/AnaShot-Providers/releases/tag/catalog-3) (`PROVIDER_API = 2`) and checks the latest signed GitHub release on startup, with a 15-minute interval after successful checks. WorkManager schedules connected background checks every six hours. Use **Settings → Check for updates** to refresh manually.

Each extension runs as trusted code in the app process. The host verifies the catalog signature and expiry, checks the version and SHA-256 of each JAR, loads it from read-only app storage and tests it before activation. A failed update leaves the previous working version available. Revocations take effect when received. Playback pins the selected provider while the catalog changes. New providers using supported [API capabilities](provider-api/src/main/kotlin/app/anashot/api) can ship without a new APK.

## Player

- On a phone, tap to reveal controls. Hold anywhere to boost playback speed (2×–3×), double-tap a side to skip 10 seconds or the center to pause and resume, and swipe vertically on the left for brightness or on the right for volume. Use the lock button to prevent accidental taps.
- On a TV, press OK to reveal controls and navigate with the D-pad. Left and Right skip with controls hidden. **Go live** returns to the live edge when the broadcast supports seeking.
- Select **Sources** to switch providers, channel qualities, or commentary. Open playback settings to choose screen sizing, available tracks, and picture-in-picture on supported phones. HLS and DASH playback includes bounded recovery and fallback among sources for the same fixture.

## Build the pilot

Use JDK 17, Android SDK platform 35 and build-tools 35.0.0. Set `ANDROID_HOME`.

```sh
./gradlew :app:assemblePilot :app:testPilotUnitTest
bash tools/check_api.sh
```

The APK is at `app/build/outputs/apk/pilot/app-pilot.apk`. Self-built APKs use your own development certificate. The catalog public key lives in `app/catalog.pub`. Extension source, tests, packaging and signing instructions live in [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers).

[Dependency notices](release/THIRD_PARTY_NOTICES.md) · [Original development plan](PLAN.md)

# AnaShot

Football scores and live sports channels for Android phones, Android TV and Google TV. English and Arabic are available in Settings.

**[Download AnaShot 0.5.0 pilot](https://github.com/Bmak7/AnaShot/releases/download/v0.5.0-pilot/AnaShot-0.5.0-pilot.apk)** · [Checksums and source](https://github.com/Bmak7/AnaShot/releases/tag/v0.5.0-pilot) · [Extension repository](https://github.com/Bmak7/AnaShot-Providers)

Install the same APK on Android 7.0 or newer. This prerelease uses the development signing certificate from the 0.4 pilot and supports an in-place upgrade. See [release notes](release/NOTES.md).

<p>
<img src="release/previews/phone.png" width="29%" alt="Today's matches">
<img src="release/previews/channels.png" width="29%" alt="Sports channels">
<img src="release/previews/extensions.png" width="29%" alt="Installed extensions">
</p>
<img src="release/previews/tv.png" width="90%" alt="AnaShot on Google TV">

## What you can watch

- **Matches** lists today’s football fixtures and live scores from ESPN Football. Scores-only listings open match details. When a video provider covers a live match, use **Watch live** or choose its source.
- **Channels** plays Oman Sports TV, KTV Sport Plus and Bahrain Sports 1 and 2 through Gulf Sports. Broadcasters can change their schedules, coverage and regional availability.
- **Settings → Extensions** lets you enable, disable and configure providers. YacineTV and OS TV support compatible JSON feeds for matches and channels. Each requires an authorized HTTPS base URL. Their third-party services have not been verified. See [feed requirements](https://github.com/Bmak7/AnaShot-Providers#feed-formats).

## Automatic updates

The APK ships with [catalog 1](https://github.com/Bmak7/AnaShot-Providers/releases/tag/catalog-1) and checks the latest signed GitHub release on startup, with a 15-minute interval after successful checks. WorkManager schedules connected background checks every six hours. Use **Settings → Check for updates** to refresh manually.

Each extension runs as trusted code in the app process. The host verifies the catalog signature and expiry, checks the version and SHA-256 of each JAR, loads it from read-only app storage and tests it before activation. A failed update leaves the previous working version available. Revocations take effect when received. Playback pins the selected provider while the catalog changes. New providers using supported [API capabilities](provider-api/src/main/kotlin/app/anashot/api) can ship without a new APK.

## Player

- On a phone, tap to reveal controls. Double tap a side to skip ten seconds or the center to pause and resume. Swipe vertically on the left for brightness and on the right for volume. Use the lock to prevent accidental taps.
- On a TV, press OK to reveal controls and navigate with the D-pad. Left and Right skip with controls hidden. **Go live** returns to the live edge when the broadcast supports seeking.
- Select **Sources** to change providers, quality or commentary. Open playback settings to choose screen sizing, available tracks and picture-in-picture on supported phones. HLS and DASH playback includes bounded recovery and fallback among sources for the same fixture.

## Build the pilot

Use JDK 17, Android SDK platform 35 and build-tools 35.0.0. Set `ANDROID_HOME`.

```sh
./gradlew :app:assemblePilot :app:testPilotUnitTest
bash tools/check_api.sh
```

The APK is at `app/build/outputs/apk/pilot/app-pilot.apk`. Self-built APKs use your own development certificate. The catalog public key lives in `app/catalog.pub`. Extension source, tests, packaging and signing instructions live in [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers).

## Development tests

Local tests use a separate lab package and a loopback catalog. Only the lab build allows the local test server. Use a dedicated, unlocked English-language emulator. The integration tests reset lab data.

```sh
git clone https://github.com/Bmak7/AnaShot-Providers.git ../AnaShot-Providers
python3 tools/pilot.py key
./gradlew :app:assembleLab :fixtures:classes
python3 tools/pilot.py package
python3 tools/pilot.py adapters
python3 tools/test_updates.py emulator-5554
python3 tools/test_providers.py emulator-5554
python3 tools/test_player.py emulator-5554
```

Set `ANASHOT_EXTENSIONS` to use a different extension checkout. The update tests cover signed refresh, replay, downgrade, quarantine and revocation. The provider tests use controlled responses and local media. They do not validate access to third-party accounts.

[Dependency notices](release/THIRD_PARTY_NOTICES.md) · [Original development plan](PLAN.md)

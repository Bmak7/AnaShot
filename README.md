# AnaShot

A live match player for Android phones, Android TV and Google TV. One match card can carry multiple broadcasts, with English and Arabic layouts and controls for touch or a TV remote.

**[Download the 0.4.0 pilot APK](https://github.com/Bmak7/AnaShot/releases/download/v0.4.0-pilot/AnaShot-0.4.0-pilot.apk)** · [Checksums and source](https://github.com/Bmak7/AnaShot/releases/tag/v0.4.0-pilot) · [Build instructions](#build-the-pilot)

**This prerelease uses simulated matches.** Install the APK on Android 7.0 or newer and choose **Watch live** to try the built-in demo. No account or server is needed for the demo. The YacineTV and OS TV modules have been tested with a local feed. External live playback remains unverified.

<p align="center">
  <img src="release/previews/phone.png" width="21%" alt="AnaShot phone schedule in English">
  <img src="release/previews/tv.png" width="60%" alt="AnaShot TV schedule and remote focus">
</p>

[Arabic schedule](release/previews/arabic.png) · [Player controls](release/previews/phone-controls.png) · [Product plan](PLAN.md) · [Design concept](DESIGN.png)

## Phase 5 · pilot release

[Release notes](release/NOTES.md) · [Dependency notices](release/THIRD_PARTY_NOTICES.md)

The downloadable APK uses a development signing certificate. Its provider updates use a local signed catalog served through ADB. The production provider catalog has not been published.

### Release checks

Keep the archived 0.3.0 and 0.4.0 pilot APKs in `build/` with their versioned names. Complete the pilot build and fixture packaging below. Use disposable, unlocked, English-language emulators. The upgrade test uninstalls only `app.anashot.pilot` on the selected emulator. It starts with a clean install, then installs 0.3.0 with two providers and upgrades to 0.4.0 with the catalog offline. It checks that an older catalog, a provider downgrade and a broken module cannot replace the installed providers.

```sh
mkdir -p build/reports/phase5
python3 tools/test_upgrade.py emulator-5554 > build/reports/phase5/phone-upgrade.txt
python3 tools/test_updates.py emulator-5554 > build/reports/phase5/phone-updates.txt
python3 tools/test_upgrade.py emulator-5556 > build/reports/phase5/tv-upgrade.txt
python3 tools/test_updates.py emulator-5556 > build/reports/phase5/tv-updates.txt
```

Run the [playback checks](#reproduce-playback-checks) with the same APK and save the recovery test output as `build/reports/phase4/phone-recovery.txt` and `build/reports/phase4/tv-recovery.txt`. Check the resolved dependency list before packaging.

```sh
./gradlew -I tools/dependencies.gradle :app:resolvedPilot | sed -n 's/^ARTIFACT //p' | LC_ALL=C sort -u | diff -u release/pilot-dependencies.txt -
python3 tools/rehearse_release.py
python3 tools/package_pilot.py
(cd build/releases/0.4.0-pilot && sha256sum -c SHA256SUMS)
```

The rehearsal builds the Android release variant, signs a temporary copy with a disposable key, checks its identity and catalog settings and discards the signed copy. The generated unsigned rehearsal APK embeds a temporary provider key. Rebuild it with the production catalog public key before actual distribution. The packaging tool targets the archived pilot certificate and test reports. A self-built pilot has its own signing and catalog keys.

## Phase 4 · live player

- **Phone** — Tap to show controls. Double tap the left or right side to jump ten seconds or the center to pause and resume. Drag the timeline to seek. Slide vertically on the left to adjust window brightness or on the right to adjust the player's volume. Tap the padlock to prevent accidental changes. Tap again to reveal the unlock button, or use Back to unlock.
- **TV** — Press OK to reveal controls. Use the D-pad to move among the centered playback controls, live button, playback settings and source picker. With controls hidden, Left and Right skip ten seconds. Media keys also work.
- **Live window** — Skips and scrubbing stay within the available window. The offset measures the distance to the player's target live position. Use **Go live** to resume there. Unseekable broadcasts hide the skip controls and timeline.
- **Playback settings** — Open the gear next to the resolution. Cycle Fit, Zoom and Stretch, or select a supported video, audio or caption track. Compatible phones offer picture-in-picture here. Track overrides apply to the current media. The selected screen mode persists.
- **Sources** — Switch providers here. When a provider returns distinct quality and commentary options, choosing one saves that preference. An automatic fallback preserves the last explicit provider choice.

The player accepts up to six playback attempts per failure sequence. A 401, 403 or 410 or an expired descriptor triggers one fresh lookup for that provider. A temporary error gets one reconnect after Media3's short retry. Falling outside a live window restarts at the default live position. A 15-second continuous buffering stall also triggers recovery. The player tries other viable streams and then another provider for the same fixture. Thirty seconds of uninterrupted playback resets the retry budget. When recovery runs out, Retry and Sources remain available. Leaving playback or selecting another source cancels pending recovery.

### Reproduce playback checks

Use the [pilot build](#build-the-pilot) and package the test fixtures with `python3 tools/pilot.py package`. On a disposable English-language emulator with the pilot installed, run these tests separately. Both reset pilot data. The recovery test temporarily advances the guest clock by six hours and five minutes to exercise the scheduled update job and restores the clock afterward. Keep personal accounts off the emulator. Dismiss the Android full-screen tip if present.

```sh
./gradlew :app:testPilotUnitTest :providers:test
python3 tools/test_recovery.py emulator-5554
python3 tools/test_player.py emulator-5554
```

The recovery harness uses an original local HLS sequence and signed Arena and Reserve providers. It injects expired links, server errors, an abrupt playlist jump and a permanent failure, checks the active and next provider versions and compares APK hashes. The test is independent of external services. Screenshots are saved under `build/reports/phase4`.

## Phase 3 · match providers

The schedule and player use installed providers. Each provider runs independently with an eight-second request limit. The first useful result appears immediately. While the schedule is visible it refreshes about once a minute. A failed provider is identified separately from an empty schedule. **Settings** lets viewers turn providers on and off. The choice survives app restarts and provider upgrades.

The host groups compatible fixtures by shared ID or unambiguous team, competition and local date matches within ten minutes. A live card opens the preferred provider. **Sources** changes the broadcast and saves the selection. Media3 accepts HLS and DASH. Stream headers apply only to the stream's original origin. The active player retains its provider version through catalog changes.

**What is verified** — YacineTV and OS TV are separate DEX adapters based on the event, channel and stream data structures in AnaStream. The default builds use local test responses and original HLS segments. Neither adapter has been verified against a running external service. A fresh pilot without a catalog shows the offline demo. Installing providers replaces the demo, even when a feed is empty or unavailable.

### Test both providers

Complete [Build the pilot](#build-the-pilot) first. The following commands build the adapters, run the unit tests and exercise the installed pilot on a dedicated English-language emulator. Replace the example serial with the device listed by `adb devices`. The emulator test resets pilot data and checks each source alone, the merged card, remote or touch selection, switching streams, Back and the APK digest. It captures screenshots in `build/reports/phase3`. On phones it also restarts the app to verify provider toggles and, if ffmpeg is installed, reopens the preferred provider with a static DASH sample.

```sh
./gradlew :providers:classes :providers:test :app:testPilotUnitTest
python3 tools/pilot.py adapters
adb -s emulator-5554 install -r app/build/outputs/apk/pilot/app-pilot.apk
python3 tools/test_providers.py emulator-5554
```

For an interactive run, build and package the adapters as above and use the following commands instead of the emulator test. The server runs on the development computer. Allow USB debugging on the connected test device, open AnaShot Pilot and choose **Settings → Check for updates**. On an existing install, use a revision higher than the last accepted catalog. Start with a clean pilot if Phase 1 fixture providers remain installed.

```sh
adb -s emulator-5554 reverse tcp:18731 tcp:18731
python3 tools/sample_feed.py 100
```

Stop the server with Ctrl+C. Remove the tunnel with `adb -s emulator-5554 reverse --remove tcp:18731`. The two test providers need the server running. To restore the offline demo, uninstall the pilot and reinstall it.

### How the pilot differs from AnaStream

The Android app in AnaStream at `be36483` registers both sources internally with `SourcesModule.kt`. Its Android manifest exposes the launcher. It has no exported match or playback API that AnaShot can call. Playback success in that app and results with a static server address can therefore differ.

| Source | AnaStream Android client | AnaShot adapter |
| --- | --- | --- |
| YacineTV | Discovers an active base, supports domain overrides and handles service-specific responses | Uses one configured base for JSON events and links |
| OS TV | Discovers a host, retains a per-installation session and resolves channel links | Reads JSON responses and accepts direct media descriptors |

Live verification requires supported access to the service through an AnaShot client or a compatible feed. Keep installation credentials private to the app that obtained them. Do not ship the local test builds as official live source packages.

### Connecting an authorized API

[Adapter code](providers/src/main/kotlin/adapters) uses the ordinary JSON response formats from AnaStream. Override the Gradle properties `yacineBase` and `oscarBase` with suitable HTTPS base addresses when building the providers. Never put credentials in a URL, APK, provider package or catalog. An endpoint that requires an app-specific session or protected response format needs a supported client integration before it will work. These modules contain no copied app credentials, registration logic or session data.

- YacineTV reads `/events`, skips hidden entries and resolves `/event/{id}` using the returned data or links array.
- OS TV reads the today_matches section of `/v2/home.php`, looks up a unique channel in `/channels/`, skips restricted links in `/v3/channels/show.php` and uses the JSON result of `/v3/resolve.php`. The first 200 channels are considered.
- Both adapters accept direct HLS or DASH descriptors. Unknown timing without an explicit status is insufficient to label an event live. [The sample server](tools/sample_feed.py) documents the request and response shapes.

## Phase 2 · matches and demo playback

Install the pilot APK on a phone, Android TV or Google TV. It opens the match schedule without setup or an update server. **DEMO** marks simulated scores and times. These local samples appear only when there are no installed providers.

- Choose **All matches**, **Live now** or **Upcoming**. Open a scheduled match to see its kickoff in local time.
- Select **Watch live** or a live card to open the landscape player. Touch the screen or press the remote to reveal controls. Pause, return to live, or choose **Sources**. The preferred camera is saved locally.
- Choose **Settings** to switch between English and Arabic, try an empty schedule or offline state, or check provider versions. **Retry** resets a simulated error to the sample schedule.
- The two camera views use a silent, original 16-second tactical football loop. Media3 reads a moving six-segment HLS playlist from the device. No external media service is involved. Rebuild the optional video assets with `python3 tools/render_demo.py` using pycairo, Lato and ffmpeg with libx264. Only pilot and debug packages include these assets.

After installing the pilot on a dedicated, unlocked, English-language emulator, run `python3 tools/test_ui.py emulator-5554` with the correct serial. This clears the pilot app's data and saves screenshots under `build/reports/phase2`. Dismiss Android's first-run immersive-mode tip if shown.

## Phase 1 · provider engine

The pilot can also load separate test modules through a signed catalog served on a development computer. Check installed versions in Settings. The isolated diagnostics screen used by the updater tests can be opened with `adb shell am start -n app.anashot.pilot/app.anashot.MainActivity --ez diagnostics true`. The Phase 1 updater fixtures return placeholder playback addresses. Use the Phase 3 test for playback.

| Module | Purpose |
| --- | --- |
| [provider-api](provider-api/src/main/kotlin/app/anashot/api/MatchProvider.kt) | Version 1 JVM contract for listing matches and resolving a broadcast |
| [app](app/src/main/java/app/anashot) | Android host, catalog verification, private storage, DEX loading, recovery, foreground refresh and WorkManager |
| [providers](providers/src/main/kotlin/adapters) | YacineTV and OS TV adapters built outside the APK |
| [fixtures](fixtures/src/main/kotlin/fixtures/Samples.kt) | Independent test providers. The app has no dependency on these classes. |
| [tools](tools) | Packaging, signing, ABI check and emulator tests |

### Build the pilot

Use a full JDK 17 including jlink, Android SDK platform 35, build tools 34.0.0 and 35.0.0, platform tools, Python 3.9+ and OpenSSL. Export ANDROID_HOME and add its platform-tools directory to PATH.

```sh
python3 tools/pilot.py key
./gradlew :provider-api:jar :fixtures:classes :app:assemblePilot
./tools/check_api.sh
python3 tools/pilot.py package
```

The non-debuggable pilot is derived from the release build type and signed with the Android development certificate. Its ID is `app.anashot.pilot`. The APK is in `app/build/outputs/apk/pilot/app-pilot.apk`. The pilot trusts a development public key generated before compilation. Keep the matching private key in the ignored `.local` directory. Regenerating the key requires rebuilding the pilot.

### Reproduce the end-to-end checks

Boot a dedicated Android emulator, leave the launcher unlocked, then run the following with its serial. The test resets **only the pilot's app data** on that emulator. Run one emulator test at a time.

```sh
adb devices
python3 tools/test_updates.py emulator-5554
```

The harness installs the APK once, starts a temporary loopback server and tunnels the device's loopback port 18731 through ADB. It publishes new catalogs, triggers checks via D-pad, restarts the app, verifies provider versions and compares the installed APK hash before and after. It covers a bad signature, expiry, replay, corrupt payload digest, incompatible API, failed initialization, quarantine, downgrade, missing catalog and explicit revocation. A 404 during the unavailable-catalog test is intentional.

For an additional background test, run `python3 tools/test_background.py emulator-5554` on a disposable Google TV API 36 emulator with the pilot already installed. This resets pilot data, temporarily advances the emulator clock by six hours and five minutes, and triggers the registered Android job while the app is in the background. It removes the catalog before restarting the app, checks the restored versions and resets the guest clock. Use a dedicated emulator without personal accounts.

### Try an update manually

Use a fresh pilot install. In one terminal, start the local feed. Use the target serial from `adb devices`.

```sh
python3 tools/pilot.py publish 1 AlphaOne
adb -s emulator-5554 reverse tcp:18731 tcp:18731
python3 -m http.server 18731 --bind 127.0.0.1 --directory .local/feed
```

Open Settings in AnaShot Pilot. In a second terminal, run `python3 tools/pilot.py publish 2 AlphaTwo Bravo` and choose **Check for updates** in the app. Expect Alpha v2 and Bravo v1. Publish `3 Broken Bravo` with the same command to see the rejected upgrade. Keep revisions increasing, including after the automated test. When finished, stop the local server and remove the port mapping with `adb -s emulator-5554 reverse --remove tcp:18731`.

### Provider releases

The production endpoint is configured for the proposed Bmak7/AnaShot-Providers repository. No live catalog is bundled. The release variant requires an independently managed Base64 DER RSA public key via the Gradle property `catalogPublicKey`. The production APK and live provider catalog will need separate signing keys.

1. Compile a provider against `provider-api.jar` as a compile-only dependency. Include a public zero-argument entry class implementing MatchProvider. Package the provider as a D8 jar containing classes.dex. Keep the shared API and Kotlin runtime out of the package. Run the ABI check before changing the host.
2. Prepare a UTF-8 catalog containing schema 1, a positive increasing revision, expiry in Unix milliseconds and a providers array. Use [the pilot generator](tools/pilot.py) as a field reference. Every entry has a stable ID, display name, increasing integer version, API, minimum SDK, class name, versioned HTTPS GitHub release URL, lowercase SHA-256 digest and explicit revocation flag.
3. Review the code and assets. Sign an approved catalog with `python3 tools/sign_catalog.py manifest.json assets/ /secure/path/to/key.pem providers.json`. The tool checks local assets and signs the exact manifest bytes. Use a separate protected signing key for real releases.
4. Publish versioned packages before exposing the signed providers.json as the latest catalog. A catalog revision is immutable. The app accepts the same revision with identical content so a failed transfer can be retried. To remove an installed provider, publish an explicit revocation. Omitting an entry preserves it. Reintroduction requires a higher version.

The app restores previously verified providers from private storage, refreshes on first use or foreground after 15 minutes, and schedules a network-constrained check every six hours. Manual refresh bypasses the foreground delay. Compatible packages activate only after verification and a bounded self-test. Failed initialization is quarantined by digest. An interrupted load is detected at the next startup, which attempts the backup. An expired catalog cannot authorize a new install.

**Trust model** — Provider code executes with the app's permissions. The class loader provides version separation and cannot isolate untrusted code. Only distribute reviewed modules through the trusted signing process. Keep credentials and playback URLs out of release metadata.

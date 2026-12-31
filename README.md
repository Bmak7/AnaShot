# AnaShot

Live football matches and TV channels for Android phones, Android TV and Google TV. Arabic and English with full RTL support are built in.

**[Download AnaShot.apk](https://github.com/Bmak7/AnaShot-Releases/releases/latest/download/AnaShot.apk)** · [Latest release](https://github.com/Bmak7/AnaShot-Releases/releases/latest) · [Release notes](release/NOTES.md) · [Provider extensions](https://github.com/Bmak7/AnaShot-Providers)

**Android TV and Google TV** — Open Downloader, enter [**1436660**](https://aftv.news/1436660) and select **Go**. The same code downloads the latest Android release.

Install the pilot APK on Android 7.0 or newer. It uses the same development signing certificate as earlier pilots and supports an in-place upgrade.

## What’s included

- **Sofascore Football Explore (`Explore` / `استكشف`)** — Search and browse **Clubs**, **Players**, and **Championships** in English or Arabic across Phone, Tablet, Android TV, and Desktop. Inspect player bios, market values, 6-axis attribute radars, career stats, and transfers; club stadiums, managers, squads, fixtures, and standings; and tournament tables, top scorers/assists/ratings, season history, and past champions—all cross-linked directly from Match Center.
- **Sofascore Match Center & Schedule** — Live scores, halftime and penalty indicators, timeline incidents, 2D tactical pitch lineups with player ratings, period statistics, league standings, Yesterday/Today/Tomorrow date windows, broadcast channel lookup, and an in-player Match Center overlay (with ESPN fallback). Select **Settings → Match schedule → Sofascore** or enrich any provider's fixtures automatically.
- **Full-Match Replays (`Replays` / `الأرشيف`)** — Browse and search 360+ historical and current tournaments from FootArchives across Phone, Tablet, Android TV, and Desktop. Resolves direct HD MP4 and Dailymotion HLS (`.m3u8`) streams into the native player with quality switching and full VOD scrubbing, alongside an ad-guarded in-app embedded player as backup.
- **Drama Live v3 (bundled signed catalog 17)** — Ready out of the box with native FG catalog (`232425`) and HLS playback, or enter a custom FG code / HTTPS M3U link in **Settings → Providers → Drama Live**.
- **KoraPlus** — Select **Settings → Match schedule → KoraPlus** or **All** for fixtures, badges and live scores. Open a live match and choose **Watch on KoraPlus** when listed. This opens the [official web player](https://www.kora.plus/tv) in a browser. KoraPlus has no standalone channel list in AnaShot.
- **YacineTV & OS TV ready out of the box** — Both extensions ship in the bundled signed catalog and automatically discover their active service endpoints, load live matches with scores, team badges, league logos, channels, and commentators, and aggregate matching fixtures across providers under one card.
- **Channels tab** — Browse and search live TV and sports channels across providers, deduplicated across qualities and backed by multi-source fallback in the player.
- **GENRAL TV extension** — Included in the bundled catalog. Adds today's matches, live channels, category artwork and supported stream variants. Use **Settings → Check for updates**. See the [extension repository](https://github.com/Bmak7/AnaShot-Providers) for supported playback capabilities.
- **Automatic signed updates** — Additional providers and parser/endpoint fixes are delivered independently from [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers) without reinstalling the APK. You can also disable/enable providers or optionally set a custom HTTPS endpoint override in **Settings**.

## Automatic updates

**App updates** come from [AnaShot-Releases](https://github.com/Bmak7/AnaShot-Releases). AnaShot checks on startup and when returning after six hours. Review the new version, size and changes in the update dialog, then choose **Update** or **Later**. You can also use **Settings → App updates**. AnaShot verifies the signed manifest, file size, SHA-256, package ID, version and signing certificate. Android handles approval and installation. An unavailable update service does not block viewing.

**Provider updates** use the independent [signed catalog](https://github.com/Bmak7/AnaShot-Providers/releases/latest). Android 0.8.1 bundles catalog 17 (`PROVIDER_API = 2`). WorkManager checks for provider updates every six hours while connected.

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

### Desktop providers

To build local JVM extensions, run the following commands from the sibling `AnaShot-Providers` checkout with `ANDROID_HOME` set. Adjust the output path if your app checkout has a different name.

```sh
./gradlew :providers:test
python3 tools/package.py --jvm-local ../anashot/desktop/resources/providers
```

[Dependency notices](release/THIRD_PARTY_NOTICES.md) · [Original development plan](PLAN.md)

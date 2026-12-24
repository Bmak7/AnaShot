# AnaShot 0.6.3 Pilot

One APK for Android phones, Android TV and Google TV, Android 7.0 or newer. Install **AnaShot-0.6.3-pilot.apk** over earlier pilots. This prerelease uses the development signing certificate.

- **1-Tap In-App App Updater** — AnaShot now checks for new app releases automatically (using an RSA-signed update manifest with zero GitHub API rate limits), shows a slim update banner and Settings card with download size & live progress, triple-verifies every APK (RSA signature + SHA-256 + matching Android signing certificate), and installs in-place via Android's `PackageInstaller` session API on both phones and Android TV.
- **Silent Provider OTA (`catalog-8`)** — Ships with signed `catalog-8` (`YacineTV` v7 self-healing, `OS TV` v3, `GENRAL TV` v1) bundled out of the box, with automatic background provider updates from [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers).
- **Redesigned Channels, Matches & Layout A Player** — `beIN SPORTS · YacineTV · OS TV · GENRAL TV · All` filter bar, auto-contrast channel logos, `beIN 4K` matching fix, unified league groups, floating dock, Continue Watching bar, and clean popover quality/provider switching.

The application ID is `app.anashot.pilot`, version code 9. Compare the APK digest with `SHA256SUMS`. Its certificate SHA-256 fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`.

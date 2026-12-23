# AnaShot 0.6.2 Pilot

One APK for Android phones, Android TV and Google TV, Android 7.0 or newer. Install **AnaShot-0.6.2-pilot.apk** over earlier pilots. This prerelease uses the development signing certificate.

- **Self-healing YacineTV (`catalog-8`, `yacine` v7)** — Detects poisoned anti-clone catalog hosts and empty `/events` responses automatically, then falls back to the live rotating Firebase playback host over HTTPS so channels and matches keep working without manual app updates.
- **All 3 providers bundled out of the box** — Ships with signed `catalog-8` (`YacineTV` v7, `OS TV` v3, `GENRAL TV` v1) ready on first launch, with automatic background extension updates from [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers).
- **Redesigned Channels & Matches UI** — `beIN SPORTS · YacineTV · OS TV · GENRAL TV · All` filter bar, two-line *On Air Right Now* rail, cleaner channel cards with larger auto-contrast logos (fixing white-on-transparent and dark logos), `beIN 4K` matching fix, unified league groups, floating dock, and Continue Watching bar.
- **Layout A Popover Player** — Clean minimal HUD with smart quality (`1080p ▴`) and provider (`YacineTV ▴`) popovers, provider-first failover, and 1-tap `Switch to <Next Provider>` failure recovery.

The application ID is `app.anashot.pilot`, version code 8. Compare the APK digest with `SHA256SUMS`. Its certificate SHA-256 fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`.

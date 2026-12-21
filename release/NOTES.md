# AnaShot 0.6.1 Pilot

One APK for Android phones, Android TV and Google TV, Android 7.0 or newer. Install **AnaShot-0.6.1-pilot.apk** over earlier pilots. This prerelease uses the development signing certificate.

- **YacineTV & OS TV fixes (`catalog-3`)** — Removed dead TV-only/broken candidates that slowed or derailed YacineTV resolution, added same-host HTTPS/HTTP fallback before dead mirrors, sped up parallel channel fetching with caching, allowed all stream formats and relative TTL fields, preserved `Referer` / `Origin` / UTF-8 headers across redirects and multi-host HLS CDNs, added playback `CookieJar` and CDN TLS tolerance, and avoided retrying identical broken stream variants.
- **YacineTV & OS TV included and ready** — Both extensions ship in the bundled catalog (`catalog-3`, Provider API v2) with automatic endpoint discovery, Firebase Remote Config / IronGuard / V3 ECDSA + AES-256-GCM sessions, live matches, and sports/TV channels out of the box.
- **Redesigned Phone & TV UI** — Real team crests and league logos, pulsing live badges, broadcast channel and commentator footers, instant search across teams/leagues/channels, provider filter chips, and an adaptive channel grid with multi-source aggregation.
- **Upgraded Media3 Player** — Long-press 2×–3× speed boost, double-tap seek ripples, vertical brightness and volume swipe HUDs, horizontal seek scrubbing, screen lock, aspect ratio toggle, PiP, audio/video/caption track selection, and automatic stream recovery + source failover.
- **Automatic provider updates** — [AnaShot-Providers](https://github.com/Bmak7/AnaShot-Providers) supplies signed extension updates automatically without reinstalling the APK.

The application ID is `app.anashot.pilot`, version code 7. Compare the APK digest with `SHA256SUMS`. Its certificate SHA-256 fingerprint is `e049f05a3e8edb0769fa4b4ff4043b0b64197dd850f75d9e81259cbad3fcbbba`.

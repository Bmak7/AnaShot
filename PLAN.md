# AnaShot

**One match, one card, every available source.** Open AnaShot, choose a live match and start watching. The same Android APK serves phones, Android TV and Google TV. GitHub Releases distributes the APK and independent provider updates.

[View the proposed phone and TV design](DESIGN.png)

## Scope update for 0.5

The [viewer pilot](README.md) adds a **Channels** tab for sports broadcasts and lists scores-only fixtures when no video is available. The [extension repository](https://github.com/Bmak7/AnaShot-Providers) ships independent versions. Its YacineTV and OS TV modules require compatible feeds. The sections below describe the original milestones.

## Original release goals

- Open on **All matches** with live games first. Show today's upcoming kickoffs below, in device-local time. Hide finished games. If nothing is live, lead with the next match. Keep films, series, replays and downloads out of the app.
- Group broadcasts under the same match. Show the teams, badges, competition, live status, kickoff, score, minute and commentary language only when reported reliably. Keep score changes out of match IDs.
- Tap a card or press OK to play the preferred working source. Let viewers switch provider, commentary or quality inside the player. Remember explicit preferences. Return to the same match and scroll position on Back.
- Ship a default provider catalog. New supported providers appear automatically. Users can disable or reorder providers and check update status in Settings. A disabled provider stays disabled through an update.

## Design direction

Use a dark navy canvas, warm white type, bright lime for actions and focus, and coral with a text label for live status. A custom play mark and curved pitch lines give AnaShot its identity. Reserve the largest type for the score and team names. Keep the screen still during updates and avoid autoplay previews.

| Surface | Phone | TV |
| --- | --- | --- |
| Matches | One featured game, compact rows and a top filter bar | Large featured matchup, horizontal rows, persistent high-contrast focus ring |
| Watching | Landscape player with a bottom sheet for sources | Full-screen player with a side panel navigable by D-pad, OK and Back |
| Recovery | Inline retry or choose another source | Focus the next available action and preserve the match selection |
| Accessibility | 48 dp touch targets, scalable labels and TalkBack descriptions | Readable from the couch, safe margins and no touch-only operations |

Proposed launch languages are Arabic and English. Mirror navigation in RTL, preserve team-to-score alignment and test long names, missing artwork, ambiguous kickoff times and both numeral systems. Use team initials when artwork is absent. The concept uses illustrative data.

## Lessons from the two codebases

Reviewed AnaStream at `be36483` and [CloudStream at cd0c5f2](https://github.com/recloudstream/cloudstream/tree/cd0c5f2810f9b51fab5885abb2705066937a672c).

- AnaStream's Android `SourcesModule.kt` and `MediaSourceRegistry.kt` register compiled sources. `SourceDomainStore.kt` can change endpoints, but a new parser still requires new code. Move the complete source implementation into the independently released provider.
- AnaStream's desktop `LiveTvIntelligence.kt` and `LiveSourceCatalogRepository.kt` already group matches, fill missing metadata and retain alternate broadcasts. Use that pattern with structured event fields and stronger identity checks. Remove hard-coded provider IDs and URL prefixes from the host.
- CloudStream's `BasePlugin.kt`, `PluginManager.kt` and library ABI checks are the model for loading independent modules and keeping their contract compatible. AnaShot will have a smaller, match-only API. Existing CloudStream extensions will not run unchanged.

## Provider design

Use Kotlin, Jetpack Compose and Media3. Target Android 7.0+ initially, subject to the device tests. Keep two layouts over shared match state and player logic.

| Component | Owns |
| --- | --- |
| App | Navigation, phone and TV layouts, local settings, match aggregation and Media3 playback |
| Provider API v1 | Versioned Kotlin/JVM interfaces, plain data models and compatibility tests |
| Provider runtime | Catalog refresh, package verification, registration, timeouts, rollback and health |
| Each provider | Its own endpoints, authorized sessions, event parsing, channel mapping and fresh playback options |

Each provider implements `listMatches(windowUtc)` and `resolve(eventRef)`. The first returns provider-local IDs, teams, competition, timing, status and optional metadata. The second returns playable options with stream type, quality, commentary, scoped headers and expiry if known. No provider-specific branches in the app. No secrets, session values or temporary stream URLs in the catalog or logs.

| First adapters | Approach |
| --- | --- |
| YacineTV / YTV | Adapt AnaStream's event-only route and resolve by event ID. Skip unrelated channel categories. |
| OS TV / OscarTV | Read today's matches, preserve structured scores, map each named broadcast to a channel internally, then resolve it. Skip ambiguous mappings. OS TV is distinct from Ostora TV. |
| Yono TV and Pulsar TV | Candidates for later releases after validating match availability and authorized playback. |

Use the Android and pure JVM implementations and tests as references. Verify each feed and its access requirements before enabling it. Preserve the applicable license, notices and corresponding source for any reused AnaStream code.

### Match and player behavior

1. Request enabled providers concurrently with independent timeouts. Render the first useful results immediately. Refresh while the feed is visible, initially every 60 seconds, subject to provider limits. Distinguish a successful empty schedule from a failed request. Label stale schedules and expire stale live indicators.
2. Prefer shared fixture IDs where available. Otherwise compare normalized team aliases, competition, date and nearby kickoff times. Treat scores as mutable. Keep uncertain matches separate. Preserve each provider's event reference. Never infer a live score or minute from a scheduled start.
3. Resolve streams on demand. Prefer the viewer's chosen source and language. When a stream expires, resolve it once again. If that fails, try a different eligible stream for the same match with bounded retries. Show the source change and offer manual selection. Never mix session headers across providers.
4. Support HLS and DASH with adaptive quality, reconnect and [return to live](https://developer.android.com/media/media3/exoplayer/live-streaming). Refreshes must never interrupt a healthy stream.

## GitHub delivery and automatic updates

Proposed repositories under Bmak7 are `AnaShot` for the APK and SDK, and `AnaShot-Providers` for provider builds, the catalog and release assets. Devices need publicly readable release assets without GitHub credentials. GitHub hosts distribution files only. Match requests and playback go directly to the relevant services.

1. Publish the signed APK independently. Embed the official catalog address and a provider verification public key. Use separate protected signing keys for the APK and catalog.
2. On a provider change, GitHub Actions runs parser fixtures, API compatibility tests, a release-mode loading test and stream descriptor checks. Build only changed providers as versioned Android DEX packages. Publish packages first, then a complete signed catalog as the [latest release asset](https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases).
3. The catalog lists revision, expiry, provider ID, version, compatible API and Android versions, entry point, versioned package URL, SHA-256 and enabled or revoked status. Never embed a GitHub token in the APK.
4. On first launch, fetch the catalog automatically. On later launches, use the verified local cache immediately and refresh in the background. Check again periodically with WorkManager, on foreground if stale and on manual refresh. Keep match refresh independent of provider releases.
5. Verify the catalog signature and freshness, reject replayed revisions and incompatible packages, then verify each downloaded file before loading. Stage in private storage using [Android's read-only loading requirements](https://developer.android.com/about/versions/14/behavior-changes-14#safer-dynamic-code-loading). Activate atomically after a smoke test. Keep active playback on its current version until it ends.
6. Keep the previous working version unless revoked. Quarantine a failed upgrade and recover from repeated startup crashes using safe mode. If GitHub is unreachable, retain working providers. Show Retry on a fresh install with no catalog.

**Trust boundary.** Downloaded Kotlin providers execute with app privileges. A class loader does not sandbox them. Accept only reviewed code signed by AnaShot's trusted publisher. Do not load arbitrary repository URLs. Follow [Android's dynamic code loading guidance](https://developer.android.com/privacy-and-security/risks/dynamic-code-loading).

**Update boundary.** New compatible providers, domain changes, parsing fixes and stream resolution changes ship independently. Changes to the UI, playback engine, Android permissions or unsupported provider capabilities can require a new APK.

## Build order and release checks

| Phase | Deliverable and pass condition |
| --- | --- |
| 1. Prove the updater | Install one release-mode test APK. Publish a test provider, upgrade it, add a second and reject a damaged update on phone and TV. The installed APK stays identical. |
| 2. Build the match experience | Use simulated matches and a permitted live test stream. Verify touch and remote navigation, RTL, idle, loading, empty, offline and error states. |
| 3. Connect real providers | Validate YacineTV and OS TV separately, then together. Verify one match with two options, changed scores, missing times, same-team rematches and a timed-out source. |
| 4. Harden playback | Exercise expired links, reconnect, switching sources, live-edge recovery and a provider update during playback on a low-memory TV and a phone. |
| 5. Release | Test a clean install and upgrade, verify APK signing and catalog rollback, and publish versioned artifacts, release notes, checksums and applicable source and notices. |

**Release criterion** — A viewer with the original APK receives a newly added provider and a fix for an existing one without manually installing anything. A failed update leaves other providers and current playback working.

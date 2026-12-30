# Android pilot releases

The Google TV, Android TV and phone builds share the package `app.anashot.pilot`. Keep its original certificate for in-place upgrades. Android and desktop have separate update channels.

1. Increase the Android version code and name in `app/build.gradle.kts` and `tools/package_pilot.py`. Update both languages in the packaging script and write the release notes in `release/NOTES.md`.
2. Build with a full JDK 17 and Android SDK 35, then sign the update metadata locally.

   ```sh
   ./gradlew :app:assemblePilot :app:testPilotUnitTest
   python3 tools/package_pilot.py --sign-key "$CATALOG_SIGNING_KEY"
   ```

3. In `build/releases/<version>-pilot`, verify `sha256sum -c SHA256SUMS`. Check that the APK upgrades an earlier pilot. Keep keys outside the repositories.
4. Include both the versioned APK and its identical copy named `AnaShot.apk`. Downloader code [1436660](https://aftv.news/1436660) points to [the permanent Downloader link](https://github.com/Bmak7/AnaShot-Releases/releases/latest/download/AnaShot.apk). Publish the contents of that directory to `Bmak7/AnaShot-Releases` under `v<version>-pilot` as a regular release marked **Latest**. This repository is reserved for Android pilots. The app reads `releases/latest/download/app-update.json`. Check that **Verify Downloader APK** passes in the release repository. It adds a missing alias and fails if the two files differ. Copy the same signed manifest to `app-update.json` on its main branch for fallback.
5. For pilots before 0.7, first add the same versioned APK to the existing `pilot-channel` release in `Bmak7/AnaShot`. These clients restrict APK downloads to that repository. The packaging script writes a separate signed manifest to `release/pilot-update.json` for them. Commit it with the app source and upload a copy named `app-update.json` to `pilot-channel` after its APK is reachable.
6. Download through both public channels without credentials. Verify the signatures and compare both downloads to the packaged APK. The two manifests have different URLs and the same APK hash.

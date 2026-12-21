# AnaShot pilot third-party notices

The complete Gradle resolution list for the pilot runtime is in [pilot-dependencies.txt](pilot-dependencies.txt). It also includes dependency metadata and compatibility artifacts.

## Software

| Component | Project | License |
| --- | --- | --- |
| AndroidX, Jetpack Compose, Media3 and WorkManager | [Android Open Source Project](https://android.googlesource.com/platform/frameworks/support/) and [AndroidX Media](https://github.com/androidx/media) | [Apache License 2.0](licenses/Apache-2.0) |
| Kotlin standard library, annotations and coroutines | [JetBrains](https://github.com/JetBrains/kotlin) and [Kotlin contributors](https://github.com/Kotlin/kotlinx.coroutines) | [Apache License 2.0](licenses/Apache-2.0) |
| OkHttp and Okio | [Square](https://github.com/square/okhttp) and [Okio contributors](https://github.com/square/okio) | [Apache License 2.0](licenses/Apache-2.0) |
| Coil | [Coil Contributors](https://github.com/coil-kt/coil) | [Apache License 2.0](licenses/Apache-2.0) |
| Guava and failureaccess | [Google](https://github.com/google/guava) | [Apache License 2.0](licenses/Apache-2.0) |
| Gradle wrapper in the source archive | [Gradle](https://github.com/gradle/gradle) | [Apache License 2.0](licenses/Apache-2.0) |

OkHttp includes data compiled from the [Public Suffix List](https://publicsuffix.org/list/public_suffix_list.dat), distributed under the [Mozilla Public License 2.0](licenses/MPL-2.0). The original notice is included at `okhttp3/internal/publicsuffix/NOTICE` in the APK.

## Design and test fixtures

[CloudStream](https://github.com/recloudstream/cloudstream/tree/cd0c5f2810f9b51fab5885abb2705066937a672c) and AnaStream revision `be36483` informed the provider design and player controls. Their source clients and application binaries are not bundled in this pilot. The sample broadcasts are generated locally by `tools/render_demo.py`, which uses Lato to render shirt numbers. No font file or third-party match footage is included.

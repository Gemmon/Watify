# android

The Watify Android client: Kotlin, Jetpack Compose with Material 3, one activity (D-004, D-025). Package and application id `app.watify`, minSdk 26, compile and target SDK 37. Later issues add Hilt, Navigation Compose, Media3 playback, WorkManager uploads and the API client generated from `backend/openapi.json` (never hand-edit it).

Versions live in the version catalog [`gradle/libs.versions.toml`](gradle/libs.versions.toml). The build uses Android Gradle Plugin 9 with its built-in Kotlin support, so there is no separate `kotlin-android` plugin.

## Native commands

JDK 21 and the Android SDK (Android Studio installs both; set `ANDROID_HOME` or open the folder in Android Studio once to create `local.properties`).

```sh
./gradlew assembleDebug   # debug APK
./gradlew test            # unit tests
./gradlew lint            # Android lint
```

On Windows use `gradlew.bat`. The project-wide commands run through Docker; see the root [README](../README.md).

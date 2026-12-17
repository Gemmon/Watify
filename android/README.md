# android

The Watify Android client: Kotlin, Jetpack Compose with Material 3, one activity, Media3 playback and WorkManager uploads. Package and application id `app.watify`, minSdk 26, target SDK 37. It started from WatSound's app (D-068, [ADR 0068](../docs/adr/0068-android-from-watsound.md)).

- What the app does against the API: [the behaviour contract](../docs/mobile/android-contract.md). Code and tests are written from it, so change it first.
- Design, store rules and release flow: [docs/mobile/android.md](../docs/mobile/android.md).

## Layout

| Where | What |
|---|---|
| `api/` | The client generated from `../backend/openapi.json`; never edit it by hand |
| `app/…/core` | Session and tokens, network, errors, settings |
| `app/…/data` | One repository per area, over the generated client |
| `app/…/player` | The playback service, its engine and the queue |
| `app/…/ui` | Screens and view models |
| `AppContainer.kt` | Makes and connects all of them |

Versions live in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

## Commands

JDK 21 or newer and the Android SDK (Android Studio installs both; set `ANDROID_HOME`, or open this folder in Android Studio once to create `local.properties`).

```sh
./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug   # what CI runs
./gradlew :api:generateApiClient                                     # after a change of openapi.json, as a call of its own
```

## Interface strings

Add new text to `app/src/main/res/values/strings.xml` and the four translated catalogs. Use plurals for counts that change the surrounding words. Polish uses `one`, `few`, `many` and `other`. Run `sh scripts/check-literals.sh` from this directory, then run Android lint.

## Running it against the local stack

A debug build talks to `http://localhost:8000/`. `adb reverse` forwards that, and the port of the storage, from a phone or an emulator to the computer:

```sh
docker compose up --wait                # in the root of the repository
adb reverse tcp:8000 tcp:8000 && adb reverse tcp:8333 tcp:8333
./gradlew :app:installDebug
```

Emails are lines in `docker compose logs api`; the links open the web app on port 5173. To point a debug build somewhere else, add `-Pwatify.apiUrl=https://watify.pages.dev/api/` (the URL ends with `/`).

## Tests against a real backend

The tests in `app.watify.live` run the real repositories against an API with its worker and storage. They register, upload and close accounts, so they get a Compose project of their own; the everyday `watify` one is not touched. Without `-Pwatify.live` they are skipped. In the root of the repository:

```sh
export API_PORT=8001 S3_PORT=8334 POSTGRES_PORT=5433
alias it='docker compose -p watify-android-it -f compose.yaml -f compose.override.yaml -f android/compose.it.yaml'
it up --wait api worker
cd android && ./gradlew :app:testDebugUnitTest --tests 'app.watify.live.*' --rerun \
  -Pwatify.live=http://localhost:8001/ -Pwatify.live.container=watify-android-it-api-1
it down --volumes      # only this project
```

The API allows 30 logins per address in 15 minutes and counts them in memory: `it restart api` starts over.

### Maestro flows

The flows in `maestro/` (login, playback, discovery, upload, safety) drive the debug APK on an emulator against the same stack. `prepare.py` makes a creator with four published tracks and a new listener, and prints the variables the flows take; run it again for each round, since discovery likes and follows and safety blocks.

```sh
python3 android/maestro/prepare.py > /tmp/watify-maestro.env
adb reverse tcp:8000 tcp:8001 && adb reverse tcp:8334 tcp:8334
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb push backend/tests/fixtures/cc0/electronic-radiant-gift-nolan-capek.ogg /sdcard/Download/watify-upload.ogg
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/watify-upload.ogg
cd android/maestro && for f in login playback discovery upload safety; do
  maestro test $(cat /tmp/watify-maestro.env) $f.yaml; done
```

The upload flow needs the worker; with less than 8 GB of RAM, do not build with Gradle while the emulator runs.

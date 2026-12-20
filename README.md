# On Bus Navigator

Android/Kotlin foundation for starting navigation while already riding a bus in Israel. The first product check is whether a rider can confirm their line and quickly get a trustworthy answer to "stay on or get off?" Starting from a bus stop is out of scope.

**Stage 1 only.** This is a source scaffold, not a usable navigation app. It includes an Android module with no launcher screen, testable Kotlin contracts, distance and bearing helpers, and a synthetic replay near the Sharon area. Replay timestamps and line IDs are invented; there are no live feeds, routing calls, API keys, location capture, accounts, or deployments.

## Build locally

Requirements: JDK 17, Android SDK Platform 35, Android Build Tools 35.0.0 and Android SDK Platform-Tools. Point `ANDROID_HOME` or `local.properties` at the SDK, or open the project in Android Studio. The Gradle Wrapper downloads its pinned distribution on first use. Gradle also downloads the pinned plugins and test dependencies.

```sh
bash ./gradlew :core:test :app:assembleDebug
```

On Windows, use `gradlew.bat`. The Android build output is a scaffold APK, not a launchable app. See [SPEC.md](SPEC.md) for the rider flow and [the routing note](docs/routing.md) for the first real integration experiment. Review this stage before further work.

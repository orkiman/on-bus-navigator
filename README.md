# On Bus Navigator

Native Kotlin Android prototype for testing a ride that is already in progress. This is an offline Hebrew demo, not a live navigator. It uses a synthetic trip, location and destination. It requests no permissions and has no network integration.

## Test on Android

Android 8.0 (API 26) or newer. Open the demo APK on the phone and tap Install. If Android asks for permission to install from the app you opened it in, allow it for that app, then resume installation. You can switch that permission back off after installation.

1. Open **בדרך · הדגמה**. The replay is already moving and shows two possible lines.
2. Select **R1**. The app recommends stop A and an onward transfer.
3. Tap **הוספת עיכוב של 5 דקות**. The app recomputes over the same fixture, misses the transfer at stop A, and recommends staying on to stop B and walking.
4. Tap **ביטול העיכוב**. The recommendation returns to stop A.

The R2 alternative intentionally has no timing fixture: selecting it shows that there is no recommendation. The animated route strip shows replay motion, not live trip position or a physical countdown. No destination editing, live routing, device GPS, or alighting detection is in this build.

## Build from source

Use JDK 17 and Android SDK Platform 35. From the project root:

```sh
bash ./gradlew :core:test :app:assembleDebug
```

On Windows, use `gradlew.bat` instead of `bash ./gradlew`. The signed debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. [SPEC.md](SPEC.md) records the original stage-one scope and the later work still outside this demo.

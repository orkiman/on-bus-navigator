# Kfar Saba GPS pilot

This is a private field-test build for Android 8.0 or later. The side-by-side review APK opens as **בדרך · בחירת קו** and uses `dev.onbus.app.pilot.chooser`; it leaves the existing pilot and the original demo installed. Android treats it as a separate app with a separate precise location permission. Android may ask you to allow installation from the app opening the APK; turn that permission back off after installation. The review APK uses a debug signing key and is not a Play release. A build using the original app ID (`dev.onbus.app.pilot`) can replace the original only if signed by its existing signer.

## Field test

- On a **29 toward Herzliya, Canyon Arena** along Weizmann in Kfar Saba, open the pilot once the bus is moving. Or use a bus on another covered line you were already taking; check the line and the bus's direction sign yourself.
- Tap **התחלת ניסוי GPS**, choose precise location and while using the app, keep the screen open, and wait for the line choices. Use **חיפוש לפי מספר קו** to filter by number, then select your known line and direction only. New estimates do not reorder the list. If the bus pauses after the list appears, you can choose from still-matching options while the GPS continues to send fresh fixes. When the available evidence is too old or no longer consistent with a line, its row is disabled, not silently replaced. If it is missing after about half a minute, that is a useful test result; don't choose a different line.
- Compare **התחנה הבאה** to the onboard display or announcement. For the suggested 29 direction, a test segment is Weizmann/Jerusalem (37031), then Canyon Arim/Weizmann (37030), then Bituach Leumi/Weizmann (37028) in the bundled feed. This is a stop-sequence example, not a claim that service is running at your test time. Note whether the app advances to the next stop after the bus leaves a stop. Use onboard signage, not the pilot, to decide when to get off.
- Useful feedback: line and direction, whether the right option appeared, stop shown versus the onboard display, and whether the app advanced. No GPS trace or screenshot with your location is needed. Tap **סיום ניסוי GPS** to stop early.

GPS measures this phone, not a vehicle feed. Candidates may share the same road. The search waits for consistent movement across recent accurate fixes and doesn't claim a next stop if it loses the match or the remaining variants disagree. GPS is requested only on the pilot screen after opt-in, held only in memory, and not sent. The app has no Internet permission. **החלפה: סימולציה נפרדת** opens the original offline synthetic demo; nothing in it applies to the real ride.

## Data and build

The [Ministry of Transport official static GTFS archive](https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip) supplied the December 19, 2026 snapshot. The app bundles 163 usable ordered stop patterns, 160 shapes, and 83 distinct bus line numbers, with at least one listed Kfar Saba stop per pattern. The snapshot's overall calendar date envelope is December 20, 2026 through January 19, 2027, inclusive, in Israel time. Individual lines may run on different dates or at different times. The matcher does not use schedules, real-time locations, ETAs, diversions, or service alerts. Outside the dataset date envelope it asks for an updated build. This is not full transit coverage; 22 otherwise eligible patterns with poor stop-to-shape alignment were skipped.

Use JDK 17 and Android SDK Platform 35:

```sh
bash ./gradlew -PpilotParallelInstall=true :core:test :app:testDebugUnitTest :app:assembleDebug
```

Core replay covers a 35-choice shared corridor, 30/45/60-second pauses with fresh GPS jitter, stale data, re-acquisition, and stop progression. The Android JVM UI test runs the real Activity and text field against synthetic GPS positions along the bundled public line 15 shape. It dispatches a touch with a GPS update between down/up. Set `PILOT_SCREENSHOTS` to an existing directory to save rendered UI evidence. These tests do not measure physical GPS or confirm a live bus or real-world transfer.

Rebuild the bundled asset from the same source ZIP with Python 3.8+ (the government feed itself changes as new snapshots are published):

```sh
python3 scripts/build_ks_gtfs.py israel-public-transportation.zip app/src/main/assets/kfar-saba.gtfs
```

The original [stage-one scope](SPEC.md) and synthetic demo remain in the project. Do not use this pilot as a substitute for live navigation.

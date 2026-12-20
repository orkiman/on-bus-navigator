# Kfar Saba GPS pilot

This is a private field-test build. Android 8.0 or later. Install `On-Bus-Navigator-Kfar-Saba-Pilot.apk` and open **בדרך · ניסוי כפר סבא**. The pilot has its own app ID (`dev.onbus.app.pilot`) and does not replace the earlier demo. Android may ask you to allow installation from the app opening the APK; turn that permission back off after installation. The pilot APK uses a debug signing key and is not a Play release.

## Field test

- On a **29 toward Herzliya, Canyon Arena** along Weizmann in Kfar Saba, open the pilot once the bus is moving. Or use a bus on another covered line you were already taking; check the line and the bus's direction sign yourself.
- Tap **התחלת ניסוי GPS**, choose precise location and while using the app, keep the screen open, and wait for the line choices. If 29 is not among the first five, open **כל הקווים האפשריים**. Select your known line and direction only. If it is missing after about half a minute, that is a useful test result; don't choose a different line.
- Compare **התחנה הבאה** to the onboard display or announcement. For the suggested 29 direction, a test segment is Weizmann/Jerusalem (37031), then Canyon Arim/Weizmann (37030), then Bituach Leumi/Weizmann (37028) in the bundled feed. This is a stop-sequence example, not a claim that service is running at your test time. Note whether the app advances to the next stop after the bus leaves a stop. Use onboard signage, not the pilot, to decide when to get off.
- Useful feedback: line and direction, whether the right option appeared, stop shown versus the onboard display, and whether the app advanced. No GPS trace or screenshot with your location is needed. Tap **סיום ניסוי GPS** to stop early.

GPS measures this phone, not a vehicle feed. Candidates may share the same road. The search waits for consistent movement across recent accurate fixes and doesn't claim a next stop if it loses the match or the remaining variants disagree. GPS is requested only on the pilot screen after opt-in, held only in memory, and not sent. The app has no Internet permission. **החלפה: סימולציה נפרדת** opens the original offline synthetic demo; nothing in it applies to the real ride.

## Data and build

The [Ministry of Transport official static GTFS archive](https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip) supplied the December 19, 2026 snapshot. The app bundles 163 usable ordered stop patterns, 160 shapes, and 83 distinct bus line numbers, with at least one listed Kfar Saba stop per pattern. The snapshot's overall calendar date envelope is December 20, 2026 through January 19, 2027, inclusive, in Israel time. Individual lines may run on different dates or at different times. The matcher does not use schedules, real-time locations, ETAs, diversions, or service alerts. Outside the dataset date envelope it asks for an updated build. This is not full transit coverage; 22 otherwise eligible patterns with poor stop-to-shape alignment were skipped.

Use JDK 17 and Android SDK Platform 35:

```sh
bash ./gradlew :core:test :app:assembleDebug
```

Rebuild the bundled asset from the same source ZIP with Python 3.8+ (the government feed itself changes as new snapshots are published):

```sh
python3 scripts/build_ks_gtfs.py israel-public-transportation.zip app/src/main/assets/kfar-saba.json.gz
```

The original [stage-one scope](SPEC.md) and synthetic demo remain in the project. Do not use this pilot as a substitute for live navigation.

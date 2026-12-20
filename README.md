# Kfar Saba GPS pilot and offline transfer replay

This branch is an Android 8.0+ engineering preflight, **not the one-ride field build**. It has no live data. The replay-review APK opens as **בדרך · בדיקת החלפה**, with ID `dev.onbus.app.pilot.transfer`. It is not an update to either `dev.onbus.app.pilot` or `dev.onbus.app.pilot.chooser`, and gets its own precise-location grant. This is a debug-signed review artifact, not a Play release.

## Prior GPS pilot behavior (not a field-test instruction)

- On a **29 toward Herzliya, Canyon Arena** along Weizmann in Kfar Saba, open the pilot once the bus is moving. Or use a bus on another covered line you were already taking; check the line and the bus's direction sign yourself.
- Tap **התחלת ניסוי GPS**, choose precise location and while using the app, keep the screen open, and wait for the line choices. Use **חיפוש לפי מספר קו** to filter by number, then select your known line and direction only. New estimates do not reorder the list. If the bus pauses after the list appears, you can choose from still-matching options while the GPS continues to send fresh fixes. When the available evidence is too old or no longer consistent with a line, its row is disabled, not silently replaced. If it is missing after about half a minute, that is a useful test result; don't choose a different line.
- Compare **התחנה הבאה** to the onboard display or announcement. For the suggested 29 direction, a test segment is Weizmann/Jerusalem (37031), then Canyon Arim/Weizmann (37030), then Bituach Leumi/Weizmann (37028) in the bundled feed. This is a stop-sequence example, not a claim that service is running at your test time. Note whether the app advances to the next stop after the bus leaves a stop. Use onboard signage, not the pilot, to decide when to get off.
- Useful feedback: line and direction, whether the right option appeared, stop shown versus the onboard display, and whether the app advanced. No GPS trace or screenshot with your location is needed. Tap **סיום ניסוי GPS** to stop early.

GPS measures this phone, not a vehicle feed. Candidates may share the same road. The search waits for consistent movement across recent accurate fixes and doesn't claim a next stop if it loses the match or the remaining variants disagree. GPS is requested only on the pilot screen after opt-in, held only in memory, and not sent. The app has no Internet permission. Returning from an app switch retains only the chosen line (number, headsign and operator); GPS history and prior stop are discarded. Cached fixes from before resuming are ignored. Fresh movement is needed to show the next stop again. Explicitly choosing a new line or ending the pilot clears the line. No background tracking.

## One scheduled transfer (replay only)

**החלפה: סימולציה לפי לו״ז** opens a separate, dated lab screen. On 2026-12-20 in the archived data, line 15 toward Ra’anana departs stop 39822 at 20:01:59 and is scheduled to reach Canyon Arim/Weizmann (37030) at 20:04:59. Line 29 toward Herzliya is scheduled to leave the same GTFS stop ID `24400` at 20:17:43 and reach HaShunit/Yordei Yam (27104) at 21:03:59. The scheduled gap is 12m44s; the exercise requires 3m. A hypothetical 10m inbound delay blocks boarding (2m44s remains); 15m misses it. The exercise validates the date, route and ordered stops from one GTFS snapshot; it does not verify pedestrian paths, a current trip, real arrival, boarding, or transfers with disruption information. It remains useful offline and does not use phone GPS.

A live field-test build must separately qualify an authorized feed for both recent vehicle reports and timestamped stop estimates for exact trips. See [live gate](LIVE_FIELD_GATE.md). Do not send anyone on a ride based on this replay.

## Data and build

The [Ministry of Transport official static GTFS archive](https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip) supplied the December 19, 2026 snapshot. The app bundles 163 usable ordered stop patterns, 160 shapes, and 83 distinct bus line numbers, with at least one listed Kfar Saba stop per pattern. The snapshot's overall calendar date envelope is December 20, 2026 through January 19, 2027, inclusive, in Israel time. Individual lines may run on different dates or at different times. The matcher does not use schedules, real-time locations, ETAs, diversions, or service alerts. Outside the dataset date envelope it asks for an updated build. This is not full transit coverage; 22 otherwise eligible patterns with poor stop-to-shape alignment were skipped.

Use JDK 17 and Android SDK Platform 35:

```sh
bash ./gradlew -PpilotTransferReview=true :core:test :app:testDebugUnitTest :app:assembleDebug
```

Core replay covers a 35-choice shared corridor, 30/45/60-second pauses with fresh GPS jitter, stale data, re-acquisition, and stop progression. The Android JVM UI test runs the real Activity and text field against synthetic GPS positions along the bundled public line 15 shape. Tests dispatch a touch with a GPS update between down/up; replay foreground stop/start and saved-state recreation with cached and fresh fixes; and verify the scheduled, too-tight and missed transfer states. Set `PILOT_SCREENSHOTS` to an existing directory to save rendered UI evidence. These tests do not measure physical GPS or confirm a live bus or real-world transfer.

Rebuild the bundled asset from the same source ZIP with Python 3.8+ (the government feed itself changes as new snapshots are published):

```sh
python3 scripts/build_ks_gtfs.py israel-public-transportation.zip app/src/main/assets/kfar-saba.gtfs
python3 scripts/build_transfer_replay.py israel-public-transportation.zip app/src/main/assets/transfer-replay.json
```

The original [stage-one scope](SPEC.md) and synthetic demo remain in the project. Do not use this pilot as a substitute for live navigation.

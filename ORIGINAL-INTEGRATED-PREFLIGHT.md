# Integrated transit preflight, 0.8.0

Private engineering build; not a rider release. `dev.onbus.app.pilot.integrated` installs alongside older private review builds. It has one launcher and declares no permissions. It does not run GPS or capture any rider data, query a feed, route to arbitrary addresses, plan other lines, run in the background, or issue real notifications. The legacy GPS demo, replay and destination screens remain in source for continuity and are not registered in this APK.

## What to test without a ride

1. Choose line 15 toward Raanana. The opposite direction cannot produce a stop or transfer. Type `השונית` and select `השונית/יורדי ים`. Unknown addresses and free text are not mapped to a stop. This is deliberately a one-destination catalog.
2. The default result is explicitly dated, planned timetable only. It does not say you can make the transfer. Enable simulated forecasts, then simulate reaching the stop. This produces a practice alert at Kanyon Arim/Weizmann, and a separately labeled simulated transfer margin.
3. Remove just the simulated departure of line 29. The planned board comes back, the margin and active practice alert disappear, and the app says it cannot tell if the transfer is achievable. Recreating the Activity does not resurrect that alert. The planned stop remains as timetable context, not a recommendation. Test code also covers stale/canceled departure, zero remaining margin, different stop IDs, an unsupported direction, and unsupported destinations.

The synthetic replay uses the existing exact-trip proof and requires two simulated position observations plus separate simulated current-trip arrival and onward-trip departure records. The position points, observation times and predictions are test input, not operational data; GTFS call identifiers and the original scheduled times are separate. The 3-minute allowance and the replay's 549-second margin are exercise parameters, not validated accessibility or boarding assumptions. The replay alert is a screen state triggered by a test control, not an OS notification or GPS-detected alighting.

## One field-test candidate (not approved or scheduled)

| Planned event for Wed 2026-12-23, Israel time | Time | Public stop code | GTFS stop ID |
|---|---:|---:|---:|
| Board Metropoline 15 toward Raanana at Kfar Saba Central Station/Weizmann | 20:01:59 | 39822 | 858 |
| Line 15 arrives at Kanyon Arim/Weizmann | 20:04:59 | 37030 | 24400 |
| Line 29 toward Herzliya departs the same scheduled stop | 20:17:43 | 37030 | 24400 |
| Line 29 arrives at Hashunit/Yordei Yam | 21:03:59 | 27104 | 14365 |

Static gap: 12:44, not a live ETA, timing promise, or reason to ride on Dec 23. Both dated timetable services were active for the example day in the checked ZIP. The three stop codes, route direction, and board/alight permissions are corroborated by the official operator's line and stop lists. Matching GTFS stop ID means there is no scheduled inter-stop walk; actual signage/platform, ability to wait safely or abort, and current service/disruptions still need checking near a chosen ride. Onboard run keys: inbound route 16812, direction 0, shape 141895, service 22834, trip `585113735_211226`; onward route 7924, direction 0, shape 163183, service 22639, trip `2911428_211226`. Service day was determined by calendar flags/date range and not inferred from the trip suffix; the checked ZIP contained no `calendar_dates.txt`.

Sources: [official Ministry static GTFS ZIP](https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip) retrieved Dec 21, 2026; response `Last-Modified: Sun, 20 Dec 2026 17:34:55 GMT`, ETag `2726896da890dd1:0`, SHA-256 `ce2322021e30fdc33fa4743d77169e9f8d3b54b1f1d49430add1433a60674dd0`. [Metropoline line 15](https://metropoline.com/line/15/69015), [line 29](https://www.metropoline.com/line/29/19029), [stop 37030](https://www.metropoline.com/station/18533/37030). [Official Ministry data access information](https://www.gov.il/he/pages/real_time_information_siri).

Before inviting a rider: recheck a future service window, timings and operator notices, obtain authorized observations, verify the exact inbound trip/call identity, distinct timestamped arrival and onward departure coverage/freshness for the real runs, and test an expired/missing update plus recovery off-bus in an installed build. During the eventual ride, record predicted arrival separately from the witnessed door-opening time and record whether line 29 actually departs from the same stop with a usable margin. Do not ask a rider to chase an unverified transfer.

## Reproduce and evidence

JDK 17, Gradle 8.10.2, SDK 35 and build tools 35.0.0. Set `PILOT_SCREENSHOTS` to an existing directory to save test captures. Examples:

```sh
./gradlew -PpilotIntegratedPreflight=true :core:test :app:assembleDebug
./gradlew -PpilotIntegratedPreflight=true :app:testDebugUnitTest --tests '*IntegratedPreflightUiTest'
python scripts/build_integrated_candidate.py static-gtfs.zip /tmp/integrated-candidate.json 2026-12-23 2026-12-20
```

49 core tests and one complete Android JVM UI test pass; their XML and the four same-run UI captures are in `evidence/integrated/`. The screenshot pixels come from runtime-rendered Android views in the JVM test, not an installed Android device. No eligible attached/accelerated Android test device was available for 0.8.0 in this run. Prior native install/launch pertains to 0.6.0 and 0.7.0 only. APK signing, identity, launcher and lack of requested permissions were checked after packaging. No outreach, purchase, hosted service, rollout or live ride was done.

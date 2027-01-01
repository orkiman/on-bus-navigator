# STATUS.md — shared project status

Last updated: 2027-01-01, by Antigravity, on branch `antigravity/pragmatic-siri-and-decision-engine`.

## Done

- Core logic + Android app merged to `main` (commit `589608e`, 2026-12-23).
- Kfar Saba line 15 → 29 transfer works in simulation/replay (single-destination offline preflight).
- Fixed `SiriSmOffline.kt`: live MoT arrivals that include a different `AimedArrivalTime` are no longer discarded as `PLANNED_ONLY` (only echoed/matching times are), and added a 5-second future clock-skew tolerance.
- Added `ProviderTimingQualification.Mode.MOT_ISRAEL_PRAGMATIC` so Israeli SIRI-SM 2.8 feeds (arrival-only + `VEHICLE_RECORDED_AT` / delivery clocks) are usable with explicit caveats while keeping `STRICT_CONTRACT` as the default and still rejecting cancelled, stale, conflicting, or timetable-only records.
- Added `StayOrAlightEngine` in `core/` (using canonical `Transit.kt` / `Ports.kt` types): evaluates all future stops, handles delay-driven rerouting to later stops / walking, applies hysteresis (`minSwitchSavings`) to avoid ETA jitter flip-flops, skips cancelled/passed calls, and surfaces honest confidence/caveat flags.
- Added `PilotMatcher.suggestLines()` for manual-first line selection with GPS-matched suggestions floated to the top; replaced Kfar Saba-hardcoded longitude scaling with latitude-aware projection; deduplicated Haversine math to reuse `Geo.kt`'s `distanceMeters()`.
- Fixed DST-unsafe wall-clock addition in `TimetableReplay.clock()`, clarified `LineRef` = GTFS `route_id` matching in `IntegratedPreflight.kt`, and polished `IntegratedPreflightActivity.kt` (multi-day offset formatting, historical sample date wording, named input ID, null-safe `InputMethodManager` cast).
- Verification: **91 core tests passed** (JDK 17, Kotlin 2.1.10, JUnit 4.13.2 directly; Gradle wrapper hit HTTP 429 from Maven Central while downloading AGP deps). `IntegratedPreflightActivity.kt` also typechecked cleanly against Android SDK 35 `android.jar` (Robolectric UI tests were not re-run due to the Maven Central 429).

## In progress / next

1. Static-IP proxy server for SIRI-SM: Oracle Always Free signup rejected 8 times
   (support tickets open, awaiting reply). Interim plan agreed 2027-01-01: AWS free
   credits (up to 6 months) for testing, cancel before credits end (note: AWS bills
   public IPv4 addresses after credits expire; OCI Always Free keeps an attached
   reserved IPv4 at $0/mo). Ministry IP changes are done by email to ptsupport@mot.gov.il.
2. After the server exists: submit the Ministry SIRI-SM access form (draft ready
   outside the repo), get `RequestorRef`, wire the live provider behind the contract
   into `StayOrAlightEngine`.
3. Validate `StayOrAlightEngine` against real historical Kfar Saba line 15 observations
   (e.g. Open Bus / Stride) before field rides from Kfar Saba Central Station.
4. Provider-contract files prepared by another agent (StopEventProviders) await Or's
   decision: patch vs fork vs write permission. Not merged yet.

## Open decisions (owner: Or)

- Patch / fork / write-permission for the provider-contract work.
- Hosting fallback if Oracle Always Free signup remains blocked (AWS credits vs low-cost VPS).

## Log

- 2027-01-01 — Antigravity: fixed `SiriSmOffline` live-arrival bug & clock skew, added `MOT_ISRAEL_PRAGMATIC` qualification mode, added `StayOrAlightEngine` + tests, added manual-first `PilotMatcher.suggestLines()`, fixed latitude projection & duplicate Haversine, fixed `TimetableReplay.clock()` DST handling & `IntegratedPreflightActivity` minor bugs. Verified 91/91 core tests on JDK 17 + Kotlin 2.1.10.
- 2027-01-01 — Muse: added README.md, AGENTS.md, STATUS.md for multi-agent work.

# Provider timing qualification for the first transfer

Source-only engineering checkpoint, 23 December 2026. No live service was connected. No provider API call, credential, user location, or rider record was used. This does not change the Android demo or create a new APK. The timetable is still a demo and is not a replacement for live transfer timing.

## First acceptance case

An authorised source must supply two different stop events at Kanyon Arim/Weizmann (public stop code `37030`): an arrival of the exact inbound route 15 trip toward Raanana, and a departure of the exact onward route 29 trip toward Herzliya. The dated exercise uses GTFS route IDs `16812` and `7924`; these are anchors for the exercise, not provider IDs. The provider's own route, direction, stop and trip references must be mapped rather than guessed. The two legs may come from different sources if each source is independently covered by the authorisation and data contract for its event.

The Kotlin qualification check is designed for a reviewed adapter or sanitised recording. It refuses to advance either leg if the adapter has no reviewed contract for that event, no dated and unambiguous crosswalk, no matching stop event, conflicting observations, missing event issue time, stale or expired data, or a timetable or position-only record. The `120 s` freshness limit and `45 min` horizon are local test constants, not provider guarantees. Pair success only means the two inputs are suitable for off-board replay. It deliberately exposes no transfer margin, cannot issue an alert, and does not conclude the rider can make the transfer. Actual boarding rules, current-vehicle proof and the time budget are separate gates.

## Field and contract checks before connecting a provider

| Verify from the provider or authorised samples | Reject as insufficient |
| --- | --- |
| Permission for the intended external app, reproduction/storage, testing rate, cost and attribution if applicable, documented independently of the response body | A successful connection, public UI or a field name alone |
| Separate stop-specific arrival and departure predictions for the two roles, with actual coverage on the first corridor | Inbound arrival used as onward departure, onward arrival used for departure, or GPS alone |
| Exact service date, operator, route/direction, trip, stop and call order, mapped to the same dated GTFS dataset; distinguish a physical stop from a name or a platform group | Joining on public line number, trip-ID suffix, stop name or date inferred from receipt time |
| A documented issue/measurement meaning for each individual forecast, timezone, expiry and distinction from schedule-only output | HTTP fetch time, envelope generation time, static scheduled times, or vehicle observation timestamp substituted for a forecast issue time |
| Documented treatment of early departures, cancellations, skipped stops, omitted predictions and how a departure relates to the latest safe boarding time | Treating a predicted departure by itself as a boarding guarantee |

After permission is in place, collect a small pair of sanitised first-corridor observations in each of two service windows and compare their reported origin, issue time, age and IDs to the provider's documentation and the planned stop sequence. Include a missing or stale departure case. Start with an off-board replay and have the reviewer record each failed assumption. Do not release real-time guidance even if the pair passes this checker.

## What is known from the Ministry documents

The [Ministry's SIRI-SM 2.8 ICD, rev. 32](https://www.gov.il/BlobFolder/generalpage/real_time_information_siri/he/ICD_SM_28_32.pdf) lists `TripIdToDate.txt` for joining the framed journey to a dated trip (section 4.4). It distinguishes response timestamps and vehicle `RecordedAtTime`; the latter is not an independent prediction issue time. The documented profile supplies `ExpectedArrivalTime`, not the independent departure required for this transfer. The [CEN schema](https://siri.org.uk/schema/schemas.htm) defines a separate departure field; that is schema evidence, not Israeli operator coverage or a verified prediction clock. This kit does not claim coverage or capabilities for any other provider.

The two parser integration tests load the existing Ministry and CEN **synthetic** XML samples. The Ministry-profile sample is held because its arrival observation has no issue clock and the profile does not support the independent departure. The CEN sample has both event fields, but the pair is held because the samples have no qualified issue time. A wholly synthetic positive control with two explicitly issued forecasts reaches off-board replay only. Nothing changes on Android when this check is added.

## Reproduce

Open `source/` using JDK 17, Gradle 8.10.2 and Android SDK Platform 35. Run `gradle :core:test`. Results are in `evidence/`. The previous private offline recovery kit contains the unchanged Android test APK and the JVM-rendered screens. No static route expansion or static-only product release is included.

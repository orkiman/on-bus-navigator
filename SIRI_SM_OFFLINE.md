# Offline SIRI-SM input, Dec 22, 2026

Source-only follow-up to the 0.8.0 preflight. This is not a new APK. No network client, credentials, live provider, rider data or device work. The Android launcher and existing practice controls are unchanged. The parser and its path into the planned-only screen model were tested on the JVM; the launcher does not load these fixtures.

## What the public documents support

| Value | Treatment in the adapter |
|---|---|
| `ServiceDelivery.ResponseTimestamp` and `StopMonitoringDelivery.ResponseTimestamp` | Separate response clocks. Neither is the generation time of a given prediction. |
| `MonitoredStopVisit.RecordedAtTime` | Vehicle-record clock according to Israel's ICD. Retained independently, never used as the time a prediction was generated. |
| `ValidUntil` and visit `ValidUntilTime` | Separate validity limits, when present. A fresh envelope cannot rescue an expired or stale visit. |
| `AimedArrivalTime` / `AimedDepartureTime` | Scheduled values. The Ministry ICD says its normal-stop response can use the same aimed and expected arrival before a trip begins; this combination does not qualify as a timing update. |
| `ExpectedArrivalTime` | The visit's expected arrival, never the onward trip's departure. Kept even in parsed records that are not eligible for a timing comparison. |
| `ExpectedDepartureTime` | CEN 2.0 defines this as a separate call field. The Ministry SIRI-SM 2.8 ICD does not list it for either `MonitoredCall` or `OnwardCall`. The Ministry profile cannot create a departure estimate. The separate CEN fixture exercises the explicit field, not a claim that it is emitted in Israel or represents a latest-safe boarding time. |

Primary references: [Ministry developer page](https://www.gov.il/he/pages/real_time_information_siri), [Ministry SIRI-SM 2.8 ICD, rev. 32](https://www.gov.il/BlobFolder/generalpage/real_time_information_siri/he/ICD_SM_28_32.pdf) sections 3, 4.4, 7.18, 9 and 10.3-10.11, [CEN SIRI schema release index](https://siri.org.uk/schema/schemas.htm), and the [official SIRI 2.0 schema bundle](https://www.siri.org.uk/schema/2.0/Siri_XML-v2.0.zip), specifically `xsd/siri_model/siri_journey-v2.0.xsd` (`VehicleDepartureTimesGroup`). Static service and stop sequence come from the independent [Ministry GTFS format](https://www.gov.il/he/departments/general/gtfs_general_transit_feed_specifications); the candidate schedule in `INTEGRATED_PREFLIGHT.md` is unchanged.

## Scope and fallback

- One namespace-qualified XML `Siri / ServiceDelivery / StopMonitoringDelivery`, for normal stop-specific deliveries (`MonitoredCall`). No snapshot JSON, SOAP envelope, multi-delivery input, or reinterpretation of Mode B nested `OnwardCall` records. Here "onward departure" means departure of the second bus from the monitored transfer stop. Profile selection is explicit, not inferred from a payload's claim. The Ministry's successful XML example omits `Status` even though its field table lists it as mandatory; missing stays unknown, while an explicit negative status or error rejects the payload.
- Exact matching requires stop code in both stop references, stop order, operator, line ID, direction and both framed journey identifiers. The caller supplies a dated GTFS-to-SIRI crosswalk; the fixture aliases are synthetic. Do not derive it from a published line number, a GTFS trip ID's suffix, a direction offset, or stop name. The Ministry ICD points to `TripIdToDate.txt` for the dated join.
- The parser is bounded (128 KiB, 256 visits), reads UTF-8 XML with no DTD or network lookup, and keeps profile, exact-call, timestamp and event checks separate. The 120-second age bound and 45-minute look-ahead bound are local test policy, not a Ministry freshness guarantee.
- The normalized `OBSERVED_IN_XML` result only says a matching, time-plausible observation was parsed. It does not qualify it as a forecast or pass it into the timing replay. Complete CEN fixture, arrival-only Ministry fixture, rejected input and bad crosswalk all leave the existing `TIMETABLE_ONLY` screen phase, no margin and no alighting alert. This phase renders the existing Hebrew planned-only board; `evidence/integrated/integrated-jvm-04-no-departure.png` is baseline evidence from 0.8.0, not a new source-ingestion UI capture.

## Verification and remaining gates

- `./gradlew :core:test` in the normal project setup. This run used JDK 17, Kotlin 2.1.10 and JUnit 4.13.2 directly: 63 core tests, 14 new. Both synthetic XML fixtures were separately checked against the official CEN 2.0 schema with network disabled. Logs are in `evidence/siri-sm/`.
- Still needed before any real transfer timing: Ministry reply and authorized access; on-wire delivery shape and actual call coverage; a verified service-day/trip/call mapping for the real runs; independently qualified freshness of arrival forecasts; a documented, separately timestamped departure source and its boarding semantics; exact onboard identity and actual boarding/stop conditions. A working transport connection and an Android end-to-end run with verified data have not been demonstrated. Do not offer a timed connection or pilot ride based on these fixtures.

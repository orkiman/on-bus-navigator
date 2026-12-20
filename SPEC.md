# Stage 1 scope

## Rider flow to validate next

1. Open the app already moving on a bus. Use a recent window of phone GPS to rank at most three plausible lines and directions while the rider enters an optional destination. The destination does not affect bus ranking. Overlapping routes may be indistinguishable; never silently pick one or invent confidence percentages.
2. The rider confirms a line. If more than one trip instance still fits that line and direction, keep that uncertainty explicit; do not apply one trip's live forecast to another.
3. After confirmation, use phone GPS for progress and consider future stop calls only. If a destination is present, use forecast arrival plus a transfer buffer as the earliest onward departure; compare total arrival time at destination across future stops, including walking from a later stop. Stay on if it leads to the better itinerary. Recompute when the destination changes, a relevant stop is passed, or a change in estimates can overturn the recommendation. Ignore negligible improvements if the current plan is still feasible. Do not call tight schedule-only transfers reliable.
4. A stop, slower speed or a GPS jump alone cannot establish alighting. After proximity to a stop, look for sustained walking-speed movement away from the bus route. Ask before switching state, and keep an explicit "I got off" action. Weak or missing GPS should never produce a confident alighting claim.

## In this scaffold

- Android build target and pure Kotlin core. Build-time dependencies only; no location permissions or collection yet.
- Data types distinguish stop sequence, service date and prediction source, plus contracts for ranking, confirmation, possible alighting and onward routing.
- Synthetic GPS and timetable fixture. With a two-minute buffer and no delay, getting off at stop A catches a connection and reaches the destination first. After a five-minute delay, that connection is unavailable and walking from stop B wins. The test verifies the fixture, not an implemented routing policy or live service.

## After review, not implemented here

- First measure time from app launch to the first usable stay/alight instruction, quality of candidate ranking, and whether the suggestion changes before the rider reaches the decision stop.
- Check with a few actual rides on overlapping routes. Include screen lock, weak GPS, permission denied and stopping in traffic. Keep GPS local until a separately reviewed design needs a precise disclosure. Foreground service and notifications require on-device checks.
- Hebrew RTL interface, trip ranking, GPS-to-shape progress, automatic reranking, live routing and alighting prompts are not built in this stage. No station-origin journey planning, train routes, billing, validation, accounts or deployment.

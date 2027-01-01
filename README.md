# On-Bus Navigator

Android app that gives a bus passenger live, Waze-like navigation **during** the ride:
where to get off, whether the connection to the next bus is still feasible, and how the
route updates as conditions change.

## Goal

The end goal is to run on the Israel Ministry of Transport's official real-time feed
(**SIRI-SM**), which requires an approved static IP and a `RequestorRef` code; queries
must come from a small dedicated proxy server at that IP. Static GTFS / Open Bus data
are interim prototype sources only, behind one swappable provider contract, so the
official feed can replace them without changing app logic.

## Current state

- Simulation/replay only. No live real-time data connection yet.
- A Kfar Saba line 15 → 29 transfer passes in simulation.
- Offline SIRI-SM parsing is implemented and tested on fixtures (see `SIRI_SM_OFFLINE.md`);
  it does not yet feed timing decisions.
- Waiting on: a free static-IP server (Oracle Always Free signup is stuck; AWS free
  credits are the interim plan), then the Ministry SIRI-SM access form.

## Layout

- `core/` — pure Kotlin logic and JVM tests (`./gradlew :core:test`, JDK 17).
- `app/` — Android app (Hebrew UI).
- `docs/` — provider timing qualification notes.
- `SIRI_SM_OFFLINE.md`, `ORIGINAL-INTEGRATED-PREFLIGHT.md` — design/evidence notes.

## Working on this project (humans and AI agents)

Several AI agents work on this repo in parallel (Muse, Google Antigravity, and others).
Read `AGENTS.md` first, and keep `STATUS.md` updated with every change.

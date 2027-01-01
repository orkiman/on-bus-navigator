# AGENTS.md — instructions for AI agents working on this repo

Owner: Or Lev (orkiman). Several agents work here in parallel: Muse, Google
Antigravity, and possibly others. This file is the shared contract so any agent can
pick up the project cold and continue without breaking another agent's work.

## Read first

1. `README.md` — what the project is and its end goal.
2. `STATUS.md` — current state, what is done, what is next, open decisions.
3. `SIRI_SM_OFFLINE.md` and `docs/provider-timing-qualification.md` before touching
   anything related to real-time data or timing.

## Core product idea (do not lose this)

Waze-like live navigation for a passenger already on the bus: where to get off,
whether the next-bus connection is feasible, and route updates as conditions change.
The final data source is the Ministry of Transport's official SIRI-SM feed via a
static-IP proxy. Interim sources (GTFS static, Open Bus) are prototype-only and must
stay behind one swappable provider contract.

## Rules for parallel work

- Work on your own branch, named after you and the task (e.g. `antigravity/provider-contract`,
  `muse/status-update`). Never commit directly to `main` without the owner's explicit OK.
- Open a pull request for every change; the owner (or another agent at his request) merges.
- Before starting, pull the latest `main` and read `STATUS.md` — another agent may have
  just changed the thing you are about to touch.
- After every meaningful change, update `STATUS.md` in the same PR: what you did,
  what is verified, what is still open. This is how the other agents stay in sync.
- Run `./gradlew :core:test` (JDK 17) before opening a PR. Report the result honestly;
  if tests could not run, say so in the PR.
- Do not invent real-time data, credentials, or Ministry approvals. Fixtures are
  synthetic and must stay labeled as such. No timed-connection or pilot-ride claims
  until real SIRI-SM data is verified end to end.
- Keep the Hebrew UI Hebrew. Keep code and docs in English.
- No secrets in the repo, ever: no tokens, passwords, card details, or ID numbers.

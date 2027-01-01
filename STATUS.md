# STATUS.md — shared project status

Last updated: 2027-01-01, by Muse, at Or's request (adding README/AGENTS/STATUS so
Antigravity and other agents can join and work in parallel).

## Done

- Core logic + Android app merged to `main` (commit `589608e`, 2026-12-23).
- Kfar Saba line 15 → 29 transfer works in simulation/replay.
- Offline SIRI-SM parser + fixtures, 63 core tests passing at last run (2026-12-22);
  parsed observations do not yet feed timing decisions.

## In progress / next

1. Static-IP proxy server for SIRI-SM: Oracle Always Free signup rejected 8 times
   (support tickets open, awaiting reply). Interim plan agreed 2027-01-01: AWS free
   credits (up to 6 months) for testing, cancel before credits end; Ministry IP
   changes are done by email to ptsupport@mot.gov.il.
2. After the server exists: submit the Ministry SIRI-SM access form (draft ready
   outside the repo), get `RequestorRef`, wire the live provider behind the contract.
3. Provider-contract files prepared by another agent (StopEventProviders) await Or's
   decision: patch vs fork vs write permission. Not merged yet.

## Open decisions (owner: Or)

- Patch / fork / write-permission for the provider-contract work.
- Whether to run a field test before real Ministry data exists (Or leaned no).

## Log

- 2027-01-01 — Muse: added README.md, AGENTS.md, STATUS.md for multi-agent work.

# M2 Measurement Protocol (S23 ↔ A36)

Reference: `docs/DELIVERY.md` (M2) and `docs/ARCHITECTURE.md` (ADR 03).

## Goal
Measure end-to-end remote update latency from **confirmed Firestore commit** on sender to **visible update in launcher widget** on receiver.

- SLA target: **≤ 300 s (5 min)** when connected.
- Any sample > 300 s with active network is a failure to investigate.
- Report maximum latency and failure count (including missing signals).
- Never claim guaranteed push delivery under Doze, offline, or force-stop.

## Environment Sheet (record before each run)
| Field | Device A (S23) | Device B (A36) |
|---|---|---|
| Android / One UI version | | |
| App version / `versionCode` | `0.2.0` (`20000`) | `0.2.0` (`20000`) |
| Network (Wi-Fi / 4G / 5G) | | |
| Battery level & mode | | |
| Background restriction setting | | |
| Push relay URL configured | Yes / No | Yes / No |
| Push token status (Settings) | Registered / Not registered | Registered / Not registered |

## Measurement Matrix
Run both directions (`S23 → A36` and `A36 → S23`). Use Privacy-Safe timestamps from **Settings → Widgets & sync** (`Last commit`, `Last push`, `Last widget render`). Do not record activity titles, names, UIDs, or tokens.

| # | Scenario | Direction | Screen state | Commit sent (`t0`) | Push received (`t1`) | Widget rendered (`t2`) | Total `t2 - t0` (s) | Pass (≤300 s) | Notes |
|---|---|---|---|---|---|---|---|---|---|
| 1 | App open (foreground) | S23 → A36 | On | | | | | | |
| 2 | App open (foreground) | A36 → S23 | On | | | | | | |
| 3 | App in background | S23 → A36 | On | | | | | | |
| 4 | App in background | A36 → S23 | On | | | | | | |
| 5 | Removed from recents | S23 → A36 | Off | | | | | | |
| 6 | Removed from recents | A36 → S23 | Off | | | | | | |
| 7 | Doze mode (idle ≥ 15 min) | S23 → A36 | Off | | | | | | |
| 8 | Doze mode (idle ≥ 15 min) | A36 → S23 | Off | | | | | | |
| 9 | Offline → reconnect | S23 → A36 | Off/On | | | | | | Track separately |
| 10 | Force-stopped app | S23 → A36 | Off | | | | | | Track separately |
| 11 | Duplicate `eventId` signal | S23 → A36 | On | | | | | | Confirm idempotent refresh |
| 12 | Worker failure after commit | S23 → A36 | On | | | | | | Confirm activity stays saved & WorkManager reconciles |

## Summary
- Max connected latency (rows 1–8): `____ s`
- Failures / missing signals (rows 1–8): `____ / 8`
- Functional checks:
  - [ ] Today compact widget shows next item & opens Today.
  - [ ] Today expanded widget completes item directly without opening app.
  - [ ] Us compact & expanded widgets show days together, names, and static duo art.
  - [ ] Changing `sinceDate` or names in Settings updates both widgets immediately locally.
  - [ ] Sign-out clears visible data on both Today and Us widgets.
  - [ ] Stale caption appears when offline or > 5 min since last sync; `Refresh` recovers.

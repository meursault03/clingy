# Changelog

All notable changes to this project are documented in this file.
Versioning follows [Semantic Versioning 2.0.0](https://semver.org/):
- `0.x.y` — alpha / pre-release development (`0.x.0` for milestones/features, `0.x.y` for fixes).
- `1.0.0` — first stable release.
- Android `versionCode` is derived monotonically as `major * 1_000_000 + minor * 10_000 + patch * 100`.

## [0.2.0] - 2026-12-29
### Added
- Pure Kotlin `relationship` domain (`HomeSpace`, `CoupleNames`, `daysTogether` with start day = 0 in couple time zone, future-date rejection, display name validation and first-name extraction).
- Pure Kotlin `CalendarMonth` projection (`buildMonthGrid` with locale-aware first day of week, overnight multi-day dots, and `AgendaFilter` keeping Together entries visible).
- Jetpack Glance widgets: **Today** (compact next item and expanded list with direct completion toggle) and **Us** (compact counter and expanded Honey card with names and static `hug_duo` art), minimal session snapshot via DataStore, `Refresh` action, stale/offline timestamp caption, and signed-out cleanup.
- ADR 03 remote sync pipeline: `ClingyMessagingService`, `WidgetSnapshotStore` durable pending push queue and deduplication, `PushRelayClient`, WorkManager periodic reconciliation (`WidgetReconcileWorker`), `PushNotifyWorker`, `SyncBootReceiver`, and Cloudflare Worker Free relay (`worker/`) with unit tests.
- Real synced couple display names seeded from Google Auth profile on first login (removing generic debug string overrides `Sam`/`Alex`), full **Settings** screen (names, relationship date, time zone, privacy-safe M2 sync diagnostics, sign-out warning), navigable **Calendar** screen, **Us** screen with interactive `DuoScene` (Codex-aligned blink cadence, breathing, one-shot hug, reduced-motion support), and `hug.png`-based adaptive launcher icon.
- Firestore Rules updated for `shared/home` (`sinceDate`, `zoneId`, `names`, `updatedAt`) and owner-only `preferences/{uid}` (`fcmToken`, `fcmUpdatedAt`) with isolated emulator tests (7/7).
- M2 S23 ↔ A36 measurement protocol in `docs/M2_MEASUREMENT_PROTOCOL.md`.

## [0.1.0] - 2026-12-29
### Added
- Shared activity lifecycle (RF02–RF03): create, edit, complete, reopen, and cancelable soft-delete for Today and Anytime.
- Optimistic revision tracking, offline persistent cache, and conflict resolution without silent data loss (stale revision and concurrent delete).
- Firebase Auth (Google) and Firestore adapter (`app.clingy.data`) with default-deny Firestore Rules and isolated emulator tests.
- Debug demo fallback when Firebase is unconfigured; release build stays unavailable without fake data.

---
type: object
cluster: schedule
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/schedule/Sync.kt
description: WriteResult, SyncConflict, SpaceAccess, SyncSnapshot, and AgendaGateway contract
---

# Sync State (`SyncSnapshot` / `SyncConflict` / `WriteResult`)

Product "Sync & conflict handling" is modeled by pure Kotlin sync types (`WriteResult`, `SyncConflict`, `ConflictAction`, `SpaceAccess`, `SyncSnapshot`) implemented behind `AgendaGateway` (`FirebaseAgendaGateway` in release, `LocalAgendaGateway` in debug).

## Why this shape

Explicit state commands (`complete(true)` instead of toggle) plus strictly increasing `revision` checks prevent silent last-write-wins overwrites when both phones edit offline. Persisting pending conflict actions (`PendingWrite`) in DataStore lets the app recover a conflict prompt even after Android kills the process.

## Shape

- Pure domain: `OccurrenceTarget`, `ConflictReason` (`STALE_REVISION`, `DELETED`), `FailureReason` (`UNAUTHORIZED`, `NETWORK`, `INVALID`), `WriteResult`, `ConflictAction`, `SyncConflict`, `SpaceAccess`, `SyncSnapshot`.
- Gateway boundary: `AgendaGateway` + `SyncDiagnostics` in `data/AgendaGateway.kt`; Firebase adapter in `FirebaseAgendaGateway.kt`; local fake in `LocalAgendaGateway.kt`; `UnavailableAgendaGateway` when unconfigured.
- Durable recovery: `PendingWrite` and `PendingPushEvent` persisted in `WidgetSnapshotStore.kt`.

Citations: `app/src/main/java/app/clingy/schedule/Sync.kt:5-88`, `app/src/main/java/app/clingy/data/AgendaGateway.kt:23-32`, `app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt:84-90`

## Connected to

- **owns:** `WriteResult`, `SyncConflict`, `SyncSnapshot`, `SyncDiagnostics`
- **owned-by:** `AgendaGateway` implementations (`FirebaseAgendaGateway`, `LocalAgendaGateway`)
- **joins:** [Activity](activity.md), [Recurrence](recurrence.md), [Home space](../relationship/home-space.md), [Widget snapshot](../delivery/widget-snapshot.md)
- **looks-like-but-is-not:** `PushRelayClient` (best-effort silent ping after commit; relay failure never rolls back a saved write)

## If you change this

- **Hits:** `FirebaseAgendaGateway.kt`, `LocalAgendaGateway.kt`, `AgendaModel.kt`, `ConflictDialogTest.kt`, `SharedSyncTest.kt`, `RecoveryTest.kt`
- **Does not hit:** `CalendarMonth.kt` or `DuoScene.kt`

## Surfaces

| Surface | Role |
|---|---|
| `AgendaModel` | observes `SyncSnapshot`, surfaces `SyncConflict` dialog |
| `FirebaseAgendaGateway` | translates Firestore listeners/transactions into `WriteResult` |
| `WidgetSnapshotStore` | persists `PendingWrite` / `PendingPushEvent` across process death |

## See

- Source: [Sync.kt](../../../app/src/main/java/app/clingy/schedule/Sync.kt), [AgendaGateway.kt](../../../app/src/main/java/app/clingy/data/AgendaGateway.kt)
- Spec: [ARCHITECTURE.md](../../../docs/ARCHITECTURE.md)

---
type: process
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
description: Activity/home write, Firestore revision check, conflict prompt, and offline recovery
consumes: [../objects/schedule/activity.md, ../objects/schedule/sync-state.md, ../objects/relationship/home-space.md]
produces: [../objects/schedule/sync-state.md, ../objects/delivery/widget-snapshot.md]
---

# sync-and-conflict

Writes an activity or home change through `AgendaGateway`, enforces monotonic revision checks in Firestore, and surfaces recoverable conflicts without silent data loss.

## Input → Movement → Output

Takes a user `Draft` or explicit state command (`complete(true/false)`) from `AgendaModel`. Persists a `PendingWrite` to DataStore, executes a conditional revision write against `firestore.rules`, and either commits (updating `WidgetSnapshotStore` and queuing a silent push) or reloads the latest state into a `SyncConflict`. Outputs a reconciled `SyncSnapshot` and refreshed widget/reminder state.

## Why this shape

Both phones edit offline and can be killed by Android mid-sync. Conditional revision checks plus explicit state commands prevent retry flips and silent overwrites, while `PendingWrite` in DataStore survives process death.

## Steps

1. `AgendaModel` validates the `Draft` in pure domain (`app/src/main/java/app/clingy/schedule/Agenda.kt:27`) and delegates to `AgendaGateway` (`app/src/main/java/app/clingy/data/AgendaGateway.kt:32`).
2. `FirebaseAgendaGateway` records durable pending intent in `WidgetSnapshotStore` (`app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt:90`) and writes to `activities/{activityId}` or `shared/home` (`app/src/main/java/app/clingy/data/FirebaseAgendaGateway.kt:66`).
3. `firestore.rules` enforces allowlist membership (`firestore.rules:204`), RF02 stored-participant write authorization (`firestore.rules:227`), and strictly increasing `revision`.
4. On stale revision or concurrent delete, `FirebaseAgendaGateway` returns `WriteResult.Conflict` (`app/src/main/java/app/clingy/schedule/Sync.kt:36`) so `AgendaModel` preserves the draft and prompts reapply/discard.
5. On commit, `RemoteSyncEngine` updates `WidgetSnapshotStore` (`app/src/main/java/app/clingy/data/RemoteSyncEngine.kt:28`) and triggers [push-relay](push-relay.md) and [reminder-reconcile](reminder-reconcile.md).

## If you change this

- **Hits:** `FirebaseAgendaGateway.kt`, `LocalAgendaGateway.kt`, `firestore.rules`, `AgendaModel.kt`, `ConflictDialogTest.kt`, `SharedSyncTest.kt`, `RecoveryTest.kt`
- **Does not hit:** `DuoScene.kt` or `AppUpdates.kt`

## Surfaces

| Surface | Role |
|---|---|
| `AgendaModel` / `ActivityEditor` | initiates writes and renders conflict dialog |
| `FirebaseAgendaGateway` / `LocalAgendaGateway` | executes sync and maps `WriteResult` |
| `firestore.rules` | final authorization and revision gate |

## See

- Objects: [Activity](../objects/schedule/activity.md), [Sync state](../objects/schedule/sync-state.md), [Home space](../objects/relationship/home-space.md), [Widget snapshot](../objects/delivery/widget-snapshot.md)
- Source: [FirebaseAgendaGateway.kt](../../app/src/main/java/app/clingy/data/FirebaseAgendaGateway.kt), [Sync.kt](../../app/src/main/java/app/clingy/schedule/Sync.kt)

---
type: object
cluster: delivery
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt
description: DataStore-backed WidgetSnapshot, ReminderSnapshotData, and Glance TodayWidget/UsWidget
---

# Widget Snapshot (`WidgetSnapshot` / `TodayWidget` / `UsWidget`)

Product "Home-screen widgets" render from a minimal DataStore cache (`WidgetSnapshot`, `WidgetItem`) managed by `WidgetSnapshotStore` and displayed by Glance `TodayWidget` and `UsWidget`.

## Why this shape

Glance widgets must render and handle completion taps even when `AgendaModel` is dead. Storing a minimal, timestamped session snapshot in DataStore avoids duplicating the agenda in Room while letting `WidgetCommon` show stale-age captions and wipe all cached data on logout.

## Shape

- DataStore payloads: `WidgetItem`, `WidgetSnapshot` (with `withItemCompleted` for optimistic toggles), `PendingPushEvent`, `PendingWrite`, `ReminderSnapshotData`, `ReminderDisplayMeta` in `WidgetSnapshotStore.kt`.
- Glance widgets: `TodayWidget` (`SizeMode.Exact`, `LazyColumn` scrolling with deterministic FNV-1a item IDs, non-nested `.clickable()` controls, 48dp vector check targets, quick `+` button via `openNewActivityIntent`) / `TodayWidgetReceiver`, `UsWidget` / `UsWidgetReceiver` (`.appWidgetBackground()` + non-nested refresh click), shared `WidgetColors`, `RefreshWidgetsAction`, `ToggleWidgetActivityAction`, `WidgetUpdater` in `widget/`.
- Optimistic toggle: `RemoteSyncEngine.toggleOccurrenceCompletion` writes `WidgetSnapshotStore.applyOptimisticToggle` and triggers `WidgetUpdater.updateAll` before Firestore I/O, rolling back via `restoreItems` if the remote write/refresh fails.
- Background recovery: `WidgetReconcileWorker` (`SyncWorkers.kt`) via WorkManager.

Citations: `app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt:40-125`, `app/src/main/java/app/clingy/widget/WidgetCommon.kt:24-122`, `app/src/main/java/app/clingy/widget/TodayWidget.kt:46-50`, `app/src/main/java/app/clingy/widget/UsWidget.kt:42-46`

## Connected to

- **owns:** `WidgetSnapshot`, `WidgetItem`, `ReminderSnapshotData`
- **owned-by:** `RemoteSyncEngine` / `FirebaseAgendaGateway` (writes on sync; clears on logout)
- **joins:** [Activity](../schedule/activity.md), [Home space](../relationship/home-space.md), [Reminder notice](reminder-notice.md)
- **looks-like-but-is-not:** `TodayState` in [Calendar projection](../schedule/calendar-projection.md) (in-memory Compose ViewModel state, not persisted)

## If you change this

- **Hits:** `TodayWidget.kt`, `UsWidget.kt`, `WidgetCommon.kt`, `RemoteSyncEngine.kt`, `SyncWorkers.kt`
- **Does not hit:** `firestore.rules` or `worker/src/`

## Surfaces

| Surface | Role |
|---|---|
| `TodayWidget` / `UsWidget` | reads `WidgetSnapshot`; `TodayWidget` dispatches `ToggleWidgetActivityAction` |
| `RemoteSyncEngine` / `FirebaseAgendaGateway` | writes snapshot after sync; clears on logout |
| `SyncBootReceiver` | reads `ReminderSnapshotData` to re-arm alarms after reboot |

## See

- Source: [WidgetSnapshotStore.kt](../../../app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt), [WidgetCommon.kt](../../../app/src/main/java/app/clingy/widget/WidgetCommon.kt)
- Spec: [ARCHITECTURE.md](../../../docs/ARCHITECTURE.md)

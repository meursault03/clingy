---
type: object
cluster: delivery
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/notifications/Notifications.kt
description: Local reminder planning (ScheduledReminder), AgendaNotice, AlarmManager, and FCM service
---

# Reminder & Notice (`ScheduledReminder` / `AgendaNotice`)

Product "Reminders & partner alerts" combine pure Kotlin scheduling/classification rules (`ReminderOffset`, `ScheduledReminder`, `planUpcomingReminders`, `AgendaNotice`) with Android `AlarmManager` (`ReminderScheduler`, `ReminderReceiver`) and silent FCM intake (`ClingyMessagingService`).

## Why this shape

FCM messages carry zero private payload (only `eventId`, `kind`, `sentAtMs`); the receiving phone fetches authorized state from Firestore and computes `AgendaNotice` locally against its own `NotificationPreferences`. Local alarms use inexact `AlarmManager.setAndAllowWhileIdle` so the app needs no `SCHEDULE_EXACT_ALARM` permission and stays usable if `POST_NOTIFICATIONS` is denied.

## Shape

- Pure domain: `ReminderOffset`, `ScheduledReminder`, `planUpcomingReminders`, `nextDailySummaryTrigger`, `diffScheduledKeys` (`Notifications.kt`); `AgendaNotice` (`CREATED`, `COMPLETED`, `SHARED_EDIT`) + `eventId` (`AgendaNotice.kt`).
- Android adapters: `ReminderScheduler`, `ReminderReceiver`, `ClingyMessagingService`, `PushRelayClient`, `SyncBootReceiver` (`SyncWorkers.kt`).
- Privacy: respects `hideLockScreenDetails`; never logs activity titles or FCM tokens.

Citations: `app/src/main/java/app/clingy/notifications/Notifications.kt:11-110`, `app/src/main/java/app/clingy/notifications/AgendaNotice.kt:9-22`, `app/src/main/java/app/clingy/data/ReminderScheduler.kt:21`, `app/src/main/java/app/clingy/data/ClingyMessagingService.kt:11`

## Connected to

- **owns:** `ScheduledReminder`, `AgendaNotice`, pending `AlarmManager` intents
- **owned-by:** [Preferences](../relationship/preferences.md) + [Activity](../schedule/activity.md) / [Recurrence](../schedule/recurrence.md)
- **joins:** [Widget snapshot](widget-snapshot.md) (`ReminderSnapshotData` for boot reconciliation)
- **looks-like-but-is-not:** `PushRelayClient` / Cloudflare Worker (the Worker only triggers silent wakeups; it never formats or stores notification text)

## If you change this

- **Hits:** `ReminderScheduler.kt`, `ReminderReceiver.kt`, `ClingyMessagingService.kt`, `SyncWorkers.kt`, `worker/src/firebase.ts` (`buildSilentSyncPayload`)
- **Does not hit:** `CalendarMonth.kt`, `DuoScene.kt`, `firestore.rules` (unless adding new preference fields)

## Surfaces

| Surface | Role |
|---|---|
| `ReminderScheduler` / `SyncBootReceiver` | reconciles alarms on sync, boot, package replace, time/zone change |
| `ReminderReceiver` | fires local notification on alarm trigger |
| `ClingyMessagingService` | receives silent FCM ping and triggers `RemoteSyncEngine` refresh |

## See

- Source: [Notifications.kt](../../../app/src/main/java/app/clingy/notifications/Notifications.kt), [AgendaNotice.kt](../../../app/src/main/java/app/clingy/notifications/AgendaNotice.kt)
- Adapters: [ReminderScheduler.kt](../../../app/src/main/java/app/clingy/data/ReminderScheduler.kt), [ClingyMessagingService.kt](../../../app/src/main/java/app/clingy/data/ClingyMessagingService.kt)

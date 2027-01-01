---
type: process
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
description: Local AlarmManager reminder planning and reconciliation across sync, boot, and time changes
consumes: [../objects/schedule/activity.md, ../objects/schedule/recurrence.md, ../objects/relationship/preferences.md, ../objects/delivery/widget-snapshot.md]
produces: [../objects/delivery/reminder-notice.md]
---

# reminder-reconcile

Computes upcoming per-occurrence reminders and daily summary triggers from the couple timezone and reconciles inexact Android alarms after sync, reboot, or clock changes.

## Input → Movement → Output

Takes the current `Agenda` (or `ReminderSnapshotData` on boot), `NotificationPreferences`, and `Clock` + `home.zoneId`. Computes the target `ScheduledReminder` list and diffs it against previously scheduled keys, canceling obsolete `PendingIntent`s and scheduling new ones via `AlarmManager.setAndAllowWhileIdle`. Outputs an idempotent set of Android alarms that fire into `ReminderReceiver`.

## Why this shape

Using inexact `setAndAllowWhileIdle` avoids `SCHEDULE_EXACT_ALARM` special permissions, while `POST_NOTIFICATIONS` denial degrades silently so the agenda remains 100% usable. Diffing scheduled keys guarantees moved or completed occurrences never fire stale alarms.

## Steps

1. Pure domain `planUpcomingReminders`, `nextDailySummaryTrigger`, and `diffScheduledKeys` (`app/src/main/java/app/clingy/notifications/Notifications.kt:50-110`) compute exact trigger instants in `home.zoneId`.
2. `ReminderScheduler` (`app/src/main/java/app/clingy/data/ReminderScheduler.kt:21`) cancels removed keys and schedules new alarms with `AlarmManager.setAndAllowWhileIdle(RTC_WAKEUP, ...)`.
3. `SyncBootReceiver` (`app/src/main/java/app/clingy/data/SyncWorkers.kt:95`) re-runs reconciliation on `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_CHANGED`, and `TIMEZONE_CHANGED` using `ReminderSnapshotData` (`app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt:107`).
4. When an alarm fires, `ReminderReceiver` (`app/src/main/java/app/clingy/data/ReminderReceiver.kt:23`) posts the local notification respecting `hideLockScreenDetails` and `POST_NOTIFICATIONS`.
5. On logout, all scheduled alarms and `ReminderSnapshotData` are cleared.

## If you change this

- **Hits:** `Notifications.kt`, `ReminderScheduler.kt`, `ReminderReceiver.kt`, `SyncWorkers.kt`, `WidgetSnapshotStore.kt`
- **Does not hit:** `firestore.rules` (unless changing preference schema), `worker/src/`, or `CalendarMonth.kt`

## Surfaces

| Surface | Role |
|---|---|
| `ReminderScheduler` | diffs and arms/cancels `AlarmManager` alarms |
| `SyncBootReceiver` | restores alarms after reboot or time/zone shifts |
| `ReminderReceiver` | renders local Android notification |

## See

- Objects: [Reminder notice](../objects/delivery/reminder-notice.md), [Preferences](../objects/relationship/preferences.md), [Widget snapshot](../objects/delivery/widget-snapshot.md)
- Source: [Notifications.kt](../../app/src/main/java/app/clingy/notifications/Notifications.kt), [ReminderScheduler.kt](../../app/src/main/java/app/clingy/data/ReminderScheduler.kt)

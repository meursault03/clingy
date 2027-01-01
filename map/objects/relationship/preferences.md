---
type: object
cluster: relationship
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/notifications/Notifications.kt
description: Per-user NotificationPreferences (preferences/{uid}) and local ThemeChoice
---

# Preferences (`NotificationPreferences` / `ThemeChoice`)

Product "User settings" split into cloud-synced per-user notification/FCM preferences (`NotificationPreferences` in `preferences/{uid}`) and device-local theme choice (`ThemeChoice` in DataStore).

## Why this shape

Each partner controls their own alerts, daily summary time, and lock-screen privacy independently without affecting the other phone. Strict owner-only Firestore rules (`uid == request.auth.uid`) and non-destructive merge updates keep FCM token refreshes from clobbering notification toggles.

## Shape

- `NotificationPreferences` (`notifyCreate`, `notifyComplete`, `notifyTogetherEdit`, `remindersEnabled`, `dailySummaryEnabled`, `dailySummaryTime`, `notifyAffection`, `defaultReminderMinutes`, `hideLockScreenDetails`, `activityReminders`).
- Firestore `preferences/{uid}`: owner-only read/write; also stores `fcmToken`, `fcmUpdatedAt`, `prefsUpdatedAt`; strict `HH:mm` validation.
- Device-local `ThemeChoice` (`ThemePreference.kt`) stored in DataStore, never synced to Firestore.

Citations: `app/src/main/java/app/clingy/notifications/Notifications.kt:25`, `app/src/main/java/app/clingy/data/ActivityDto.kt:215`, `app/src/main/java/app/clingy/ThemePreference.kt:33`, `firestore.rules:218`

## Connected to

- **owns:** `fcmToken`, per-user RF06 toggles, per-activity `activityReminders` offsets
- **owned-by:** Authenticated partner (`uid`)
- **joins:** [Reminder notice](../delivery/reminder-notice.md), [Home space](home-space.md)
- **looks-like-but-is-not:** [Home space](home-space.md) (`shared/home` is shared by both partners; `preferences/{uid}` is strictly private to one UID)

## If you change this

- **Hits:** `NotificationPreferencesMapper` (`ActivityDto.kt`), `SettingsScreen.kt`, `firestore.rules` + `firebase-tests/firestore.rules.test.mjs`, `worker/src/index.ts` (reads recipient's `fcmToken`)
- **Does not hit:** `Agenda.kt`, `Recurrence.kt`, or `TodayWidget.kt`

## Surfaces

| Surface | Role |
|---|---|
| `SettingsScreen` / `AgendaModel` | reads / writes toggles and `ThemeChoice` |
| `ClingyMessagingService` / `FirebaseAgendaGateway` | writes `fcmToken` |
| `worker/src/index.ts` | reads partner's `preferences/{recipientUid}` via service account |

## See

- Source: [Notifications.kt](../../../app/src/main/java/app/clingy/notifications/Notifications.kt), [ThemePreference.kt](../../../app/src/main/java/app/clingy/ThemePreference.kt)
- Rules: [firestore.rules](../../../firestore.rules)

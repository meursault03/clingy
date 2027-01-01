---
type: process
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
description: Post-commit silent push relay via Cloudflare Worker to partner FCM and background refresh
consumes: [../objects/schedule/sync-state.md, ../objects/relationship/home-space.md, ../objects/relationship/preferences.md]
produces: [../objects/delivery/reminder-notice.md, ../objects/delivery/widget-snapshot.md]
---

# push-relay

Notifies the partner's phone after a confirmed Firestore commit using a zero-PII silent FCM ping through the Cloudflare Worker.

## Input → Movement → Output

Takes a confirmed write's `eventId` and caller Firebase ID token from `PushRelayClient` (or `PushNotifyWorker` on retry). The Cloudflare Worker verifies the ID token, reads `shared/access` to derive the partner UID, reads `preferences/{recipientUid}` for `fcmToken`, deduplicates/rate-limits, and sends a silent FCM data message. The receiving phone's `ClingyMessagingService` wakes `RemoteSyncEngine` to fetch authorized Firestore state, refresh Glance widgets, reconcile reminders, and optionally post a local `AgendaNotice`.

## Why this shape

FCM credentials stay on the Worker, zero private activity content ever leaves Firestore into push payloads, and a relay failure never rolls back a committed write. WorkManager (`WidgetReconcileWorker` / `PushNotifyWorker`) recovers dropped pings without polling on a tight timer.

## Steps

1. After Firestore commit, `FirebaseAgendaGateway` persists `PendingPushEvent` (`app/src/main/java/app/clingy/data/WidgetSnapshotStore.kt:84`) and invokes `PushRelayClient` (`app/src/main/java/app/clingy/data/PushRelayClient.kt:18`) or queues `PushNotifyWorker` (`app/src/main/java/app/clingy/data/SyncWorkers.kt:85`).
2. `handleRelayRequest` (`worker/src/index.ts:44`) runs `verifyFirebaseIdToken` (`worker/src/firebase.ts:65`), checks `shared/access` via `extractMembers` + `deriveRecipient` (`worker/src/firebase.ts:149-164`), and reads `preferences/{recipientUid}` (`worker/src/index.ts:130`).
3. Worker builds a silent payload (`buildSilentSyncPayload`, `worker/src/firebase.ts:169`) and sends via FCM using `mintServiceAccountAccessToken` (`worker/src/firebase.ts:105`).
4. Partner device receives the ping in `ClingyMessagingService` (`app/src/main/java/app/clingy/data/ClingyMessagingService.kt:11`) and triggers `RemoteSyncEngine` (`app/src/main/java/app/clingy/data/RemoteSyncEngine.kt:28`).
5. `Agenda.noticeFor` (`app/src/main/java/app/clingy/notifications/AgendaNotice.kt:22`) decides locally whether to show a notification based on the recipient's `NotificationPreferences`.

## If you change this

- **Hits:** `PushRelayClient.kt`, `ClingyMessagingService.kt`, `SyncWorkers.kt`, `worker/src/index.ts`, `worker/src/firebase.ts`, `worker/test/worker.test.mjs`
- **Does not hit:** `Recurrence.kt`, `CalendarMonth.kt`, or `DuoScene.kt`

## Surfaces

| Surface | Role |
|---|---|
| `PushRelayClient` / `PushNotifyWorker` | sends authenticated relay request |
| `worker/src/index.ts` | verifies token, derives partner, dispatches silent FCM |
| `ClingyMessagingService` / `RemoteSyncEngine` | fetches fresh Firestore state and refreshes local surfaces |

## See

- Objects: [Sync state](../objects/schedule/sync-state.md), [Preferences](../objects/relationship/preferences.md), [Reminder notice](../objects/delivery/reminder-notice.md), [Widget snapshot](../objects/delivery/widget-snapshot.md)
- Source: [index.ts](../../worker/src/index.ts), [PushRelayClient.kt](../../app/src/main/java/app/clingy/data/PushRelayClient.kt)

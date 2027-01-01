# Change-Impact Index (`effects/`)

Catalog only: "if you are changing X, open these cards first." Do not copy waterfalls here; if this table disagrees with a card, fix the card.

## Inside the repository

| If you are changing... | Open these object cards | Open these process cards |
|---|---|---|
| Activity fields, validation, or RF02 write permissions | [activity](../objects/schedule/activity.md), [sync-state](../objects/schedule/sync-state.md) | [sync-and-conflict](../processes/sync-and-conflict.md) |
| Recurrence rules, exceptions, or "this and following" split | [recurrence](../objects/schedule/recurrence.md), [activity](../objects/schedule/activity.md) | [recurrence-split](../processes/recurrence-split.md), [reminder-reconcile](../processes/reminder-reconcile.md) |
| Couple timezone (`zoneId`), `sinceDate`, or partner names | [home-space](../objects/relationship/home-space.md), [calendar-projection](../objects/schedule/calendar-projection.md), [widget-snapshot](../objects/delivery/widget-snapshot.md) | [reminder-reconcile](../processes/reminder-reconcile.md) |
| Today / Calendar screen states or filters | [calendar-projection](../objects/schedule/calendar-projection.md), [activity](../objects/schedule/activity.md) | [verify-and-release](../processes/verify-and-release.md) |
| Notification toggles, `fcmToken`, or lock-screen privacy | [preferences](../objects/relationship/preferences.md), [reminder-notice](../objects/delivery/reminder-notice.md) | [push-relay](../processes/push-relay.md), [reminder-reconcile](../processes/reminder-reconcile.md) |
| Glance widgets (`TodayWidget`, `UsWidget`) or logout cache wipe | [widget-snapshot](../objects/delivery/widget-snapshot.md), [home-space](../objects/relationship/home-space.md) | [sync-and-conflict](../processes/sync-and-conflict.md) |
| Cloudflare Worker relay or silent FCM payload | [preferences](../objects/relationship/preferences.md), [reminder-notice](../objects/delivery/reminder-notice.md), [home-space](../objects/relationship/home-space.md) | [push-relay](../processes/push-relay.md) |
| Signed APK update channel (`AppUpdates.kt`, `updates.ts`, `release.yml`) | [app-update](../objects/delivery/app-update.md) | [verify-and-release](../processes/verify-and-release.md) |
| `DuoScene`, `DuoPalette`, `hug_duo.png`, or typography | [duo-scene](../objects/companions/duo-scene.md) | [verify-and-release](../processes/verify-and-release.md) |
| M4 RF09 synced gestures (`gestures/{id}`, `companions/Gestures.kt`, Cheer, Goodnight) | [pets-and-gestures](../objects/companions/pets-and-gestures.md), [duo-scene](../objects/companions/duo-scene.md), [preferences](../objects/relationship/preferences.md) | [push-relay](../processes/push-relay.md), [verify-and-release](../processes/verify-and-release.md) |
| M4 RF08 Wardrobe, `pets/{uid}`, or Pets widget | [pets-and-gestures](../objects/companions/pets-and-gestures.md) *(ghost)*, [duo-scene](../objects/companions/duo-scene.md) | [verify-and-release](../processes/verify-and-release.md) |

## External consumers pointing into this repo

- None reported at Slice 0 audit (`2027-01-01`). Record any future external scripts, cron jobs, or sibling repos here and on the target card.

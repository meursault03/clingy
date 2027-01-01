---
type: object
cluster: companions
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/companions/Gestures.kt
description: RF09 gestures (live: companions/Gestures.kt + gestures/{id}) and RF08 pets/wardrobe (ghost)
---

# Gestures (`live`, RF09) & Pets/Wardrobe (`ghost`, RF08)

Synced gestures (**Hug**, **Poke**, **Surprise**, **Cheer**, **Goodnight**) are **live** in `app.clingy.companions` and `gestures/{id}`. Customizable pets (`pets/{uid}`), Wardrobe UI, and the Glance **Pets** widget remain **ghost** (RF08, not wired yet).

## Why this shape

`app.clingy.companions` is pure Kotlin (zero Android/Compose/Firebase imports, enforced by `ArchitectureTest`). Immutable `gestures/{id}` documents keyed by caller-generated `UUID` make network retries idempotent, while DataStore-backed `seenGestureIds` guarantees no replay after reconnect or sign-out wipe.

## Shape

- **Live (RF09)**:
  - Pure domain: `GestureKind`, `GestureActor`, `GestureEvent`, `CompanionMood`, `CompanionState`, `isSleepingActive`, `resolveCompanionState`, `cheeredOccurrenceRefs` in `app/src/main/java/app/clingy/companions/Gestures.kt`.
  - Firestore `gestures/{gestureId}`: immutable create-only (`from == request.auth.uid`, `to != from`, both in `allowedMembers()`, `CHEER` requires non-blank `occurrenceRef`), read by couple members (`firestore.rules`).
  - Worker relay: `ALLOWED_KINDS` includes `"gesture"` with silent zero-PII FCM wakeup (`eventId = "gesture:<uuid>"`).
  - Adapters & UI: `GestureMapper` (`ActivityDto.kt`), `WidgetSnapshotStore` `seen_gesture_ids`, `FirebaseAgendaGateway` / `LocalAgendaGateway`, `ReminderReceiver.postAffection`, `SettingsScreen` `pref_affection` toggle, `DuoScene` sleeping & one-shot reactions (reduced-motion safe, preserves 4 cat whiskers and mouthless cat), `UsScreen` 4-action strip, completed `ActivityRow` `Cheer`.
- **Ghost (RF08)**:
  - `pets/{uid}` (`species`, `eyeStyle`, `outfit`), Wardrobe screen (`references/figma/wardrobe.png`), and Glance `PetsWidget` are spec-only today.

Citations: `app/src/main/java/app/clingy/companions/Gestures.kt:1`, `app/src/main/java/app/clingy/data/ActivityDto.kt:272`, `firestore.rules:204`, `firestore.rules:289`, `worker/src/index.ts:35`

## Connected to

- **owns:** `GestureEvent`, `CompanionState`, `gestures/{id}`
- **owned-by:** [Home space](../relationship/home-space.md) (`allowedMembers()`, couple `zoneId` for morning wake)
- **joins:** [Duo scene](duo-scene.md), [Preferences](../relationship/preferences.md) (`notifyAffection`), [Reminder notice](../delivery/reminder-notice.md)
- **looks-like-but-is-not:** [Duo scene](duo-scene.md) (renders the illustration and overlays; `Gestures.kt` owns the mood/replay rules)

## If you change this

- **Hits:** `Gestures.kt`, `ActivityDto.kt` (`GestureMapper`), `firestore.rules` + `firebase-tests/firestore.rules.test.mjs`, `worker/src/index.ts` + `worker/test/worker.test.mjs`, `FirebaseAgendaGateway.kt`, `AgendaModel.kt`, `UsScreen.kt`, `DuoScene.kt`, `CompanionsTest.kt`
- **Does not hit:** `Recurrence.kt`, `CalendarMonth.kt`, or `AppUpdates.kt`

## Surfaces

| Surface | Role |
|---|---|
| `UsScreen` / `DuoScene` | sends `HUG`/`POKE`/`SURPRISE`/`GOODNIGHT`, plays one-shot partner reaction & sleep pose |
| `Today` / `CalendarScreen` (`ActivityRow`) | sends `CHEER` and displays partner cheer badge on completed occurrences |
| `SettingsScreen` | toggles `notifyAffection` (`preferences/{uid}`) |
| `worker/src/index.ts` | relays silent `"gesture"` FCM signal |

## See

- Source: [Gestures.kt](../../../app/src/main/java/app/clingy/companions/Gestures.kt), [CompanionsTest.kt](../../../app/src/test/java/app/clingy/CompanionsTest.kt)
- Spec: [PRODUCT.md](../../../docs/PRODUCT.md), [DELIVERY.md](../../../docs/DELIVERY.md)

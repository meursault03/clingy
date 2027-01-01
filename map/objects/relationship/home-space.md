---
type: object
cluster: relationship
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/relationship/Relationship.kt
description: HomeSpace, CoupleNames, days-together rules, and shared/home + shared/access docs
---

# Home Space (`HomeSpace` / `CoupleNames`)

Product "Couple space / Us counter" is modeled by `HomeSpace` and `CoupleNames` in pure Kotlin and persisted in Firestore at `shared/home`, gated by the allowlist in `shared/access`.

## Why this shape

Both phones share one canonical `zoneId` (IANA, default `America/Fortaleza`) so day rollovers and the days-together counter stay synchronized across devices. Authorization lives in `shared/access` (read-only to clients, provisioned out-of-band) so authentication alone never grants access.

## Shape

- `HomeSpace` (`sinceDate?`, `zoneId`, `names: CoupleNames`), `daysTogether(clock)`, `validateSinceDate`, `validateDisplayName`, `extractFirstName`.
- Firestore `shared/home`: editable by both allowed UIDs (`sinceDate`, `zoneId`, `names`, `updatedAt`).
- Firestore `shared/access`: client read-only allowlist of the two couple UIDs; mapped to `Participant.FIRST` / `SECOND` by `MemberDirectory`.

Citations: `app/src/main/java/app/clingy/relationship/Relationship.kt:14-54`, `app/src/main/java/app/clingy/data/ActivityDto.kt:17`, `firestore.rules:204-212`

## Connected to

- **owns:** `CoupleNames`, `zoneId`, `sinceDate`
- **owned-by:** Couple workspace (`shared/home` + `shared/access`)
- **joins:** [Activity](../schedule/activity.md), [Calendar projection](../schedule/calendar-projection.md), [Widget snapshot](../delivery/widget-snapshot.md), [Duo scene](../companions/duo-scene.md)
- **looks-like-but-is-not:** [Preferences](preferences.md) (`preferences/{uid}` is strictly per-user, whereas `shared/home` is shared)

## If you change this

- **Hits:** `UsScreen.kt`, `SettingsScreen.kt`, `UsWidget.kt`, `FirebaseAgendaGateway.kt`, `firestore.rules` + `firebase-tests/firestore.rules.test.mjs`, `worker/src/firebase.ts` (`extractMembers`)
- **Does not hit:** `Recurrence.kt` expansion math (only the "today" anchor date shifts with `zoneId`)

## Surfaces

| Surface | Role |
|---|---|
| `UsScreen` / `SettingsScreen` | reads / edits `sinceDate`, `zoneId`, `CoupleNames` |
| `UsWidget` / `TodayWidget` | reads cached `HomeSpace` from `WidgetSnapshotStore` |
| `worker/src/firebase.ts` | reads `shared/access` to authorize caller and derive partner UID |

## See

- Source: [Relationship.kt](../../../app/src/main/java/app/clingy/relationship/Relationship.kt)
- Rules: [firestore.rules](../../../firestore.rules)
- Spec: [ARCHITECTURE.md](../../../docs/ARCHITECTURE.md)

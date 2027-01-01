---
type: object
cluster: schedule
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/schedule/Agenda.kt
description: Activity domain model (Entry, Draft, Agenda) and activities/{id} Firestore doc
---

# Activity (`Entry` / `Draft` / `Agenda`)

Product "Activity" is modeled in pure Kotlin as `Draft` (editable payload), `Entry` (versioned persisted record), and `Agenda` (in-memory collection), persisted in Firestore as `activities/{activityId}`.

## Why this shape

Separating `Draft` from `Entry` lets the editor validate and preserve unsaved drafts across conflicts without mutating committed revisions. Civil dates (`LocalDate`, `LocalTime`) stay decoupled from audit instants (`Instant`) so couple-timezone rollovers never corrupt stored dates.

## Shape

- `Participant` (`FIRST`, `SECOND`, `BOTH`), `Issue`, `Draft`, `Entry`, `Agenda` in pure Kotlin (zero Android/Firebase imports).
- Firestore `activities/{activityId}`: client-generated ID, `title` (1–160 trimmed), immutable `createdBy`, `participants` (1–2 allowed UIDs), optional `date`/`start`/`endDate`/`end`/`repeat`, `zoneId`, `completed`, monotonic `revision`, `updatedAt`, optional `deletedAt`.
- Writes are authorized against *stored* `participants` (RF02), even when attempting to reassign.

Citations: `app/src/main/java/app/clingy/schedule/Agenda.kt:10-84`, `app/src/main/java/app/clingy/data/ActivityDto.kt:56`, `firestore.rules:227`

## Connected to

- **owns:** [Recurrence](recurrence.md) (`repeat` rule and `exceptions/{originalDate}` subcollection)
- **owned-by:** [Home space](../relationship/home-space.md) (couple `zoneId` and `MemberDirectory` UID mapping)
- **joins:** [Calendar projection](calendar-projection.md), [Sync state](sync-state.md), [Reminder notice](../delivery/reminder-notice.md), [Widget snapshot](../delivery/widget-snapshot.md)
- **looks-like-but-is-not:** `Occurrence` in [Recurrence](recurrence.md) (a projected day instance, not a stored activity doc)

## If you change this

- **Hits:** `ActivityMapper` (`ActivityDto.kt`), `firestore.rules` + `firebase-tests/firestore.rules.test.mjs`, `FirebaseAgendaGateway`, `LocalAgendaGateway`, `ActivityEditor`, `AgendaModel`
- **Does not hit:** `DuoScene` or `UsWidget` (they read `HomeSpace`, not individual activity fields)

## Surfaces

| Surface | Role |
|---|---|
| `AgendaModel` / `ActivityEditor` | reads / writes via `AgendaGateway` |
| `FirebaseAgendaGateway` / `LocalAgendaGateway` | reads / writes |
| `TodayWidget` / `ReminderScheduler` | reads projected `Occurrence`s |
| `firestore.rules` | enforces schema, revision monotonicity, and RF02 write permissions |

## See

- Source: [Agenda.kt](../../../app/src/main/java/app/clingy/schedule/Agenda.kt)
- Mapper & Rules: [ActivityDto.kt](../../../app/src/main/java/app/clingy/data/ActivityDto.kt), [firestore.rules](../../../firestore.rules)
- Spec: [ARCHITECTURE.md](../../../docs/ARCHITECTURE.md)

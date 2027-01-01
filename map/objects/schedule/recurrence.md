---
type: object
cluster: schedule
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/schedule/Recurrence.kt
description: RecurrenceRule, SeriesException, Occurrence expansion, and atomic SplitPlan
---

# Recurrence (`RecurrenceRule` / `SeriesException` / `Occurrence`)

Product "Recurring activity / occurrence" is modeled by `RecurrenceRule`, `SeriesException`, `Occurrence`, and `SplitPlan`, persisted as optional `repeat` on `activities/{id}` plus `activities/{id}/exceptions/{originalDate}`.

## Why this shape

Series are never materialized into infinite documents; `expandEntry` projects only the visible window while pulling in multi-day events that started earlier and exceptions moved into the window. Keying exceptions by `originalDate` (`YYYY-MM-DD`) preserves identity even after an occurrence is moved to another day.

## Shape

- `RecurrenceFrequency` (`DAILY`, `WEEKLY`, `MONTHLY`, `YEARLY`), `EditScope` (`THIS_ONLY`, `THIS_AND_FOLLOWING`, `ENTIRE_SERIES`), `RecurrenceRule`, `SeriesException`, `Occurrence`, `SplitPlan`.
- Non-existent calendar dates (Jan 31 in Feb, Feb 29 in non-leap years) are skipped.
- Firestore reads exceptions across series via `collectionGroup("exceptions")`; 0.2.0 docs without `repeat` remain valid.

Citations: `app/src/main/java/app/clingy/schedule/Recurrence.kt:13-100`, `app/src/main/java/app/clingy/data/ActivityDto.kt:147`, `firestore.rules:243`, `firestore.rules:266`

## Connected to

- **owns:** `Occurrence` projections, `SplitPlan`
- **owned-by:** [Activity](activity.md) (`activities/{activityId}`)
- **joins:** [Calendar projection](calendar-projection.md), [Sync state](sync-state.md), [Reminder notice](../delivery/reminder-notice.md)
- **looks-like-but-is-not:** `Entry` in [Activity](activity.md) (the parent series template, not a single day's occurrence)

## If you change this

- **Hits:** `ExceptionMapper` (`ActivityDto.kt`), `firestore.rules` (subcollection + `collectionGroup` + mixed-version `repeat` guard), `FirebaseAgendaGateway`, `LocalAgendaGateway`, `AgendaModel` scope dialogs
- **Does not hit:** `HomeSpace` or Cloudflare Worker relay (`worker/src/` does not inspect recurrence rules)

## Surfaces

| Surface | Role |
|---|---|
| `Today` / `CalendarScreen` | reads expanded `Occurrence`s |
| `ActivityEditor` / `AgendaModel` | writes single exceptions or triggers `SplitPlan` |
| `ReminderScheduler` | reads upcoming `Occurrence`s to schedule/cancel alarms |

## See

- Source: [Recurrence.kt](../../../app/src/main/java/app/clingy/schedule/Recurrence.kt)
- Rules: [firestore.rules](../../../firestore.rules)
- Spec: [ARCHITECTURE.md](../../../docs/ARCHITECTURE.md)

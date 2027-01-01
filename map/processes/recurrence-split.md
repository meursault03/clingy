---
type: process
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
description: Windowed recurrence expansion, single-occurrence exception writes, and atomic series split
consumes: [../objects/schedule/activity.md, ../objects/schedule/recurrence.md, ../objects/relationship/home-space.md]
produces: [../objects/schedule/recurrence.md, ../objects/schedule/calendar-projection.md]
---

# recurrence-split

Expands recurring series into a bounded visible window and applies scoped edits (`THIS_ONLY`, `THIS_AND_FOLLOWING`, `ENTIRE_SERIES`) without materializing infinite documents.

## Input → Movement → Output

Takes a recurring `Entry`, its `SeriesException` map, a visible date window (or edit target + `EditScope`), and the couple `zoneId`. Pure domain functions either project `Occurrence`s for the window, write/override a single `exceptions/{originalDate}` doc, or compute an atomic `SplitPlan` that truncates the old series's `until` to the prior occurrence and creates a successor series. Outputs updated `Occurrence`s and reconciled Firestore series/exception documents.

## Why this shape

Materializing every future date explodes Firestore reads/writes and breaks open-ended routines. Validating future exceptions before splitting prevents orphaned or conflicting overrides when changing a series mid-stream.

## Steps

1. `expandEntry` and `generateDatesInWindow` (`app/src/main/java/app/clingy/schedule/Recurrence.kt:100-180`) project occurrences across the visible window, pulling in multi-day starts and moved exceptions while skipping non-existent dates (31st/Feb 29).
2. On user edit/delete of a recurring item, `AgendaModel` prompts for `EditScope` (`app/src/main/java/app/clingy/schedule/Recurrence.kt:15`, `app/src/main/java/app/clingy/AgendaModel.kt:40`).
3. `THIS_ONLY` writes `activities/{id}/exceptions/{originalDate}` (keyed by original date even if moved) validated by `firestore.rules:243`.
4. `THIS_AND_FOLLOWING` computes `SplitPlan` (`app/src/main/java/app/clingy/schedule/Recurrence.kt:92`, `previousOccurrenceDate` at line 275) and commits truncated old series + new successor series atomically in `FirebaseAgendaGateway`.
5. `AgendaModel` re-projects `TodayState` / `CalendarState` and calls [reminder-reconcile](reminder-reconcile.md) so moved/skipped occurrences cancel old alarms.

## If you change this

- **Hits:** `Recurrence.kt`, `ExceptionMapper` (`ActivityDto.kt`), `firestore.rules` + `firebase-tests/firestore.rules.test.mjs`, `FirebaseAgendaGateway.kt`, `LocalAgendaGateway.kt`, `AgendaModel.kt`
- **Does not hit:** `worker/src/`, `UsScreen.kt`, or `DuoScene.kt`

## Surfaces

| Surface | Role |
|---|---|
| `ActivityEditor` / `AgendaModel` | collects `EditScope` and triggers exception or split |
| `Recurrence.kt` | pure domain expansion and `SplitPlan` math |
| `firestore.rules` | enforces series + individual occurrence RF02 authorization |

## See

- Objects: [Activity](../objects/schedule/activity.md), [Recurrence](../objects/schedule/recurrence.md), [Calendar projection](../objects/schedule/calendar-projection.md)
- Source: [Recurrence.kt](../../app/src/main/java/app/clingy/schedule/Recurrence.kt)

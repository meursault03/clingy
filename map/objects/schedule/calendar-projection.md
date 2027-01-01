---
type: object
cluster: schedule
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/schedule/CalendarMonth.kt
description: AgendaFilter, CalendarMonthGrid, and exhaustive TodayState/CalendarState UI states
---

# Calendar Projection (`CalendarMonthGrid` / `TodayState` / `CalendarState`)

Product "Today & Calendar views" combine pure Kotlin projections (`AgendaFilter`, `CalendarDayCell`, `CalendarMonthGrid`) with exhaustive sealed UI states (`TodayState`, `CalendarState`, `Screen`) in `AgendaModel`.

## Why this shape

Exhaustive `sealed interface` states (`Loading`, `OfflineNoCache`, `Empty`, `Error`, `Content`) force Compose screens to handle every lifecycle branch at compile time. Filtering (`ALL`, `FIRST`, `SECOND`) always preserves `BOTH` (`Together`) items so shared plans never disappear when viewing one partner's filter.

## Shape

- Pure domain: `AgendaFilter`, `Agenda.occurrencesOn`, `Agenda.anytimeOccurrences`, `CalendarDayCell`, `CalendarMonthGrid`, `buildMonthGrid`.
- ViewModel states: `AppTab` (`TODAY`, `CALENDAR`, `US`), `TodayState`, `CalendarState`, `Editor`, `Screen` in `AgendaModel.kt`.
- Open items sort before completed; `Anytime` (dateless/timeless) stays separated; day rollover uses injected `Clock` + `home.zoneId` (0-arg `LocalDate.now()` banned by `detekt.yml`).

Citations: `app/src/main/java/app/clingy/schedule/CalendarMonth.kt:7-58`, `app/src/main/java/app/clingy/AgendaModel.kt:22-118`, `detekt.yml:1`

## Connected to

- **owns:** `CalendarDayCell`, `CalendarMonthGrid`, `TodayState`, `CalendarState`
- **owned-by:** `AgendaModel` (`StateFlow<Screen>`)
- **joins:** [Activity](activity.md), [Recurrence](recurrence.md), [Home space](../relationship/home-space.md)
- **looks-like-but-is-not:** [Widget snapshot](../delivery/widget-snapshot.md) (persisted DataStore summary for Glance, independent of live `AgendaModel`)

## If you change this

- **Hits:** `Today.kt`, `CalendarScreen.kt`, `AgendaModelTest.kt`, `ScreenshotTest.kt` (Roborazzi baselines)
- **Does not hit:** `firestore.rules` or `worker/src/` (projections are purely client-side)

## Surfaces

| Surface | Role |
|---|---|
| `Today.kt` / `CalendarScreen.kt` | reads `StateFlow<Screen>` via exhaustive `when` |
| `AgendaModel` | computes projections from `Agenda` + `Clock` + `home.zoneId` |
| `ArchitectureTest` / `detektDebug` | enforces pure domain imports and bans 0-arg `now()` |

## See

- Source: [CalendarMonth.kt](../../../app/src/main/java/app/clingy/schedule/CalendarMonth.kt), [AgendaModel.kt](../../../app/src/main/java/app/clingy/AgendaModel.kt)
- Guardrails: [detekt.yml](../../../detekt.yml)

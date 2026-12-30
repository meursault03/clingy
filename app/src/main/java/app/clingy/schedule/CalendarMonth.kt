package app.clingy.schedule

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

enum class AgendaFilter { ALL, FIRST, SECOND }

fun Participant.matches(filter: AgendaFilter): Boolean = when (filter) {
    AgendaFilter.ALL -> true
    AgendaFilter.FIRST -> this == Participant.FIRST || this == Participant.TOGETHER
    AgendaFilter.SECOND -> this == Participant.SECOND || this == Participant.TOGETHER
}

fun Agenda.filtered(filter: AgendaFilter): Agenda = when (filter) {
    AgendaFilter.ALL -> this
    AgendaFilter.FIRST, AgendaFilter.SECOND -> {
        val keptIds = mutableSetOf<UUIDKey>()
        val keptEntries = entries.filter { entry ->
            val keep = entry.details.participant.matches(filter) ||
                exceptions.any { ex ->
                    ex.seriesId == entry.id &&
                        !ex.skipped &&
                        ex.overrideDetails?.participant?.matches(filter) == true
                }
            if (keep) keptIds += entry.id
            keep
        }
        val keptExceptions = exceptions.filter { it.seriesId in keptIds }
        Agenda(keptEntries, keptExceptions)
    }
}

private typealias UUIDKey = java.util.UUID

fun Occurrence.matches(filter: AgendaFilter): Boolean = effectiveDetails.participant.matches(filter)

fun Agenda.occurrencesOn(day: LocalDate, filter: AgendaFilter): List<Occurrence> =
    filtered(filter).occurrencesOn(day).filter { it.matches(filter) }

fun Agenda.anytimeOccurrences(filter: AgendaFilter): List<Occurrence> =
    filtered(filter).anytimeOccurrences().filter { it.matches(filter) }

data class CalendarDayCell(
    val date: LocalDate,
    val inMonth: Boolean,
    val activityCount: Int,
    val hasTogether: Boolean,
    val hasOpen: Boolean
)

data class CalendarMonthGrid(
    val month: YearMonth,
    val weekdayHeaders: List<DayOfWeek>,
    val weeks: List<List<CalendarDayCell>>
)

fun buildMonthGrid(
    month: YearMonth,
    agenda: Agenda,
    filter: AgendaFilter = AgendaFilter.ALL,
    firstDayOfWeek: DayOfWeek = DayOfWeek.SUNDAY
): CalendarMonthGrid {
    val scoped = agenda.filtered(filter)
    val headers = (0L..6L).map { firstDayOfWeek.plus(it) }
    val firstOfMonth = month.atDay(1)
    val offset = ((firstOfMonth.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7
    val gridStart = firstOfMonth.minusDays(offset.toLong())

    val lastOfMonth = month.atEndOfMonth()
    val trailingOffset = (6 - (((lastOfMonth.dayOfWeek.value - firstDayOfWeek.value) + 7) % 7))
    val gridEnd = lastOfMonth.plusDays(trailingOffset.toLong())

    val expanded = scoped.occurrencesIn(gridStart, gridEnd).filter { it.matches(filter) }

    val cells = mutableListOf<CalendarDayCell>()
    var cursor = gridStart
    while (!cursor.isAfter(gridEnd)) {
        val dayOccurrences = expanded.filter { it.occursOn(cursor) }
        cells += CalendarDayCell(
            date = cursor,
            inMonth = YearMonth.from(cursor) == month,
            activityCount = dayOccurrences.size,
            hasTogether = dayOccurrences.any { it.effectiveDetails.participant == Participant.TOGETHER },
            hasOpen = dayOccurrences.any { !it.completed }
        )
        cursor = cursor.plusDays(1)
    }

    return CalendarMonthGrid(
        month = month,
        weekdayHeaders = headers,
        weeks = cells.chunked(7)
    )
}

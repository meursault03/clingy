package app.clingy.schedule

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

enum class AgendaFilter { ALL, FIRST, SECOND }

fun Agenda.filtered(filter: AgendaFilter): Agenda = when (filter) {
    AgendaFilter.ALL -> this
    AgendaFilter.FIRST -> Agenda(
        entries.filter { it.details.participant == Participant.FIRST || it.details.participant == Participant.TOGETHER }
    )
    AgendaFilter.SECOND -> Agenda(
        entries.filter { it.details.participant == Participant.SECOND || it.details.participant == Participant.TOGETHER }
    )
}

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

    val cells = mutableListOf<CalendarDayCell>()
    var cursor = gridStart
    while (!cursor.isAfter(gridEnd)) {
        val dayEntries = scoped.on(cursor)
        cells += CalendarDayCell(
            date = cursor,
            inMonth = YearMonth.from(cursor) == month,
            activityCount = dayEntries.size,
            hasTogether = dayEntries.any { it.details.participant == Participant.TOGETHER },
            hasOpen = dayEntries.any { !it.completed }
        )
        cursor = cursor.plusDays(1)
    }

    return CalendarMonthGrid(
        month = month,
        weekdayHeaders = headers,
        weeks = cells.chunked(7)
    )
}

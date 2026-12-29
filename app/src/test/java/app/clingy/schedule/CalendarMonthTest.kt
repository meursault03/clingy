package app.clingy.schedule

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarMonthTest {
    @Test fun respectsFirstDayOfWeekHeadersAndFullWeeks() {
        val dec2026 = YearMonth.of(2026, 12)
        val sunGrid = buildMonthGrid(dec2026, Agenda(), firstDayOfWeek = DayOfWeek.SUNDAY)
        assertEquals(DayOfWeek.SUNDAY, sunGrid.weekdayHeaders.first())
        assertEquals(LocalDate.of(2026, 11, 29), sunGrid.weeks.first().first().date)
        assertFalse(sunGrid.weeks.first().first().inMonth)
        assertEquals(LocalDate.of(2027, 1, 2), sunGrid.weeks.last().last().date)
        assertTrue(sunGrid.weeks.all { it.size == 7 })

        val monGrid = buildMonthGrid(dec2026, Agenda(), firstDayOfWeek = DayOfWeek.MONDAY)
        assertEquals(DayOfWeek.MONDAY, monGrid.weekdayHeaders.first())
        assertEquals(LocalDate.of(2026, 11, 30), monGrid.weeks.first().first().date)
    }

    @Test fun handlesLeapAndNonLeapFebruary() {
        val feb2028 = buildMonthGrid(YearMonth.of(2028, 2), Agenda(), firstDayOfWeek = DayOfWeek.SUNDAY)
        assertTrue(feb2028.weeks.flatten().any { it.date == LocalDate.of(2028, 2, 29) && it.inMonth })

        val feb2026 = buildMonthGrid(YearMonth.of(2026, 2), Agenda(), firstDayOfWeek = DayOfWeek.SUNDAY)
        assertEquals(4, feb2026.weeks.size)
        assertFalse(feb2026.weeks.flatten().any { it.date.monthValue == 2 && it.date.dayOfMonth == 29 })
    }

    @Test fun overnightEventsAndPersonFiltersIncludeTogether() {
        val startDay = LocalDate.of(2026, 12, 29)
        val nextDay = LocalDate.of(2026, 12, 30)
        val agenda = Agenda(
            listOf(
                Entry(Draft("Solo A", Participant.FIRST, startDay, LocalTime.of(9, 0)), Participant.FIRST),
                Entry(Draft("Solo B", Participant.SECOND, startDay, LocalTime.of(11, 0)), Participant.SECOND),
                Entry(
                    Draft(
                        "Movie marathon",
                        Participant.TOGETHER,
                        startDay,
                        LocalTime.of(23, 0),
                        LocalTime.of(1, 30),
                        nextDay
                    ),
                    Participant.FIRST,
                    completed = false
                )
            )
        )

        val all = buildMonthGrid(YearMonth.of(2026, 12), agenda, AgendaFilter.ALL)
        val allDec29 = all.weeks.flatten().single { it.date == startDay }
        val allDec30 = all.weeks.flatten().single { it.date == nextDay }
        assertEquals(3, allDec29.activityCount)
        assertTrue(allDec29.hasTogether)
        assertEquals(1, allDec30.activityCount)
        assertTrue(allDec30.hasTogether)

        val firstOnly = agenda.filtered(AgendaFilter.FIRST).on(startDay).map { it.details.title }
        assertEquals(listOf("Solo A", "Movie marathon"), firstOnly)

        val secondOnly = agenda.filtered(AgendaFilter.SECOND).on(startDay).map { it.details.title }
        assertEquals(listOf("Solo B", "Movie marathon"), secondOnly)
    }
}

package app.clingy.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurrenceTest {
    private val at = Instant.parse("2030-03-01T12:00:00Z")

    @Test fun weeklyMonWedThroughSemesterGeneratesExactOccurrences() {
        val start = LocalDate.of(2030, 3, 4) // Monday
        val semesterEnd = LocalDate.of(2030, 6, 26) // Wednesday (inclusive)
        val rule = RecurrenceRule(
            frequency = RecurrenceFrequency.WEEKLY,
            interval = 1,
            weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            until = semesterEnd
        )
        val agenda = Agenda().save(
            Draft("Calculus class", Participant.FIRST, start, LocalTime.of(8, 0), repeat = rule),
            at = at
        )
        val all = agenda.occurrencesIn(LocalDate.of(2030, 3, 1), LocalDate.of(2030, 7, 31))
        assertTrue(all.all { it.effectiveDetails.date!!.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY) })
        assertEquals(start, all.first().originalDate)
        assertEquals(semesterEnd, all.last().originalDate)
        // 16 weeks * 2 + final week Mon/Wed = 34
        assertEquals(34, all.size)
        // After inclusive end date returns empty
        assertTrue(agenda.occurrencesOn(semesterEnd.plusDays(1)).isEmpty())
    }

    @Test fun completingAndEditingOneOccurrenceDoesNotAffectSeries() {
        val start = LocalDate.of(2030, 3, 4)
        val wed = LocalDate.of(2030, 3, 6)
        val nextMon = LocalDate.of(2030, 3, 11)
        val rule = RecurrenceRule(RecurrenceFrequency.WEEKLY, 1, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY))
        var agenda = Agenda().save(Draft("Study", Participant.TOGETHER, start, LocalTime.of(14, 0), repeat = rule), at = at)

        val wedOcc = agenda.occurrencesOn(wed).single()
        agenda = agenda.completeOccurrence(wedOcc, true, at)
        assertTrue(agenda.occurrencesOn(wed).single().completed)
        assertFalse(agenda.occurrencesOn(start).single().completed)
        assertFalse(agenda.occurrencesOn(nextMon).single().completed)

        // Move Wednesday occurrence to Thursday
        val thursday = LocalDate.of(2030, 3, 7)
        val movedOverride = wedOcc.effectiveDetails.copy(title = "Moved study", date = thursday, start = LocalTime.of(16, 0))
        val existingEx = agenda.findException(wedOcc.entry.id, wed)!!
        agenda = agenda.upsertException(existingEx.copy(overrideDetails = movedOverride, revision = existingEx.nextRevision()))

        assertTrue(agenda.occurrencesOn(wed).isEmpty())
        val thuOcc = agenda.occurrencesOn(thursday).single()
        assertEquals("Moved study", thuOcc.effectiveDetails.title)
        assertTrue(thuOcc.completed)
        assertTrue(thuOcc.isMoved)
        assertEquals("Study", agenda.occurrencesOn(nextMon).single().effectiveDetails.title)
    }

    @Test fun skippedOccurrenceIsHiddenWithoutAffectingOtherDates() {
        val start = LocalDate.of(2030, 3, 4)
        val rule = RecurrenceRule(RecurrenceFrequency.DAILY, 1)
        var agenda = Agenda().save(Draft("Walk", Participant.TOGETHER, start, LocalTime.of(18, 0), repeat = rule), at = at)
        val series = agenda.entries.single()
        val skippedDate = start.plusDays(2)
        agenda = agenda.upsertException(SeriesException(series.id, skippedDate, skipped = true))

        assertEquals(1, agenda.occurrencesOn(start.plusDays(1)).size)
        assertTrue(agenda.occurrencesOn(skippedDate).isEmpty())
        assertEquals(1, agenda.occurrencesOn(start.plusDays(3)).size)
    }

    @Test fun splitSeriesThisAndFollowingMigratesFutureExceptions() {
        val start = LocalDate.of(2030, 3, 4)
        val rule = RecurrenceRule(RecurrenceFrequency.WEEKLY, 1, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY))
        var agenda = Agenda().save(Draft("Morning run", Participant.TOGETHER, start, LocalTime.of(7, 0), repeat = rule), at = at)
        val series = agenda.entries.single()

        val pastDate = LocalDate.of(2030, 3, 6)
        val splitDate = LocalDate.of(2030, 3, 18)
        val futureExDate = LocalDate.of(2030, 3, 25)
        agenda = agenda
            .upsertException(SeriesException(series.id, pastDate, completed = true))
            .upsertException(SeriesException(series.id, futureExDate, completed = true))

        val replacement = Draft(
            title = "Evening run",
            participant = Participant.TOGETHER,
            date = splitDate,
            start = LocalTime.of(19, 0),
            repeat = rule
        )
        val plan = agenda.splitSeries(series, splitDate, replacement, Participant.FIRST, at)
        agenda = agenda.applySplit(plan)

        assertEquals("Morning run", agenda.occurrencesOn(pastDate).single().effectiveDetails.title)
        assertTrue(agenda.occurrencesOn(pastDate).single().completed)
        assertEquals("Evening run", agenda.occurrencesOn(splitDate).single().effectiveDetails.title)
        assertEquals("Evening run", agenda.occurrencesOn(futureExDate).single().effectiveDetails.title)
        assertTrue(agenda.occurrencesOn(futureExDate).single().completed)
        assertEquals(LocalDate.of(2030, 3, 13), plan.truncatedOriginal?.details?.repeat?.until)
    }

    @Test fun january31AndFebruary29RecurrenceRulesSkipMissingDates() {
        val jan31 = LocalDate.of(2030, 1, 31)
        val monthly = Agenda().save(
            Draft("Rent", Participant.TOGETHER, jan31, LocalTime.of(9, 0), repeat = RecurrenceRule(RecurrenceFrequency.MONTHLY, 1)),
            at = at
        )
        val monthlyDates = monthly.occurrencesIn(LocalDate.of(2030, 1, 1), LocalDate.of(2030, 12, 31))
            .map { it.originalDate }
        assertEquals(
            listOf(
                LocalDate.of(2030, 1, 31),
                LocalDate.of(2030, 3, 31),
                LocalDate.of(2030, 5, 31),
                LocalDate.of(2030, 7, 31),
                LocalDate.of(2030, 8, 31),
                LocalDate.of(2030, 10, 31),
                LocalDate.of(2030, 12, 31)
            ),
            monthlyDates
        )

        val leapDay = LocalDate.of(2028, 2, 29)
        val yearly = Agenda().save(
            Draft("Leap anniversary", Participant.TOGETHER, leapDay, repeat = RecurrenceRule(RecurrenceFrequency.YEARLY, 1)),
            at = at
        )
        val yearlyDates = yearly.occurrencesIn(LocalDate.of(2028, 1, 1), LocalDate.of(2033, 12, 31))
            .map { it.originalDate }
        assertEquals(listOf(LocalDate.of(2028, 2, 29), LocalDate.of(2032, 2, 29)), yearlyDates)
    }

    @Test fun overnightRecurringActivityAppearsOnBothDates() {
        val start = LocalDate.of(2030, 3, 1)
        val agenda = Agenda().save(
            Draft(
                title = "Night shift",
                participant = Participant.FIRST,
                date = start,
                start = LocalTime.of(22, 0),
                end = LocalTime.of(2, 0),
                endDate = start.plusDays(1),
                repeat = RecurrenceRule(RecurrenceFrequency.DAILY, 2)
            ),
            at = at
        )
        assertEquals(1, agenda.occurrencesOn(start).size)
        assertEquals(1, agenda.occurrencesOn(start.plusDays(1)).size)
        assertEquals(1, agenda.occurrencesOn(start.plusDays(2)).size)
    }

    @Test fun openItemsSortBeforeCompletedItems() {
        val day = LocalDate.of(2030, 3, 4)
        var agenda = Agenda()
            .save(Draft("Morning", Participant.FIRST, day, LocalTime.of(8, 0)))
            .save(Draft("Evening", Participant.TOGETHER, day, LocalTime.of(19, 30)))
        val morning = agenda.entries.first()
        agenda = agenda.complete(morning, true)

        val ordered = agenda.occurrencesOn(day)
        assertEquals(listOf("Evening", "Morning"), ordered.map { it.effectiveDetails.title })
    }

    @Test fun validationRejectsInvalidRecurrence() {
        val day = LocalDate.of(2030, 3, 4)
        assertEquals(
            Issue.REPEAT_DATE_REQUIRED,
            Draft("No date", repeat = RecurrenceRule(RecurrenceFrequency.DAILY, 1)).issue
        )
        assertEquals(
            Issue.REPEAT_INTERVAL,
            Draft("Zero", date = day, repeat = RecurrenceRule(RecurrenceFrequency.DAILY, 0)).issue
        )
        assertEquals(
            Issue.REPEAT_WEEKDAYS,
            Draft("No weekday", date = day, repeat = RecurrenceRule(RecurrenceFrequency.WEEKLY, 1, emptySet())).issue
        )
        assertEquals(
            Issue.REPEAT_UNTIL_ORDER,
            Draft("Bad until", date = day, repeat = RecurrenceRule(RecurrenceFrequency.DAILY, 1, until = day.minusDays(1))).issue
        )
    }

    @Test fun lateSplitKeepsHistoryAndDoesNotDuplicateStoredOverrides() {
        val start = LocalDate.of(2030, 1, 1)
        val day = start.plusDays(5000)
        val draft = Draft("Run", date = start, repeat = RecurrenceRule(RecurrenceFrequency.DAILY))
        val agenda = Agenda().save(draft, at = at)
        val occurrence = agenda.occurrencesOn(day).single()
        val edited = occurrence.effectiveDetails.copy(title = "Walk", repeat = draft.repeat)
        assertEquals(draft.copy(title = "Walk"), occurrence.seriesDraft(edited))
        val ex = SeriesException(occurrence.entry.id, day.plusDays(1),
            overrideDetails = occurrence.effectiveDetails.copy(date = day.plusDays(3)))
        val plan = agenda.upsertException(ex).splitSeries(occurrence.entry, day, edited, Participant.FIRST, at)
        val original = requireNotNull(plan.truncatedOriginal)
        assertEquals(day.minusDays(1), original.details.repeat?.until)
        val stored = Agenda(listOf(original, plan.successor), listOf(ex) + plan.migratedExceptions)
        assertEquals(2, stored.occurrencesOn(day.plusDays(3)).size)
        assertTrue(Agenda(listOf(original), listOf(ex)).occurrencesOn(day.plusDays(3)).isEmpty())
    }

    @Test fun undoUsesLatestRevisionAndStopsAfterAnotherEdit() {
        val day = LocalDate.of(2030, 6, 1)
        for (rule in listOf(null, RecurrenceRule(RecurrenceFrequency.DAILY))) {
            val agenda = Agenda().save(Draft("Guitar", date = day, repeat = rule))
            val initial = agenda.occurrencesOn(day).single()
            val done = agenda.completeOccurrence(initial, true)
            val updated = requireNotNull(done.completedVersion(initial, true))
            assertEquals(done.occurrencesOn(day).single(), updated)
            val undone = done.completeOccurrence(updated, false)
            assertFalse(undone.occurrencesOn(day).single().completed)
            assertNull(undone.completedVersion(initial, true))
        }
    }
}

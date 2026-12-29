package app.clingy.schedule

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AgendaTest {
    private val clock = Clock.fixed(Instant.parse("2030-01-02T01:00:00Z"), ZoneId.of("America/Fortaleza"))
    private val day = LocalDate.of(2030, 1, 1)
    private val movie = Draft(" Movie night ", Participant.TOGETHER, day, LocalTime.of(19, 30))

    @Test fun sharedLifecycle() {
        val agenda = Agenda().save(movie)
        val item = agenda.today(clock).single()
        assertEquals("Movie night", item.details.title)
        assertEquals(Participant.FIRST, item.creator)
        val edited = agenda.save(movie.copy(start = LocalTime.of(20, 0)), item)
        val changed = edited.entries.single()
        assertEquals(item.id, changed.id)
        assertEquals(LocalTime.of(20, 0), changed.details.start)
        val done = edited.complete(changed, true)
        assertTrue(done.entries.single().completed)
        assertEquals(edited, done.complete(done.entries.single(), false))
        assertTrue(edited.remove(changed).entries.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { edited.save(movie, item) }
    }

    @Test fun optionalFieldsAndOverlap() {
        val agenda = Agenda().save(movie).save(Draft("Any")).save(Draft("Day", date = day))
            .save(movie.copy(title = "Overlap")).save(movie.copy(date = null))
        assertEquals(listOf("Day", "Movie night", "Overlap"), agenda.today(clock).map { it.details.title })
        assertEquals(2, agenda.anytime.size)
        assertTrue(agenda.on(day.plusDays(1)).isEmpty())
        assertEquals(Issue.TITLE, Draft("  ").issue)
        assertEquals(Issue.TITLE, Draft("a".repeat(161)).issue)
        assertNull(Draft("a".repeat(160)).issue)
    }

    @Test fun invalidEndCanBeCorrectedWithExplicitDate() {
        val late = movie.copy(end = LocalTime.of(1, 0))
        assertEquals(Issue.START_REQUIRED, late.copy(start = null).issue)
        assertEquals(Issue.END_ORDER, late.issue)
        assertEquals(Issue.END_ORDER, movie.copy(end = movie.start).issue)
        assertThrows(IllegalArgumentException::class.java) { Agenda().save(late) }
        val next = day.plusDays(1)
        val fixed = late.copy(endDate = next)
        assertEquals(Issue.DATE_REQUIRED, fixed.copy(date = null).issue)
        assertEquals(Issue.END_REQUIRED, fixed.copy(end = null).issue)
        assertEquals(1, Agenda().save(fixed).on(next).size)
        assertTrue(Agenda().save(fixed.copy(end = LocalTime.MIDNIGHT)).on(next).isEmpty())
    }
}

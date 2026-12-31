package app.clingy

import app.clingy.schedule.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgendaModelTest {
    private val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
    private lateinit var model: AgendaModel
    private val screen get() = model.screen.value

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        model = AgendaModel(clock, Agenda())
    }

    @After fun teardown() {
        Dispatchers.resetMain()
    }

    @Test fun invalidDraftStaysOpenAndDeleteSupportsUndo() {
        val draft = Draft("Movie night", Participant.TOGETHER, screen.today, end = LocalTime.of(21, 0))
        model.edit(Editor(original = null, draft = draft))
        model.save()
        assertEquals(draft, screen.editor?.draft)
        assertTrue(screen.visible.isEmpty())
        model.edit(Editor(original = null, draft = draft.copy(start = LocalTime.of(19, 30))))
        model.save()
        val movie = screen.visible.single()
        model.complete(movie, true)
        val done = screen.visible.single()
        assertTrue(done.completed)
        model.complete(done, false)
        val reopened = screen.visible.single()
        assertFalse(reopened.completed)
        val editor = Editor(original = reopened, draft = reopened.details.copy(title = "Cinema"))
        model.edit(editor)
        model.save()
        val edited = screen.visible.single()
        assertEquals("Cinema", edited.details.title)
        assertEquals(movie.id, edited.id)
        model.edit(Editor(original = edited, draft = edited.details))
        model.delete()
        assertTrue(screen.visible.isEmpty())
        assertEquals("Cinema", screen.lastDeleted?.details?.title)
        model.undoLastDelete()
        assertEquals("Cinema", screen.visible.single().details.title)
    }

    @Test fun undatedActivityIsReachableAfterSave() {
        model.edit(Editor(original = null, draft = Draft("Read")))
        model.save()
        assertNull(screen.date)
        assertEquals("Read", screen.visible.single().details.title)
        model.show(screen.today)
        assertTrue(screen.visible.isEmpty())
        model.show(null)
        assertEquals(1, screen.visible.size)
    }

    @Test fun datePickerUtcConversionNeverShiftsNegativeTimeZones() {
        val sample = LocalDate.of(2026, 12, 29)
        val millis = localDateToUtcMillis(sample)
        assertEquals(sample, utcMillisToLocalDate(millis))
    }

    @Test fun todayRolloverUsesCoupleZoneAndPreservesCalendarDate() {
        val fortalezaClock = Clock.fixed(Instant.parse("2030-05-11T01:30:00Z"), ZoneOffset.UTC)
        val m = AgendaModel(fortalezaClock, Agenda())
        m.updateZoneId(ZoneId.of("America/Fortaleza"))
        // 01:30 UTC on May 11 is still May 10 22:30 in America/Fortaleza (UTC-3)
        assertEquals(LocalDate.of(2030, 5, 10), m.screen.value.today)

        val chosen = LocalDate.of(2030, 6, 15)
        m.openTab(AppTab.CALENDAR)
        m.show(chosen)
        assertEquals(chosen, m.screen.value.calendarDate)
        m.openTab(AppTab.TODAY)
        m.openTab(AppTab.CALENDAR)
        assertEquals(chosen, m.screen.value.calendarDate)
    }

    @Test fun todayAndCalendarScreenStatesCoverAllFiveSealedVariants() {
        val day = LocalDate.of(2030, 5, 10)
        val base = Screen(
            access = SpaceAccess.Authorized(Participant.FIRST),
            agenda = Agenda(),
            today = day,
            date = day,
            calendarDate = day
        )

        assertEquals(TodayState.Empty, base.todayState)
        assertEquals(CalendarState.Empty, base.calendarState)

        val loading = base.copy(loading = true)
        assertEquals(TodayState.Loading, loading.todayState)
        assertEquals(CalendarState.Loading, loading.calendarState)

        val offline = base.copy(loading = true, emptyCacheOffline = true)
        assertEquals(TodayState.OfflineNoCache, offline.todayState)
        assertEquals(CalendarState.OfflineNoCache, offline.calendarState)

        val errored = base.copy(loadError = true)
        assertEquals(TodayState.Error, errored.todayState)
        assertEquals(CalendarState.Error, errored.calendarState)

        val withEntry = base.copy(agenda = Agenda().save(Draft("Dinner", Participant.TOGETHER, day)))
        assertTrue(withEntry.todayState is TodayState.Content)
        assertTrue(withEntry.calendarState is CalendarState.Content)
        assertEquals(1, (withEntry.todayState as TodayState.Content).occurrences.size)
        assertEquals(1, (withEntry.calendarState as CalendarState.Content).occurrences.size)
    }

    @Test fun staleOccurrenceRetryOnlyDeletesSelectedDay() {
        val day = screen.today
        val draft = Draft("Run", date = day, repeat = RecurrenceRule(RecurrenceFrequency.DAILY))
        model = AgendaModel(clock, Agenda().save(draft))
        val initial = screen.agenda.occurrencesOn(day).single()
        model.completeOccurrence(initial, true)
        model.edit(Editor(initial.entry, initial, draft))
        model.delete(EditScope.THIS_ONLY)
        assertEquals(initial.target(), screen.conflict?.action?.target)
        model.reapplyConflict()
        assertNull(screen.conflict)
        assertTrue(screen.agenda.occurrencesOn(day).isEmpty())
        assertEquals(initial.entry.id, screen.agenda.occurrencesOn(day.plusDays(1)).single().entry.id)
    }

    @Test fun retryCannotTurnSingleDeletionIntoSeriesDeletion() {
        val day = screen.today
        val one = Entry(Draft("Walk", date = day), Participant.FIRST)
        val series = one.copy(details = one.details.copy(repeat = RecurrenceRule(RecurrenceFrequency.DAILY)), revision = 2)
        model = AgendaModel(clock, Agenda(listOf(series)))
        model.edit(Editor(one, draft = one.details))
        model.delete()
        assertFalse(requireNotNull(screen.conflict).canRetry(screen.agenda))
        model.reapplyConflict()
        assertEquals(series, screen.agenda.find(one.id))
        assertNotNull(screen.conflict)
    }

    @Test fun retryPreservesSingleEditAndReminderAfterConcurrentCompletion() {
        val day = screen.today
        val draft = Draft("Run", date = day, repeat = RecurrenceRule(RecurrenceFrequency.DAILY))
        model = AgendaModel(clock, Agenda().save(draft))
        val original = screen.agenda.occurrencesOn(day).single()
        val edit = draft.copy(title = "Move", date = day.plusDays(2))
        model.edit(Editor(original.entry, original, edit, 10))
        model.completeOccurrence(original, true)
        model.save(EditScope.THIS_ONLY)
        assertEquals(edit, screen.editor?.draft)
        model.reapplyConflict()
        assertEquals(10, screen.activityReminders[original.entry.id])
        assertEquals("Run", screen.agenda.find(original.entry.id)?.details?.title)
        val updated = screen.agenda.findException(original.entry.id, day)
        assertTrue(updated?.completed == true)
        assertEquals(edit.copy(repeat = null), updated?.overrideDetails)
    }

    @Test fun partnerRoutineIsReadOnlyEvenWhenCreatedByMe() {
        val draft = Draft("Guitar", Participant.SECOND, date = screen.today, repeat = RecurrenceRule(RecurrenceFrequency.DAILY))
        val agenda = Agenda().save(draft, actor = Participant.FIRST)
        model = AgendaModel(clock, agenda)
        val occ = screen.visibleOccurrences.single()
        model.completeOccurrence(occ, true)
        model.edit(Editor(occ.entry, occ, draft.copy(title = "Change")))
        model.save(EditScope.THIS_ONLY)
        model.delete(EditScope.ENTIRE_SERIES)
        assertEquals(agenda, screen.agenda)
        assertTrue(screen.saveError)
    }
}

package app.clingy

import app.clingy.schedule.*
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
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

    @Test fun invalidDraftStaysOpenAndDeleteCanBeCancelled() {
        val draft = Draft("Movie night", Participant.TOGETHER, screen.today, end = LocalTime.of(21, 0))
        model.edit(Editor(null, draft))
        model.save()
        assertEquals(draft, screen.editor?.draft)
        assertTrue(screen.visible.isEmpty())
        model.edit(Editor(null, draft.copy(start = LocalTime.of(19, 30))))
        model.save()
        val movie = screen.visible.single()
        model.complete(movie, true)
        val done = screen.visible.single()
        assertTrue(done.completed)
        model.complete(done, false)
        val reopened = screen.visible.single()
        assertFalse(reopened.completed)
        val editor = Editor(reopened, reopened.details.copy(title = "Cinema"))
        model.edit(editor.copy(deleting = true))
        model.edit(editor)
        model.delete()
        assertEquals(reopened, screen.visible.single())
        model.save()
        val edited = screen.visible.single()
        assertEquals("Cinema", edited.details.title)
        assertEquals(movie.id, edited.id)
        model.edit(Editor(edited, edited.details, deleting = true))
        model.delete()
        assertTrue(screen.visible.isEmpty())
    }

    @Test fun undatedActivityIsReachableAfterSave() {
        model.edit(Editor(null, Draft("Read")))
        model.save()
        assertNull(screen.date)
        assertEquals("Read", screen.visible.single().details.title)
        model.show(screen.today)
        assertTrue(screen.visible.isEmpty())
        model.show(null)
        assertEquals(1, screen.visible.size)
    }
}

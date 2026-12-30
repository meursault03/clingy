package app.clingy

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.clingy.schedule.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConflictDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unavailableScopeKeepsDraftAsOneOffWithoutUpdatingRemote() {
        val day = LocalDate.of(2030, 1, 1)
        val draft = Draft("Original", date = day, repeat = RecurrenceRule(RecurrenceFrequency.DAILY))
        val entry = Entry(draft, Participant.FIRST)
        val remote = entry.copy(details = draft.copy(title = "Changed", repeat = null), revision = 2)
        val model = AgendaModel(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), Agenda(listOf(remote)))
        val original = Agenda(listOf(entry)).occurrencesOn(day).single()
        model.edit(Editor(entry, original, draft.copy(title = "Local"), 15))
        model.save(EditScope.THIS_ONLY)
        val screen = model.screen.value
        compose.setContent {
            ClingyTheme {
                ConflictDialog(requireNotNull(screen.conflict), screen, model::reapplyConflict,
                    model::dismissConflict, model::editConflictCopy)
            }
        }
        compose.onNodeWithText("Just this one", substring = true).assertExists()
        compose.onNodeWithText("Local", substring = true).assertExists()
        compose.onNodeWithText("Reapply").assertDoesNotExist()
        compose.onNodeWithText("Edit as new").performClick()
        compose.runOnIdle {
            val editor = requireNotNull(model.screen.value.editor)
            assertNull(editor.original)
            assertEquals(draft.copy(title = "Local", repeat = null), editor.draft)
            assertEquals(15, editor.reminderMinutes)
            assertEquals(remote, model.screen.value.agenda.entries.single())
        }
    }
}

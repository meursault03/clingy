package app.clingy

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.clingy.schedule.Agenda
import app.clingy.schedule.Draft
import app.clingy.schedule.Participant
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActivityEditorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val fixedClock: Clock = Clock.fixed(Instant.parse("2026-05-10T12:00:00Z"), ZoneOffset.UTC)
    private val today: LocalDate = LocalDate.of(2026, 5, 10)
    private val newDate: LocalDate = LocalDate.of(2026, 5, 18)

    @Test
    fun creatingActivityWithModifiedDatePersistsAndSaves() {
        val model = AgendaModel(fixedClock, Agenda())
        model.edit(Editor(original = null, draft = Draft(date = today)))

        composeRule.setContent {
            ClingyTheme {
                val screen by model.screen.collectAsState()
                val editor = screen.editor
                if (editor != null) {
                    ActivityEditor(
                        editor = editor,
                        today = screen.today,
                        names = screen.home.names,
                        update = model::edit,
                        save = model::save,
                        requestSave = model::requestSave,
                        requestDelete = model::requestDelete,
                        delete = model::delete,
                        saveError = screen.saveError,
                        saving = screen.saving
                    )
                }
            }
        }

        // Enter title
        composeRule.onNode(hasSetTextAction()).performTextInput("Beach picnic")

        // Open Date picker and select May 18, 2026
        composeRule.onNodeWithText("Date").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("18", substring = true).performClick()
        // Confirm date inside the DatePickerDialog (the dialog's Save button is last in tree)
        composeRule.onAllNodesWithText("Save").fetchSemanticsNodes().let { nodes ->
            assertTrue("Expected dialog Save button", nodes.size >= 2)
        }
        composeRule.onAllNodesWithText("Save")[1].performClick()
        composeRule.waitForIdle()

        // Verify updated date is displayed in the editor before saving
        val expectedDateText = newDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        composeRule.onNodeWithText(expectedDateText).assertExists()

        // Save the activity
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val finalScreen = model.screen.value
        assertNull("Editor should close after save", finalScreen.editor)
        assertEquals(newDate, finalScreen.date)
        val savedOnNewDate = finalScreen.agenda.on(newDate)
        assertEquals(1, savedOnNewDate.size)
        assertEquals("Beach picnic", savedOnNewDate.single().details.title)
        assertEquals(newDate, savedOnNewDate.single().details.date)
        assertTrue(finalScreen.agenda.on(today).isEmpty())
    }

    @Test
    fun editingExistingActivityWithModifiedDatePersistsAndMovesEntry() {
        val initialAgenda = Agenda().save(
            Draft(title = "Coffee walk", participant = Participant.TOGETHER, date = today)
        )
        val original = initialAgenda.entries.single()
        val model = AgendaModel(fixedClock, initialAgenda)
        model.edit(Editor(original = original, draft = original.details))

        composeRule.setContent {
            ClingyTheme {
                val screen by model.screen.collectAsState()
                val editor = screen.editor
                if (editor != null) {
                    ActivityEditor(
                        editor = editor,
                        today = screen.today,
                        names = screen.home.names,
                        update = model::edit,
                        save = model::save,
                        requestSave = model::requestSave,
                        requestDelete = model::requestDelete,
                        delete = model::delete,
                        saveError = screen.saveError,
                        saving = screen.saving
                    )
                }
            }
        }

        // Update title
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Sunset coffee")

        // Open Date picker and move date from May 10 to May 18
        composeRule.onNodeWithText("Date").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("18", substring = true).performClick()
        composeRule.onAllNodesWithText("Save")[1].performClick()
        composeRule.waitForIdle()

        // Save edited activity
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val finalScreen = model.screen.value
        assertNull("Editor should close after save", finalScreen.editor)
        assertTrue("Old date should no longer have the activity", finalScreen.agenda.on(today).isEmpty())
        val moved = finalScreen.agenda.on(newDate).single()
        assertEquals(original.id, moved.id)
        assertEquals("Sunset coffee", moved.details.title)
        assertEquals(newDate, moved.details.date)
    }

    @Test fun dailyRoutineUsesSelectedDayAndResetsEveryMorning() {
        val model = AgendaModel(fixedClock, Agenda())
        composeRule.setContent {
            ClingyTheme {
                val screen by model.screen.collectAsState()
                val editor = screen.editor
                if (editor == null) {
                    Today(screen, model::show, model::edit, model::complete, model::completeOccurrence,
                        fixedClock, model::openTab)
                } else {
                    ActivityEditor(editor, screen.today, update = model::edit, save = model::save,
                        requestSave = model::requestSave, requestDelete = model::requestDelete, delete = model::delete)
                }
            }
        }
        composeRule.onNodeWithContentDescription("Previous day").performClick()
        composeRule.onNodeWithText("Yesterday").assertExists()
        composeRule.onNodeWithContentDescription("Add activity").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("Guitar")
        composeRule.onNodeWithText("Daily routine").performScrollTo().performClick()
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithContentDescription("Complete Guitar").performClick()
        composeRule.onNodeWithContentDescription("Next day").performClick()
        composeRule.onNodeWithContentDescription("Complete Guitar").assertExists()
        composeRule.onNodeWithContentDescription("Next day").performClick()
        composeRule.onNodeWithText("Tomorrow").assertExists()
        composeRule.onAllNodesWithText("Today")[0].performClick()
        composeRule.runOnIdle {
            val state = model.screen.value
            assertEquals(state.today, state.date)
            assertTrue(state.agenda.occurrencesOn(state.today.minusDays(1)).single().completed)
            assertFalse(state.visibleOccurrences.single().completed)
        }
    }
}

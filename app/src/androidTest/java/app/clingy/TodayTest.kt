package app.clingy

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.clingy.data.LocalAgendaGateway
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.*
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test

class TodayTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun mountLocalApp(
        initialAgenda: Agenda = Agenda(),
        clock: Clock = Clock.fixed(Instant.parse("2026-12-29T15:00:00Z"), ZoneOffset.UTC),
        names: CoupleNames = CoupleNames(self = "Sam", partner = "Alex")
    ): AgendaModel {
        val today = LocalDate.now(clock)
        val gateway = LocalAgendaGateway(
            clock = clock,
            initial = initialAgenda,
            initialHome = HomeSpace(sinceDate = today.minusDays(842), zoneId = clock.zone, names = names)
        )
        val model = AgendaModel(clock, gateway)
        ui.setContent {
            ClingyTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val screen by model.screen.collectAsStateWithLifecycle()
                    val editor = screen.editor
                    when {
                        screen.settingsOpen -> SettingsScreen(
                            screen = screen,
                            clock = clock,
                            focusNotifications = screen.settingsFocusNotifications,
                            onClose = { model.openSettings(false) },
                            onSaveNames = model::updateNames,
                            onUpdateSinceDate = model::updateSinceDate,
                            onUpdateZoneId = model::updateZoneId,
                            onUpdateNotificationPreferences = model::updateNotificationPreferences,
                            onRefreshNow = model::refreshNow,
                            onSignOut = model::signOut
                        )
                        editor != null -> ActivityEditor(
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
                        else -> Today(
                            screen = screen,
                            show = model::show,
                            edit = model::edit,
                            complete = model::complete,
                            completeOccurrence = model::completeOccurrence,
                            clock = clock,
                            onOpenTab = model::openTab,
                            onChangeMonth = model::changeCalendarMonth,
                            onChangeFilter = model::setFilter,
                            onUpdateSinceDate = model::updateSinceDate,
                            onRefreshNow = model::refreshNow,
                            onOpenSettings = { focusNotifs -> model.openSettings(true, focusNotifs) },
                            onUndoDelete = model::undoLastDelete
                        )
                    }
                }
            }
        }
        return model
    }

    @Test fun createEditCompleteReopenAndUndoDeleteActivity() {
        mountLocalApp()
        ui.onNodeWithContentDescription("Add activity").performClick()
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("Movie night")
        ui.onNodeWithText("Together").performScrollTo().performClick()
        ui.onNodeWithText("Save").performClick()

        ui.onNodeWithText("Movie night").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("Cinema")
        ui.onNodeWithText("Save").performClick()

        ui.waitUntil(timeoutMillis = 3000) {
            ui.onAllNodesWithContentDescription("Complete Cinema").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithContentDescription("Complete Cinema").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Reopen Cinema").performScrollTo().assertIsOn().performClick()
        ui.onNodeWithContentDescription("Complete Cinema").assertIsOff()

        ui.onNodeWithText("Cinema").performClick()
        ui.onNodeWithText("Delete").performScrollTo().performClick()
        ui.onNodeWithText("Undo").performClick()
        ui.onNodeWithText("Cinema").performScrollTo().assertIsDisplayed()
    }

    @Test fun recurringActivityShowsScopeDialogOnEditAndCompletesIndependently() {
        val clock = Clock.fixed(Instant.parse("2026-12-29T15:00:00Z"), ZoneOffset.UTC)
        val day = LocalDate.now(clock)
        val rule = RecurrenceRule(
            frequency = RecurrenceFrequency.WEEKLY,
            interval = 1,
            weekdays = setOf(day.dayOfWeek, day.plusDays(2).dayOfWeek)
        )
        val agenda = Agenda().save(Draft("Study session", Participant.TOGETHER, day, LocalTime.of(14, 0), repeat = rule))
        mountLocalApp(initialAgenda = agenda, clock = clock)

        ui.onNodeWithContentDescription("Complete Study session").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Reopen Study session").assertIsOn()

        // Navigate to next occurrence in Calendar -> must still be open
        ui.onNode(hasText("Calendar") and hasClickAction()).performClick()
        ui.onNode(hasContentDescription("Thursday, December 31", substring = true)).performClick()
        ui.onNodeWithContentDescription("Complete Study session").assertIsOff()

        // Editing occurrence prompts scope picker
        ui.onNodeWithText("Study session").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("Moved study")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Just this one").assertIsDisplayed().performClick()
        ui.onNodeWithText("Moved study").assertIsDisplayed()

        // Original day still shows "Study session"
        ui.onNode(hasContentDescription("Tuesday, December 29", substring = true)).performClick()
        ui.onNodeWithText("Study session").assertIsDisplayed()
    }

    @Test fun calendarUsAndSettingsNavigationStayConsistentAndUsIsStreamlined() {
        mountLocalApp()
        ui.onNode(hasText("Calendar") and hasClickAction()).performClick()
        ui.onNode(hasText("Calendar") and hasClickAction()).assertIsSelected()
        ui.onNode(hasText("Us") and hasClickAction()).performClick()
        ui.onNode(hasText("Us") and hasClickAction()).assertIsSelected()
        ui.onNodeWithText("842").assertIsDisplayed()
        ui.onNodeWithText("Sam & Alex").assertIsDisplayed()
        ui.onNodeWithText("Notifications & reminders").assertIsDisplayed()
        ui.onNodeWithText("Sync status").assertIsDisplayed()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Names").assertIsDisplayed()
        ui.onNodeWithText("Notifications & reminders").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Close").performClick()
        ui.onNode(hasText("Today") and hasClickAction()).performClick()
        ui.onNode(hasText("Today") and hasClickAction()).assertIsSelected()
    }

    @Test fun overnightActivityAppearsOnBothDatesWithFilterPreservingTogether() {
        val clock = Clock.fixed(Instant.parse("2026-12-29T15:00:00Z"), ZoneOffset.UTC)
        val day = LocalDate.now(clock)
        val agenda = Agenda(
            listOf(
                Entry(
                    Draft("Night marathon", Participant.TOGETHER, day, LocalTime.of(23, 0), LocalTime.of(1, 30), day.plusDays(1)),
                    Participant.FIRST
                ),
                Entry(Draft("Solo task", Participant.FIRST, day, LocalTime.of(9, 0)), Participant.FIRST)
            )
        )
        mountLocalApp(initialAgenda = agenda, clock = clock)
        // Filter by Alex (SECOND) hides Sam's solo task, preserves Together overnight activity
        ui.onNodeWithText("Alex").performClick()
        ui.onNodeWithText("Night marathon").assertIsDisplayed()
        ui.onAllNodesWithText("Solo task").assertCountEquals(0)
        ui.onNode(hasText("Calendar") and hasClickAction()).performClick()
        ui.onNode(hasContentDescription("Wednesday, December 30", substring = true)).performClick()
        ui.onNodeWithText("Night marathon").assertIsDisplayed()
    }

    @Test fun partnerItemsAreVisibleWithoutEditOrCompletionActions() {
        val day = LocalDate.of(2026, 12, 29)
        val agenda = Agenda().save(Draft("Partner only", Participant.SECOND, day))
        val model = mountLocalApp(agenda)
        ui.onNodeWithText("Partner only").assertIsDisplayed()
        ui.onNodeWithContentDescription("Complete Partner only").assertDoesNotExist()
        ui.onNodeWithText("Partner only").performTouchInput { click() }
        ui.runOnIdle { check(model.screen.value.editor == null) }
    }
}

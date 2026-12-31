package app.clingy

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.clingy.data.LocalAgendaGateway
import app.clingy.notifications.NotificationPreferences
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.*
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test

/**
 * Generates real Android screenshots using fictional data (Sam & Alex)
 * under /sdcard/Android/data/app.clingy.debug/files/verification/0.3.0/
 * for pulling into app/build/verification/0.3.0/.
 */
class VisualCaptureTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private val clock = Clock.fixed(Instant.parse("2026-12-29T15:00:00Z"), ZoneOffset.UTC)
    private val day = LocalDate.of(2026, 12, 29)
    private val names = CoupleNames(self = "Sam", partner = "Alex")

    private fun outDir(): File {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir(null), "verification/0.3.0")
        dir.mkdirs()
        return dir
    }

    private fun savePng(name: String, fullWindow: Boolean = true) {
        ui.waitForIdle()
        Thread.sleep(350)
        val bmp = if (fullWindow) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        } else {
            ui.onRoot().captureToImage().asAndroidBitmap()
        }
        val file = File(outDir(), "$name.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun sampleAgenda(dense: Boolean = false): Agenda {
        val weekly = RecurrenceRule(RecurrenceFrequency.WEEKLY, 1, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY))
        var agenda = Agenda()
            .save(Draft("Appointment", Participant.SECOND, day, LocalTime.of(8, 0)))
            .save(Draft("Team meeting", Participant.FIRST, day, LocalTime.of(10, 30)))
            .save(Draft("Study", Participant.SECOND, day, LocalTime.of(14, 0), repeat = weekly))
            .save(Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30)))
            .save(Draft("Pick up groceries", Participant.FIRST, null))
            .save(Draft("Night marathon", Participant.TOGETHER, day, LocalTime.of(23, 0), LocalTime.of(1, 30), day.plusDays(1)))
            .save(Draft("Coffee walk", Participant.TOGETHER, day.plusDays(2), LocalTime.of(9, 0)))
        if (dense) {
            agenda = agenda
                .save(Draft("Dentist", Participant.FIRST, day, LocalTime.of(9, 0)))
                .save(Draft("Lunch prep", Participant.TOGETHER, day, LocalTime.of(12, 0)))
                .save(Draft("Laundry", Participant.SECOND, day, LocalTime.of(15, 30)))
                .save(Draft("Gym", Participant.FIRST, day, LocalTime.of(17, 0)))
                .save(Draft("Call parents", Participant.SECOND, day, LocalTime.of(18, 0)))
        }
        val first = agenda.entries.first()
        return agenda.complete(first, true)
    }

    private fun mount(
        agenda: Agenda,
        dark: Boolean = false,
        fontScaleOverride: Float? = null,
        maxWidthDp: Int? = null,
        openSettingsNotifs: Boolean = false,
        startTab: AppTab = AppTab.TODAY,
        reminders: Map<java.util.UUID, Int> = emptyMap()
    ): AgendaModel {
        val gateway = LocalAgendaGateway(
            clock = clock,
            initial = agenda,
            initialHome = HomeSpace(sinceDate = day.minusDays(842), zoneId = clock.zone, names = names),
            initialPrefs = NotificationPreferences(remindersEnabled = true, defaultReminderMinutes = 30),
            initialReminders = reminders
        )
        val model = AgendaModel(clock, gateway)
        model.openTab(startTab)
        if (openSettingsNotifs) model.openSettings(true, focusNotifications = true)

        ui.setContent {
            val baseDensity = LocalDensity.current
            val appliedDensity = if (fontScaleOverride != null) {
                Density(baseDensity.density, fontScale = fontScaleOverride)
            } else baseDensity

            CompositionLocalProvider(LocalDensity provides appliedDensity) {
                ClingyTheme(darkTheme = dark) {
                    Surface(
                        modifier = if (maxWidthDp != null) Modifier.width(maxWidthDp.dp) else Modifier.fillMaxSize()
                    ) {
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
            }
        }
        return model
    }

    @Test fun captureAllPrimaryScreenshots() {
        val agenda = sampleAgenda(dense = false)
        val movieId = agenda.entries.first { it.details.title == "Movie night" }.id
        val model = mount(agenda, reminders = mapOf(movieId to 30))
        savePng("today-populated")

        // Calendar with selected date and simultaneous activities
        ui.onNodeWithText("Calendar").performClick()
        savePng("calendar-selected")

        // Us screen (Option A)
        ui.onNodeWithText("Us").performClick()
        savePng("us")

        // Settings top + Reminders section scrolled down to show full RF06 controls + timing note
        ui.onNodeWithContentDescription("Settings").performClick()
        savePng("settings")
        ui.onNodeWithText("Reminders use battery-friendly", substring = true).performScrollTo()
        savePng("reminders-prefs")
        ui.onNodeWithContentDescription("Close").performClick()

        // Editor minimal + keyboard + expanded recurrence
        ui.onNode(hasText("Today") and hasClickAction()).performClick()
        ui.onNodeWithContentDescription("Add activity").performClick()
        savePng("editor-minimal")
        ui.onNode(hasSetTextAction()).performTextInput("Dinner date")
        savePng("editor-keyboard")
        ui.onNodeWithText("Repeat").performScrollTo().performClick()
        ui.waitForIdle()
        Thread.sleep(600)
        savePng("editor-recurrence")
        ui.onNodeWithContentDescription("Close").performClick()

        // Empty state
        model.signOut()
    }

    @Test fun captureEmptyDarkDenseAndAccessibility() {
        mount(Agenda())
        savePng("today-empty")
    }

    @Test fun captureTodayDark() {
        mount(sampleAgenda(dense = false), dark = true)
        savePng("today-dark")
    }

    @Test fun captureTodayDense() {
        mount(sampleAgenda(dense = true))
        savePng("today-dense")
    }

    @Test fun captureSmallScreen() {
        mount(sampleAgenda(dense = false), maxWidthDp = 320)
        savePng("small-screen", fullWindow = false)
    }

    @Test fun captureLargeFont200() {
        mount(sampleAgenda(dense = false), fontScaleOverride = 2.0f)
        savePng("large-font-200", fullWindow = false)
    }

    @Test fun recordDuoIdle25Seconds() {
        mount(sampleAgenda(dense = false), startTab = AppTab.US)
        ui.waitForIdle()
        // Compose's test clock would otherwise freeze during the recording.
        ui.mainClock.autoAdvance = false
        try {
            val start = android.os.SystemClock.elapsedRealtime()
            var elapsed = 0L
            while (elapsed < 25_000L) {
                Thread.sleep(16)
                val now = android.os.SystemClock.elapsedRealtime() - start
                ui.mainClock.advanceTimeBy(now - elapsed, ignoreFrameDuration = true)
                elapsed = now
            }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test fun recordDuoHugRecovery() {
        mount(sampleAgenda(dense = false), startTab = AppTab.TODAY)
        ui.waitForIdle()
        ui.onNode(hasText("Us") and hasClickAction()).performClick()
        ui.waitForIdle()
        Thread.sleep(1_200)
        ui.onNodeWithContentDescription("Send a hug animation", useUnmergedTree = true).performClick()
        Thread.sleep(450)
        savePng("duo-hug-mid")
        Thread.sleep(1_800)
        ui.onNodeWithContentDescription("Send a hug animation", useUnmergedTree = true).performClick()
        Thread.sleep(1_500)
    }

    @Test fun recordActivityCreateComplete() {
        mount(sampleAgenda(dense = false))
        ui.waitForIdle()
        Thread.sleep(800)
        ui.onNodeWithContentDescription("Add activity").performClick()
        Thread.sleep(500)
        ui.onNode(hasSetTextAction()).performTextInput("Evening tea")
        Thread.sleep(400)
        ui.onNodeWithText("Together").performScrollTo().performClick()
        Thread.sleep(400)
        ui.onNodeWithText("Save").performClick()
        Thread.sleep(900)
        ui.onNodeWithContentDescription("Complete Evening tea").performScrollTo().performClick()
        Thread.sleep(1_200)
    }

    @Test fun recordCalendarNavigation() {
        mount(sampleAgenda(dense = false))
        ui.waitForIdle()
        Thread.sleep(600)
        ui.onNode(hasText("Calendar") and hasClickAction()).performClick()
        Thread.sleep(900)
        ui.onNode(hasContentDescription("Thursday, December 31", substring = true)).performClick()
        Thread.sleep(900)
        ui.onNodeWithContentDescription("Next month").performClick()
        Thread.sleep(900)
        ui.onNodeWithContentDescription("Previous month").performClick()
        Thread.sleep(800)
        ui.onAllNodes(hasText("Today") and hasClickAction()).onLast().performClick()
        Thread.sleep(800)
    }

    @Test fun recordRecurrenceEditing() {
        mount(sampleAgenda(dense = false))
        ui.waitForIdle()
        Thread.sleep(600)
        ui.onNodeWithText("Study").performScrollTo().performClick()
        Thread.sleep(800)
        ui.onNode(hasSetTextAction()).performTextInput(" (Lab)")
        Thread.sleep(500)
        ui.onNodeWithText("Save").performClick()
        Thread.sleep(900)
        ui.onNodeWithText("Just this one").performClick()
        Thread.sleep(1_200)
    }
}

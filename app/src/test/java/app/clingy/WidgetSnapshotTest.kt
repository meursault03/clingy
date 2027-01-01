package app.clingy

import app.clingy.data.LocalAgendaGateway
import app.clingy.data.WidgetItem
import app.clingy.data.WidgetSnapshot
import app.clingy.notifications.NotificationPreferences
import app.clingy.schedule.Agenda
import app.clingy.schedule.Participant
import app.clingy.widget.stableItemId
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetSnapshotTest {
    private val day = LocalDate.of(2030, 1, 10)
    private val clock = Clock.fixed(Instant.parse("2030-01-10T12:00:00Z"), ZoneOffset.UTC)

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After fun teardown() {
        Dispatchers.resetMain()
    }

    @Test fun itemsOnOrdersOpenBeforeCompletedWithOvernightContinuationFirst() {
        val lateDone = WidgetItem(
            id = UUID.randomUUID(),
            title = "Done morning",
            participant = Participant.FIRST,
            date = day,
            start = LocalTime.of(8, 0),
            endDate = null,
            end = null,
            completed = true
        )
        val afternoon = WidgetItem(
            id = UUID.randomUUID(),
            title = "Afternoon walk",
            participant = Participant.TOGETHER,
            date = day,
            start = LocalTime.of(15, 30),
            endDate = null,
            end = null,
            completed = false
        )
        val overnight = WidgetItem(
            id = UUID.randomUUID(),
            title = "Overnight trip",
            participant = Participant.TOGETHER,
            date = day.minusDays(1),
            start = LocalTime.of(22, 0),
            endDate = day,
            end = LocalTime.of(9, 0),
            completed = false
        )
        val midnightEnd = WidgetItem(
            id = UUID.randomUUID(),
            title = "Ends at midnight",
            participant = Participant.FIRST,
            date = day.minusDays(1),
            start = LocalTime.of(20, 0),
            endDate = day,
            end = LocalTime.MIDNIGHT,
            completed = false
        )

        val snapshot = WidgetSnapshot(
            authorized = true,
            zoneId = ZoneOffset.UTC,
            items = listOf(lateDone, afternoon, overnight, midnightEnd)
        )

        val ordered = snapshot.itemsOn(day)
        assertEquals(listOf(overnight, afternoon, lateDone), ordered)
    }

    @Test fun withItemCompletedTogglesOnlyEditableMatchingOccurrence() {
        val oneOffId = UUID.randomUUID()
        val seriesId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()

        val oneOff = WidgetItem(
            id = oneOffId,
            title = "Buy coffee",
            participant = Participant.FIRST,
            date = day,
            start = LocalTime.of(10, 0),
            endDate = null,
            end = null,
            completed = false
        )
        val seriesDay1 = WidgetItem(
            id = seriesId,
            title = "Daily stretch",
            participant = Participant.TOGETHER,
            date = day,
            start = LocalTime.of(7, 30),
            endDate = null,
            end = null,
            completed = false,
            originalDate = day,
            isRecurring = true
        )
        val seriesDay2 = seriesDay1.copy(
            date = day.plusDays(1),
            originalDate = day.plusDays(1)
        )
        val partnerOnly = WidgetItem(
            id = partnerId,
            title = "Partner errand",
            participant = Participant.SECOND,
            date = day,
            start = LocalTime.of(12, 0),
            endDate = null,
            end = null,
            completed = false,
            editable = false
        )

        val snapshot = WidgetSnapshot(
            authorized = true,
            zoneId = ZoneOffset.UTC,
            items = listOf(oneOff, seriesDay1, seriesDay2, partnerOnly)
        )

        // Toggling one-off item flips only that item.
        val afterOneOff = snapshot.withItemCompleted(oneOffId, day, isRecurring = false, targetCompleted = true)
        assertTrue(afterOneOff.items.first { it.id == oneOffId }.completed)
        assertEquals(false, afterOneOff.items.first { it.id == seriesId && it.originalDate == day }.completed)

        // Toggling recurring occurrence flips only the matching originalDate.
        val afterSeriesDay1 = snapshot.withItemCompleted(seriesId, day, isRecurring = true, targetCompleted = true)
        assertTrue(afterSeriesDay1.items.first { it.id == seriesId && it.originalDate == day }.completed)
        assertEquals(false, afterSeriesDay1.items.first { it.id == seriesId && it.originalDate == day.plusDays(1) }.completed)

        // Partner-only non-editable item is untouched and returns same snapshot instance.
        val afterPartner = snapshot.withItemCompleted(partnerId, day, isRecurring = false, targetCompleted = true)
        assertSame(snapshot, afterPartner)

        // Setting the same state returns same instance (no unnecessary DataStore write).
        val noOp = snapshot.withItemCompleted(oneOffId, day, isRecurring = false, targetCompleted = false)
        assertSame(snapshot, noOp)
    }

    @Test fun stableItemIdIsDeterministicAndAvoidsGlanceReservedRange() {
        val keyA = "${UUID.randomUUID()}:2030-01-10"
        val keyB = "${UUID.randomUUID()}:2030-01-11"
        assertEquals(stableItemId(keyA), stableItemId(keyA))
        assertNotEquals(stableItemId(keyA), stableItemId(keyB))
        repeat(256) { index ->
            assertTrue(stableItemId("${UUID(0L, index.toLong())}:anytime") > Long.MIN_VALUE / 2)
        }
    }

    @Test fun openNewActivityFromExternalOpensTodayEditorWithDefaultReminder() {
        val gateway = LocalAgendaGateway(clock, Agenda())
        kotlinx.coroutines.runBlocking {
            gateway.updateNotificationPreferences(NotificationPreferences(defaultReminderMinutes = 15))
        }
        val model = AgendaModel(clock, gateway)
        model.openTab(AppTab.US)
        model.openSettings(true)
        assertNull(model.screen.value.editor)

        model.openNewActivityFromExternal()

        val state = model.screen.value
        assertEquals(AppTab.TODAY, state.tab)
        assertEquals(day, state.date)
        assertEquals(false, state.settingsOpen)
        assertNotNull(state.editor)
        assertNull(state.editor?.original)
        assertEquals(day, state.editor?.draft?.date)
        assertEquals(15, state.editor?.reminderMinutes)
    }
}

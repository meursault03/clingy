package app.clingy.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Agenda
import app.clingy.schedule.Draft
import app.clingy.schedule.Participant
import app.clingy.schedule.RecurrenceFrequency
import app.clingy.schedule.RecurrenceRule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetStoreBehaviorTest {
    private lateinit var context: Application
    private val baseDay = LocalDate.of(2030, 1, 10)
    private val baseMs = Instant.parse("2030-01-10T12:00:00Z").toEpochMilli()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        runBlocking { WidgetSnapshotStore.clearSession(context) }
    }

    @Test
    fun offlineWritePreservesLastServerTimestamp() = runBlocking {
        val home = HomeSpace(sinceDate = baseDay.minusDays(10), zoneId = ZoneOffset.UTC, names = CoupleNames("Sam", "Alex"))
        WidgetSnapshotStore.writeAuthorizedSnapshot(context, Agenda(), home, baseMs, offline = false)
        WidgetSnapshotStore.writeAuthorizedSnapshot(context, Agenda(), home, baseMs + 600_000L, offline = true)

        val snap = WidgetSnapshotStore.readSnapshot(context, baseMs + 600_000L)
        assertTrue(snap.offline)
        assertEquals(baseMs, snap.updatedAtMs)
    }

    @Test
    fun readSnapshotReExpandsRecurringEntriesBeyondSevenDaysOffline() = runBlocking {
        val home = HomeSpace(zoneId = ZoneOffset.UTC)
        val agenda = Agenda().save(
            Draft(
                title = "Daily walk",
                participant = Participant.TOGETHER,
                date = baseDay,
                start = LocalTime.of(8, 0),
                repeat = RecurrenceRule(RecurrenceFrequency.DAILY, 1)
            )
        )
        WidgetSnapshotStore.writeAuthorizedSnapshot(context, agenda, home, baseMs, offline = false)

        val tenDaysLaterDay = baseDay.plusDays(10)
        val tenDaysLaterMs = Instant.parse("2030-01-20T12:00:00Z").toEpochMilli()
        val snap = WidgetSnapshotStore.readSnapshot(context, tenDaysLaterMs)
        val items = snap.itemsOn(tenDaysLaterDay)
        assertEquals(1, items.size)
        assertEquals("Daily walk", items.single().title)
    }

    @Test
    fun targetedRollbackNeverClobbersConcurrentToggleOfAnotherItem() = runBlocking {
        val home = HomeSpace(zoneId = ZoneOffset.UTC)
        val agenda = Agenda()
            .save(Draft("Task A", Participant.FIRST, baseDay, LocalTime.of(9, 0)))
            .save(Draft("Task B", Participant.FIRST, baseDay, LocalTime.of(10, 0)))
        val idA = agenda.entries[0].id
        val idB = agenda.entries[1].id
        WidgetSnapshotStore.writeAuthorizedSnapshot(context, agenda, home, baseMs, offline = false)

        val prevA = WidgetSnapshotStore.applyOptimisticToggle(context, idA, baseDay, false, true)
        val prevB = WidgetSnapshotStore.applyOptimisticToggle(context, idB, baseDay, false, true)
        assertEquals(false, prevA)
        assertEquals(false, prevB)
        assertNull(WidgetSnapshotStore.applyOptimisticToggle(context, idA, baseDay, false, true))

        WidgetSnapshotStore.revertOptimisticToggle(context, idA, baseDay, false, requireNotNull(prevA))

        val items = WidgetSnapshotStore.readSnapshot(context, baseMs).itemsOn(baseDay)
        assertFalse(items.first { it.id == idA }.completed)
        assertTrue(items.first { it.id == idB }.completed)
    }

    @Test
    fun incomingEventQueueAndSummaryDateGuardWorkAndClearOnSignOut() = runBlocking {
        WidgetSnapshotStore.enqueueIncomingEventId(context, "evt-1")
        WidgetSnapshotStore.enqueueIncomingEventId(context, "evt-1")
        WidgetSnapshotStore.enqueueIncomingEventId(context, "evt-2")
        assertEquals(listOf("evt-1", "evt-2"), WidgetSnapshotStore.peekIncomingEventIds(context))
        WidgetSnapshotStore.removeIncomingEventIds(context, listOf("evt-1"))
        assertEquals(listOf("evt-2"), WidgetSnapshotStore.peekIncomingEventIds(context))

        assertFalse(WidgetSnapshotStore.markAndCheckDailySummaryFired(context, baseDay))
        assertTrue(WidgetSnapshotStore.markAndCheckDailySummaryFired(context, baseDay))
        assertNotNull(WidgetSnapshotStore.readLastSummaryDate(context))

        WidgetSnapshotStore.clearSession(context)
        assertTrue(WidgetSnapshotStore.peekIncomingEventIds(context).isEmpty())
        assertNull(WidgetSnapshotStore.readLastSummaryDate(context))
    }
}

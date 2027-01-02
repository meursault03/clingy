package app.clingy.notifications

import app.clingy.schedule.Agenda
import app.clingy.schedule.Draft
import app.clingy.schedule.Participant
import app.clingy.schedule.RecurrenceFrequency
import app.clingy.schedule.RecurrenceRule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationsTest {
    private val fortaleza = ZoneId.of("America/Fortaleza")
    private val now = Instant.parse("2030-03-04T10:00:00Z") // 07:00 Fortaleza

    @Test fun plansUpcomingRemindersForOpenOccurrencesAndSkipsCompletedOrDisabled() {
        val today = LocalDate.of(2030, 3, 4)
        var agenda = Agenda()
            .save(Draft("Appointment", Participant.FIRST, today, LocalTime.of(10, 0)))
            .save(
                Draft(
                    "Gym",
                    Participant.FIRST,
                    today,
                    LocalTime.of(12, 0),
                    repeat = RecurrenceRule(RecurrenceFrequency.DAILY, 1)
                )
            )
        val appt = agenda.entries[0]
        val gym = agenda.entries[1]
        val remindersMap = mapOf(appt.id to 30, gym.id to 10)

        val planned = planUpcomingReminders(
            agenda = agenda,
            zoneId = fortaleza,
            prefs = NotificationPreferences(remindersEnabled = true),
            activityReminders = remindersMap,
            now = now,
            horizonDays = 2
        )
        // Appointment today + Gym today, tomorrow, day+2 = 4
        assertEquals(4, planned.size)
        assertEquals(Instant.parse("2030-03-04T12:30:00Z"), planned.first().triggerAt)

        // Complete today's gym occurrence -> today's reminder disappears, future days stay
        val gymToday = agenda.occurrencesOn(today).first { it.entry.id == gym.id }
        agenda = agenda.completeOccurrence(gymToday, true, now)
        val afterComplete = planUpcomingReminders(agenda, fortaleza, NotificationPreferences(), remindersMap, now, horizonDays = 2)
        assertEquals(3, afterComplete.size)

        // Disabled reminders returns empty
        val disabled = planUpcomingReminders(
            agenda,
            fortaleza,
            NotificationPreferences(remindersEnabled = false),
            remindersMap,
            now,
            horizonDays = 2
        )
        assertTrue(disabled.isEmpty())
    }

    @Test fun diffScheduledKeysCancelsObsoleteAndSchedulesNew() {
        val today = LocalDate.of(2030, 3, 4)
        val agenda = Agenda().save(Draft("Call", Participant.FIRST, today, LocalTime.of(15, 0)))
        val entry = agenda.entries.single()
        val desired = planUpcomingReminders(agenda, fortaleza, NotificationPreferences(), mapOf(entry.id to 30), now)
        val oldKey = "${entry.id}:$today:999"
        val (toCancel, toSchedule) = diffScheduledKeys(setOf(oldKey), desired)
        assertEquals(setOf(oldKey), toCancel)
        assertEquals(1, toSchedule.size)
        val retained = setOf(desired.single().key)
        assertTrue(diffScheduledKeys(retained, desired).second.isEmpty())
        assertEquals(desired, diffScheduledKeys(retained, desired, restoreAlarms = true).second)
    }

    @Test fun nextDailySummaryRespectsCoupleTimeZone() {
        val disabled = nextDailySummaryTrigger(NotificationPreferences(dailySummaryEnabled = false), fortaleza, now)
        assertNull(disabled)

        // now is 07:00 Fortaleza; 08:00 today is in future
        val sameDay = nextDailySummaryTrigger(
            NotificationPreferences(dailySummaryEnabled = true, dailySummaryTime = LocalTime.of(8, 0)),
            fortaleza,
            now
        )
        assertEquals(Instant.parse("2030-03-04T11:00:00Z"), sameDay)

        // 06:30 already passed -> next day
        val nextDay = nextDailySummaryTrigger(
            NotificationPreferences(dailySummaryEnabled = true, dailySummaryTime = LocalTime.of(6, 30)),
            fortaleza,
            now
        )
        assertEquals(Instant.parse("2030-03-05T09:30:00Z"), nextDay)

        // Already fired today -> never double-fire even if time is still ahead
        val skippedDoubleFire = nextDailySummaryTrigger(
            NotificationPreferences(dailySummaryEnabled = true, dailySummaryTime = LocalTime.of(8, 0)),
            fortaleza,
            now,
            lastFiredDate = LocalDate.of(2030, 3, 4)
        )
        assertEquals(Instant.parse("2030-03-05T11:00:00Z"), skippedDoubleFire)
    }

    @Test fun midnightRolloverTargetsFiveSecondsPastCoupleMidnight() {
        val rollover = nextMidnightRolloverTrigger(fortaleza, now)
        // Next day 2030-03-05 00:00:05 in UTC-3 == 2030-03-05T03:00:05Z
        assertEquals(Instant.parse("2030-03-05T03:00:05Z"), rollover)
    }

    @Test fun noticesRequireMatchingConfirmedRevisionAndExplicitPreference() {
        val agenda = Agenda().save(Draft("Trip", Participant.TOGETHER))
        val entry = agenda.entries.single()
        val off = NotificationPreferences(notifyTogetherEdit = false)
        val create = AgendaNotice.CREATED.eventId(entry)
        assertNull(agenda.noticeFor(create, off))
        assertEquals(AgendaNotice.CREATED, agenda.noticeFor(create, off.copy(notifyCreate = true)))
        assertEquals(AgendaNoticeDetail(AgendaNotice.CREATED, "Trip"), agenda.noticeDetailFor(create, off.copy(notifyCreate = true)))
        val edited = entry.copy(revision = 2, completed = true)
        val latest = Agenda(listOf(edited))
        val complete = AgendaNotice.COMPLETED.eventId(edited)
        val shared = AgendaNotice.SHARED_EDIT.eventId(edited)
        assertNull(latest.noticeFor(create, off.copy(notifyCreate = true)))
        assertNull(latest.noticeFor(complete, off.copy(notifyTogetherEdit = true)))
        assertEquals(AgendaNotice.COMPLETED, latest.noticeFor(complete, off.copy(notifyComplete = true)))
        assertEquals(AgendaNotice.SHARED_EDIT, latest.noticeFor(shared, off.copy(notifyTogetherEdit = true)))
        assertEquals(AgendaNoticeDetail(AgendaNotice.COMPLETED, "Trip"), latest.noticeDetailFor(complete, off.copy(notifyComplete = true)))
        val pending = Agenda(listOf(edited.copy(pending = true)))
        assertNull(pending.noticeFor(complete, off.copy(notifyComplete = true)))
    }
}

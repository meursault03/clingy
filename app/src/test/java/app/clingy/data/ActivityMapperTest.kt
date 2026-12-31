package app.clingy.data

import app.clingy.notifications.NotificationPreferences
import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.Participant
import app.clingy.schedule.RecurrenceFrequency
import app.clingy.schedule.RecurrenceRule
import app.clingy.schedule.SeriesException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ActivityMapperTest {
    private val dir = MemberDirectory(selfUid = "uid-a", partnerUid = "uid-b")
    private val zone = ZoneId.of("America/Fortaleza")
    private val day = LocalDate.of(2030, 1, 1)

    @Test fun roundTripsTogetherAndOvernightActivityAndKeeps020Compatibility() {
        val entry = Entry(
            details = Draft(
                title = "Movie night",
                participant = Participant.TOGETHER,
                date = day,
                start = LocalTime.of(19, 30),
                end = LocalTime.of(0, 30),
                endDate = day.plusDays(1)
            ),
            creator = Participant.FIRST,
            completed = true,
            revision = 3L,
            updatedAt = Instant.ofEpochMilli(123456789L)
        )
        val doc = ActivityMapper.toDocument(entry, dir, zone)
        assertTrue(doc.containsKey("repeat"))
        assertNull(doc["repeat"])
        assertEquals(entry, ActivityMapper.toDomain(entry.id.toString(), doc - "repeat", dir))
        assertEquals(listOf("uid-a", "uid-b"), doc["participants"])
        assertEquals("uid-a", doc["createdBy"])
        val parsed = ActivityMapper.toDomain(entry.id.toString(), doc, dir)
        assertEquals(entry, parsed)
    }

    @Test fun roundTripsRecurringActivityAndException() {
        val rule = RecurrenceRule(
            frequency = RecurrenceFrequency.WEEKLY,
            interval = 2,
            weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            until = day.plusMonths(4)
        )
        val entry = Entry(
            details = Draft("Class", Participant.FIRST, day, LocalTime.of(8, 0), repeat = rule),
            creator = Participant.FIRST
        )
        val doc = ActivityMapper.toDocument(entry, dir, zone)
        val parsed = ActivityMapper.toDomain(entry.id.toString(), doc, dir)
        assertEquals(entry, parsed)

        val ex = SeriesException(
            seriesId = entry.id,
            originalDate = day.plusDays(2),
            skipped = false,
            completed = true,
            overrideDetails = Draft("Moved class", Participant.TOGETHER, day.plusDays(3), LocalTime.of(10, 0)),
            revision = 2L,
            updatedAt = Instant.ofEpochMilli(5000L)
        )
        val exDoc = ExceptionMapper.toDocument(ex, dir)
        assertEquals(ex, ExceptionMapper.toDomain(exDoc, dir))
    }

    @Test fun roundTripsNotificationPreferences() {
        val prefs = NotificationPreferences(
            notifyCreate = true,
            notifyComplete = false,
            notifyTogetherEdit = true,
            remindersEnabled = true,
            dailySummaryEnabled = true,
            dailySummaryTime = LocalTime.of(7, 45),
            notifyAffection = false,
            defaultReminderMinutes = 10,
            hideLockScreenDetails = true
        )
        val id = java.util.UUID.randomUUID()
        val doc = NotificationPreferencesMapper.toDocument(prefs, mapOf(id to 60), 1000L)
        assertEquals(prefs, NotificationPreferencesMapper.toPreferences(doc))
        assertEquals(mapOf(id to 60), NotificationPreferencesMapper.toActivityReminders(doc))
    }

    @Test fun rejectsUnknownParticipantAndUnknownCreator() {
        val entry = Entry(
            details = Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30)),
            creator = Participant.FIRST
        )
        val doc = ActivityMapper.toDocument(entry, dir, zone).toMutableMap()
        assertNull(ActivityMapper.toDomain(entry.id.toString(), doc + ("participants" to listOf("uid-intruder")), dir))
        assertNull(ActivityMapper.toDomain(entry.id.toString(), doc + ("participants" to listOf("uid-a", "uid-a")), dir))
        assertNull(ActivityMapper.toDomain(entry.id.toString(), doc + ("createdBy" to "uid-intruder"), dir))
        assertNull(ActivityMapper.toDomain(entry.id.toString(), doc + ("revision" to 0L), dir))
    }

    @Test fun dailySummaryStorageDoesNotDependOnDeviceDigits() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            val prefs = NotificationPreferences(dailySummaryTime = LocalTime.of(7, 45))
            val doc = NotificationPreferencesMapper.toDocument(prefs, emptyMap(), 1000L)
            assertEquals("07:45", doc["dailySummaryTime"])
            assertEquals(prefs, NotificationPreferencesMapper.toPreferences(doc))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}

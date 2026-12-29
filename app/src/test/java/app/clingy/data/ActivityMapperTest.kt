package app.clingy.data

import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.Participant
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

    @Test fun roundTripsTogetherAndOvernightActivity() {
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
        assertEquals(listOf("uid-a", "uid-b"), doc["participants"])
        assertEquals("uid-a", doc["createdBy"])
        val parsed = ActivityMapper.toDomain(entry.id.toString(), doc, dir)
        assertEquals(entry, parsed)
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
}

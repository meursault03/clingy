package app.clingy.relationship

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RelationshipTest {
    private val fortaleza = ZoneId.of("America/Fortaleza")

    @Test fun unsetDateReturnsNull() {
        val clock = Clock.fixed(Instant.parse("2030-05-10T12:00:00Z"), ZoneOffset.UTC)
        assertNull(HomeSpace(sinceDate = null, zoneId = fortaleza).daysTogether(clock))
    }

    @Test fun startDayCountsAsZeroAndSubsequentDaysIncrement() {
        val clock = Clock.fixed(Instant.parse("2030-05-10T15:00:00Z"), ZoneOffset.UTC)
        val today = LocalDate.of(2030, 5, 10)
        assertEquals(0L, HomeSpace(sinceDate = today, zoneId = fortaleza).daysTogether(clock))
        assertEquals(1L, HomeSpace(sinceDate = today.minusDays(1), zoneId = fortaleza).daysTogether(clock))
        assertEquals(842L, HomeSpace(sinceDate = today.minusDays(842), zoneId = fortaleza).daysTogether(clock))
    }

    @Test fun futureDateIsRejectedAndReturnsNullCount() {
        val clock = Clock.fixed(Instant.parse("2030-05-10T15:00:00Z"), ZoneOffset.UTC)
        val tomorrow = LocalDate.of(2030, 5, 11)
        assertEquals(DateIssue.FUTURE, validateSinceDate(tomorrow, clock, fortaleza))
        assertNull(HomeSpace(sinceDate = tomorrow, zoneId = fortaleza).daysTogether(clock))
        assertNull(validateSinceDate(null, clock, fortaleza))
    }

    @Test fun rolloverUsesCoupleTimeZoneInsteadOfUtc() {
        // 2030-05-11 01:30 UTC is still 2030-05-10 22:30 in America/Fortaleza (UTC-3)
        val lateNightFortaleza = Clock.fixed(Instant.parse("2030-05-11T01:30:00Z"), ZoneOffset.UTC)
        val start = LocalDate.of(2030, 5, 10)
        assertEquals(0L, HomeSpace(sinceDate = start, zoneId = fortaleza).daysTogether(lateNightFortaleza))
        assertEquals(1L, HomeSpace(sinceDate = start, zoneId = ZoneOffset.UTC).daysTogether(lateNightFortaleza))
        assertEquals(DateIssue.FUTURE, validateSinceDate(LocalDate.of(2030, 5, 11), lateNightFortaleza, fortaleza))

        // 2030-05-11 03:00 UTC is 2030-05-11 00:00 in America/Fortaleza -> rolls over to day 1
        val midnightFortaleza = Clock.fixed(Instant.parse("2030-05-11T03:00:00Z"), ZoneOffset.UTC)
        assertEquals(1L, HomeSpace(sinceDate = start, zoneId = fortaleza).daysTogether(midnightFortaleza))
    }

    @Test fun displayNameValidationAndFirstNameExtraction() {
        assertEquals(NameIssue.BLANK, validateDisplayName("   "))
        assertEquals(NameIssue.TOO_LONG, validateDisplayName("a".repeat(41)))
        assertNull(validateDisplayName("Alex"))
        assertNull(validateDisplayName("a".repeat(40)))

        assertEquals("Taylor", extractFirstName("  Taylor Jordan  "))
        assertNull(extractFirstName("   "))
        assertNull(extractFirstName(null))
        assertEquals(40, extractFirstName("x".repeat(60))?.length)
    }

    @Test fun coupleNamesNormalizationStripsBlanks() {
        val raw = CoupleNames(self = "  Pat  ", partner = "   ")
        assertEquals(CoupleNames(self = "Pat", partner = null), raw.normalized())
        assertEquals(false, raw.normalized().isComplete())
        assertEquals(true, CoupleNames("Pat", "Lee").normalized().isComplete())
    }
}

package app.clingy.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Year
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID

enum class RecurrenceFrequency { DAILY, WEEKLY, MONTHLY, YEARLY }

enum class EditScope { THIS_ONLY, THIS_AND_FOLLOWING, ENTIRE_SERIES }

data class RecurrenceRule(
    val frequency: RecurrenceFrequency,
    val interval: Int = 1,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val until: LocalDate? = null
) {
    fun normalized(): RecurrenceRule = when (frequency) {
        RecurrenceFrequency.WEEKLY -> copy(weekdays = weekdays.toSortedSet())
        else -> copy(weekdays = emptySet())
    }
}

data class SeriesException(
    val seriesId: UUID,
    val originalDate: LocalDate,
    val skipped: Boolean = false,
    val completed: Boolean = false,
    val overrideDetails: Draft? = null,
    val revision: Long = 1L,
    val updatedAt: Instant = Instant.EPOCH,
    val pending: Boolean = false
) {
    init {
        require(revision >= 1L)
        require(overrideDetails == null || (overrideDetails.issue == null && overrideDetails.repeat == null))
    }

    fun nextRevision(): Long = revision + 1L
}

data class Occurrence(
    val entry: Entry,
    val originalDate: LocalDate?,
    val effectiveDetails: Draft,
    val completed: Boolean,
    val exception: SeriesException? = null,
    val pending: Boolean = entry.pending || (exception?.pending == true)
) {
    val isRecurring: Boolean get() = entry.details.repeat != null
    fun allows(member: Participant) = entry.details.participant.allows(member) && effectiveDetails.participant.allows(member)
    val isMoved: Boolean get() = originalDate != null && effectiveDetails.date != null && effectiveDetails.date != originalDate
    val stableKey: String get() = "${entry.id}:${originalDate ?: "anytime"}"

    fun seriesDraft(edit: Draft): Draft {
        if (!isRecurring) return edit
        val base = entry.details
        val shown = effectiveDetails
        val anchor = if (edit.date == shown.date) base.date else edit.date
        val span = edit.date?.let { start -> edit.endDate?.let { ChronoUnit.DAYS.between(start, it) } }
        return edit.copy(
            title = if (edit.title == shown.title) base.title else edit.title,
            participant = if (edit.participant == shown.participant) base.participant else edit.participant,
            start = if (edit.start == shown.start) base.start else edit.start,
            end = if (edit.end == shown.end) base.end else edit.end,
            date = anchor,
            endDate = if (edit.endDate == shown.endDate && edit.date == shown.date) base.endDate
                else span?.let { anchor?.plusDays(it) }
        )
    }

    fun occursOn(day: LocalDate): Boolean {
        val first = effectiveDetails.date ?: return false
        val last = effectiveDetails.endDate ?: first
        return day in first..last && (day == first || day != last || effectiveDetails.end != LocalTime.MIDNIGHT)
    }

    fun overlaps(windowStart: LocalDate, windowEnd: LocalDate): Boolean {
        val first = effectiveDetails.date ?: return false
        val last = effectiveDetails.endDate ?: first
        if (last < windowStart || first > windowEnd) return false
        val effectiveLast = if (last > first && effectiveDetails.end == LocalTime.MIDNIGHT) last.minusDays(1) else last
        return effectiveLast >= windowStart && first <= windowEnd
    }
}

data class SplitPlan(
    val truncatedOriginal: Entry?,
    val successor: Entry,
    val migratedExceptions: List<SeriesException>
)

private const val MAX_EXPANSION_STEPS = 4096

fun expandEntry(
    entry: Entry,
    exceptionsByOriginalDate: Map<LocalDate, SeriesException>,
    windowStart: LocalDate,
    windowEnd: LocalDate
): List<Occurrence> {
    if (entry.isDeleted || windowEnd < windowStart) return emptyList()
    val rule = entry.details.repeat
    if (rule == null) {
        val occ = Occurrence(
            entry = entry,
            originalDate = entry.details.date,
            effectiveDetails = entry.details,
            completed = entry.completed,
            exception = null,
            pending = entry.pending
        )
        return if (occ.overlaps(windowStart, windowEnd)) listOf(occ) else emptyList()
    }

    val seriesStart = entry.details.date ?: return emptyList()
    val spanDays = entry.details.endDate?.let { ChronoUnit.DAYS.between(seriesStart, it).coerceAtLeast(0L) } ?: 0L
    val effectiveEnd = rule.until?.let { if (it < windowEnd) it else windowEnd } ?: windowEnd
    val searchStart = windowStart.minusDays(spanDays).let { if (it > seriesStart) it else seriesStart }

    val candidateDates = if (searchStart <= effectiveEnd) {
        generateDatesInWindow(seriesStart, rule, searchStart, effectiveEnd)
    } else {
        emptyList()
    }

    val results = mutableListOf<Occurrence>()
    val seenOriginalDates = mutableSetOf<LocalDate>()

    for (originalDate in candidateDates) {
        seenOriginalDates += originalDate
        val ex = exceptionsByOriginalDate[originalDate]
        if (ex?.skipped == true) continue
        val effective = ex?.overrideDetails ?: occurrenceDetails(entry.details, originalDate, spanDays)
        val occ = Occurrence(
            entry = entry,
            originalDate = originalDate,
            effectiveDetails = effective,
            completed = ex?.completed ?: false,
            exception = ex,
            pending = entry.pending || (ex?.pending == true)
        )
        if (occ.overlaps(windowStart, windowEnd)) {
            results += occ
        }
    }

    // Include occurrences moved into the window from an original date outside the generated window.
    for (ex in exceptionsByOriginalDate.values) {
        if (ex.skipped || ex.originalDate in seenOriginalDates) continue
        val override = ex.overrideDetails ?: continue
        if (ex.originalDate < seriesStart || (rule.until != null && ex.originalDate > rule.until)) continue
        val occ = Occurrence(
            entry = entry,
            originalDate = ex.originalDate,
            effectiveDetails = override,
            completed = ex.completed,
            exception = ex,
            pending = entry.pending || ex.pending
        )
        if (occ.overlaps(windowStart, windowEnd)) {
            results += occ
        }
    }

    return results
}

fun occurrenceDetails(seriesDetails: Draft, originalDate: LocalDate, spanDays: Long): Draft =
    seriesDetails.copy(
        date = originalDate,
        endDate = if (spanDays > 0L) originalDate.plusDays(spanDays) else null,
        repeat = null
    )

fun generateDatesInWindow(
    seriesStart: LocalDate,
    rule: RecurrenceRule,
    searchStart: LocalDate,
    searchEnd: LocalDate
): List<LocalDate> {
    if (rule.interval < 1 || searchEnd < searchStart || searchEnd < seriesStart) return emptyList()
    val effectiveStart = if (searchStart > seriesStart) searchStart else seriesStart
    val effectiveEnd = rule.until?.let { if (it < searchEnd) it else searchEnd } ?: searchEnd
    if (effectiveEnd < effectiveStart) return emptyList()

    val dates = mutableListOf<LocalDate>()
    val interval = rule.interval.toLong()
    var steps = 0

    when (rule.frequency) {
        RecurrenceFrequency.DAILY -> {
            val daysFromStart = ChronoUnit.DAYS.between(seriesStart, effectiveStart)
            val firstStep = if (daysFromStart <= 0L) 0L else ((daysFromStart + interval - 1L) / interval)
            var cursor = seriesStart.plusDays(firstStep * interval)
            while (!cursor.isAfter(effectiveEnd) && steps++ < MAX_EXPANSION_STEPS) {
                dates += cursor
                cursor = cursor.plusDays(interval)
            }
        }
        RecurrenceFrequency.WEEKLY -> {
            val weekdays = rule.weekdays.ifEmpty { setOf(seriesStart.dayOfWeek) }.toSortedSet()
            val anchorMonday = seriesStart.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val startMonday = effectiveStart.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val weeksFromAnchor = ChronoUnit.WEEKS.between(anchorMonday, startMonday)
            val firstWeekStep = if (weeksFromAnchor <= 0L) 0L else ((weeksFromAnchor / interval) * interval)
            var weekCursor = anchorMonday.plusWeeks(firstWeekStep)
            if (weekCursor.plusDays(6).isBefore(effectiveStart)) {
                weekCursor = weekCursor.plusWeeks(interval)
            }
            while (!weekCursor.isAfter(effectiveEnd) && steps++ < MAX_EXPANSION_STEPS) {
                for (dow in weekdays) {
                    val candidate = weekCursor.plusDays((dow.value - 1).toLong())
                    if (!candidate.isBefore(effectiveStart) && !candidate.isAfter(effectiveEnd)) {
                        dates += candidate
                    }
                }
                weekCursor = weekCursor.plusWeeks(interval)
            }
        }
        RecurrenceFrequency.MONTHLY -> {
            val anchorYm = YearMonth.from(seriesStart)
            val anchorDay = seriesStart.dayOfMonth
            val targetYm = YearMonth.from(effectiveStart)
            val monthsFromAnchor = ChronoUnit.MONTHS.between(anchorYm, targetYm)
            val firstStep = if (monthsFromAnchor <= 0L) 0L else ((monthsFromAnchor + interval - 1L) / interval)
            // If exact step is before targetYm, advance; if previous step equals targetYm, check that too.
            var ymStep = firstStep
            val prevCandidateYm = if (firstStep > 0L) anchorYm.plusMonths((firstStep - 1L) * interval) else null
            if (prevCandidateYm != null && prevCandidateYm == targetYm) {
                ymStep = firstStep - 1L
            }
            var ym = anchorYm.plusMonths(ymStep * interval)
            val endYm = YearMonth.from(effectiveEnd)
            while (!ym.isAfter(endYm) && steps++ < MAX_EXPANSION_STEPS) {
                // ADR 02 rule: skip months that do not contain anchorDay (e.g., Jan 31 skips Feb/Apr/Jun/Sep/Nov).
                if (anchorDay <= ym.lengthOfMonth()) {
                    val candidate = ym.atDay(anchorDay)
                    if (!candidate.isBefore(effectiveStart) && !candidate.isAfter(effectiveEnd)) {
                        dates += candidate
                    }
                }
                ym = ym.plusMonths(interval)
            }
        }
        RecurrenceFrequency.YEARLY -> {
            val anchorYear = seriesStart.year
            val anchorMonth = seriesStart.month
            val anchorDay = seriesStart.dayOfMonth
            val yearsFromAnchor = (effectiveStart.year - anchorYear).toLong()
            val firstStep = if (yearsFromAnchor <= 0L) 0L else ((yearsFromAnchor / interval) * interval)
            var year = anchorYear + (firstStep * interval).toInt()
            if (year < effectiveStart.year) year += rule.interval
            while (year <= effectiveEnd.year && steps++ < MAX_EXPANSION_STEPS) {
                // ADR 02 rule: skip Feb 29 in non-leap years.
                val validInYear = anchorMonth != java.time.Month.FEBRUARY || anchorDay != 29 || Year.isLeap(year.toLong())
                if (validInYear) {
                    val candidate = LocalDate.of(year, anchorMonth, anchorDay)
                    if (!candidate.isBefore(effectiveStart) && !candidate.isAfter(effectiveEnd)) {
                        dates += candidate
                    }
                }
                year += rule.interval
            }
        }
    }

    return dates
}

fun previousOccurrenceDate(series: Entry, beforeExclusive: LocalDate): LocalDate? {
    val start = series.details.date ?: return null
    val rule = series.details.repeat ?: return null
    if (!beforeExclusive.isAfter(start)) return null
    val end = minOf(beforeExclusive.minusDays(1), rule.until ?: beforeExclusive)
    // At most one Gregorian cycle of candidate years, including sparse leap-day rules.
    val unit = when (rule.frequency) {
        RecurrenceFrequency.DAILY -> ChronoUnit.DAYS
        RecurrenceFrequency.WEEKLY -> ChronoUnit.WEEKS
        RecurrenceFrequency.MONTHLY -> ChronoUnit.MONTHS
        RecurrenceFrequency.YEARLY -> ChronoUnit.YEARS
    }
    val steps = if (unit == ChronoUnit.YEARS) 400L else 12L
    val from = if (unit.between(start, end) <= steps * rule.interval) start else end.minus(steps * rule.interval, unit)
    val candidates = generateDatesInWindow(start, rule, from, end)
    return candidates.lastOrNull()
}

package app.clingy.schedule

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

enum class Participant {
    FIRST, SECOND, TOGETHER;

    fun allows(member: Participant) = this == TOGETHER || this == member
}
enum class Issue {
    TITLE,
    START_REQUIRED,
    END_REQUIRED,
    DATE_REQUIRED,
    END_ORDER,
    REPEAT_DATE_REQUIRED,
    REPEAT_INTERVAL,
    REPEAT_WEEKDAYS,
    REPEAT_UNTIL_ORDER
}

data class Draft(
    val title: String = "",
    val participant: Participant = Participant.FIRST,
    val date: LocalDate? = null,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val endDate: LocalDate? = null,
    val repeat: RecurrenceRule? = null
) {
    val issue: Issue?
        get() = when {
            title.trim().length !in 1..160 -> Issue.TITLE
            end != null && start == null -> Issue.START_REQUIRED
            endDate != null && end == null -> Issue.END_REQUIRED
            endDate != null && date == null -> Issue.DATE_REQUIRED
            endDate != null && date != null && endDate < date -> Issue.END_ORDER
            end != null && start != null && (endDate == null || endDate == date) && end <= start ->
                Issue.END_ORDER
            repeat != null && date == null -> Issue.REPEAT_DATE_REQUIRED
            repeat != null && repeat.interval < 1 -> Issue.REPEAT_INTERVAL
            repeat != null && repeat.frequency == RecurrenceFrequency.WEEKLY && repeat.weekdays.isEmpty() ->
                Issue.REPEAT_WEEKDAYS
            repeat != null && repeat.until != null && date != null && repeat.until < date ->
                Issue.REPEAT_UNTIL_ORDER
            else -> null
        }
}

data class Entry(
    val details: Draft,
    val creator: Participant,
    val id: UUID = UUID.randomUUID(),
    val completed: Boolean = false,
    val revision: Long = 1L,
    val updatedAt: Instant = Instant.EPOCH,
    val deletedAt: Instant? = null,
    val pending: Boolean = false
) {
    init {
        require(creator != Participant.TOGETHER && details.issue == null && revision >= 1L)
    }

    val isDeleted: Boolean get() = deletedAt != null

    fun nextRevision(): Long = revision + 1L

    fun occursOn(day: LocalDate): Boolean {
        if (isDeleted) return false
        if (details.repeat != null) {
            return expandEntry(this, emptyMap(), day, day).isNotEmpty()
        }
        val first = details.date ?: return false
        val last = details.endDate ?: first
        return day in first..last && (day == first || day != last || details.end != LocalTime.MIDNIGHT)
    }
}

data class Agenda(
    val entries: List<Entry> = emptyList(),
    val exceptions: List<SeriesException> = emptyList()
) {
    val activeEntries: List<Entry> get() = entries.filterNot { it.isDeleted }

    private fun exceptionsBySeries(): Map<UUID, Map<LocalDate, SeriesException>> =
        exceptions.groupBy { it.seriesId }.mapValues { (_, list) -> list.associateBy { it.originalDate } }

    fun exceptionsFor(seriesId: UUID): Map<LocalDate, SeriesException> =
        exceptions.filter { it.seriesId == seriesId }.associateBy { it.originalDate }

    fun today(clock: Clock) = on(LocalDate.now(clock))

    fun todayOccurrences(clock: Clock, zoneId: ZoneId): List<Occurrence> =
        occurrencesOn(clock.instant().atZone(zoneId).toLocalDate())

    fun occurrencesIn(windowStart: LocalDate, windowEnd: LocalDate): List<Occurrence> {
        if (windowEnd < windowStart) return emptyList()
        val bySeries = exceptionsBySeries()
        return activeEntries.flatMap { entry ->
            expandEntry(entry, bySeries[entry.id].orEmpty(), windowStart, windowEnd)
        }
    }

    fun occurrencesOn(day: LocalDate): List<Occurrence> =
        occurrencesIn(day, day).sortedWith(
            compareBy<Occurrence>(
                { it.completed },
                { if (it.effectiveDetails.date == day) it.effectiveDetails.start else LocalTime.MIN },
                { it.effectiveDetails.title.lowercase() },
                { it.stableKey }
            )
        )

    fun anytimeOccurrences(): List<Occurrence> =
        activeEntries
            .filter { it.details.date == null && it.details.repeat == null }
            .map {
                Occurrence(
                    entry = it,
                    originalDate = null,
                    effectiveDetails = it.details,
                    completed = it.completed,
                    exception = null,
                    pending = it.pending
                )
            }
            .sortedWith(
                compareBy<Occurrence>(
                    { it.completed },
                    { it.effectiveDetails.start },
                    { it.effectiveDetails.title.lowercase() },
                    { it.stableKey }
                )
            )

    fun on(day: LocalDate): List<Entry> =
        occurrencesOn(day).map { it.entry }.distinctBy { it.id }

    val anytime: List<Entry>
        get() = anytimeOccurrences().map { it.entry }

    fun find(id: UUID): Entry? = entries.find { it.id == id }

    fun findException(seriesId: UUID, originalDate: LocalDate): SeriesException? =
        exceptions.find { it.seriesId == seriesId && it.originalDate == originalDate }

    fun save(
        draft: Draft,
        original: Entry? = null,
        actor: Participant = Participant.FIRST,
        at: Instant = Instant.EPOCH
    ): Agenda {
        val clean = draft.copy(
            title = draft.title.trim(),
            repeat = draft.repeat?.normalized()
        )
        if (original == null) return Agenda(entries + Entry(clean, actor, revision = 1L, updatedAt = at), exceptions)
        require(!original.isDeleted)
        return replace(original, original.copy(details = clean, revision = original.nextRevision(), updatedAt = at))
    }

    fun complete(entry: Entry, done: Boolean, at: Instant = Instant.EPOCH): Agenda {
        require(!entry.isDeleted)
        return replace(entry, entry.copy(completed = done, revision = entry.nextRevision(), updatedAt = at))
    }

    // Undo only the revision produced by this toggle. A newer edit belongs to someone else.
    fun completedVersion(before: Occurrence, done: Boolean): Occurrence? {
        val current = find(before.entry.id)?.takeUnless { it.isDeleted } ?: return null
        if (!before.isRecurring) {
            if (current.revision != before.entry.nextRevision() || current.completed != done ||
                current.details != before.entry.details) return null
            return before.copy(entry = current, completed = done, pending = current.pending)
        }
        if (current.revision != before.entry.revision) return null
        val after = before.target()?.resolve(this, current) ?: return null
        val ex = after.exception ?: return null
        if (ex.skipped || ex.revision != (before.exception?.nextRevision() ?: 1L) ||
            ex.overrideDetails != before.exception?.overrideDetails || after.completed != done) return null
        return after
    }

    fun completeOccurrence(occurrence: Occurrence, done: Boolean, at: Instant = Instant.EPOCH): Agenda {
        if (!occurrence.isRecurring || occurrence.originalDate == null) {
            return complete(occurrence.entry, done, at)
        }
        val existing = findException(occurrence.entry.id, occurrence.originalDate)
        val updated = if (existing == null) {
            SeriesException(
                seriesId = occurrence.entry.id,
                originalDate = occurrence.originalDate,
                completed = done,
                revision = 1L,
                updatedAt = at
            )
        } else {
            existing.copy(
                completed = done,
                revision = existing.nextRevision(),
                updatedAt = at
            )
        }
        return upsertException(updated)
    }

    fun upsertException(exception: SeriesException): Agenda {
        val filtered = exceptions.filterNot {
            it.seriesId == exception.seriesId && it.originalDate == exception.originalDate
        }
        return copy(exceptions = filtered + exception)
    }

    fun softDelete(entry: Entry, at: Instant): Agenda {
        require(!entry.isDeleted)
        return replace(entry, entry.copy(deletedAt = at, revision = entry.nextRevision(), updatedAt = at))
    }

    fun remove(entry: Entry) = Agenda(
        entries = entries - entry,
        exceptions = exceptions.filterNot { it.seriesId == entry.id }
    )

    fun splitSeries(
        series: Entry,
        splitDate: LocalDate,
        replacement: Draft,
        actor: Participant,
        at: Instant
    ): SplitPlan {
        require(!series.isDeleted && series.details.repeat != null && series.details.date != null)
        val cleanReplacement = replacement.copy(
            title = replacement.title.trim(),
            repeat = replacement.repeat?.normalized()
        )
        require(cleanReplacement.issue == null)

        val seriesStart = series.details.date
        val truncatedOriginal = if (splitDate.isAfter(seriesStart)) {
            val newUntil = previousOccurrenceDate(series, splitDate) ?: splitDate.minusDays(1)
            if (newUntil < seriesStart) {
                series.copy(deletedAt = at, revision = series.nextRevision(), updatedAt = at)
            } else {
                series.copy(
                    details = series.details.copy(repeat = series.details.repeat.copy(until = newUntil)),
                    revision = series.nextRevision(),
                    updatedAt = at
                )
            }
        } else {
            series.copy(deletedAt = at, revision = series.nextRevision(), updatedAt = at)
        }

        val successor = Entry(
            details = cleanReplacement,
            creator = actor,
            id = UUID.randomUUID(),
            completed = false,
            revision = 1L,
            updatedAt = at
        )

        val migrated = if (cleanReplacement.repeat != null) {
            exceptions.filter { it.seriesId == series.id && !it.originalDate.isBefore(splitDate) }
                .map { ex ->
                    ex.copy(
                        seriesId = successor.id,
                        revision = 1L,
                        updatedAt = at
                    )
                }
        } else {
            emptyList()
        }

        return SplitPlan(
            truncatedOriginal = truncatedOriginal,
            successor = successor,
            migratedExceptions = migrated
        )
    }

    fun applySplit(plan: SplitPlan): Agenda {
        val nextEntries = entries.map { entry ->
            if (plan.truncatedOriginal != null && entry.id == plan.truncatedOriginal.id) {
                plan.truncatedOriginal
            } else {
                entry
            }
        } + plan.successor
        val keptExceptions = if (plan.truncatedOriginal != null) {
            exceptions.filterNot {
                it.seriesId == plan.truncatedOriginal.id &&
                    plan.migratedExceptions.any { migrated -> migrated.originalDate == it.originalDate }
            }
        } else {
            exceptions
        }
        return Agenda(entries = nextEntries, exceptions = keptExceptions + plan.migratedExceptions)
    }

    private fun replace(entry: Entry, updated: Entry): Agenda {
        require(entry in entries)
        return copy(entries = entries.map { if (it.id == entry.id) updated else it })
    }
}

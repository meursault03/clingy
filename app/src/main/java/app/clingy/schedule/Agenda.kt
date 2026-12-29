package app.clingy.schedule

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

enum class Participant { FIRST, SECOND, TOGETHER }
enum class Issue { TITLE, START_REQUIRED, END_REQUIRED, DATE_REQUIRED, END_ORDER }

data class Draft(
    val title: String = "",
    val participant: Participant = Participant.FIRST,
    val date: LocalDate? = null,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val endDate: LocalDate? = null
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
        val first = details.date ?: return false
        val last = details.endDate ?: first
        return day in first..last && (day == first || day != last || details.end != LocalTime.MIDNIGHT)
    }
}

data class Agenda(val entries: List<Entry> = emptyList()) {
    val activeEntries: List<Entry> get() = entries.filterNot { it.isDeleted }

    fun today(clock: Clock) = on(LocalDate.now(clock))

    fun on(day: LocalDate) = activeEntries.filter { it.occursOn(day) }
        .sortedBy { if (it.details.date == day) it.details.start else LocalTime.MIN }

    val anytime get() = activeEntries.filter { it.details.date == null }.sortedBy { it.details.start }

    fun find(id: UUID): Entry? = entries.find { it.id == id }

    fun save(
        draft: Draft,
        original: Entry? = null,
        actor: Participant = Participant.FIRST,
        at: Instant = Instant.EPOCH
    ): Agenda {
        val clean = draft.copy(title = draft.title.trim())
        if (original == null) return Agenda(entries + Entry(clean, actor, revision = 1L, updatedAt = at))
        require(!original.isDeleted)
        return replace(original, original.copy(details = clean, revision = original.nextRevision(), updatedAt = at))
    }

    fun complete(entry: Entry, done: Boolean, at: Instant = Instant.EPOCH): Agenda {
        require(!entry.isDeleted)
        return replace(entry, entry.copy(completed = done, revision = entry.nextRevision(), updatedAt = at))
    }

    fun softDelete(entry: Entry, at: Instant): Agenda {
        require(!entry.isDeleted)
        return replace(entry, entry.copy(deletedAt = at, revision = entry.nextRevision(), updatedAt = at))
    }

    fun remove(entry: Entry) = Agenda(entries - entry)

    private fun replace(entry: Entry, updated: Entry): Agenda {
        require(entry in entries)
        return Agenda(entries.map { if (it.id == entry.id) updated else it })
    }
}

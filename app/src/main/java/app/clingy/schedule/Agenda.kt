package app.clingy.schedule

import java.time.Clock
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
    val completed: Boolean = false
) {
    init {
        require(creator != Participant.TOGETHER && details.issue == null)
    }

    fun occursOn(day: LocalDate): Boolean {
        val first = details.date ?: return false
        val last = details.endDate ?: first
        return day in first..last && (day == first || day != last || details.end != LocalTime.MIDNIGHT)
    }
}

data class Agenda(val entries: List<Entry> = emptyList()) {
    fun today(clock: Clock) = on(LocalDate.now(clock))

    fun on(day: LocalDate) = entries.filter { it.occursOn(day) }
        .sortedBy { if (it.details.date == day) it.details.start else LocalTime.MIN }

    val anytime get() = entries.filter { it.details.date == null }.sortedBy { it.details.start }

    fun save(draft: Draft, original: Entry? = null): Agenda {
        val clean = draft.copy(title = draft.title.trim())
        if (original == null) return Agenda(entries + Entry(clean, Participant.FIRST))
        return replace(original, original.copy(details = clean))
    }

    fun complete(entry: Entry, done: Boolean) = replace(entry, entry.copy(completed = done))

    fun remove(entry: Entry) = Agenda(entries - entry)

    private fun replace(entry: Entry, updated: Entry): Agenda {
        require(entry in entries)
        return Agenda(entries.map { if (it.id == entry.id) updated else it })
    }
}

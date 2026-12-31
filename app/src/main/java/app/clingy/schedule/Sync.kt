package app.clingy.schedule

import java.time.LocalDate

data class OccurrenceTarget(val date: LocalDate, val scope: EditScope) {
    init {
        require(scope != EditScope.ENTIRE_SERIES)
    }

    fun resolve(agenda: Agenda, entry: Entry): Occurrence? {
        val start = entry.details.date ?: return null
        val rule = entry.details.repeat ?: return null
        if (entry.isDeleted || generateDatesInWindow(start, rule, date, date).isEmpty()) return null
        val ex = agenda.findException(entry.id, date)
        val span = (entry.details.endDate ?: start).toEpochDay() - start.toEpochDay()
        val details = ex?.overrideDetails ?: occurrenceDetails(entry.details, date, span)
        return Occurrence(entry, date, details, ex?.completed ?: false, ex)
    }
}

fun Occurrence.target(scope: EditScope = EditScope.THIS_ONLY): OccurrenceTarget? =
    if (isRecurring && originalDate != null && scope != EditScope.ENTIRE_SERIES) OccurrenceTarget(originalDate, scope) else null

fun Agenda.staleOccurrence(occurrence: Occurrence): WriteResult.Conflict? {
    val latest = find(occurrence.entry.id)
    val date = occurrence.originalDate ?: return null
    if (latest != null && !latest.isDeleted && latest.revision == occurrence.entry.revision &&
        findException(latest.id, date)?.revision == occurrence.exception?.revision
    ) return null
    return WriteResult.Conflict(latest, conflictReasonFor(latest))
}

enum class ConflictReason { STALE_REVISION, DELETED }
enum class FailureReason { UNAUTHORIZED, NETWORK, INVALID }

sealed interface WriteResult {
    data class Applied(val entry: Entry, val pending: Boolean = false) : WriteResult
    data class Conflict(val latest: Entry?, val reason: ConflictReason, val operationId: String? = null) : WriteResult
    data class Failed(val reason: FailureReason) : WriteResult
}

sealed interface ConflictAction {
    val base: Entry
    val target: OccurrenceTarget?

    data class SaveDraft(override val base: Entry, val draft: Draft, override val target: OccurrenceTarget? = null) : ConflictAction
    data class SetCompleted(override val base: Entry, val done: Boolean, override val target: OccurrenceTarget? = null) : ConflictAction
    data class DeleteEntry(override val base: Entry, override val target: OccurrenceTarget? = null) : ConflictAction
}

data class SyncConflict(
    val action: ConflictAction,
    val latest: Entry?,
    val reason: ConflictReason,
    val operationId: String? = null
) {
    fun canRetry(agenda: Agenda): Boolean {
        if (latest == null || latest.isDeleted) return action is ConflictAction.SaveDraft
        if (!latest.details.participant.allows(Participant.FIRST)) return false
        val target = action.target
        if (target == null) return (action.base.details.repeat == null) == (latest.details.repeat == null)
        val occurrence = target.resolve(agenda, latest) ?: return false
        if (target.scope == EditScope.THIS_AND_FOLLOWING && latest.details.date == target.date &&
            action.base.details.date != target.date
        ) return false
        return occurrence.allows(Participant.FIRST) && (occurrence.exception?.skipped != true || action is ConflictAction.SaveDraft)
    }
}

sealed interface SpaceAccess {
    data object Unavailable : SpaceAccess
    data object SignedOut : SpaceAccess
    data object Checking : SpaceAccess
    data object Denied : SpaceAccess
    data class Authorized(val member: Participant) : SpaceAccess
}

data class SyncSnapshot(
    val access: SpaceAccess,
    val agenda: Agenda = Agenda(),
    val loading: Boolean = false,
    val offline: Boolean = false,
    val pendingSync: Boolean = false,
    val loadError: Boolean = false,
    val emptyCacheOffline: Boolean = false
)

fun conflictReasonFor(latest: Entry?): ConflictReason =
    if (latest == null || latest.isDeleted) ConflictReason.DELETED else ConflictReason.STALE_REVISION

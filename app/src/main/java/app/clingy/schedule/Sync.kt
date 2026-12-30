package app.clingy.schedule

enum class ConflictReason { STALE_REVISION, DELETED }
enum class FailureReason { UNAUTHORIZED, NETWORK, INVALID }

sealed interface WriteResult {
    data class Applied(val entry: Entry, val pending: Boolean = false) : WriteResult
    data class Conflict(val latest: Entry?, val reason: ConflictReason) : WriteResult
    data class Failed(val reason: FailureReason) : WriteResult
}

sealed interface ConflictAction {
    val base: Entry

    data class SaveDraft(override val base: Entry, val draft: Draft) : ConflictAction
    data class SetCompleted(override val base: Entry, val done: Boolean) : ConflictAction
    data class DeleteEntry(override val base: Entry) : ConflictAction
}

data class SyncConflict(
    val action: ConflictAction,
    val latest: Entry?,
    val reason: ConflictReason
)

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

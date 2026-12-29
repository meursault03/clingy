package app.clingy.data

import app.clingy.schedule.Agenda
import app.clingy.schedule.ConflictReason
import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.FailureReason
import app.clingy.schedule.Participant
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.schedule.SyncSnapshot
import app.clingy.schedule.WriteResult
import app.clingy.schedule.conflictReasonFor
import java.time.Clock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

class LocalAgendaGateway(
    private val clock: Clock,
    initial: Agenda,
    private val member: Participant = Participant.FIRST
) : AgendaGateway {
    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Authorized(member), initial))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 4)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    override suspend fun create(draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val current = state.value.agenda
        val updated = current.save(draft, actor = member, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        return WriteResult.Applied(updated.entries.last())
    }

    override suspend fun update(base: Entry, draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val current = state.value.agenda
        val latest = current.find(base.id)
        if (latest == null || latest.isDeleted || latest.revision != base.revision) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.save(draft, latest, actor = member, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun setCompleted(base: Entry, done: Boolean): WriteResult {
        val current = state.value.agenda
        val latest = current.find(base.id)
        if (latest == null || latest.isDeleted || latest.revision != base.revision) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.complete(latest, done, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun delete(base: Entry): WriteResult {
        val current = state.value.agenda
        val latest = current.find(base.id)
        if (latest == null || latest.isDeleted || latest.revision != base.revision) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.softDelete(latest, clock.instant())
        state.value = state.value.copy(agenda = updated)
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess = state.value.access
    override suspend fun signOut() = Unit
}

class UnavailableAgendaGateway : AgendaGateway {
    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Unavailable))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()
    override val lateConflicts: SharedFlow<SyncConflict> = MutableSharedFlow()

    override suspend fun create(draft: Draft) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun update(base: Entry, draft: Draft) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun setCompleted(base: Entry, done: Boolean) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun delete(base: Entry) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun signInWithGoogleIdToken(idToken: String) = SpaceAccess.Unavailable
    override suspend fun signOut() = Unit
}

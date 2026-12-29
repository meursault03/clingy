package app.clingy.data

import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.relationship.validateSinceDate
import app.clingy.schedule.Agenda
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
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

class LocalAgendaGateway(
    private val clock: Clock,
    initial: Agenda,
    private val member: Participant = Participant.FIRST,
    initialHome: HomeSpace = HomeSpace(
        sinceDate = LocalDate.now(clock).minusDays(842),
        zoneId = clock.zone,
        names = CoupleNames(self = "Sam", partner = "Alex")
    )
) : AgendaGateway {
    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Authorized(member), initial))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    private val homeState = MutableStateFlow(initialHome)
    override val home: StateFlow<HomeSpace> = homeState.asStateFlow()

    private val diagState = MutableStateFlow(SyncDiagnostics(lastSyncedAt = clock.instant()))
    override val diagnostics: StateFlow<SyncDiagnostics> = diagState.asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 4)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    override suspend fun create(draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val current = state.value.agenda
        val updated = current.save(draft, actor = member, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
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
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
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
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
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
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun updateSinceDate(date: LocalDate?): Boolean {
        val zone = homeState.value.zoneId
        if (validateSinceDate(date, clock, zone) != null) return false
        homeState.value = homeState.value.copy(sinceDate = date)
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
        return true
    }

    override suspend fun updateZoneId(zoneId: ZoneId): Boolean {
        homeState.value = homeState.value.copy(zoneId = zoneId)
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
        return true
    }

    override suspend fun updateNames(names: CoupleNames): Boolean {
        homeState.value = homeState.value.copy(names = names.normalized())
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
        return true
    }

    override suspend fun refreshNow(): Boolean {
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant())
        return true
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess = state.value.access
    override suspend fun signOut() = Unit
}

class UnavailableAgendaGateway : AgendaGateway {
    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Unavailable))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()
    override val home: StateFlow<HomeSpace> = MutableStateFlow(HomeSpace()).asStateFlow()
    override val diagnostics: StateFlow<SyncDiagnostics> = MutableStateFlow(SyncDiagnostics()).asStateFlow()
    override val lateConflicts: SharedFlow<SyncConflict> = MutableSharedFlow()

    override suspend fun create(draft: Draft) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun update(base: Entry, draft: Draft) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun setCompleted(base: Entry, done: Boolean) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun delete(base: Entry) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun signInWithGoogleIdToken(idToken: String) = SpaceAccess.Unavailable
    override suspend fun signOut() = Unit
}

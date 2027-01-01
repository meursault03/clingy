package app.clingy.data

import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.notifications.NotificationPreferences
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.relationship.validateSinceDate
import app.clingy.schedule.Agenda
import app.clingy.schedule.Draft
import app.clingy.schedule.EditScope
import app.clingy.schedule.Entry
import app.clingy.schedule.FailureReason
import app.clingy.schedule.Occurrence
import app.clingy.schedule.Participant
import app.clingy.schedule.SeriesException
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.schedule.SyncSnapshot
import app.clingy.schedule.WriteResult
import app.clingy.schedule.conflictReasonFor
import app.clingy.schedule.staleOccurrence
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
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
    ),
    initialPrefs: NotificationPreferences = NotificationPreferences(),
    initialReminders: Map<UUID, Int> = emptyMap()
) : AgendaGateway {
    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Authorized(member), initial))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    private val homeState = MutableStateFlow(initialHome)
    override val home: StateFlow<HomeSpace> = homeState.asStateFlow()

    private val diagState = MutableStateFlow(SyncDiagnostics(lastSyncedAt = clock.instant()))
    override val diagnostics: StateFlow<SyncDiagnostics> = diagState.asStateFlow()

    private val prefsState = MutableStateFlow(initialPrefs)
    override val notificationPreferences: StateFlow<NotificationPreferences> = prefsState.asStateFlow()

    private val remindersState = MutableStateFlow(initialReminders)
    override val activityReminders: StateFlow<Map<UUID, Int>> = remindersState.asStateFlow()

    private val gesturesState = MutableStateFlow<List<GestureEvent>>(emptyList())
    override val gestures: StateFlow<List<GestureEvent>> = gesturesState.asStateFlow()

    private val seenGesturesState = MutableStateFlow<Set<UUID>>(emptySet())
    override val seenGestureIds: StateFlow<Set<UUID>> = seenGesturesState.asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 4)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    private fun bumpSynced() {
        diagState.value = diagState.value.copy(lastSyncedAt = clock.instant(), lastCommitSentAt = clock.instant())
    }

    override suspend fun create(draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val current = state.value.agenda
        val updated = current.save(draft, actor = member, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        bumpSynced()
        return WriteResult.Applied(updated.entries.last())
    }

    override suspend fun update(base: Entry, draft: Draft): WriteResult {
        if (!base.details.participant.allows(member)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val current = state.value.agenda
        val latest = current.find(base.id)
        if (latest == null || latest.isDeleted || latest.revision != base.revision) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.save(draft, latest, actor = member, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        bumpSynced()
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun setCompleted(base: Entry, done: Boolean): WriteResult {
        if (!base.details.participant.allows(member)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = state.value.agenda
        val latest = current.find(base.id)
        if (latest == null || latest.isDeleted || latest.revision != base.revision) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.complete(latest, done, at = clock.instant())
        state.value = state.value.copy(agenda = updated)
        bumpSynced()
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun delete(base: Entry): WriteResult {
        if (!base.details.participant.allows(member)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = state.value.agenda
        val latest = current.find(base.id)
        if (latest == null || latest.isDeleted || latest.revision != base.revision) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.softDelete(latest, clock.instant())
        state.value = state.value.copy(agenda = updated)
        remindersState.value = remindersState.value - base.id
        bumpSynced()
        return WriteResult.Applied(updated.find(base.id)!!)
    }

    override suspend fun setOccurrenceCompleted(occurrence: Occurrence, done: Boolean): WriteResult {
        if (!occurrence.allows(member)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (!occurrence.isRecurring || occurrence.originalDate == null) {
            return setCompleted(occurrence.entry, done)
        }
        val current = state.value.agenda
        current.staleOccurrence(occurrence)?.let { return it }
        val latest = current.find(occurrence.entry.id)
        if (latest == null || latest.isDeleted) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        val updated = current.completeOccurrence(occurrence.copy(entry = latest), done, clock.instant())
        state.value = state.value.copy(agenda = updated)
        bumpSynced()
        return WriteResult.Applied(latest)
    }

    override suspend fun updateOccurrence(occurrence: Occurrence, draft: Draft, scope: EditScope): WriteResult {
        if (!occurrence.allows(member)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (occurrence.isRecurring && occurrence.originalDate == null) return WriteResult.Failed(FailureReason.INVALID)
        if (!occurrence.isRecurring || occurrence.originalDate == null || scope == EditScope.ENTIRE_SERIES) {
            return update(occurrence.entry, occurrence.seriesDraft(draft))
        }
        val current = state.value.agenda
        current.staleOccurrence(occurrence)?.let { return it }
        val latest = current.find(occurrence.entry.id)
        if (latest == null || latest.isDeleted) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        return when (scope) {
            EditScope.THIS_ONLY -> {
                val overrideDraft = draft.copy(title = draft.title.trim(), repeat = null)
                if (overrideDraft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
                val existing = current.findException(latest.id, occurrence.originalDate)
                val ex = if (existing == null) {
                    SeriesException(
                        seriesId = latest.id,
                        originalDate = occurrence.originalDate,
                        skipped = false,
                        completed = occurrence.completed,
                        overrideDetails = overrideDraft,
                        revision = 1L,
                        updatedAt = clock.instant()
                    )
                } else {
                    existing.copy(
                        skipped = false,
                        overrideDetails = overrideDraft,
                        revision = existing.nextRevision(),
                        updatedAt = clock.instant()
                    )
                }
                state.value = state.value.copy(agenda = current.upsertException(ex))
                bumpSynced()
                WriteResult.Applied(latest)
            }
            EditScope.THIS_AND_FOLLOWING -> {
                if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
                val plan = current.splitSeries(latest, occurrence.originalDate, draft, member, clock.instant())
                val updated = current.applySplit(plan)
                state.value = state.value.copy(agenda = updated)
                remindersState.value[latest.id]?.let { mins ->
                    remindersState.value = remindersState.value + (plan.successor.id to mins)
                }
                bumpSynced()
                WriteResult.Applied(plan.successor)
            }
            EditScope.ENTIRE_SERIES -> update(latest, draft)
        }
    }

    override suspend fun deleteOccurrence(occurrence: Occurrence, scope: EditScope): WriteResult {
        if (!occurrence.allows(member)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (occurrence.isRecurring && occurrence.originalDate == null) return WriteResult.Failed(FailureReason.INVALID)
        if (!occurrence.isRecurring || occurrence.originalDate == null || scope == EditScope.ENTIRE_SERIES) {
            return delete(occurrence.entry)
        }
        val current = state.value.agenda
        current.staleOccurrence(occurrence)?.let { return it }
        val latest = current.find(occurrence.entry.id)
        if (latest == null || latest.isDeleted) {
            return WriteResult.Conflict(latest, conflictReasonFor(latest))
        }
        return when (scope) {
            EditScope.THIS_ONLY -> {
                val existing = current.findException(latest.id, occurrence.originalDate)
                val ex = if (existing == null) {
                    SeriesException(
                        seriesId = latest.id,
                        originalDate = occurrence.originalDate,
                        skipped = true,
                        completed = false,
                        overrideDetails = null,
                        revision = 1L,
                        updatedAt = clock.instant()
                    )
                } else {
                    existing.copy(
                        skipped = true,
                        overrideDetails = null,
                        revision = existing.nextRevision(),
                        updatedAt = clock.instant()
                    )
                }
                state.value = state.value.copy(agenda = current.upsertException(ex))
                bumpSynced()
                WriteResult.Applied(latest)
            }
            EditScope.THIS_AND_FOLLOWING -> {
                val seriesStart = latest.details.date ?: return delete(latest)
                val splitDate = occurrence.originalDate
                val nextEntry = if (!splitDate.isAfter(seriesStart)) {
                    latest.copy(deletedAt = clock.instant(), revision = latest.nextRevision(), updatedAt = clock.instant())
                } else {
                    val prev = app.clingy.schedule.previousOccurrenceDate(latest, splitDate) ?: splitDate.minusDays(1)
                    if (prev < seriesStart) {
                        latest.copy(deletedAt = clock.instant(), revision = latest.nextRevision(), updatedAt = clock.instant())
                    } else {
                        latest.copy(
                            details = latest.details.copy(repeat = latest.details.repeat?.copy(until = prev)),
                            revision = latest.nextRevision(),
                            updatedAt = clock.instant()
                        )
                    }
                }
                val updatedEntries = current.entries.map { if (it.id == latest.id) nextEntry else it }
                val updatedExceptions = current.exceptions.filterNot {
                    it.seriesId == latest.id && !it.originalDate.isBefore(splitDate)
                }
                state.value = state.value.copy(agenda = Agenda(updatedEntries, updatedExceptions))
                bumpSynced()
                WriteResult.Applied(nextEntry)
            }
            EditScope.ENTIRE_SERIES -> delete(latest)
        }
    }

    override suspend fun updateNotificationPreferences(prefs: NotificationPreferences): Boolean {
        prefsState.value = prefs
        return true
    }

    override suspend fun setActivityReminder(activityId: UUID, minutesBefore: Int?): Boolean {
        remindersState.value = if (minutesBefore == null) {
            remindersState.value - activityId
        } else {
            remindersState.value + (activityId to minutesBefore)
        }
        return true
    }

    override suspend fun sendGesture(
        kind: GestureKind,
        occurrenceRef: String?,
        id: UUID
    ): Boolean {
        val event = GestureEvent(
            id = id,
            from = GestureActor.SELF,
            kind = kind,
            occurrenceRef = occurrenceRef,
            createdAt = clock.instant()
        )
        if (!event.isValid()) return false
        if (gesturesState.value.any { it.id == id }) return true
        gesturesState.value = gesturesState.value + event
        seenGesturesState.value = seenGesturesState.value + id
        return true
    }

    override suspend fun markGesturesSeen(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        seenGesturesState.value = seenGesturesState.value + ids
    }

    fun receivePartnerGesture(event: GestureEvent) {
        if (!event.isValid()) return
        if (gesturesState.value.any { it.id == event.id }) return
        gesturesState.value = gesturesState.value + event
    }

    override suspend fun updateSinceDate(date: LocalDate?): Boolean {
        val zone = homeState.value.zoneId
        if (validateSinceDate(date, clock, zone) != null) return false
        homeState.value = homeState.value.copy(sinceDate = date)
        bumpSynced()
        return true
    }

    override suspend fun updateZoneId(zoneId: ZoneId): Boolean {
        homeState.value = homeState.value.copy(zoneId = zoneId)
        bumpSynced()
        return true
    }

    override suspend fun updateNames(names: CoupleNames): Boolean {
        homeState.value = homeState.value.copy(names = names.normalized())
        bumpSynced()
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
    override val notificationPreferences: StateFlow<NotificationPreferences> =
        MutableStateFlow(NotificationPreferences()).asStateFlow()
    override val activityReminders: StateFlow<Map<UUID, Int>> = MutableStateFlow(emptyMap<UUID, Int>()).asStateFlow()
    override val lateConflicts: SharedFlow<SyncConflict> = MutableSharedFlow()

    override suspend fun create(draft: Draft) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun update(base: Entry, draft: Draft) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun setCompleted(base: Entry, done: Boolean) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun delete(base: Entry) = WriteResult.Failed(FailureReason.UNAUTHORIZED)
    override suspend fun signInWithGoogleIdToken(idToken: String) = SpaceAccess.Unavailable
    override suspend fun signOut() = Unit
}

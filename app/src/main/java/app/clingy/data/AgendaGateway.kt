package app.clingy.data

import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.notifications.NotificationPreferences
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Draft
import app.clingy.schedule.EditScope
import app.clingy.schedule.Entry
import app.clingy.schedule.FailureReason
import app.clingy.schedule.Occurrence
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.schedule.SyncSnapshot
import app.clingy.schedule.WriteResult
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val EmptyGesturesFlow: StateFlow<List<GestureEvent>> = MutableStateFlow(emptyList<GestureEvent>()).asStateFlow()
private val EmptySeenGesturesFlow: StateFlow<Set<UUID>> = MutableStateFlow(emptySet<UUID>()).asStateFlow()

data class SyncDiagnostics(
    val lastSyncedAt: Instant? = null,
    val lastCommitSentAt: Instant? = null,
    val lastPushReceivedAt: Instant? = null,
    val lastWidgetRenderedAt: Instant? = null,
    val fcmRegistered: Boolean = false,
    val workerConfigured: Boolean = false
)

interface AgendaGateway {
    val snapshots: StateFlow<SyncSnapshot>
    val lateConflicts: SharedFlow<SyncConflict>
    val home: StateFlow<HomeSpace>
    val diagnostics: StateFlow<SyncDiagnostics>
    val notificationPreferences: StateFlow<NotificationPreferences>
    val activityReminders: StateFlow<Map<UUID, Int>>
    val gestures: StateFlow<List<GestureEvent>> get() = EmptyGesturesFlow
    val seenGestureIds: StateFlow<Set<UUID>> get() = EmptySeenGesturesFlow

    suspend fun create(draft: Draft): WriteResult
    suspend fun update(base: Entry, draft: Draft): WriteResult
    suspend fun setCompleted(base: Entry, done: Boolean): WriteResult
    suspend fun delete(base: Entry): WriteResult

    suspend fun setOccurrenceCompleted(occurrence: Occurrence, done: Boolean): WriteResult =
        if (occurrence.isRecurring) WriteResult.Failed(FailureReason.INVALID) else setCompleted(occurrence.entry, done)

    suspend fun updateOccurrence(occurrence: Occurrence, draft: Draft, scope: EditScope): WriteResult =
        if (occurrence.isRecurring) WriteResult.Failed(FailureReason.INVALID) else update(occurrence.entry, draft)

    suspend fun deleteOccurrence(occurrence: Occurrence, scope: EditScope): WriteResult =
        if (occurrence.isRecurring) WriteResult.Failed(FailureReason.INVALID) else delete(occurrence.entry)

    suspend fun updateNotificationPreferences(prefs: NotificationPreferences): Boolean = false
    suspend fun setActivityReminder(activityId: UUID, minutesBefore: Int?): Boolean = false
    suspend fun sendGesture(
        kind: GestureKind,
        occurrenceRef: String? = null,
        id: UUID = UUID.randomUUID()
    ): Boolean = false
    suspend fun markGesturesSeen(ids: Collection<UUID>) {}

    suspend fun updateSinceDate(date: LocalDate?): Boolean = false
    suspend fun updateZoneId(zoneId: ZoneId): Boolean = false
    suspend fun updateNames(names: CoupleNames): Boolean = false
    suspend fun refreshNow(): Boolean = false
    suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess
    suspend fun signOut()
    suspend fun resolveConflict(operationId: String) {}
    fun close() {}
}

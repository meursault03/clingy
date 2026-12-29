package app.clingy.data

import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.schedule.SyncSnapshot
import app.clingy.schedule.WriteResult
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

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

    suspend fun create(draft: Draft): WriteResult
    suspend fun update(base: Entry, draft: Draft): WriteResult
    suspend fun setCompleted(base: Entry, done: Boolean): WriteResult
    suspend fun delete(base: Entry): WriteResult
    suspend fun updateSinceDate(date: LocalDate?): Boolean = false
    suspend fun updateZoneId(zoneId: ZoneId): Boolean = false
    suspend fun updateNames(names: CoupleNames): Boolean = false
    suspend fun refreshNow(): Boolean = false
    suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess
    suspend fun signOut()
    fun close() {}
}

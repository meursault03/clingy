package app.clingy.data

import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.schedule.SyncSnapshot
import app.clingy.schedule.WriteResult
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface AgendaGateway {
    val snapshots: StateFlow<SyncSnapshot>
    val lateConflicts: SharedFlow<SyncConflict>

    suspend fun create(draft: Draft): WriteResult
    suspend fun update(base: Entry, draft: Draft): WriteResult
    suspend fun setCompleted(base: Entry, done: Boolean): WriteResult
    suspend fun delete(base: Entry): WriteResult
    suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess
    suspend fun signOut()
    fun close() {}
}

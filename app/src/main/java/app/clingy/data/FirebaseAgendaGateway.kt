package app.clingy.data

import android.content.Context
import app.clingy.schedule.Agenda
import app.clingy.schedule.ConflictAction
import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.FailureReason
import app.clingy.schedule.Participant
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.schedule.SyncSnapshot
import app.clingy.schedule.WriteResult
import app.clingy.schedule.conflictReasonFor
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import java.time.Clock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

fun createFirebaseGateway(context: Context, clock: Clock): AgendaGateway? {
    val app = FirebaseApp.getApps(context).firstOrNull() ?: run {
        val options = FirebaseOptions.fromResource(context) ?: return null
        if (options.applicationId.isBlank() || options.apiKey.isBlank() || options.projectId.isNullOrBlank()) {
            return null
        }
        FirebaseApp.initializeApp(context, options)
    } ?: return null
    return FirebaseAgendaGateway(app, clock)
}

class FirebaseAgendaGateway(
    private val app: FirebaseApp,
    private val clock: Clock
) : AgendaGateway {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(app)
    private var firestore: FirebaseFirestore = configuredFirestore()
    private var listener: ListenerRegistration? = null
    private var directory: MemberDirectory? = null
    private val pendingActions = ConcurrentHashMap<UUID, ConflictAction>()

    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Checking, loading = true))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 8)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    init {
        scope.launch { refreshSession() }
    }

    private fun configuredFirestore(): FirebaseFirestore =
        FirebaseFirestore.getInstance(app).apply {
            firestoreSettings = firestoreSettings {
                setLocalCacheSettings(persistentCacheSettings {})
            }
        }

    private suspend fun refreshSession(): SpaceAccess {
        stopListener()
        val user = auth.currentUser
        if (user == null) {
            directory = null
            state.value = SyncSnapshot(SpaceAccess.SignedOut)
            return SpaceAccess.SignedOut
        }
        if (user.isAnonymous) {
            directory = null
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        state.value = SyncSnapshot(SpaceAccess.Checking, loading = true)
        val resolved = resolveDirectory(user.uid)
        if (resolved == null) {
            directory = null
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        directory = resolved
        val access = SpaceAccess.Authorized(Participant.FIRST)
        state.value = SyncSnapshot(access, loading = true)
        attachActivitiesListener(resolved, access)
        return access
    }

    private suspend fun resolveDirectory(uid: String): MemberDirectory? {
        val doc = try {
            firestore.collection("shared").document("access").get().await()
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) return null
            runCatching {
                firestore.collection("shared").document("access").get(Source.CACHE).await()
            }.getOrNull() ?: return null
        } catch (_: Exception) {
            return null
        }
        val members = (doc.get("members") as? List<*>)?.mapNotNull { it as? String }?.distinct() ?: return null
        if (members.size != 2 || uid !in members) return null
        val partner = members.first { it != uid }
        return MemberDirectory(selfUid = uid, partnerUid = partner)
    }

    private fun attachActivitiesListener(dir: MemberDirectory, access: SpaceAccess.Authorized) {
        stopListener()
        listener = firestore.collection("activities")
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (error != null) {
                    if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        stopListener()
                        directory = null
                        state.value = SyncSnapshot(SpaceAccess.Denied)
                    }
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                val entries = snap.documents.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    ActivityMapper.toDomain(doc.id, data, dir, pending = doc.metadata.hasPendingWrites())
                }
                state.value = SyncSnapshot(
                    access = access,
                    agenda = Agenda(entries),
                    loading = false,
                    offline = snap.metadata.isFromCache,
                    pendingSync = snap.metadata.hasPendingWrites()
                )
            }
    }

    override suspend fun create(draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val entry = Entry(
            details = draft.copy(title = draft.title.trim()),
            creator = Participant.FIRST,
            revision = 1L,
            updatedAt = clock.instant(),
            pending = true
        )
        val payload = ActivityMapper.toDocument(entry, dir, clock.zone)
        return commitWrite(entry, payload, action = null)
    }

    override suspend fun update(base: Entry, draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val next = base.copy(
            details = draft.copy(title = draft.title.trim()),
            revision = base.nextRevision(),
            updatedAt = clock.instant(),
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, clock.zone)
        return commitWrite(next, payload, ConflictAction.SaveDraft(base, draft))
    }

    override suspend fun setCompleted(base: Entry, done: Boolean): WriteResult {
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val next = base.copy(
            completed = done,
            revision = base.nextRevision(),
            updatedAt = clock.instant(),
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, clock.zone)
        return commitWrite(next, payload, ConflictAction.SetCompleted(base, done))
    }

    override suspend fun delete(base: Entry): WriteResult {
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val now = clock.instant()
        val next = base.copy(
            deletedAt = now,
            revision = base.nextRevision(),
            updatedAt = now,
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, clock.zone)
        return commitWrite(next, payload, ConflictAction.DeleteEntry(base))
    }

    private suspend fun commitWrite(
        candidate: Entry,
        payload: Map<String, Any?>,
        action: ConflictAction?
    ): WriteResult {
        val ref = firestore.collection("activities").document(candidate.id.toString())
        if (action != null) pendingActions[candidate.id] = action
        val task = ref.set(payload)
        if (state.value.offline) {
            task.addOnCompleteListener { result ->
                val tracked = pendingActions.remove(candidate.id) ?: return@addOnCompleteListener
                if (!result.isSuccessful) {
                    val ex = result.exception as? FirebaseFirestoreException
                    if (ex?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        ex?.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION
                    ) {
                        scope.launch {
                            val latest = fetchLatest(candidate.id)
                            conflicts.tryEmit(SyncConflict(tracked, latest, conflictReasonFor(latest)))
                        }
                    }
                }
            }
            return WriteResult.Applied(candidate, pending = true)
        }
        return try {
            task.await()
            pendingActions.remove(candidate.id)
            WriteResult.Applied(candidate.copy(pending = false), pending = false)
        } catch (error: FirebaseFirestoreException) {
            pendingActions.remove(candidate.id)
            when (error.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED,
                FirebaseFirestoreException.Code.FAILED_PRECONDITION -> {
                    val latest = fetchLatest(candidate.id)
                    if (action != null && (latest == null || latest.isDeleted || latest.revision != action.base.revision)) {
                        WriteResult.Conflict(latest, conflictReasonFor(latest))
                    } else {
                        WriteResult.Failed(FailureReason.UNAUTHORIZED)
                    }
                }
                FirebaseFirestoreException.Code.UNAVAILABLE -> WriteResult.Failed(FailureReason.NETWORK)
                else -> WriteResult.Failed(FailureReason.NETWORK)
            }
        } catch (_: Exception) {
            pendingActions.remove(candidate.id)
            WriteResult.Failed(FailureReason.NETWORK)
        }
    }

    private suspend fun fetchLatest(id: UUID): Entry? {
        val dir = directory ?: return null
        val doc = runCatching {
            firestore.collection("activities").document(id.toString()).get(Source.SERVER).await()
        }.getOrNull() ?: return null
        val data = doc.data ?: return null
        return ActivityMapper.toDomain(doc.id, data, dir, pending = false)
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess {
        return try {
            auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
            refreshSession()
        } catch (_: Exception) {
            state.value = SyncSnapshot(SpaceAccess.SignedOut)
            SpaceAccess.SignedOut
        }
    }

    override suspend fun signOut() {
        stopListener()
        pendingActions.clear()
        directory = null
        auth.signOut()
        runCatching { firestore.terminate().await() }
        runCatching { firestore.clearPersistence().await() }
        firestore = configuredFirestore()
        state.value = SyncSnapshot(SpaceAccess.SignedOut)
    }

    private fun stopListener() {
        listener?.remove()
        listener = null
    }

    override fun close() {
        stopListener()
        scope.cancel()
    }
}

package app.clingy.data

import android.content.Context
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.relationship.extractFirstName
import app.clingy.relationship.validateSinceDate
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
import app.clingy.widget.WidgetUpdater
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import com.google.firebase.messaging.FirebaseMessaging
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
    val app = RemoteSyncEngine.getOrInitApp(context) ?: return null
    return FirebaseAgendaGateway(context.applicationContext, app, clock)
}

class FirebaseAgendaGateway(
    private val context: Context,
    private val app: FirebaseApp,
    private val clock: Clock
) : AgendaGateway {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(app)
    private var firestore: FirebaseFirestore = configuredFirestore()
    private var activitiesListener: ListenerRegistration? = null
    private var homeListener: ListenerRegistration? = null
    private var directory: MemberDirectory? = null
    private var seededSelfName = false
    private val pendingActions = ConcurrentHashMap<UUID, ConflictAction>()

    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Checking, loading = true))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    private val homeState = MutableStateFlow(HomeSpace(zoneId = DEFAULT_COUPLE_ZONE))
    override val home: StateFlow<HomeSpace> = homeState.asStateFlow()

    private val diagState = MutableStateFlow(SyncDiagnostics(workerConfigured = PushRelayClient.isConfigured()))
    override val diagnostics: StateFlow<SyncDiagnostics> = diagState.asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 8)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    init {
        scope.launch {
            refreshDiagnostics()
            refreshSession()
        }
    }

    private fun configuredFirestore(): FirebaseFirestore =
        FirebaseFirestore.getInstance(app).apply {
            firestoreSettings = firestoreSettings {
                setLocalCacheSettings(persistentCacheSettings {})
            }
        }

    private suspend fun refreshDiagnostics() {
        diagState.value = WidgetSnapshotStore.readDiagnostics(context, PushRelayClient.isConfigured())
    }

    private suspend fun refreshSession(): SpaceAccess {
        stopListeners()
        seededSelfName = false
        val user = auth.currentUser
        if (user == null) {
            directory = null
            homeState.value = HomeSpace()
            WidgetSnapshotStore.clearSession(context)
            WidgetUpdater.updateAll(context)
            state.value = SyncSnapshot(SpaceAccess.SignedOut)
            return SpaceAccess.SignedOut
        }
        if (user.isAnonymous) {
            directory = null
            homeState.value = HomeSpace()
            WidgetSnapshotStore.clearSession(context)
            WidgetUpdater.updateAll(context)
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        state.value = SyncSnapshot(SpaceAccess.Checking, loading = true)
        val resolved = resolveDirectory(user.uid)
        if (resolved == null) {
            directory = null
            homeState.value = HomeSpace()
            WidgetSnapshotStore.clearSession(context)
            WidgetUpdater.updateAll(context)
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        directory = resolved
        val access = SpaceAccess.Authorized(Participant.FIRST)
        state.value = SyncSnapshot(access, loading = true)
        attachHomeListener(resolved)
        attachActivitiesListener(resolved, access)
        SyncScheduler.schedulePeriodicReconciliation(context)
        scope.launch {
            val token = runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull()
            if (!token.isNullOrBlank()) {
                RemoteSyncEngine.registerFcmToken(context, token)
                refreshDiagnostics()
            }
            RemoteSyncEngine.flushPendingPushEvents(context)
        }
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
        return RemoteSyncEngine.parseMemberDirectory(uid, doc)
    }

    private fun attachHomeListener(dir: MemberDirectory) {
        homeListener?.remove()
        homeListener = firestore.collection("shared").document("home")
            .addSnapshotListener(MetadataChanges.INCLUDE) { doc, error ->
                if (error != null) return@addSnapshotListener
                val parsed = RemoteSyncEngine.parseHomeSpace(doc, dir)
                homeState.value = parsed

                if (!seededSelfName && parsed.names.self.isNullOrBlank() && doc?.metadata?.isFromCache == false) {
                    val derived = extractFirstName(auth.currentUser?.displayName)
                    if (derived != null) {
                        seededSelfName = true
                        scope.launch {
                            writeHomeDocument(dir, parsed.copy(names = parsed.names.copy(self = derived)), emitPush = false)
                        }
                    }
                }
                val currentSnap = state.value
                if (currentSnap.access is SpaceAccess.Authorized && !currentSnap.loading) {
                    publishWidgetSnapshot(currentSnap.agenda, parsed, currentSnap.offline)
                }
            }
    }

    private fun attachActivitiesListener(dir: MemberDirectory, access: SpaceAccess.Authorized) {
        activitiesListener?.remove()
        activitiesListener = firestore.collection("activities")
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (error != null) {
                    if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        stopListeners()
                        directory = null
                        homeState.value = HomeSpace()
                        scope.launch {
                            WidgetSnapshotStore.clearSession(context)
                            WidgetUpdater.updateAll(context)
                        }
                        state.value = SyncSnapshot(SpaceAccess.Denied)
                    }
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                val entries = snap.documents.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    ActivityMapper.toDomain(doc.id, data, dir, pending = doc.metadata.hasPendingWrites())
                }
                val agenda = Agenda(entries)
                val offline = snap.metadata.isFromCache
                state.value = SyncSnapshot(
                    access = access,
                    agenda = agenda,
                    loading = false,
                    offline = offline,
                    pendingSync = snap.metadata.hasPendingWrites()
                )
                publishWidgetSnapshot(agenda, homeState.value, offline)
            }
    }

    private fun publishWidgetSnapshot(agenda: Agenda, home: HomeSpace, offline: Boolean) {
        val nowMs = System.currentTimeMillis()
        scope.launch {
            WidgetSnapshotStore.writeAuthorizedSnapshot(
                context = context,
                agenda = agenda,
                home = home,
                updatedAtMs = nowMs,
                offline = offline
            )
            WidgetUpdater.updateAll(context)
            refreshDiagnostics()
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

    override suspend fun updateSinceDate(date: LocalDate?): Boolean {
        val dir = directory ?: return false
        val current = homeState.value
        if (validateSinceDate(date, clock, current.zoneId) != null) return false
        return writeHomeDocument(dir, current.copy(sinceDate = date), emitPush = true)
    }

    override suspend fun updateZoneId(zoneId: ZoneId): Boolean {
        val dir = directory ?: return false
        val current = homeState.value
        return writeHomeDocument(dir, current.copy(zoneId = zoneId), emitPush = true)
    }

    override suspend fun updateNames(names: CoupleNames): Boolean {
        val dir = directory ?: return false
        val normalized = names.normalized()
        if (normalized.self == null || normalized.partner == null) return false
        return writeHomeDocument(dir, homeState.value.copy(names = normalized), emitPush = true)
    }

    private suspend fun writeHomeDocument(
        dir: MemberDirectory,
        next: HomeSpace,
        emitPush: Boolean
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        val namesMap = buildMap<String, Any?> {
            next.names.self?.let { put(dir.selfUid, it) }
            next.names.partner?.let { put(dir.partnerUid, it) }
        }
        val payload = mapOf(
            "sinceDate" to next.sinceDate?.toString(),
            "zoneId" to next.zoneId.id,
            "names" to namesMap,
            "updatedAt" to nowMs
        )
        val event = if (emitPush) PendingPushEvent(UUID.randomUUID().toString(), "home", nowMs) else null
        if (event != null) WidgetSnapshotStore.enqueuePendingPush(context, event)
        return try {
            firestore.collection("shared").document("home").set(payload).await()
            homeState.value = next
            if (event != null) {
                WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                triggerPushFlush()
            }
            publishWidgetSnapshot(state.value.agenda, next, state.value.offline)
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun refreshNow(): Boolean {
        val ok = RemoteSyncEngine.pullAndRefreshWidgets(context, preferServer = true)
        refreshDiagnostics()
        return ok
    }

    private suspend fun commitWrite(
        candidate: Entry,
        payload: Map<String, Any?>,
        action: ConflictAction?
    ): WriteResult {
        val ref = firestore.collection("activities").document(candidate.id.toString())
        if (action != null) pendingActions[candidate.id] = action
        val event = PendingPushEvent(
            eventId = UUID.randomUUID().toString(),
            kind = "agenda",
            createdAtMs = System.currentTimeMillis()
        )
        WidgetSnapshotStore.enqueuePendingPush(context, event)
        val task = ref.set(payload)
        if (state.value.offline) {
            task.addOnCompleteListener { result ->
                val tracked = pendingActions.remove(candidate.id)
                if (result.isSuccessful) {
                    scope.launch {
                        WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                        triggerPushFlush()
                        refreshDiagnostics()
                    }
                    return@addOnCompleteListener
                }
                scope.launch { WidgetSnapshotStore.removePendingPush(context, event.eventId) }
                if (tracked != null) {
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
            WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
            triggerPushFlush()
            refreshDiagnostics()
            WriteResult.Applied(candidate.copy(pending = false), pending = false)
        } catch (error: FirebaseFirestoreException) {
            pendingActions.remove(candidate.id)
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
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
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            WriteResult.Failed(FailureReason.NETWORK)
        }
    }

    private fun triggerPushFlush() {
        if (!PushRelayClient.isConfigured()) return
        scope.launch {
            val cleared = RemoteSyncEngine.flushPendingPushEvents(context)
            if (!cleared) SyncScheduler.enqueuePushFlush(context)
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
        stopListeners()
        pendingActions.clear()
        RemoteSyncEngine.clearFcmToken(context)
        SyncScheduler.cancelAll(context)
        WidgetSnapshotStore.clearSession(context)
        WidgetUpdater.updateAll(context)
        directory = null
        homeState.value = HomeSpace()
        auth.signOut()
        runCatching { firestore.terminate().await() }
        runCatching { firestore.clearPersistence().await() }
        firestore = configuredFirestore()
        diagState.value = SyncDiagnostics(workerConfigured = PushRelayClient.isConfigured())
        state.value = SyncSnapshot(SpaceAccess.SignedOut)
    }

    private fun stopListeners() {
        activitiesListener?.remove()
        activitiesListener = null
        homeListener?.remove()
        homeListener = null
    }

    override fun close() {
        stopListeners()
        scope.cancel()
    }
}

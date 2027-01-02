package app.clingy.data

import android.content.Context
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.notifications.AgendaNotice
import app.clingy.notifications.NotificationPreferences
import app.clingy.notifications.eventId
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.relationship.extractFirstName
import app.clingy.relationship.validateSinceDate
import app.clingy.schedule.Agenda
import app.clingy.schedule.ConflictAction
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
import app.clingy.schedule.previousOccurrenceDate
import app.clingy.schedule.staleOccurrence
import app.clingy.schedule.target
import app.clingy.widget.WidgetUpdater
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import com.google.firebase.messaging.FirebaseMessaging
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private data class PublishRequest(
        val agenda: Agenda,
        val home: HomeSpace,
        val offline: Boolean,
        val nowMs: Long
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val publishRequests = MutableStateFlow<PublishRequest?>(null)
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(app)
    private var firestore: FirebaseFirestore = configuredFirestore()
    private var activitiesListener: ListenerRegistration? = null
    private var exceptionsListener: ListenerRegistration? = null
    private var homeListener: ListenerRegistration? = null
    private var prefsListener: ListenerRegistration? = null
    private var gesturesListener: ListenerRegistration? = null
    private var directory: MemberDirectory? = null
    private var seededSelfName = false
    private var hasSyncedServerOnce = false
    private var latestEntries: List<Entry> = emptyList()
    private var latestExceptions: List<SeriesException> = emptyList()
    private var activitiesFromCache = false
    private var activitiesPending = false
    private var exceptionsPending = false
    private var activitiesLoaded = false
    private var restoring = emptyList<PendingWrite>()
    private var exceptionsFromCache = true

    private val state = MutableStateFlow(SyncSnapshot(SpaceAccess.Checking, loading = true))
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    private val homeState = MutableStateFlow(HomeSpace(zoneId = DEFAULT_COUPLE_ZONE))
    override val home: StateFlow<HomeSpace> = homeState.asStateFlow()

    private val diagState = MutableStateFlow(SyncDiagnostics(workerConfigured = PushRelayClient.isConfigured()))
    override val diagnostics: StateFlow<SyncDiagnostics> = diagState.asStateFlow()

    private val prefsState = MutableStateFlow(NotificationPreferences())
    override val notificationPreferences: StateFlow<NotificationPreferences> = prefsState.asStateFlow()

    private val remindersState = MutableStateFlow<Map<UUID, Int>>(emptyMap())
    override val activityReminders: StateFlow<Map<UUID, Int>> = remindersState.asStateFlow()

    private val gesturesState = MutableStateFlow<List<GestureEvent>>(emptyList())
    override val gestures: StateFlow<List<GestureEvent>> = gesturesState.asStateFlow()

    private val seenGesturesState = MutableStateFlow<Set<UUID>>(emptySet())
    override val seenGestureIds: StateFlow<Set<UUID>> = seenGesturesState.asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 8)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    init {
        scope.launch {
            publishRequests.filterNotNull().collect {
                delay(80L)
                sessionMutex.withLock {
                    if (directory == null) {
                        publishRequests.value = null
                        return@withLock
                    }
                    val latest = publishRequests.value ?: return@withLock
                    publishRequests.value = null
                    WidgetSnapshotStore.writeAuthorizedSnapshot(
                        context = context,
                        agenda = latest.agenda,
                        home = latest.home,
                        updatedAtMs = latest.nowMs,
                        offline = latest.offline
                    )
                    ReminderScheduler.reconcile(
                        context = context,
                        agenda = latest.agenda,
                        zoneId = latest.home.zoneId,
                        prefs = prefsState.value,
                        activityReminders = remindersState.value,
                        clock = clock
                    )
                    WidgetUpdater.updateIfChanged(context)
                    refreshDiagnostics()
                }
            }
        }
        scope.launch {
            val bootstrap = WidgetSnapshotStore.readBootstrapState(context, PushRelayClient.isConfigured())
            prefsState.value = bootstrap.notificationPreferences
            remindersState.value = bootstrap.activityReminders
            diagState.value = bootstrap.diagnostics
            seenGesturesState.value = bootstrap.seenGestureIds
            sessionMutex.withLock {
                refreshSessionLocked(bootstrap)
            }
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

    private suspend fun refreshSessionLocked(prefetched: GatewayBootstrapState? = null): SpaceAccess {
        stopListeners()
        seededSelfName = false
        hasSyncedServerOnce = false
        activitiesLoaded = false
        exceptionsFromCache = true
        latestEntries = emptyList()
        latestExceptions = emptyList()

        val user = auth.currentUser
        if (user == null) {
            clearLocalUnauthorized()
            state.value = SyncSnapshot(SpaceAccess.SignedOut)
            return SpaceAccess.SignedOut
        }
        if (user.isAnonymous) {
            clearLocalUnauthorized()
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        state.value = SyncSnapshot(SpaceAccess.Checking, loading = true)
        val resolved = try {
            resolveDirectory(user.uid)
        } catch (_: FirebaseFirestoreException) {
            state.value = SyncSnapshot(SpaceAccess.Unavailable, loadError = true)
            return SpaceAccess.Unavailable
        }
        if (resolved == null) {
            clearLocalUnauthorized()
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        val bootstrap = prefetched ?: WidgetSnapshotStore.readBootstrapState(context, PushRelayClient.isConfigured())
        directory = resolved
        val access = SpaceAccess.Authorized(Participant.FIRST)
        state.value = SyncSnapshot(access, loading = true)
        prefsState.value = bootstrap.notificationPreferences
        remindersState.value = bootstrap.activityReminders
        seenGesturesState.value = bootstrap.seenGestureIds
        diagState.value = bootstrap.diagnostics
        restoring = bootstrap.pendingWrites
        attachHomeListener(resolved)
        attachPrefsListener(user.uid)
        attachGesturesListener(resolved)
        attachActivitiesListener(resolved, access)
        attachExceptionsListener(resolved, access)
        SyncScheduler.schedulePeriodicReconciliation(context)
        scope.launch {
            val token = try {
                FirebaseMessaging.getInstance().token.await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (!token.isNullOrBlank()) {
                RemoteSyncEngine.registerFcmToken(context, token)
                refreshDiagnostics()
            }
            RemoteSyncEngine.flushPendingPushEvents(context)
        }
        return access
    }

    private suspend fun clearLocalUnauthorized() {
        directory = null
        publishRequests.value = null
        homeState.value = HomeSpace()
        gesturesState.value = emptyList()
        seenGesturesState.value = emptySet()
        ReminderScheduler.cancelAll(context)
        SyncScheduler.cancelAll(context)
        WidgetSnapshotStore.clearSession(context)
        WidgetUpdater.updateAll(context, force = true)
    }

    private suspend fun resolveDirectory(uid: String): MemberDirectory? {
        val doc = try {
            firestore.collection("shared").document("access").get().await()
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) return null
            firestore.collection("shared").document("access").get(Source.CACHE).await()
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
                    publishSnapshotAndReminders(currentSnap.agenda, parsed, currentSnap.offline)
                }
            }
    }

    private fun attachPrefsListener(uid: String) {
        prefsListener?.remove()
        prefsListener = firestore.collection("preferences").document(uid)
            .addSnapshotListener { doc, error ->
                if (error != null || doc == null) return@addSnapshotListener
                val data = doc.data ?: return@addSnapshotListener
                val parsedPrefs = NotificationPreferencesMapper.toPreferences(data)
                val parsedReminders = NotificationPreferencesMapper.toActivityReminders(data)
                prefsState.value = parsedPrefs
                remindersState.value = parsedReminders
                scope.launch {
                    WidgetSnapshotStore.writeNotificationPrefs(context, parsedPrefs)
                    WidgetSnapshotStore.writeActivityReminders(context, parsedReminders)
                    if (activitiesLoaded) {
                        ReminderScheduler.reconcile(
                            context = context,
                            agenda = state.value.agenda,
                            zoneId = homeState.value.zoneId,
                            prefs = parsedPrefs,
                            activityReminders = parsedReminders,
                            clock = clock
                        )
                    }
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
                        scope.launch { clearLocalUnauthorized() }
                        state.value = SyncSnapshot(SpaceAccess.Denied)
                    } else {
                        state.value = state.value.copy(loading = false, loadError = true)
                    }
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                latestEntries = snap.documents.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    ActivityMapper.toDomain(doc.id, data, dir, pending = doc.metadata.hasPendingWrites())
                }
                activitiesLoaded = true
                activitiesFromCache = snap.metadata.isFromCache
                activitiesPending = snap.metadata.hasPendingWrites()
                if (!activitiesFromCache) hasSyncedServerOnce = true
                emitCombinedAgenda(access)
            }
    }

    private fun attachExceptionsListener(dir: MemberDirectory, access: SpaceAccess.Authorized) {
        exceptionsListener?.remove()
        exceptionsListener = firestore.collectionGroup("exceptions")
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (error != null) return@addSnapshotListener
                if (snap == null) return@addSnapshotListener
                latestExceptions = snap.documents.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    ExceptionMapper.toDomain(data, dir, pending = doc.metadata.hasPendingWrites())
                }
                exceptionsFromCache = snap.metadata.isFromCache
                exceptionsPending = snap.metadata.hasPendingWrites()
                if (activitiesLoaded) emitCombinedAgenda(access)
            }
    }

    private fun emitCombinedAgenda(access: SpaceAccess.Authorized) {
        if (!activitiesLoaded) return
        val agenda = Agenda(latestEntries, latestExceptions)
        val offline = activitiesFromCache || exceptionsFromCache
        val emptyCacheOffline = offline && latestEntries.isEmpty() && !hasSyncedServerOnce
        state.value = SyncSnapshot(
            access = access,
            agenda = agenda,
            loading = false,
            offline = offline,
            pendingSync = activitiesPending || exceptionsPending,
            loadError = false,
            emptyCacheOffline = emptyCacheOffline
        )
        if (!offline && !activitiesPending && !exceptionsPending && restoring.isNotEmpty()) {
            val writes = restoring
            restoring = emptyList()
            scope.launch {
                for (write in writes) {
                    if (write.confirmedBy(agenda)) {
                        resolveConflict(write.operationId)
                        triggerPushFlush()
                    } else reportRejected(write, agenda.find(write.action.base.id))
                }
            }
        }
        publishSnapshotAndReminders(agenda, homeState.value, offline)
    }

    private fun publishSnapshotAndReminders(agenda: Agenda, home: HomeSpace, offline: Boolean) {
        publishRequests.value = PublishRequest(
            agenda = agenda,
            home = home,
            offline = offline,
            nowMs = System.currentTimeMillis()
        )
    }

    override suspend fun create(draft: Draft): WriteResult {
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val entry = Entry(
            details = draft.copy(title = draft.title.trim(), repeat = draft.repeat?.normalized()),
            creator = Participant.FIRST,
            revision = 1L,
            updatedAt = clock.instant(),
            pending = true
        )
        val payload = ActivityMapper.toDocument(entry, dir, homeState.value.zoneId)
        return commitWrite(entry, payload, action = null)
    }

    override suspend fun update(base: Entry, draft: Draft): WriteResult {
        if (!base.details.participant.allows(Participant.FIRST)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val next = base.copy(
            details = draft.copy(title = draft.title.trim(), repeat = draft.repeat?.normalized()),
            revision = base.nextRevision(),
            updatedAt = clock.instant(),
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, homeState.value.zoneId)
        return commitWrite(next, payload, ConflictAction.SaveDraft(base, draft))
    }

    override suspend fun setCompleted(base: Entry, done: Boolean): WriteResult {
        if (!base.details.participant.allows(Participant.FIRST)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val next = base.copy(
            completed = done,
            revision = base.nextRevision(),
            updatedAt = clock.instant(),
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, homeState.value.zoneId)
        return commitWrite(next, payload, ConflictAction.SetCompleted(base, done))
    }

    override suspend fun delete(base: Entry): WriteResult {
        if (!base.details.participant.allows(Participant.FIRST)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val now = clock.instant()
        val next = base.copy(
            deletedAt = now,
            revision = base.nextRevision(),
            updatedAt = now,
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, homeState.value.zoneId)
        val result = commitWrite(next, payload, ConflictAction.DeleteEntry(base))
        if (result is WriteResult.Applied && remindersState.value.containsKey(base.id)) {
            setActivityReminder(base.id, null)
        }
        return result
    }

    override suspend fun setOccurrenceCompleted(occurrence: Occurrence, done: Boolean): WriteResult {
        if (!occurrence.allows(Participant.FIRST)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (!occurrence.isRecurring || occurrence.originalDate == null) {
            return setCompleted(occurrence.entry, done)
        }
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        state.value.agenda.staleOccurrence(occurrence)?.let { return it }
        val existing = state.value.agenda.findException(occurrence.entry.id, occurrence.originalDate)
        val nextEx = if (existing == null) {
            SeriesException(
                seriesId = occurrence.entry.id,
                originalDate = occurrence.originalDate,
                completed = done,
                revision = 1L,
                updatedAt = clock.instant(),
                pending = true
            )
        } else {
            existing.copy(
                completed = done,
                revision = existing.nextRevision(),
                updatedAt = clock.instant(),
                pending = true
            )
        }
        return writeException(nextEx, ConflictAction.SetCompleted(occurrence.entry, done, occurrence.target()), dir)
    }

    override suspend fun updateOccurrence(occurrence: Occurrence, draft: Draft, scope: EditScope): WriteResult {
        if (!occurrence.allows(Participant.FIRST)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (occurrence.isRecurring && occurrence.originalDate == null) return WriteResult.Failed(FailureReason.INVALID)
        if (!occurrence.isRecurring || occurrence.originalDate == null || scope == EditScope.ENTIRE_SERIES) {
            return update(occurrence.entry, occurrence.seriesDraft(draft))
        }
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = state.value.agenda
        current.staleOccurrence(occurrence)?.let { return it }
        val latest = current.find(occurrence.entry.id) ?: return WriteResult.Conflict(null, conflictReasonFor(null))
        if (latest.isDeleted) return WriteResult.Conflict(latest, conflictReasonFor(latest))

        return when (scope) {
            EditScope.THIS_ONLY -> {
                val overrideDraft = draft.copy(title = draft.title.trim(), repeat = null)
                if (overrideDraft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
                val existing = current.findException(latest.id, occurrence.originalDate)
                val nextEx = if (existing == null) {
                    SeriesException(
                        seriesId = latest.id,
                        originalDate = occurrence.originalDate,
                        skipped = false,
                        completed = occurrence.completed,
                        overrideDetails = overrideDraft,
                        revision = 1L,
                        updatedAt = clock.instant(),
                        pending = true
                    )
                } else {
                    existing.copy(
                        skipped = false,
                        overrideDetails = overrideDraft,
                        revision = existing.nextRevision(),
                        updatedAt = clock.instant(),
                        pending = true
                    )
                }
                writeException(nextEx, ConflictAction.SaveDraft(latest, draft, occurrence.target(scope)), dir)
            }
            EditScope.THIS_AND_FOLLOWING -> {
                if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
                val plan = current.splitSeries(latest, occurrence.originalDate, draft, Participant.FIRST, clock.instant())
                val batch = firestore.batch()
                val zone = homeState.value.zoneId
                plan.truncatedOriginal?.let { truncated ->
                    batch.set(
                        firestore.collection("activities").document(truncated.id.toString()),
                        ActivityMapper.toDocument(truncated, dir, zone)
                    )
                }
                batch.set(
                    firestore.collection("activities").document(plan.successor.id.toString()),
                    ActivityMapper.toDocument(plan.successor, dir, zone)
                )
                for (migrated in plan.migratedExceptions) {
                    batch.set(
                        firestore.collection("activities")
                            .document(migrated.seriesId.toString())
                            .collection("exceptions")
                            .document(migrated.originalDate.toString()),
                        ExceptionMapper.toDocument(migrated, dir)
                    )
                }
                val action = ConflictAction.SaveDraft(latest, draft, occurrence.target(scope))
                submitWrite(plan.successor, action) { batch.commit() }
            }
            EditScope.ENTIRE_SERIES -> update(latest, draft)
        }
    }

    override suspend fun deleteOccurrence(occurrence: Occurrence, scope: EditScope): WriteResult {
        if (!occurrence.allows(Participant.FIRST)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (occurrence.isRecurring && occurrence.originalDate == null) return WriteResult.Failed(FailureReason.INVALID)
        if (!occurrence.isRecurring || occurrence.originalDate == null || scope == EditScope.ENTIRE_SERIES) {
            return delete(occurrence.entry)
        }
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = state.value.agenda
        current.staleOccurrence(occurrence)?.let { return it }
        val latest = current.find(occurrence.entry.id) ?: return WriteResult.Conflict(null, conflictReasonFor(null))
        if (latest.isDeleted) return WriteResult.Conflict(latest, conflictReasonFor(latest))

        return when (scope) {
            EditScope.THIS_ONLY -> {
                val existing = current.findException(latest.id, occurrence.originalDate)
                val nextEx = if (existing == null) {
                    SeriesException(
                        seriesId = latest.id,
                        originalDate = occurrence.originalDate,
                        skipped = true,
                        completed = false,
                        overrideDetails = null,
                        revision = 1L,
                        updatedAt = clock.instant(),
                        pending = true
                    )
                } else {
                    existing.copy(
                        skipped = true,
                        overrideDetails = null,
                        revision = existing.nextRevision(),
                        updatedAt = clock.instant(),
                        pending = true
                    )
                }
                writeException(nextEx, ConflictAction.DeleteEntry(latest, occurrence.target(scope)), dir)
            }
            EditScope.THIS_AND_FOLLOWING -> {
                val seriesStart = latest.details.date ?: return delete(latest)
                val splitDate = occurrence.originalDate
                val nextEntry = if (!splitDate.isAfter(seriesStart)) {
                    latest.copy(deletedAt = clock.instant(), revision = latest.nextRevision(), updatedAt = clock.instant(), pending = true)
                } else {
                    val prev = previousOccurrenceDate(latest, splitDate) ?: splitDate.minusDays(1)
                    if (prev < seriesStart) {
                        latest.copy(deletedAt = clock.instant(), revision = latest.nextRevision(), updatedAt = clock.instant(), pending = true)
                    } else {
                        latest.copy(
                            details = latest.details.copy(repeat = latest.details.repeat?.copy(until = prev)),
                            revision = latest.nextRevision(),
                            updatedAt = clock.instant(),
                            pending = true
                        )
                    }
                }
                commitWrite(nextEntry, ActivityMapper.toDocument(nextEntry, dir, homeState.value.zoneId), ConflictAction.DeleteEntry(latest, occurrence.target(scope)))
            }
            EditScope.ENTIRE_SERIES -> delete(latest)
        }
    }

    private suspend fun writeException(
        exception: SeriesException,
        action: ConflictAction,
        dir: MemberDirectory
    ): WriteResult {
        val ref = firestore.collection("activities").document(action.base.id.toString())
            .collection("exceptions").document(exception.originalDate.toString())
        return submitWrite(action.base, action, exception) { ref.set(ExceptionMapper.toDocument(exception, dir)) }
    }

    override suspend fun updateNotificationPreferences(prefs: NotificationPreferences): Boolean {
        val uid = auth.currentUser?.uid ?: return false
        prefsState.value = prefs
        WidgetSnapshotStore.writeNotificationPrefs(context, prefs)
        ReminderScheduler.reconcile(context, state.value.agenda, homeState.value.zoneId, prefs, remindersState.value, clock)
        val payload = NotificationPreferencesMapper.toDocument(prefs, remindersState.value, System.currentTimeMillis()) -
            "activityReminders"
        val task = firestore.collection("preferences").document(uid).set(payload, SetOptions.mergeFields(payload.keys.toList()))
        if (state.value.offline) return true
        return try {
            task.await()
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun setActivityReminder(activityId: UUID, minutesBefore: Int?): Boolean {
        val baseMap = if (activitiesLoaded) {
            val activeIds = state.value.agenda.activeEntries.mapTo(HashSet()) { it.id }
            activeIds += activityId
            remindersState.value.filterKeys { it in activeIds }
        } else {
            remindersState.value
        }
        val updated = if (minutesBefore == null) {
            baseMap - activityId
        } else {
            baseMap + (activityId to minutesBefore)
        }
        remindersState.value = updated
        WidgetSnapshotStore.writeActivityReminders(context, updated)
        ReminderScheduler.reconcile(context, state.value.agenda, homeState.value.zoneId, prefsState.value, updated, clock)
        val uid = auth.currentUser?.uid ?: return true
        val payload = NotificationPreferencesMapper.toDocument(prefsState.value, updated, System.currentTimeMillis())
            .filterKeys { it == "activityReminders" || it == "prefsUpdatedAt" }
        val task = firestore.collection("preferences").document(uid).set(payload, SetOptions.mergeFields(payload.keys.toList()))
        if (state.value.offline) return true
        return try {
            task.await()
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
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
        if (normalized.self == null && normalized.partner == null) return false
        val merged = CoupleNames(
            self = normalized.self ?: homeState.value.names.self,
            partner = normalized.partner ?: homeState.value.names.partner
        )
        return writeHomeDocument(dir, homeState.value.copy(names = merged), emitPush = true)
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
        val previous = homeState.value
        homeState.value = next
        val event = if (emitPush) PendingPushEvent(UUID.randomUUID().toString(), "home", nowMs) else null
        if (event != null) WidgetSnapshotStore.enqueuePendingPush(context, event)
        val task = firestore.collection("shared").document("home").set(payload)
        if (state.value.offline) {
            task.addOnCompleteListener { result ->
                if (result.isSuccessful && event != null) {
                    scope.launch {
                        WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                        triggerPushFlush()
                        refreshDiagnostics()
                    }
                } else if (!result.isSuccessful) {
                    homeState.value = previous
                    event?.let { scope.launch { WidgetSnapshotStore.removePendingPush(context, it.eventId) } }
                }
            }
            publishSnapshotAndReminders(state.value.agenda, next, state.value.offline)
            return true
        }
        return try {
            task.await()
            if (event != null) {
                WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                triggerPushFlush()
            }
            publishSnapshotAndReminders(state.value.agenda, next, state.value.offline)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            homeState.value = previous
            event?.let { WidgetSnapshotStore.removePendingPush(context, it.eventId) }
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
        return submitWrite(candidate, action ?: ConflictAction.SaveDraft(candidate, candidate.details)) {
            firestore.collection("activities").document(candidate.id.toString()).set(payload)
        }
    }

    private suspend fun submitWrite(
        candidate: Entry,
        action: ConflictAction,
        exception: SeriesException? = null,
        send: () -> Task<Void>
    ): WriteResult {
        val notice = when (action) {
            is ConflictAction.SetCompleted -> AgendaNotice.COMPLETED
            is ConflictAction.SaveDraft -> if (candidate.revision == 1L && exception == null && action.target == null)
                AgendaNotice.CREATED else AgendaNotice.SHARED_EDIT
            is ConflictAction.DeleteEntry -> AgendaNotice.SHARED_EDIT
        }
        val event = PendingPushEvent(notice.eventId(candidate, exception), "agenda", System.currentTimeMillis())
        val write = PendingWrite(event.eventId, action, candidate, exception)
        WidgetSnapshotStore.savePendingWrite(context, write)
        WidgetSnapshotStore.enqueuePendingPush(context, event)
        val task = try {
            send()
        } catch (_: IllegalArgumentException) {
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            resolveConflict(event.eventId)
            return WriteResult.Failed(FailureReason.INVALID)
        }
        if (state.value.offline) {
            val session = directory
            scope.launch {
                try {
                    task.await()
                    resolveConflict(event.eventId)
                    triggerPushFlush()
                } catch (_: FirebaseFirestoreException) {
                    WidgetSnapshotStore.removePendingPush(context, event.eventId)
                    if (directory === session) reportRejected(write, fetchLatest(action.base.id))
                }
            }
            return WriteResult.Applied(candidate, pending = true)
        }
        return try {
            task.await()
            resolveConflict(event.eventId)
            triggerPushFlush()
            WriteResult.Applied(candidate.copy(pending = false))
        } catch (error: FirebaseFirestoreException) {
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                error.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION
            ) {
                val latest = fetchLatest(action.base.id)
                WriteResult.Conflict(latest, conflictReasonFor(latest), event.eventId)
            } else {
                WriteResult.Failed(FailureReason.NETWORK)
            }
        }
    }

    private suspend fun reportRejected(write: PendingWrite, latest: Entry?) {
        WidgetSnapshotStore.removePendingPush(context, write.operationId)
        conflicts.subscriptionCount.first { it > 0 }
        conflicts.emit(SyncConflict(write.action, latest, conflictReasonFor(latest), write.operationId))
    }

    override suspend fun resolveConflict(operationId: String) {
        WidgetSnapshotStore.removePendingWrite(context, operationId)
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
        }.getOrNull() ?: return state.value.agenda.find(id)
        val data = doc.data ?: return null
        return ActivityMapper.toDomain(doc.id, data, dir, pending = false)
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess = sessionMutex.withLock {
        try {
            auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
            refreshSessionLocked()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            state.value = SyncSnapshot(SpaceAccess.SignedOut)
            SpaceAccess.SignedOut
        }
    }

    private fun attachGesturesListener(dir: MemberDirectory) {
        gesturesListener?.remove()
        gesturesListener = firestore.collection("gestures")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .addSnapshotListener { snap, error ->
                if (error != null || snap == null) return@addSnapshotListener
                gesturesState.value = snap.documents.mapNotNull { doc ->
                    val data = doc.data ?: return@mapNotNull null
                    GestureMapper.toDomain(doc.id, data, dir)
                }
            }
    }

    override suspend fun sendGesture(
        kind: GestureKind,
        occurrenceRef: String?,
        id: UUID
    ): Boolean {
        val dir = directory ?: return false
        val now = clock.instant()
        val event = GestureEvent(
            id = id,
            from = GestureActor.SELF,
            kind = kind,
            occurrenceRef = occurrenceRef,
            createdAt = now
        )
        if (!event.isValid()) return false
        val docRef = firestore.collection("gestures").document(id.toString())
        val pendingEvent = PendingPushEvent(event.stableEventId(), "gesture", now.toEpochMilli())
        WidgetSnapshotStore.enqueuePendingPush(context, pendingEvent)
        return try {
            docRef.set(GestureMapper.toDocument(event, dir)).await()
            markGesturesSeen(listOf(id))
            triggerPushFlush()
            true
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                // Retry of an already-committed immutable gesture doc is idempotent if authored by self.
                val existing = runCatching { docRef.get(Source.SERVER).await() }.getOrNull()
                val alreadyMine = existing?.exists() == true && existing.getString("from") == dir.selfUid
                if (alreadyMine) {
                    markGesturesSeen(listOf(id))
                    triggerPushFlush()
                    return true
                }
            }
            WidgetSnapshotStore.removePendingPush(context, pendingEvent.eventId)
            false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            WidgetSnapshotStore.removePendingPush(context, pendingEvent.eventId)
            false
        }
    }

    override suspend fun markGesturesSeen(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        WidgetSnapshotStore.markGesturesSeen(context, ids)
        seenGesturesState.value = seenGesturesState.value + ids
    }

    override suspend fun signOut() = sessionMutex.withLock {
        stopListeners()
        publishRequests.value = null
        directory = null
        restoring = emptyList()
        exceptionsFromCache = true
        RemoteSyncEngine.clearFcmToken(context)
        SyncScheduler.cancelAll(context)
        ReminderScheduler.cancelAll(context)
        WidgetSnapshotStore.clearSession(context)
        WidgetUpdater.updateAll(context, force = true)
        directory = null
        homeState.value = HomeSpace()
        prefsState.value = NotificationPreferences()
        remindersState.value = emptyMap()
        gesturesState.value = emptyList()
        seenGesturesState.value = emptySet()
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
        exceptionsListener?.remove()
        exceptionsListener = null
        homeListener?.remove()
        homeListener = null
        prefsListener?.remove()
        prefsListener = null
        gesturesListener?.remove()
        gesturesListener = null
    }

    override fun close() {
        stopListeners()
        scope.cancel()
    }
}

package app.clingy.data

import android.content.Context
import app.clingy.notifications.NotificationPreferences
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
import app.clingy.widget.WidgetUpdater
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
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
    private var exceptionsListener: ListenerRegistration? = null
    private var homeListener: ListenerRegistration? = null
    private var prefsListener: ListenerRegistration? = null
    private var directory: MemberDirectory? = null
    private var seededSelfName = false
    private var hasSyncedServerOnce = false
    private var latestEntries: List<Entry> = emptyList()
    private var latestExceptions: List<SeriesException> = emptyList()
    private var activitiesFromCache = false
    private var activitiesPending = false
    private var exceptionsPending = false
    private var activitiesLoaded = false
    private val pendingActions = ConcurrentHashMap<UUID, ConflictAction>()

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

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 8)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    init {
        scope.launch {
            prefsState.value = WidgetSnapshotStore.readNotificationPrefs(context)
            remindersState.value = WidgetSnapshotStore.readActivityReminders(context)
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
        hasSyncedServerOnce = false
        activitiesLoaded = false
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
        val resolved = resolveDirectory(user.uid)
        if (resolved == null) {
            clearLocalUnauthorized()
            state.value = SyncSnapshot(SpaceAccess.Denied)
            return SpaceAccess.Denied
        }
        directory = resolved
        val access = SpaceAccess.Authorized(Participant.FIRST)
        state.value = SyncSnapshot(access, loading = true)
        attachHomeListener(resolved)
        attachPrefsListener(user.uid)
        attachActivitiesListener(resolved, access)
        attachExceptionsListener(resolved, access)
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

    private suspend fun clearLocalUnauthorized() {
        directory = null
        homeState.value = HomeSpace()
        WidgetSnapshotStore.clearSession(context)
        ReminderScheduler.cancelAll(context)
        WidgetUpdater.updateAll(context)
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
                exceptionsPending = snap.metadata.hasPendingWrites()
                if (activitiesLoaded) emitCombinedAgenda(access)
            }
    }

    private fun emitCombinedAgenda(access: SpaceAccess.Authorized) {
        val agenda = Agenda(latestEntries, latestExceptions)
        val offline = activitiesFromCache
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
        publishSnapshotAndReminders(agenda, homeState.value, offline)
    }

    private fun publishSnapshotAndReminders(agenda: Agenda, home: HomeSpace, offline: Boolean) {
        val nowMs = System.currentTimeMillis()
        scope.launch {
            WidgetSnapshotStore.writeAuthorizedSnapshot(
                context = context,
                agenda = agenda,
                home = home,
                updatedAtMs = nowMs,
                offline = offline
            )
            ReminderScheduler.reconcile(
                context = context,
                agenda = agenda,
                zoneId = home.zoneId,
                prefs = prefsState.value,
                activityReminders = remindersState.value,
                clock = clock
            )
            WidgetUpdater.updateAll(context)
            refreshDiagnostics()
        }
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
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val now = clock.instant()
        val next = base.copy(
            deletedAt = now,
            revision = base.nextRevision(),
            updatedAt = now,
            pending = true
        )
        val payload = ActivityMapper.toDocument(next, dir, homeState.value.zoneId)
        return commitWrite(next, payload, ConflictAction.DeleteEntry(base))
    }

    override suspend fun setOccurrenceCompleted(occurrence: Occurrence, done: Boolean): WriteResult {
        if (!occurrence.isRecurring || occurrence.originalDate == null) {
            return setCompleted(occurrence.entry, done)
        }
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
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
        return writeException(nextEx, occurrence.entry, dir)
    }

    override suspend fun updateOccurrence(occurrence: Occurrence, draft: Draft, scope: EditScope): WriteResult {
        if (!occurrence.isRecurring || occurrence.originalDate == null || scope == EditScope.ENTIRE_SERIES) {
            return update(occurrence.entry, draft)
        }
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = state.value.agenda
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
                writeException(nextEx, latest, dir)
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
                val event = PendingPushEvent(UUID.randomUUID().toString(), "agenda", System.currentTimeMillis())
                WidgetSnapshotStore.enqueuePendingPush(context, event)
                try {
                    if (state.value.offline) {
                        batch.commit()
                        remindersState.value[latest.id]?.let { setActivityReminder(plan.successor.id, it) }
                        WriteResult.Applied(plan.successor, pending = true)
                    } else {
                        batch.commit().await()
                        WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                        triggerPushFlush()
                        remindersState.value[latest.id]?.let { setActivityReminder(plan.successor.id, it) }
                        WriteResult.Applied(plan.successor, pending = false)
                    }
                } catch (error: FirebaseFirestoreException) {
                    WidgetSnapshotStore.removePendingPush(context, event.eventId)
                    if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                        error.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION
                    ) {
                        val serverLatest = fetchLatest(latest.id)
                        WriteResult.Conflict(serverLatest, conflictReasonFor(serverLatest))
                    } else {
                        WriteResult.Failed(FailureReason.NETWORK)
                    }
                } catch (_: Exception) {
                    WidgetSnapshotStore.removePendingPush(context, event.eventId)
                    WriteResult.Failed(FailureReason.NETWORK)
                }
            }
            EditScope.ENTIRE_SERIES -> update(latest, draft)
        }
    }

    override suspend fun deleteOccurrence(occurrence: Occurrence, scope: EditScope): WriteResult {
        if (!occurrence.isRecurring || occurrence.originalDate == null || scope == EditScope.ENTIRE_SERIES) {
            return delete(occurrence.entry)
        }
        val dir = directory ?: return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = state.value.agenda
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
                writeException(nextEx, latest, dir)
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
                commitWrite(nextEntry, ActivityMapper.toDocument(nextEntry, dir, homeState.value.zoneId), ConflictAction.DeleteEntry(latest))
            }
            EditScope.ENTIRE_SERIES -> delete(latest)
        }
    }

    private suspend fun writeException(
        nextEx: SeriesException,
        parentEntry: Entry,
        dir: MemberDirectory
    ): WriteResult {
        val ref = firestore.collection("activities")
            .document(nextEx.seriesId.toString())
            .collection("exceptions")
            .document(nextEx.originalDate.toString())
        val payload = ExceptionMapper.toDocument(nextEx, dir)
        val event = PendingPushEvent(UUID.randomUUID().toString(), "agenda", System.currentTimeMillis())
        WidgetSnapshotStore.enqueuePendingPush(context, event)
        return try {
            if (state.value.offline) {
                ref.set(payload)
                WriteResult.Applied(parentEntry, pending = true)
            } else {
                ref.set(payload).await()
                WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                triggerPushFlush()
                refreshDiagnostics()
                WriteResult.Applied(parentEntry, pending = false)
            }
        } catch (error: FirebaseFirestoreException) {
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                error.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION
            ) {
                val latest = fetchLatest(parentEntry.id)
                WriteResult.Conflict(latest, conflictReasonFor(latest))
            } else {
                WriteResult.Failed(FailureReason.NETWORK)
            }
        } catch (_: Exception) {
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            WriteResult.Failed(FailureReason.NETWORK)
        }
    }

    override suspend fun updateNotificationPreferences(prefs: NotificationPreferences): Boolean {
        val uid = auth.currentUser?.uid ?: return false
        prefsState.value = prefs
        WidgetSnapshotStore.writeNotificationPrefs(context, prefs)
        ReminderScheduler.reconcile(context, state.value.agenda, homeState.value.zoneId, prefs, remindersState.value, clock)
        val payload = NotificationPreferencesMapper.toDocument(prefs, remindersState.value, System.currentTimeMillis())
        val task = firestore.collection("preferences").document(uid).set(payload, SetOptions.merge())
        if (state.value.offline) return true
        return try {
            task.await()
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun setActivityReminder(activityId: UUID, minutesBefore: Int?): Boolean {
        val updated = if (minutesBefore == null) {
            remindersState.value - activityId
        } else {
            remindersState.value + (activityId to minutesBefore)
        }
        remindersState.value = updated
        WidgetSnapshotStore.writeActivityReminders(context, updated)
        ReminderScheduler.reconcile(context, state.value.agenda, homeState.value.zoneId, prefsState.value, updated, clock)
        val uid = auth.currentUser?.uid ?: return true
        val payload = NotificationPreferencesMapper.toDocument(prefsState.value, updated, System.currentTimeMillis())
        val task = firestore.collection("preferences").document(uid).set(payload, SetOptions.merge())
        if (state.value.offline) return true
        return try {
            task.await()
            true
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
        val ref = firestore.collection("activities").document(candidate.id.toString())
        if (action != null) {
            pendingActions[candidate.id] = action
            persistConflictAction(action)
        }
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
                scope.launch { WidgetSnapshotStore.removePendingConflictAction(context, candidate.id) }
                if (result.isSuccessful) {
                    scope.launch {
                        WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                        triggerPushFlush()
                        refreshDiagnostics()
                    }
                    return@addOnCompleteListener
                }
                scope.launch { WidgetSnapshotStore.removePendingPush(context, event.eventId) }
                val ex = result.exception as? FirebaseFirestoreException
                if (ex?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    ex?.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION
                ) {
                    scope.launch {
                        val resolvedAction = tracked ?: loadConflictAction(candidate.id) ?: return@launch
                        val latest = fetchLatest(candidate.id)
                        conflicts.tryEmit(SyncConflict(resolvedAction, latest, conflictReasonFor(latest)))
                    }
                }
            }
            return WriteResult.Applied(candidate, pending = true)
        }
        return try {
            task.await()
            pendingActions.remove(candidate.id)
            WidgetSnapshotStore.removePendingConflictAction(context, candidate.id)
            WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
            triggerPushFlush()
            refreshDiagnostics()
            WriteResult.Applied(candidate.copy(pending = false), pending = false)
        } catch (error: FirebaseFirestoreException) {
            pendingActions.remove(candidate.id)
            WidgetSnapshotStore.removePendingConflictAction(context, candidate.id)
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
            WidgetSnapshotStore.removePendingConflictAction(context, candidate.id)
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            WriteResult.Failed(FailureReason.NETWORK)
        }
    }

    private suspend fun persistConflictAction(action: ConflictAction) {
        val persisted = when (action) {
            is ConflictAction.SaveDraft -> PersistedPendingConflictAction(
                entryId = action.base.id,
                baseRevision = action.base.revision,
                kind = "SAVE",
                title = action.draft.title,
                participant = action.draft.participant,
                date = action.draft.date,
                start = action.draft.start,
                endDate = action.draft.endDate,
                end = action.draft.end
            )
            is ConflictAction.SetCompleted -> PersistedPendingConflictAction(
                entryId = action.base.id,
                baseRevision = action.base.revision,
                kind = "COMPLETE",
                done = action.done
            )
            is ConflictAction.DeleteEntry -> PersistedPendingConflictAction(
                entryId = action.base.id,
                baseRevision = action.base.revision,
                kind = "DELETE"
            )
        }
        WidgetSnapshotStore.savePendingConflictAction(context, persisted)
    }

    private suspend fun loadConflictAction(entryId: UUID): ConflictAction? {
        val persisted = WidgetSnapshotStore.readPendingConflictAction(context, entryId) ?: return null
        val base = state.value.agenda.find(entryId) ?: return null
        return when (persisted.kind) {
            "SAVE" -> {
                val draft = Draft(
                    title = persisted.title ?: base.details.title,
                    participant = persisted.participant ?: base.details.participant,
                    date = persisted.date,
                    start = persisted.start,
                    endDate = persisted.endDate,
                    end = persisted.end
                )
                ConflictAction.SaveDraft(base, draft)
            }
            "COMPLETE" -> ConflictAction.SetCompleted(base, persisted.done)
            "DELETE" -> ConflictAction.DeleteEntry(base)
            else -> null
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
        ReminderScheduler.cancelAll(context)
        WidgetSnapshotStore.clearSession(context)
        WidgetUpdater.updateAll(context)
        directory = null
        homeState.value = HomeSpace()
        prefsState.value = NotificationPreferences()
        remindersState.value = emptyMap()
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
    }

    override fun close() {
        stopListeners()
        scope.cancel()
    }
}

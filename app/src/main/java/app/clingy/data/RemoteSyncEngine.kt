package app.clingy.data

import android.content.Context
import app.clingy.companions.GestureActor
import app.clingy.notifications.AgendaNotice
import app.clingy.notifications.eventId
import app.clingy.notifications.noticeDetailFor
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.resolveGestureTaskTitle
import app.clingy.schedule.Agenda
import app.clingy.schedule.Participant
import app.clingy.schedule.SeriesException
import app.clingy.widget.WidgetUpdater
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

enum class SyncOutcome {
    SUCCESS,
    TERMINAL_UNAUTHORIZED,
    RETRYABLE_FAILURE
}

object RemoteSyncEngine {
    private val syncMutex = Mutex()
    private val toggleMutex = Mutex()

    fun getOrInitApp(context: Context): FirebaseApp? {
        FirebaseApp.getApps(context).firstOrNull()?.let { return it }
        val options = FirebaseOptions.fromResource(context) ?: return null
        if (options.applicationId.isBlank() || options.apiKey.isBlank() || options.projectId.isNullOrBlank()) {
            return null
        }
        return FirebaseApp.initializeApp(context, options)
    }

    private suspend fun clearUnauthorizedSession(context: Context): SyncOutcome {
        ReminderScheduler.cancelAll(context)
        SyncScheduler.cancelAll(context)
        WidgetSnapshotStore.clearSession(context)
        WidgetUpdater.updateAll(context, force = true)
        return SyncOutcome.TERMINAL_UNAUTHORIZED
    }

    suspend fun pullAndRefreshWidgets(
        context: Context,
        preferServer: Boolean = true,
        eventId: String? = null,
        forceWidgetUpdate: Boolean = false
    ): Boolean = pullAndRefreshWidgetsOutcome(
        context = context,
        preferServer = preferServer,
        eventId = eventId,
        forceWidgetUpdate = forceWidgetUpdate
    ) == SyncOutcome.SUCCESS

    suspend fun pullAndRefreshWidgetsOutcome(
        context: Context,
        preferServer: Boolean = true,
        eventId: String? = null,
        forceWidgetUpdate: Boolean = false
    ): SyncOutcome {
        val app = getOrInitApp(context) ?: run {
            WidgetUpdater.updateAll(context, force = forceWidgetUpdate)
            return SyncOutcome.TERMINAL_UNAUTHORIZED
        }
        val auth = FirebaseAuth.getInstance(app)
        val user = auth.currentUser
        if (user == null || user.isAnonymous) {
            return clearUnauthorizedSession(context)
        }
        val firestore = FirebaseFirestore.getInstance(app)
        val source = if (preferServer) Source.SERVER else Source.DEFAULT

        // A gesture needs only the member directory, home names, and its own confirmed document.
        if (eventId != null && eventId.startsWith("gesture:")) {
            val accessDoc = try {
                firestore.collection("shared").document("access").get(source).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: FirebaseFirestoreException) {
                if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    return clearUnauthorizedSession(context)
                }
                runCatching { firestore.collection("shared").document("access").get(Source.CACHE).await() }
                    .getOrNull() ?: return SyncOutcome.RETRYABLE_FAILURE
            } catch (_: Exception) {
                return SyncOutcome.RETRYABLE_FAILURE
            }
            val dir = parseMemberDirectory(user.uid, accessDoc) ?: return clearUnauthorizedSession(context)
            val prefs = WidgetSnapshotStore.readNotificationPrefs(context)
            if (!prefs.notifyAffection) return SyncOutcome.SUCCESS
            val rawId = eventId.removePrefix("gesture:")
            if (runCatching { UUID.fromString(rawId).toString() }.getOrNull() != rawId) return SyncOutcome.SUCCESS
            val doc = try {
                firestore.collection("gestures").document(rawId).get(Source.SERVER).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: FirebaseFirestoreException) {
                return if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    SyncOutcome.SUCCESS
                } else {
                    SyncOutcome.RETRYABLE_FAILURE
                }
            } catch (_: Exception) {
                return SyncOutcome.RETRYABLE_FAILURE
            }
            val gesture = doc.data?.let { GestureMapper.toDomain(doc.id, it, dir) } ?: return SyncOutcome.SUCCESS
            if (gesture.from == GestureActor.PARTNER &&
                !WidgetSnapshotStore.markAndCheckDuplicateEvent(context, eventId)
            ) {
                val homeDoc = runCatching {
                    firestore.collection("shared").document("home").get(Source.CACHE).await()
                }.getOrNull()
                val partnerName = homeDoc?.let { parseHomeSpace(it, dir).names.partner }
                    ?: WidgetSnapshotStore.readSnapshot(context).names.partner
                val taskTitle = gesture.occurrenceRef?.let { ref ->
                    resolveGestureTaskTitle(WidgetSnapshotStore.readCachedAgenda(context), ref)
                }
                ReminderReceiver().postAffection(
                    context = context,
                    kind = gesture.kind,
                    eventId = eventId,
                    hidden = prefs.hideLockScreenDetails,
                    partnerName = partnerName,
                    taskTitle = taskTitle
                )
            }
            return SyncOutcome.SUCCESS
        }

        return syncMutex.withLock {
            val accessDoc = try {
                firestore.collection("shared").document("access").get(source).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: FirebaseFirestoreException) {
                if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    return@withLock clearUnauthorizedSession(context)
                }
                runCatching {
                    firestore.collection("shared").document("access").get(Source.CACHE).await()
                }.getOrNull() ?: return@withLock SyncOutcome.RETRYABLE_FAILURE
            } catch (_: Exception) {
                return@withLock SyncOutcome.RETRYABLE_FAILURE
            }

            val dir = parseMemberDirectory(user.uid, accessDoc) ?: return@withLock clearUnauthorizedSession(context)

            val homeDoc = try {
                firestore.collection("shared").document("home").get(source).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                runCatching { firestore.collection("shared").document("home").get(Source.CACHE).await() }.getOrNull()
            }
            val home = parseHomeSpace(homeDoc, dir)

            val activitiesSnap = try {
                firestore.collection("activities").get(source).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                runCatching { firestore.collection("activities").get(Source.CACHE).await() }.getOrNull()
                    ?: return@withLock SyncOutcome.RETRYABLE_FAILURE
            }
            val entries = activitiesSnap.documents.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                ActivityMapper.toDomain(doc.id, data, dir, pending = doc.metadata.hasPendingWrites())
            }

            val exceptionsSnap = try {
                firestore.collectionGroup("exceptions").get(source).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                runCatching { firestore.collectionGroup("exceptions").get(Source.CACHE).await() }.getOrNull()
            }
            val exceptions = exceptionsSnap?.documents?.mapNotNull { doc ->
                val data = doc.data ?: return@mapNotNull null
                ExceptionMapper.toDomain(data, dir, pending = doc.metadata.hasPendingWrites())
            }.orEmpty()

            val queuedIds = WidgetSnapshotStore.peekIncomingEventIds(context)
            val allEventIds = buildList {
                if (!eventId.isNullOrBlank()) add(eventId)
                for (id in queuedIds) {
                    if (id !in this) add(id)
                }
            }
            val fromCache = activitiesSnap.metadata.isFromCache || exceptionsSnap?.metadata?.isFromCache != false
            if (allEventIds.isNotEmpty() && fromCache) {
                return@withLock SyncOutcome.RETRYABLE_FAILURE
            }

            val agenda = Agenda(entries, exceptions)
            if (allEventIds.isNotEmpty()) {
                val prefs = WidgetSnapshotStore.readNotificationPrefs(context)
                for (id in allEventIds) {
                    val detail = agenda.noticeDetailFor(id, prefs) ?: continue
                    if (!WidgetSnapshotStore.markAndCheckDuplicateEvent(context, id)) {
                        ReminderReceiver().postChange(
                            context = context,
                            notice = detail.notice,
                            eventId = id,
                            hidden = prefs.hideLockScreenDetails,
                            partnerName = home.names.partner,
                            taskTitle = detail.title
                        )
                    }
                }
                if (queuedIds.isNotEmpty()) {
                    WidgetSnapshotStore.removeIncomingEventIds(context, queuedIds)
                }
            }
            WidgetSnapshotStore.writeAuthorizedSnapshot(
                context = context,
                agenda = agenda,
                home = home,
                updatedAtMs = System.currentTimeMillis(),
                offline = activitiesSnap.metadata.isFromCache
            )
            ReminderScheduler.reconcileFromSnapshot(context)
            WidgetUpdater.updateIfChanged(context, force = forceWidgetUpdate)
            flushPendingPushEvents(context)
            SyncOutcome.SUCCESS
        }
    }

    suspend fun toggleOccurrenceCompletion(
        context: Context,
        entryId: UUID,
        originalDate: LocalDate?,
        isRecurring: Boolean,
        targetCompleted: Boolean
    ): Boolean = toggleMutex.withLock {
        val previousCompleted = WidgetSnapshotStore.applyOptimisticToggle(
            context = context,
            entryId = entryId,
            originalDate = originalDate,
            isRecurring = isRecurring,
            targetCompleted = targetCompleted
        )
        if (previousCompleted != null) {
            WidgetUpdater.updateToday(context, force = true)
        }

        suspend fun rollbackOrRefresh(): Boolean {
            if (previousCompleted != null) {
                WidgetSnapshotStore.revertOptimisticToggle(
                    context = context,
                    entryId = entryId,
                    originalDate = originalDate,
                    isRecurring = isRecurring,
                    previousCompleted = previousCompleted
                )
            }
            val refreshed = pullAndRefreshWidgetsOutcome(context, preferServer = true) == SyncOutcome.SUCCESS
            if (!refreshed && previousCompleted != null) {
                WidgetUpdater.updateToday(context, force = true)
            }
            return false
        }

        val nowMs = System.currentTimeMillis()
        val app = getOrInitApp(context) ?: return@withLock rollbackOrRefresh()
        val user = FirebaseAuth.getInstance(app).currentUser ?: return@withLock rollbackOrRefresh()
        if (user.isAnonymous) return@withLock rollbackOrRefresh()
        val firestore = FirebaseFirestore.getInstance(app)

        val accessDoc = try {
            firestore.collection("shared").document("access").get(Source.DEFAULT).await()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withLock rollbackOrRefresh()
        }
        val dir = parseMemberDirectory(user.uid, accessDoc) ?: return@withLock rollbackOrRefresh()

        val ref = firestore.collection("activities").document(entryId.toString())
        val currentDoc = try {
            ref.get(Source.DEFAULT).await()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withLock rollbackOrRefresh()
        }
        val currentData = currentDoc.data ?: return@withLock rollbackOrRefresh()
        val base = ActivityMapper.toDomain(currentDoc.id, currentData, dir, pending = false)
            ?: return@withLock rollbackOrRefresh()
        if (base.isDeleted || !base.details.participant.allows(Participant.FIRST) ||
            isRecurring != (base.details.repeat != null) || (isRecurring && originalDate == null)
        ) {
            return@withLock rollbackOrRefresh()
        }
        val offline = accessDoc.metadata.isFromCache || currentDoc.metadata.isFromCache

        if (isRecurring && originalDate != null) {
            val exRef = firestore.collection("activities")
                .document(entryId.toString())
                .collection("exceptions")
                .document(originalDate.toString())
            val existingDoc = try {
                exRef.get(Source.DEFAULT).await()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            val existing = existingDoc?.data?.let { ExceptionMapper.toDomain(it, dir) }
            if (existing?.skipped == true || existing?.overrideDetails?.participant == Participant.SECOND) {
                return@withLock rollbackOrRefresh()
            }
            val nextEx = if (existing == null) {
                SeriesException(
                    seriesId = entryId,
                    originalDate = originalDate,
                    completed = targetCompleted,
                    revision = 1L,
                    updatedAt = Instant.ofEpochMilli(nowMs)
                )
            } else {
                existing.copy(
                    completed = targetCompleted,
                    revision = existing.nextRevision(),
                    updatedAt = Instant.ofEpochMilli(nowMs)
                )
            }
            val event = PendingPushEvent(AgendaNotice.COMPLETED.eventId(null, nextEx), "agenda", nowMs)
            WidgetSnapshotStore.enqueuePendingPush(context, event)
            val setTask = exRef.set(ExceptionMapper.toDocument(nextEx, dir))
            if (offline) {
                WidgetSnapshotStore.applyCommittedException(context, nextEx.copy(pending = true), nowMs, offline = true)
                ReminderScheduler.reconcileFromSnapshot(context)
                WidgetUpdater.updateToday(context)
                SyncScheduler.enqueuePushFlush(context)
                return@withLock true
            }
            return@withLock try {
                withTimeout(10_000L) { setTask.await() }
                val doneAt = System.currentTimeMillis()
                WidgetSnapshotStore.recordCommitSent(context, doneAt)
                WidgetSnapshotStore.applyCommittedException(context, nextEx.copy(pending = false), doneAt, offline = false)
                ReminderScheduler.reconcileFromSnapshot(context)
                WidgetUpdater.updateToday(context)
                flushPendingPushEvents(context)
                true
            } catch (_: TimeoutCancellationException) {
                WidgetSnapshotStore.removePendingPush(context, event.eventId)
                rollbackOrRefresh()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                WidgetSnapshotStore.removePendingPush(context, event.eventId)
                rollbackOrRefresh()
            }
        }

        val next = base.copy(
            completed = targetCompleted,
            revision = base.nextRevision(),
            updatedAt = Instant.ofEpochMilli(nowMs),
            pending = false
        )
        val zoneId = (currentData["zoneId"] as? String)
            ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: DEFAULT_COUPLE_ZONE
        val payload = ActivityMapper.toDocument(next, dir, zoneId)
        val event = PendingPushEvent(
            eventId = AgendaNotice.COMPLETED.eventId(next),
            kind = "agenda",
            createdAtMs = nowMs
        )
        WidgetSnapshotStore.enqueuePendingPush(context, event)
        val setTask = ref.set(payload)
        if (offline) {
            WidgetSnapshotStore.applyCommittedEntry(context, next.copy(pending = true), nowMs, offline = true)
            ReminderScheduler.reconcileFromSnapshot(context)
            WidgetUpdater.updateToday(context)
            SyncScheduler.enqueuePushFlush(context)
            return@withLock true
        }
        return@withLock try {
            withTimeout(10_000L) { setTask.await() }
            val doneAt = System.currentTimeMillis()
            WidgetSnapshotStore.recordCommitSent(context, doneAt)
            WidgetSnapshotStore.applyCommittedEntry(context, next.copy(pending = false), doneAt, offline = false)
            ReminderScheduler.reconcileFromSnapshot(context)
            WidgetUpdater.updateToday(context)
            flushPendingPushEvents(context)
            true
        } catch (_: TimeoutCancellationException) {
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            rollbackOrRefresh()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            WidgetSnapshotStore.removePendingPush(context, event.eventId)
            rollbackOrRefresh()
        }
    }

    suspend fun flushPendingPushEvents(context: Context): Boolean {
        if (!PushRelayClient.isConfigured()) return true
        val queued = WidgetSnapshotStore.readPendingPushes(context)
        val unconfirmed = WidgetSnapshotStore.pendingWrites(context).map { it.operationId }.toSet()
        val pending = queued.filterNot { it.eventId in unconfirmed }
        if (pending.isEmpty()) return true
        val app = getOrInitApp(context) ?: return false
        val user = FirebaseAuth.getInstance(app).currentUser ?: return false
        if (user.isAnonymous) return false
        val token = runCatching { user.getIdToken(false).await().token }.getOrNull() ?: return false

        var allCleared = true
        for (event in pending) {
            when (PushRelayClient.sendSyncSignal(token, event)) {
                RelayResult.SENT, RelayResult.DROP -> WidgetSnapshotStore.removePendingPush(context, event.eventId)
                RelayResult.NOT_CONFIGURED -> return true
                RelayResult.RETRY -> allCleared = false
            }
        }
        return allCleared
    }

    suspend fun registerFcmToken(context: Context, token: String) {
        if (token.isBlank()) return
        val app = getOrInitApp(context) ?: return
        val user = FirebaseAuth.getInstance(app).currentUser ?: return
        if (user.isAnonymous) return
        val firestore = FirebaseFirestore.getInstance(app)
        val saved = runCatching {
            firestore.collection("preferences").document(user.uid)
                .set(
                    mapOf("fcmToken" to token, "fcmUpdatedAt" to System.currentTimeMillis()),
                    SetOptions.merge()
                )
                .await()
        }.isSuccess
        WidgetSnapshotStore.setFcmRegistered(context, saved)
    }

    suspend fun clearFcmToken(context: Context) {
        val app = getOrInitApp(context) ?: return
        val user = FirebaseAuth.getInstance(app).currentUser ?: return
        if (user.isAnonymous) return
        val firestore = FirebaseFirestore.getInstance(app)
        runCatching {
            firestore.collection("preferences").document(user.uid)
                .set(
                    mapOf("fcmToken" to null, "fcmUpdatedAt" to System.currentTimeMillis()),
                    SetOptions.merge()
                )
                .await()
        }
        WidgetSnapshotStore.setFcmRegistered(context, false)
    }

    internal fun parseMemberDirectory(uid: String, doc: DocumentSnapshot?): MemberDirectory? {
        if (doc == null || !doc.exists()) return null
        val members = (doc.get("members") as? List<*>)?.mapNotNull { it as? String }?.distinct() ?: return null
        if (members.size != 2 || uid !in members) return null
        return MemberDirectory(selfUid = uid, partnerUid = members.first { it != uid })
    }

    internal fun parseHomeSpace(doc: DocumentSnapshot?, dir: MemberDirectory): HomeSpace {
        if (doc == null || !doc.exists()) return HomeSpace()
        val sinceDate = (doc.get("sinceDate") as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val zoneId = (doc.get("zoneId") as? String)?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: DEFAULT_COUPLE_ZONE
        val rawNames = doc.get("names") as? Map<*, *>
        val names = CoupleNames(
            self = rawNames?.get(dir.selfUid) as? String,
            partner = rawNames?.get(dir.partnerUid) as? String
        ).normalized()
        return HomeSpace(sinceDate = sinceDate, zoneId = zoneId, names = names)
    }
}

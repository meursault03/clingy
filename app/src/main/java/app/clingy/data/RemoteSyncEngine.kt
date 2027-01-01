package app.clingy.data

import android.content.Context
import app.clingy.companions.GestureActor
import app.clingy.notifications.AgendaNotice
import app.clingy.notifications.eventId
import app.clingy.notifications.noticeFor
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Participant
import app.clingy.schedule.Agenda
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
import kotlinx.coroutines.tasks.await

object RemoteSyncEngine {
    fun getOrInitApp(context: Context): FirebaseApp? {
        FirebaseApp.getApps(context).firstOrNull()?.let { return it }
        val options = FirebaseOptions.fromResource(context) ?: return null
        if (options.applicationId.isBlank() || options.apiKey.isBlank() || options.projectId.isNullOrBlank()) {
            return null
        }
        return FirebaseApp.initializeApp(context, options)
    }

    suspend fun pullAndRefreshWidgets(context: Context, preferServer: Boolean = true, eventId: String? = null): Boolean {
        val app = getOrInitApp(context) ?: run {
            WidgetUpdater.updateAll(context)
            return false
        }
        val auth = FirebaseAuth.getInstance(app)
        val user = auth.currentUser
        if (user == null || user.isAnonymous) {
            ReminderScheduler.cancelAll(context)
            WidgetSnapshotStore.clearSession(context)
            WidgetUpdater.updateAll(context)
            return false
        }
        val firestore = FirebaseFirestore.getInstance(app)
        val source = if (preferServer) Source.SERVER else Source.DEFAULT
        val accessDoc = runCatching {
            firestore.collection("shared").document("access").get(source).await()
        }.getOrElse { error ->
            if (error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                ReminderScheduler.cancelAll(context)
                WidgetSnapshotStore.clearSession(context)
                WidgetUpdater.updateAll(context)
                return false
            }
            runCatching {
                firestore.collection("shared").document("access").get(Source.CACHE).await()
            }.getOrNull() ?: return false
        }

        val dir = parseMemberDirectory(user.uid, accessDoc) ?: run {
            ReminderScheduler.cancelAll(context)
            WidgetSnapshotStore.clearSession(context)
            WidgetUpdater.updateAll(context)
            return false
        }

        val homeDoc = runCatching {
            firestore.collection("shared").document("home").get(source).await()
        }.getOrElse {
            runCatching { firestore.collection("shared").document("home").get(Source.CACHE).await() }.getOrNull()
        }
        val home = parseHomeSpace(homeDoc, dir)

        // A gesture needs only the member directory and its own confirmed document.
        if (eventId != null && eventId.startsWith("gesture:")) {
            val prefs = WidgetSnapshotStore.readNotificationPrefs(context)
            if (!prefs.notifyAffection) return true
            val rawId = eventId.removePrefix("gesture:")
            if (runCatching { UUID.fromString(rawId).toString() }.getOrNull() != rawId) return true
            val doc = try {
                firestore.collection("gestures").document(rawId).get(Source.SERVER).await()
            } catch (error: FirebaseFirestoreException) {
                return error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
            }
            val gesture = doc.data?.let { GestureMapper.toDomain(doc.id, it, dir) } ?: return true
            if (gesture.from == GestureActor.PARTNER &&
                !WidgetSnapshotStore.markAndCheckDuplicateEvent(context, eventId)
            ) {
                ReminderReceiver().postAffection(context, gesture.kind, eventId, prefs.hideLockScreenDetails)
            }
            return true
        }

        val activitiesSnap = runCatching {
            firestore.collection("activities").get(source).await()
        }.getOrElse {
            runCatching { firestore.collection("activities").get(Source.CACHE).await() }.getOrNull() ?: return false
        }
        val entries = activitiesSnap.documents.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            ActivityMapper.toDomain(doc.id, data, dir, pending = doc.metadata.hasPendingWrites())
        }

        val exceptionsSnap = runCatching {
            firestore.collectionGroup("exceptions").get(source).await()
        }.getOrElse {
            runCatching { firestore.collectionGroup("exceptions").get(Source.CACHE).await() }.getOrNull()
        }
        val exceptions = exceptionsSnap?.documents?.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            ExceptionMapper.toDomain(data, dir, pending = doc.metadata.hasPendingWrites())
        }.orEmpty()

        if (eventId != null && (activitiesSnap.metadata.isFromCache || exceptionsSnap?.metadata?.isFromCache != false)) {
            return false
        }
        val agenda = Agenda(entries, exceptions)
        if (!eventId.isNullOrBlank()) {
            val prefs = WidgetSnapshotStore.readNotificationPrefs(context)
            val notice = agenda.noticeFor(eventId, prefs)
            if (notice != null && !WidgetSnapshotStore.markAndCheckDuplicateEvent(context, eventId)) {
                ReminderReceiver().postChange(context, notice, eventId, prefs.hideLockScreenDetails)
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
        WidgetUpdater.updateAll(context)
        flushPendingPushEvents(context)
        return true
    }

    suspend fun toggleOccurrenceCompletion(
        context: Context,
        entryId: UUID,
        originalDate: LocalDate?,
        isRecurring: Boolean,
        targetCompleted: Boolean
    ): Boolean {
        val previous = WidgetSnapshotStore.applyOptimisticToggle(
            context = context,
            entryId = entryId,
            originalDate = originalDate,
            isRecurring = isRecurring,
            targetCompleted = targetCompleted
        )
        if (previous != null) {
            WidgetUpdater.updateAll(context)
        }

        suspend fun rollbackOrRefresh(): Boolean {
            val refreshed = pullAndRefreshWidgets(context, preferServer = true)
            if (!refreshed && previous != null) {
                WidgetSnapshotStore.restoreItems(context, previous.items)
                WidgetUpdater.updateAll(context)
            }
            return false
        }

        val nowMs = System.currentTimeMillis()
        val app = getOrInitApp(context) ?: return rollbackOrRefresh()
        val user = FirebaseAuth.getInstance(app).currentUser ?: return rollbackOrRefresh()
        if (user.isAnonymous) return rollbackOrRefresh()
        val firestore = FirebaseFirestore.getInstance(app)

        val accessDoc = runCatching {
            firestore.collection("shared").document("access").get().await()
        }.getOrNull() ?: return rollbackOrRefresh()
        val dir = parseMemberDirectory(user.uid, accessDoc) ?: return rollbackOrRefresh()

        val ref = firestore.collection("activities").document(entryId.toString())
        val currentDoc = runCatching { ref.get(Source.DEFAULT).await() }.getOrNull() ?: return rollbackOrRefresh()
        val currentData = currentDoc.data ?: return rollbackOrRefresh()
        val base = ActivityMapper.toDomain(currentDoc.id, currentData, dir, pending = false) ?: return rollbackOrRefresh()
        if (base.isDeleted || !base.details.participant.allows(Participant.FIRST) ||
            isRecurring != (base.details.repeat != null) || (isRecurring && originalDate == null)
        ) {
            return rollbackOrRefresh()
        }
        if (isRecurring && originalDate != null) {
            val exRef = firestore.collection("activities")
                .document(entryId.toString())
                .collection("exceptions")
                .document(originalDate.toString())
            val existingDoc = runCatching { exRef.get(Source.DEFAULT).await() }.getOrNull()
            val existing = existingDoc?.data?.let { ExceptionMapper.toDomain(it, dir) }
            if (existing?.skipped == true || existing?.overrideDetails?.participant == Participant.SECOND) {
                return rollbackOrRefresh()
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
            return try {
                exRef.set(ExceptionMapper.toDocument(nextEx, dir)).await()
                WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
                flushPendingPushEvents(context)
                pullAndRefreshWidgets(context, preferServer = true)
                true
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
        return try {
            ref.set(payload).await()
            WidgetSnapshotStore.recordCommitSent(context, System.currentTimeMillis())
            flushPendingPushEvents(context)
            pullAndRefreshWidgets(context, preferServer = true)
            true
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

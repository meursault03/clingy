package app.clingy.data

import android.content.Context
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Agenda
import app.clingy.widget.WidgetUpdater
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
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

    suspend fun pullAndRefreshWidgets(context: Context, preferServer: Boolean = true): Boolean {
        val app = getOrInitApp(context) ?: run {
            WidgetUpdater.updateAll(context)
            return false
        }
        val auth = FirebaseAuth.getInstance(app)
        val user = auth.currentUser
        if (user == null || user.isAnonymous) {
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
                WidgetSnapshotStore.clearSession(context)
                WidgetUpdater.updateAll(context)
                return false
            }
            runCatching {
                firestore.collection("shared").document("access").get(Source.CACHE).await()
            }.getOrNull() ?: return false
        }

        val dir = parseMemberDirectory(user.uid, accessDoc) ?: run {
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

        val activitiesSnap = runCatching {
            firestore.collection("activities").get(source).await()
        }.getOrElse {
            runCatching { firestore.collection("activities").get(Source.CACHE).await() }.getOrNull() ?: return false
        }
        val entries = activitiesSnap.documents.mapNotNull { doc ->
            val data = doc.data ?: return@mapNotNull null
            ActivityMapper.toDomain(doc.id, data, dir, pending = doc.metadata.hasPendingWrites())
        }
        WidgetSnapshotStore.writeAuthorizedSnapshot(
            context = context,
            agenda = Agenda(entries),
            home = home,
            updatedAtMs = System.currentTimeMillis(),
            offline = activitiesSnap.metadata.isFromCache
        )
        WidgetUpdater.updateAll(context)
        flushPendingPushEvents(context)
        return true
    }

    suspend fun toggleActivityCompletion(
        context: Context,
        entryId: UUID,
        targetCompleted: Boolean
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        WidgetSnapshotStore.markItemCompletedOptimistically(context, entryId, targetCompleted, nowMs)
        WidgetUpdater.updateAll(context)

        val app = getOrInitApp(context) ?: return false
        val user = FirebaseAuth.getInstance(app).currentUser ?: return false
        if (user.isAnonymous) return false
        val firestore = FirebaseFirestore.getInstance(app)

        val accessDoc = runCatching {
            firestore.collection("shared").document("access").get().await()
        }.getOrNull() ?: return false
        val dir = parseMemberDirectory(user.uid, accessDoc) ?: return false

        val ref = firestore.collection("activities").document(entryId.toString())
        val currentDoc = runCatching { ref.get(Source.DEFAULT).await() }.getOrNull() ?: return false
        val currentData = currentDoc.data ?: return false
        val base = ActivityMapper.toDomain(currentDoc.id, currentData, dir, pending = false) ?: return false
        if (base.isDeleted) {
            pullAndRefreshWidgets(context, preferServer = true)
            return false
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
            eventId = UUID.randomUUID().toString(),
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
            pullAndRefreshWidgets(context, preferServer = true)
            false
        }
    }

    suspend fun flushPendingPushEvents(context: Context): Boolean {
        if (!PushRelayClient.isConfigured()) return true
        val pending = WidgetSnapshotStore.readPendingPushes(context)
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
                .set(mapOf("fcmToken" to token, "fcmUpdatedAt" to System.currentTimeMillis()))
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
                .set(mapOf("fcmToken" to null, "fcmUpdatedAt" to System.currentTimeMillis()))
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

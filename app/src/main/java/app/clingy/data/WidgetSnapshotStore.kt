package app.clingy.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Agenda
import app.clingy.schedule.Entry
import app.clingy.schedule.Participant
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.widgetSnapshotDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "clingy_widget_snapshot"
)

data class WidgetItem(
    val id: UUID,
    val title: String,
    val participant: Participant,
    val date: LocalDate?,
    val start: LocalTime?,
    val endDate: LocalDate?,
    val end: LocalTime?,
    val completed: Boolean
) {
    fun occursOn(day: LocalDate): Boolean {
        val first = date ?: return false
        val last = endDate ?: first
        return day in first..last && (day == first || day != last || end != LocalTime.MIDNIGHT)
    }
}

data class WidgetSnapshot(
    val authorized: Boolean = false,
    val updatedAtMs: Long = 0L,
    val offline: Boolean = false,
    val sinceDate: LocalDate? = null,
    val zoneId: ZoneId = DEFAULT_COUPLE_ZONE,
    val names: CoupleNames = CoupleNames(),
    val items: List<WidgetItem> = emptyList()
) {
    fun homeSpace(): HomeSpace = HomeSpace(sinceDate = sinceDate, zoneId = zoneId, names = names)
    fun itemsOn(day: LocalDate): List<WidgetItem> = items
        .filter { it.occursOn(day) }
        .sortedBy { if (it.date == day) it.start else LocalTime.MIN }
}

data class PendingPushEvent(
    val eventId: String,
    val kind: String,
    val createdAtMs: Long
)

object WidgetSnapshotStore {
    private val KEY_AUTHORIZED = booleanPreferencesKey("authorized")
    private val KEY_UPDATED_AT = longPreferencesKey("updated_at_ms")
    private val KEY_OFFLINE = booleanPreferencesKey("offline")
    private val KEY_SINCE_DATE = stringPreferencesKey("since_date")
    private val KEY_ZONE_ID = stringPreferencesKey("zone_id")
    private val KEY_SELF_NAME = stringPreferencesKey("self_name")
    private val KEY_PARTNER_NAME = stringPreferencesKey("partner_name")
    private val KEY_ITEMS_JSON = stringPreferencesKey("items_json")

    private val KEY_LAST_COMMIT_SENT = longPreferencesKey("diag_last_commit_sent_ms")
    private val KEY_LAST_PUSH_RECEIVED = longPreferencesKey("diag_last_push_received_ms")
    private val KEY_LAST_WIDGET_RENDER = longPreferencesKey("diag_last_widget_render_ms")
    private val KEY_FCM_REGISTERED = booleanPreferencesKey("diag_fcm_registered")
    private val KEY_SEEN_EVENT_IDS = stringPreferencesKey("seen_event_ids")
    private val KEY_PENDING_PUSHES = stringPreferencesKey("pending_pushes")

    private const val MAX_SEEN_EVENTS = 40
    private const val MAX_PENDING_PUSHES = 20

    suspend fun readSnapshot(context: Context): WidgetSnapshot {
        val prefs = context.widgetSnapshotDataStore.data.first()
        val authorized = prefs[KEY_AUTHORIZED] ?: false
        if (!authorized) return WidgetSnapshot(authorized = false)
        val since = prefs[KEY_SINCE_DATE]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val zone = prefs[KEY_ZONE_ID]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: DEFAULT_COUPLE_ZONE
        val names = CoupleNames(
            self = prefs[KEY_SELF_NAME],
            partner = prefs[KEY_PARTNER_NAME]
        ).normalized()
        return WidgetSnapshot(
            authorized = true,
            updatedAtMs = prefs[KEY_UPDATED_AT] ?: 0L,
            offline = prefs[KEY_OFFLINE] ?: false,
            sinceDate = since,
            zoneId = zone,
            names = names,
            items = decodeItems(prefs[KEY_ITEMS_JSON])
        )
    }

    suspend fun writeAuthorizedSnapshot(
        context: Context,
        agenda: Agenda,
        home: HomeSpace,
        updatedAtMs: Long,
        offline: Boolean
    ) {
        val items = agenda.activeEntries.map { it.toWidgetItem() }
        context.widgetSnapshotDataStore.edit { prefs ->
            prefs[KEY_AUTHORIZED] = true
            prefs[KEY_UPDATED_AT] = updatedAtMs
            prefs[KEY_OFFLINE] = offline
            if (home.sinceDate != null) prefs[KEY_SINCE_DATE] = home.sinceDate.toString() else prefs.remove(KEY_SINCE_DATE)
            prefs[KEY_ZONE_ID] = home.zoneId.id
            val normalized = home.names.normalized()
            if (normalized.self != null) prefs[KEY_SELF_NAME] = normalized.self else prefs.remove(KEY_SELF_NAME)
            if (normalized.partner != null) prefs[KEY_PARTNER_NAME] = normalized.partner else prefs.remove(KEY_PARTNER_NAME)
            prefs[KEY_ITEMS_JSON] = encodeItems(items)
        }
    }

    suspend fun markItemCompletedOptimistically(
        context: Context,
        id: UUID,
        completed: Boolean,
        nowMs: Long
    ) {
        context.widgetSnapshotDataStore.edit { prefs ->
            if (prefs[KEY_AUTHORIZED] != true) return@edit
            val items = decodeItems(prefs[KEY_ITEMS_JSON]).map {
                if (it.id == id) it.copy(completed = completed) else it
            }
            prefs[KEY_ITEMS_JSON] = encodeItems(items)
            prefs[KEY_UPDATED_AT] = nowMs
        }
    }

    suspend fun clearSession(context: Context) {
        context.widgetSnapshotDataStore.edit { prefs ->
            prefs.remove(KEY_AUTHORIZED)
            prefs.remove(KEY_UPDATED_AT)
            prefs.remove(KEY_OFFLINE)
            prefs.remove(KEY_SINCE_DATE)
            prefs.remove(KEY_ZONE_ID)
            prefs.remove(KEY_SELF_NAME)
            prefs.remove(KEY_PARTNER_NAME)
            prefs.remove(KEY_ITEMS_JSON)
            prefs.remove(KEY_PENDING_PUSHES)
            prefs.remove(KEY_SEEN_EVENT_IDS)
            prefs[KEY_FCM_REGISTERED] = false
        }
    }

    suspend fun readDiagnostics(context: Context, workerConfigured: Boolean): SyncDiagnostics {
        val prefs = context.widgetSnapshotDataStore.data.first()
        return SyncDiagnostics(
            lastSyncedAt = prefs[KEY_UPDATED_AT]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            lastCommitSentAt = prefs[KEY_LAST_COMMIT_SENT]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            lastPushReceivedAt = prefs[KEY_LAST_PUSH_RECEIVED]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            lastWidgetRenderedAt = prefs[KEY_LAST_WIDGET_RENDER]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            fcmRegistered = prefs[KEY_FCM_REGISTERED] ?: false,
            workerConfigured = workerConfigured
        )
    }

    suspend fun recordCommitSent(context: Context, atMs: Long) {
        context.widgetSnapshotDataStore.edit { it[KEY_LAST_COMMIT_SENT] = atMs }
    }

    suspend fun recordPushReceived(context: Context, atMs: Long) {
        context.widgetSnapshotDataStore.edit { it[KEY_LAST_PUSH_RECEIVED] = atMs }
    }

    suspend fun recordWidgetRendered(context: Context, atMs: Long) {
        context.widgetSnapshotDataStore.edit { it[KEY_LAST_WIDGET_RENDER] = atMs }
    }

    suspend fun setFcmRegistered(context: Context, registered: Boolean) {
        context.widgetSnapshotDataStore.edit { it[KEY_FCM_REGISTERED] = registered }
    }

    suspend fun markAndCheckDuplicateEvent(context: Context, eventId: String): Boolean {
        if (eventId.isBlank()) return false
        var duplicate = false
        context.widgetSnapshotDataStore.edit { prefs ->
            val current = decodeStringList(prefs[KEY_SEEN_EVENT_IDS]).toMutableList()
            if (eventId in current) {
                duplicate = true
            } else {
                current += eventId
                val trimmed = if (current.size > MAX_SEEN_EVENTS) current.takeLast(MAX_SEEN_EVENTS) else current
                prefs[KEY_SEEN_EVENT_IDS] = JSONArray(trimmed).toString()
            }
        }
        return duplicate
    }

    suspend fun enqueuePendingPush(context: Context, event: PendingPushEvent) {
        context.widgetSnapshotDataStore.edit { prefs ->
            val list = decodePendingPushes(prefs[KEY_PENDING_PUSHES]).toMutableList()
            if (list.none { it.eventId == event.eventId }) {
                list += event
            }
            val trimmed = if (list.size > MAX_PENDING_PUSHES) list.takeLast(MAX_PENDING_PUSHES) else list
            prefs[KEY_PENDING_PUSHES] = encodePendingPushes(trimmed)
        }
    }

    suspend fun readPendingPushes(context: Context): List<PendingPushEvent> {
        val prefs = context.widgetSnapshotDataStore.data.first()
        return decodePendingPushes(prefs[KEY_PENDING_PUSHES])
    }

    suspend fun removePendingPush(context: Context, eventId: String) {
        context.widgetSnapshotDataStore.edit { prefs ->
            val next = decodePendingPushes(prefs[KEY_PENDING_PUSHES]).filterNot { it.eventId == eventId }
            prefs[KEY_PENDING_PUSHES] = encodePendingPushes(next)
        }
    }

    private fun Entry.toWidgetItem(): WidgetItem = WidgetItem(
        id = id,
        title = details.title,
        participant = details.participant,
        date = details.date,
        start = details.start,
        endDate = details.endDate,
        end = details.end,
        completed = completed
    )

    private fun encodeItems(items: List<WidgetItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
                .put("id", item.id.toString())
                .put("title", item.title)
                .put("participant", item.participant.name)
                .put("completed", item.completed)
            item.date?.let { obj.put("date", it.toString()) }
            item.start?.let { obj.put("start", it.toString()) }
            item.endDate?.let { obj.put("endDate", it.toString()) }
            item.end?.let { obj.put("end", it.toString()) }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeItems(raw: String?): List<WidgetItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = runCatching { UUID.fromString(obj.getString("id")) }.getOrNull() ?: continue
                    val participant = runCatching { Participant.valueOf(obj.getString("participant")) }.getOrNull() ?: continue
                    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: continue
                    add(
                        WidgetItem(
                            id = id,
                            title = title,
                            participant = participant,
                            date = obj.optString("date").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            start = obj.optString("start").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                            endDate = obj.optString("endDate").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            end = obj.optString("end").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                            completed = obj.optBoolean("completed", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodePendingPushes(items: List<PendingPushEvent>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("eventId", item.eventId)
                    .put("kind", item.kind)
                    .put("createdAtMs", item.createdAtMs)
            )
        }
        return arr.toString()
    }

    private fun decodePendingPushes(raw: String?): List<PendingPushEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val eventId = obj.optString("eventId").takeIf { it.isNotBlank() } ?: continue
                    val kind = obj.optString("kind").ifBlank { "agenda" }
                    add(PendingPushEvent(eventId, kind, obj.optLong("createdAtMs", 0L)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }
}

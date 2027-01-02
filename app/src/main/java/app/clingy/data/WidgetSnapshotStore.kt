package app.clingy.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.clingy.notifications.NotificationPreferences
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DEFAULT_COUPLE_ZONE
import app.clingy.relationship.HomeSpace
import app.clingy.relationship.daysTogether
import app.clingy.schedule.Agenda
import app.clingy.schedule.ConflictAction
import app.clingy.schedule.Draft
import app.clingy.schedule.EditScope
import app.clingy.schedule.Entry
import app.clingy.schedule.Occurrence
import app.clingy.schedule.OccurrenceTarget
import app.clingy.schedule.Participant
import app.clingy.schedule.RecurrenceFrequency
import app.clingy.schedule.RecurrenceRule
import app.clingy.schedule.SeriesException
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    val completed: Boolean,
    val originalDate: LocalDate? = date,
    val isRecurring: Boolean = false,
    val editable: Boolean = participant.allows(Participant.FIRST)
) {
    val stableKey: String get() = "$id:${originalDate ?: "anytime"}"

    fun occursOn(day: LocalDate): Boolean {
        val first = date ?: return false
        val last = endDate ?: first
        return day in first..last && (day == first || day != last || end != LocalTime.MIDNIGHT)
    }
}

const val WIDGET_STALE_THRESHOLD_MS = 5 * 60 * 1000L
private val WIDGET_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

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
        .sortedWith(
            compareBy<WidgetItem>(
                { it.completed },
                { if (it.date == day) it.start else LocalTime.MIN },
                { it.title.lowercase() },
                { it.stableKey }
            )
        )

    private fun staleFingerprintPart(nowMs: Long): String {
        if (updatedAtMs <= 0L) return "none"
        val isStale = offline || (nowMs - updatedAtMs) > WIDGET_STALE_THRESHOLD_MS
        if (!isStale) return "fresh"
        val formatted = Instant.ofEpochMilli(updatedAtMs)
            .atZone(zoneId)
            .toLocalTime()
            .format(WIDGET_TIME_FORMAT)
        return if (offline) "off:$formatted" else "stale:$formatted"
    }

    fun todayRenderFingerprint(nowMs: Long): String {
        if (!authorized) return "unauth"
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val stale = staleFingerprintPart(nowMs)
        val norm = names.normalized()
        val dayItems = itemsOn(today).joinToString("|") { item ->
            "${item.stableKey};${item.title};${item.participant.name};${item.date};${item.start};" +
                "${item.endDate};${item.end};${item.completed};${item.isRecurring};${item.editable}"
        }
        return "auth;$today;$zoneId;$stale;${norm.self.orEmpty()};${norm.partner.orEmpty()};$dayItems"
    }

    fun usRenderFingerprint(nowMs: Long): String {
        if (!authorized) return "unauth"
        val fixedClock = Clock.fixed(Instant.ofEpochMilli(nowMs), zoneId)
        val days = homeSpace().daysTogether(fixedClock)
        val stale = staleFingerprintPart(nowMs)
        val norm = names.normalized()
        return "auth;$days;$zoneId;$stale;${norm.self.orEmpty()};${norm.partner.orEmpty()}"
    }

    fun withItemCompleted(
        entryId: UUID,
        originalDate: LocalDate?,
        isRecurring: Boolean,
        targetCompleted: Boolean
    ): WidgetSnapshot {
        var changed = false
        val updated = items.map { item ->
            val matches = item.id == entryId &&
                item.editable &&
                (!isRecurring || item.originalDate == originalDate)
            if (matches && item.completed != targetCompleted) {
                changed = true
                item.copy(completed = targetCompleted)
            } else {
                item
            }
        }
        return if (changed) copy(items = updated) else this
    }
}

data class GatewayBootstrapState(
    val notificationPreferences: NotificationPreferences,
    val activityReminders: Map<UUID, Int>,
    val diagnostics: SyncDiagnostics,
    val seenGestureIds: Set<UUID>,
    val pendingWrites: List<PendingWrite>
)

data class PendingPushEvent(
    val eventId: String,
    val kind: String,
    val createdAtMs: Long
)

data class PendingWrite(
    val operationId: String,
    val action: ConflictAction,
    val expected: Entry,
    val exception: SeriesException? = null
) {
    fun confirmedBy(agenda: Agenda): Boolean {
        if (operationId == action.base.id.toString()) return false
        if (exception != null) {
            val stored = agenda.findException(exception.seriesId, exception.originalDate) ?: return false
            return !stored.pending && stored == exception.copy(pending = false)
        }
        val stored = agenda.find(expected.id) ?: return false
        return !stored.pending && stored == expected.copy(pending = false)
    }
}

data class ReminderSnapshotData(
    val authorized: Boolean,
    val zoneId: ZoneId,
    val prefs: NotificationPreferences,
    val activityReminders: Map<UUID, Int>,
    val scheduledKeys: Set<String>,
    val firedKeys: Set<String>,
    val metadataByKey: Map<String, ReminderDisplayMeta>
)

data class ReminderDisplayMeta(
    val entryId: String,
    val occurrenceDate: String,
    val title: String,
    val startTime: String?,
    val participant: String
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
    private val KEY_SEEN_GESTURE_IDS = stringPreferencesKey("seen_gesture_ids")
    private val KEY_PENDING_PUSHES = stringPreferencesKey("pending_pushes")
    private val KEY_PENDING_CONFLICT_ACTIONS = stringPreferencesKey("pending_conflict_actions")

    private val KEY_NOTIF_PREFS = stringPreferencesKey("notif_prefs_json")
    private val KEY_ACTIVITY_REMINDERS = stringPreferencesKey("activity_reminders_json")
    private val KEY_SCHEDULED_REMINDERS = stringPreferencesKey("scheduled_reminders_json")
    private val KEY_FIRED_REMINDERS = stringPreferencesKey("fired_reminders_json")
    private val KEY_REMINDER_META = stringPreferencesKey("reminder_meta_json")
    private val KEY_AGENDA_ENTRIES = stringPreferencesKey("agenda_entries_json")
    private val KEY_AGENDA_EXCEPTIONS = stringPreferencesKey("agenda_exceptions_json")
    private val KEY_TODAY_RENDER_HASH = stringPreferencesKey("widget_today_render_hash")
    private val KEY_US_RENDER_HASH = stringPreferencesKey("widget_us_render_hash")
    private val KEY_INCOMING_EVENT_IDS = stringPreferencesKey("incoming_event_ids")
    private val KEY_LAST_SUMMARY_DATE = stringPreferencesKey("last_summary_date")

    private const val MAX_SEEN_EVENTS = 40
    private const val MAX_SEEN_GESTURES = 100
    private const val MAX_PENDING_PUSHES = 20
    private const val MAX_INCOMING_EVENTS = 30
    private const val MAX_FIRED_REMINDERS = 120

    suspend fun readSnapshot(context: Context, nowMs: Long = System.currentTimeMillis()): WidgetSnapshot {
        val prefs = context.widgetSnapshotDataStore.data.first()
        val authorized = prefs[KEY_AUTHORIZED] ?: false
        if (!authorized) return WidgetSnapshot(authorized = false)
        val since = prefs[KEY_SINCE_DATE]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val zone = prefs[KEY_ZONE_ID]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: DEFAULT_COUPLE_ZONE
        val names = CoupleNames(
            self = prefs[KEY_SELF_NAME],
            partner = prefs[KEY_PARTNER_NAME]
        ).normalized()
        val updatedAtMs = prefs[KEY_UPDATED_AT] ?: 0L
        val items = resolveItemsForNow(prefs, zone, updatedAtMs, nowMs)
        return WidgetSnapshot(
            authorized = true,
            updatedAtMs = updatedAtMs,
            offline = prefs[KEY_OFFLINE] ?: false,
            sinceDate = since,
            zoneId = zone,
            names = names,
            items = items
        )
    }

    private fun resolveItemsForNow(
        prefs: Preferences,
        zone: ZoneId,
        updatedAtMs: Long,
        nowMs: Long
    ): List<WidgetItem> {
        val rawEntries = prefs[KEY_AGENDA_ENTRIES]
        if (updatedAtMs > 0L && rawEntries != null) {
            val snapshotDay = Instant.ofEpochMilli(updatedAtMs).atZone(zone).toLocalDate()
            val nowDay = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            if (nowDay.isBefore(snapshotDay.minusDays(1)) || nowDay.isAfter(snapshotDay.plusDays(7))) {
                val agenda = Agenda(
                    entries = decodeEntries(rawEntries),
                    exceptions = decodeExceptions(prefs[KEY_AGENDA_EXCEPTIONS])
                )
                return agenda.occurrencesIn(nowDay.minusDays(1), nowDay.plusDays(7)).map { it.toWidgetItem() }
            }
        }
        return decodeItems(prefs[KEY_ITEMS_JSON])
    }

    suspend fun writeAuthorizedSnapshot(
        context: Context,
        agenda: Agenda,
        home: HomeSpace,
        updatedAtMs: Long,
        offline: Boolean
    ) {
        val today = Instant.ofEpochMilli(updatedAtMs).atZone(home.zoneId).toLocalDate()
        val itemsJson = encodeItems(agenda.occurrencesIn(today.minusDays(1), today.plusDays(7)).map { it.toWidgetItem() })
        val entriesJson = encodeEntries(agenda.activeEntries)
        val exceptionsJson = encodeExceptions(agenda.exceptions)
        val normalized = home.names.normalized()
        context.widgetSnapshotDataStore.edit { prefs ->
            prefs[KEY_AUTHORIZED] = true
            val existingUpdatedAt = prefs[KEY_UPDATED_AT] ?: 0L
            if (!offline || existingUpdatedAt <= 0L) {
                prefs[KEY_UPDATED_AT] = updatedAtMs
            }
            prefs[KEY_OFFLINE] = offline
            if (home.sinceDate != null) prefs[KEY_SINCE_DATE] = home.sinceDate.toString() else prefs.remove(KEY_SINCE_DATE)
            prefs[KEY_ZONE_ID] = home.zoneId.id
            if (normalized.self != null) prefs[KEY_SELF_NAME] = normalized.self else prefs.remove(KEY_SELF_NAME)
            if (normalized.partner != null) prefs[KEY_PARTNER_NAME] = normalized.partner else prefs.remove(KEY_PARTNER_NAME)
            if (prefs[KEY_ITEMS_JSON] != itemsJson) prefs[KEY_ITEMS_JSON] = itemsJson
            if (prefs[KEY_AGENDA_ENTRIES] != entriesJson) prefs[KEY_AGENDA_ENTRIES] = entriesJson
            if (prefs[KEY_AGENDA_EXCEPTIONS] != exceptionsJson) prefs[KEY_AGENDA_EXCEPTIONS] = exceptionsJson
        }
    }

    suspend fun readCachedAgenda(context: Context): Agenda {
        val prefs = context.widgetSnapshotDataStore.data.first()
        if (prefs[KEY_AUTHORIZED] != true) return Agenda()
        return Agenda(
            entries = decodeEntries(prefs[KEY_AGENDA_ENTRIES]),
            exceptions = decodeExceptions(prefs[KEY_AGENDA_EXCEPTIONS])
        )
    }

    suspend fun applyOptimisticToggle(
        context: Context,
        entryId: UUID,
        originalDate: LocalDate?,
        isRecurring: Boolean,
        targetCompleted: Boolean
    ): Boolean? {
        var previousCompleted: Boolean? = null
        context.widgetSnapshotDataStore.edit { prefs ->
            if (prefs[KEY_AUTHORIZED] != true) return@edit
            val items = decodeItems(prefs[KEY_ITEMS_JSON])
            var changed = false
            val updated = items.map { item ->
                val matches = item.id == entryId &&
                    item.editable &&
                    (!isRecurring || item.originalDate == originalDate)
                if (matches && item.completed != targetCompleted) {
                    if (previousCompleted == null) previousCompleted = item.completed
                    changed = true
                    item.copy(completed = targetCompleted)
                } else {
                    item
                }
            }
            if (changed) {
                prefs[KEY_ITEMS_JSON] = encodeItems(updated)
            }
        }
        return previousCompleted
    }

    suspend fun revertOptimisticToggle(
        context: Context,
        entryId: UUID,
        originalDate: LocalDate?,
        isRecurring: Boolean,
        previousCompleted: Boolean
    ) {
        context.widgetSnapshotDataStore.edit { prefs ->
            if (prefs[KEY_AUTHORIZED] != true) return@edit
            val items = decodeItems(prefs[KEY_ITEMS_JSON])
            var changed = false
            val updated = items.map { item ->
                val matches = item.id == entryId &&
                    item.editable &&
                    (!isRecurring || item.originalDate == originalDate)
                if (matches && item.completed != previousCompleted) {
                    changed = true
                    item.copy(completed = previousCompleted)
                } else {
                    item
                }
            }
            if (changed) {
                prefs[KEY_ITEMS_JSON] = encodeItems(updated)
            }
        }
    }

    suspend fun applyCommittedEntry(
        context: Context,
        entry: Entry,
        updatedAtMs: Long,
        offline: Boolean
    ) {
        context.widgetSnapshotDataStore.edit { prefs ->
            if (prefs[KEY_AUTHORIZED] != true) return@edit
            val zone = prefs[KEY_ZONE_ID]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: DEFAULT_COUPLE_ZONE
            val entries = decodeEntries(prefs[KEY_AGENDA_ENTRIES])
                .filterNot { it.id == entry.id } + entry
            val exceptions = decodeExceptions(prefs[KEY_AGENDA_EXCEPTIONS])
            val agenda = Agenda(entries, exceptions)
            val today = Instant.ofEpochMilli(updatedAtMs).atZone(zone).toLocalDate()
            val itemsJson = encodeItems(agenda.occurrencesIn(today.minusDays(1), today.plusDays(7)).map { it.toWidgetItem() })
            val entriesJson = encodeEntries(agenda.activeEntries)
            if (prefs[KEY_ITEMS_JSON] != itemsJson) prefs[KEY_ITEMS_JSON] = itemsJson
            if (prefs[KEY_AGENDA_ENTRIES] != entriesJson) prefs[KEY_AGENDA_ENTRIES] = entriesJson
            prefs[KEY_OFFLINE] = offline
            val existingUpdatedAt = prefs[KEY_UPDATED_AT] ?: 0L
            if (!offline || existingUpdatedAt <= 0L) {
                prefs[KEY_UPDATED_AT] = updatedAtMs
            }
        }
    }

    suspend fun applyCommittedException(
        context: Context,
        exception: SeriesException,
        updatedAtMs: Long,
        offline: Boolean
    ) {
        context.widgetSnapshotDataStore.edit { prefs ->
            if (prefs[KEY_AUTHORIZED] != true) return@edit
            val zone = prefs[KEY_ZONE_ID]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: DEFAULT_COUPLE_ZONE
            val entries = decodeEntries(prefs[KEY_AGENDA_ENTRIES])
            val exceptions = decodeExceptions(prefs[KEY_AGENDA_EXCEPTIONS])
                .filterNot { it.seriesId == exception.seriesId && it.originalDate == exception.originalDate } + exception
            val agenda = Agenda(entries, exceptions)
            val today = Instant.ofEpochMilli(updatedAtMs).atZone(zone).toLocalDate()
            val itemsJson = encodeItems(agenda.occurrencesIn(today.minusDays(1), today.plusDays(7)).map { it.toWidgetItem() })
            val exceptionsJson = encodeExceptions(agenda.exceptions)
            if (prefs[KEY_ITEMS_JSON] != itemsJson) prefs[KEY_ITEMS_JSON] = itemsJson
            if (prefs[KEY_AGENDA_EXCEPTIONS] != exceptionsJson) prefs[KEY_AGENDA_EXCEPTIONS] = exceptionsJson
            prefs[KEY_OFFLINE] = offline
            val existingUpdatedAt = prefs[KEY_UPDATED_AT] ?: 0L
            if (!offline || existingUpdatedAt <= 0L) {
                prefs[KEY_UPDATED_AT] = updatedAtMs
            }
        }
    }

    suspend fun readRenderFingerprints(context: Context): Pair<String?, String?> {
        val prefs = context.widgetSnapshotDataStore.data.first()
        return prefs[KEY_TODAY_RENDER_HASH] to prefs[KEY_US_RENDER_HASH]
    }

    suspend fun writeRenderFingerprints(
        context: Context,
        todayHash: String?,
        usHash: String?,
        renderedAtMs: Long
    ) {
        context.widgetSnapshotDataStore.edit { prefs ->
            if (todayHash != null) prefs[KEY_TODAY_RENDER_HASH] = todayHash
            if (usHash != null) prefs[KEY_US_RENDER_HASH] = usHash
            prefs[KEY_LAST_WIDGET_RENDER] = renderedAtMs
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
            prefs.remove(KEY_INCOMING_EVENT_IDS)
            prefs.remove(KEY_SEEN_EVENT_IDS)
            prefs.remove(KEY_SEEN_GESTURE_IDS)
            prefs.remove(KEY_PENDING_CONFLICT_ACTIONS)
            prefs.remove(KEY_NOTIF_PREFS)
            prefs.remove(KEY_ACTIVITY_REMINDERS)
            prefs.remove(KEY_SCHEDULED_REMINDERS)
            prefs.remove(KEY_FIRED_REMINDERS)
            prefs.remove(KEY_REMINDER_META)
            prefs.remove(KEY_AGENDA_ENTRIES)
            prefs.remove(KEY_AGENDA_EXCEPTIONS)
            prefs.remove(KEY_TODAY_RENDER_HASH)
            prefs.remove(KEY_US_RENDER_HASH)
            prefs.remove(KEY_LAST_SUMMARY_DATE)
            prefs[KEY_FCM_REGISTERED] = false
        }
    }

    suspend fun readBootstrapState(context: Context, workerConfigured: Boolean): GatewayBootstrapState {
        val prefs = context.widgetSnapshotDataStore.data.first()
        val diag = SyncDiagnostics(
            lastSyncedAt = prefs[KEY_UPDATED_AT]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            lastCommitSentAt = prefs[KEY_LAST_COMMIT_SENT]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            lastPushReceivedAt = prefs[KEY_LAST_PUSH_RECEIVED]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            lastWidgetRenderedAt = prefs[KEY_LAST_WIDGET_RENDER]?.takeIf { it > 0L }?.let(Instant::ofEpochMilli),
            fcmRegistered = prefs[KEY_FCM_REGISTERED] ?: false,
            workerConfigured = workerConfigured
        )
        val seenIds = decodeStringList(prefs[KEY_SEEN_GESTURE_IDS])
            .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
            .toSet()
        val pendingWrites = parsePendingWrites(prefs[KEY_PENDING_CONFLICT_ACTIONS])
        return GatewayBootstrapState(
            notificationPreferences = parseNotificationPrefs(prefs[KEY_NOTIF_PREFS]),
            activityReminders = parseActivityReminders(prefs[KEY_ACTIVITY_REMINDERS]),
            diagnostics = diag,
            seenGestureIds = seenIds,
            pendingWrites = pendingWrites
        )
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

    suspend fun writeNotificationPrefs(context: Context, notifPrefs: NotificationPreferences) {
        val obj = JSONObject()
            .put("notifyCreate", notifPrefs.notifyCreate)
            .put("notifyComplete", notifPrefs.notifyComplete)
            .put("notifyTogetherEdit", notifPrefs.notifyTogetherEdit)
            .put("remindersEnabled", notifPrefs.remindersEnabled)
            .put("dailySummaryEnabled", notifPrefs.dailySummaryEnabled)
            .put("dailySummaryTime", String.format(java.util.Locale.ROOT, "%02d:%02d", notifPrefs.dailySummaryTime.hour, notifPrefs.dailySummaryTime.minute))
            .put("notifyAffection", notifPrefs.notifyAffection)
            .put("hideLockScreenDetails", notifPrefs.hideLockScreenDetails)
        if (notifPrefs.defaultReminderMinutes != null) {
            obj.put("defaultReminderMinutes", notifPrefs.defaultReminderMinutes)
        }
        context.widgetSnapshotDataStore.edit { it[KEY_NOTIF_PREFS] = obj.toString() }
    }

    suspend fun readNotificationPrefs(context: Context): NotificationPreferences =
        parseNotificationPrefs(context.widgetSnapshotDataStore.data.first()[KEY_NOTIF_PREFS])

    private fun parseNotificationPrefs(raw: String?): NotificationPreferences {
        if (raw.isNullOrBlank()) return NotificationPreferences()
        return runCatching {
            val obj = JSONObject(raw)
            val time = obj.optString("dailySummaryTime").takeIf { it.isNotBlank() }
                ?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime.of(8, 0)
            val defaultMin = if (obj.has("defaultReminderMinutes")) obj.optInt("defaultReminderMinutes") else null
            NotificationPreferences(
                notifyCreate = obj.optBoolean("notifyCreate", false),
                notifyComplete = obj.optBoolean("notifyComplete", false),
                notifyTogetherEdit = obj.optBoolean("notifyTogetherEdit", true),
                remindersEnabled = obj.optBoolean("remindersEnabled", true),
                dailySummaryEnabled = obj.optBoolean("dailySummaryEnabled", false),
                dailySummaryTime = time,
                notifyAffection = obj.optBoolean("notifyAffection", true),
                defaultReminderMinutes = defaultMin,
                hideLockScreenDetails = obj.optBoolean("hideLockScreenDetails", true)
            )
        }.getOrDefault(NotificationPreferences())
    }

    suspend fun writeActivityReminders(context: Context, reminders: Map<UUID, Int>) {
        val obj = JSONObject()
        reminders.forEach { (id, min) -> obj.put(id.toString(), min) }
        context.widgetSnapshotDataStore.edit { it[KEY_ACTIVITY_REMINDERS] = obj.toString() }
    }

    suspend fun readActivityReminders(context: Context): Map<UUID, Int> =
        parseActivityReminders(context.widgetSnapshotDataStore.data.first()[KEY_ACTIVITY_REMINDERS])

    private fun parseActivityReminders(raw: String?): Map<UUID, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
                    val min = obj.optInt(key, -1)
                    if (min >= 0) put(id, min)
                }
            }
        }.getOrDefault(emptyMap())
    }

    suspend fun readReminderSnapshot(context: Context): ReminderSnapshotData {
        val prefs = context.widgetSnapshotDataStore.data.first()
        val zone = prefs[KEY_ZONE_ID]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: DEFAULT_COUPLE_ZONE
        return ReminderSnapshotData(
            authorized = prefs[KEY_AUTHORIZED] ?: false,
            zoneId = zone,
            prefs = parseNotificationPrefs(prefs[KEY_NOTIF_PREFS]),
            activityReminders = parseActivityReminders(prefs[KEY_ACTIVITY_REMINDERS]),
            scheduledKeys = decodeStringList(prefs[KEY_SCHEDULED_REMINDERS]).toSet(),
            firedKeys = decodeStringList(prefs[KEY_FIRED_REMINDERS]).toSet(),
            metadataByKey = decodeReminderMeta(prefs[KEY_REMINDER_META])
        )
    }

    suspend fun readLastSummaryDate(context: Context): LocalDate? =
        context.widgetSnapshotDataStore.data.first()[KEY_LAST_SUMMARY_DATE]
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    suspend fun markAndCheckDailySummaryFired(context: Context, date: LocalDate): Boolean {
        val raw = date.toString()
        var alreadyFired = false
        context.widgetSnapshotDataStore.edit { prefs ->
            if (prefs[KEY_LAST_SUMMARY_DATE] == raw) {
                alreadyFired = true
            } else {
                prefs[KEY_LAST_SUMMARY_DATE] = raw
            }
        }
        return alreadyFired
    }

    suspend fun writeScheduledReminders(
        context: Context,
        keys: Set<String>,
        metadataByKey: Map<String, ReminderDisplayMeta>
    ) {
        context.widgetSnapshotDataStore.edit { prefs ->
            prefs[KEY_SCHEDULED_REMINDERS] = JSONArray(keys.toList()).toString()
            prefs[KEY_REMINDER_META] = encodeReminderMeta(metadataByKey)
        }
    }

    suspend fun markAndCheckFiredReminder(context: Context, key: String): Boolean {
        if (key.isBlank()) return false
        var alreadyFired = false
        context.widgetSnapshotDataStore.edit { prefs ->
            val list = decodeStringList(prefs[KEY_FIRED_REMINDERS]).toMutableList()
            if (key in list) {
                alreadyFired = true
            } else {
                list += key
                val trimmed = if (list.size > MAX_FIRED_REMINDERS) list.takeLast(MAX_FIRED_REMINDERS) else list
                prefs[KEY_FIRED_REMINDERS] = JSONArray(trimmed).toString()
            }
        }
        return alreadyFired
    }

    suspend fun savePendingWrite(context: Context, write: PendingWrite) {
        context.widgetSnapshotDataStore.edit { prefs ->
            val items = JSONArray(prefs[KEY_PENDING_CONFLICT_ACTIONS] ?: "[]")
            prefs[KEY_PENDING_CONFLICT_ACTIONS] = items.put(encodeWrite(write)).toString()
        }
    }

    suspend fun removePendingWrite(context: Context, operationId: String) {
        context.widgetSnapshotDataStore.edit { prefs ->
            val items = JSONArray(prefs[KEY_PENDING_CONFLICT_ACTIONS] ?: "[]")
            val remaining = JSONArray()
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                if (item.optString("operationId", item.optString("entryId")) != operationId) remaining.put(item)
            }
            prefs[KEY_PENDING_CONFLICT_ACTIONS] = remaining.toString()
        }
    }

    suspend fun pendingWrites(context: Context): List<PendingWrite> =
        parsePendingWrites(context.widgetSnapshotDataStore.data.first()[KEY_PENDING_CONFLICT_ACTIONS])

    private fun parsePendingWrites(raw: String?): List<PendingWrite> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val items = JSONArray(raw)
            (0 until items.length()).mapNotNull { index ->
                runCatching { decodeWrite(items.getJSONObject(index)) }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun enqueueIncomingEventId(context: Context, eventId: String) {
        if (eventId.isBlank()) return
        context.widgetSnapshotDataStore.edit { prefs ->
            val current = decodeStringList(prefs[KEY_INCOMING_EVENT_IDS]).toMutableList()
            if (eventId !in current) {
                current += eventId
            }
            val trimmed = if (current.size > MAX_INCOMING_EVENTS) current.takeLast(MAX_INCOMING_EVENTS) else current
            prefs[KEY_INCOMING_EVENT_IDS] = JSONArray(trimmed).toString()
        }
    }

    suspend fun peekIncomingEventIds(context: Context): List<String> =
        decodeStringList(context.widgetSnapshotDataStore.data.first()[KEY_INCOMING_EVENT_IDS])

    suspend fun removeIncomingEventIds(context: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val drop = ids.toSet()
        context.widgetSnapshotDataStore.edit { prefs ->
            val current = decodeStringList(prefs[KEY_INCOMING_EVENT_IDS])
            val remaining = current.filterNot { it in drop }
            if (remaining.size != current.size) {
                prefs[KEY_INCOMING_EVENT_IDS] = JSONArray(remaining).toString()
            }
        }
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

    suspend fun readSeenGestureIds(context: Context): Set<UUID> {
        val raw = context.widgetSnapshotDataStore.data.first()[KEY_SEEN_GESTURE_IDS]
        return decodeStringList(raw)
            .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
            .toSet()
    }

    suspend fun markGesturesSeen(context: Context, ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        context.widgetSnapshotDataStore.edit { prefs ->
            val current = decodeStringList(prefs[KEY_SEEN_GESTURE_IDS]).toMutableList()
            val existing = current.toMutableSet()
            for (id in ids) {
                val raw = id.toString()
                if (existing.add(raw)) {
                    current += raw
                }
            }
            val trimmed = if (current.size > MAX_SEEN_GESTURES) current.takeLast(MAX_SEEN_GESTURES) else current
            prefs[KEY_SEEN_GESTURE_IDS] = JSONArray(trimmed).toString()
        }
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

    private fun Occurrence.toWidgetItem(): WidgetItem = WidgetItem(
        id = entry.id,
        title = effectiveDetails.title,
        participant = effectiveDetails.participant,
        date = effectiveDetails.date,
        start = effectiveDetails.start,
        endDate = effectiveDetails.endDate,
        end = effectiveDetails.end,
        completed = completed,
        originalDate = originalDate ?: effectiveDetails.date,
        isRecurring = isRecurring,
        editable = allows(Participant.FIRST)
    )

    private fun encodeItems(items: List<WidgetItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
                .put("id", item.id.toString())
                .put("title", item.title)
                .put("participant", item.participant.name)
                .put("completed", item.completed)
                .put("isRecurring", item.isRecurring)
                .put("editable", item.editable)
            item.date?.let { obj.put("date", it.toString()) }
            item.start?.let { obj.put("start", it.toString()) }
            item.endDate?.let { obj.put("endDate", it.toString()) }
            item.end?.let { obj.put("end", it.toString()) }
            item.originalDate?.let { obj.put("originalDate", it.toString()) }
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
                    val date = obj.optString("date").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val originalDate = obj.optString("originalDate").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: date
                    add(
                        WidgetItem(
                            id = id,
                            title = title,
                            participant = participant,
                            date = date,
                            start = obj.optString("start").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                            endDate = obj.optString("endDate").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            end = obj.optString("end").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                            completed = obj.optBoolean("completed", false),
                            originalDate = originalDate,
                            isRecurring = obj.optBoolean("isRecurring", false),
                            editable = obj.optBoolean("editable", participant.allows(Participant.FIRST))
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeEntries(entries: List<Entry>): String {
        val arr = JSONArray()
        for (entry in entries) {
            val d = entry.details
            val obj = JSONObject()
                .put("id", entry.id.toString())
                .put("title", d.title)
                .put("participant", d.participant.name)
                .put("creator", entry.creator.name)
                .put("completed", entry.completed)
                .put("revision", entry.revision)
                .put("updatedAt", entry.updatedAt.toEpochMilli())
            entry.deletedAt?.let { obj.put("deletedAt", it.toEpochMilli()) }
            d.date?.let { obj.put("date", it.toString()) }
            d.start?.let { obj.put("start", it.toString()) }
            d.endDate?.let { obj.put("endDate", it.toString()) }
            d.end?.let { obj.put("end", it.toString()) }
            d.repeat?.let { rule ->
                val rObj = JSONObject()
                    .put("frequency", rule.frequency.name)
                    .put("interval", rule.interval)
                    .put("weekdays", JSONArray(rule.weekdays.map { it.name }))
                rule.until?.let { rObj.put("until", it.toString()) }
                obj.put("repeat", rObj)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeEntries(raw: String?): List<Entry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = runCatching { UUID.fromString(obj.getString("id")) }.getOrNull() ?: continue
                    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: continue
                    val participant = runCatching { Participant.valueOf(obj.getString("participant")) }.getOrNull() ?: continue
                    val creator = runCatching { Participant.valueOf(obj.getString("creator")) }.getOrNull() ?: continue
                    val repeat = obj.optJSONObject("repeat")?.let { rObj ->
                        val freq = runCatching { RecurrenceFrequency.valueOf(rObj.getString("frequency")) }.getOrNull() ?: return@let null
                        val interval = rObj.optInt("interval", 1)
                        val wdArr = rObj.optJSONArray("weekdays")
                        val weekdays = buildSet {
                            if (wdArr != null) {
                                for (j in 0 until wdArr.length()) {
                                    runCatching { DayOfWeek.valueOf(wdArr.getString(j)) }.getOrNull()?.let(::add)
                                }
                            }
                        }
                        val until = rObj.optString("until").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        RecurrenceRule(freq, interval, weekdays, until)
                    }
                    val draft = Draft(
                        title = title,
                        participant = participant,
                        date = obj.optString("date").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                        start = obj.optString("start").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                        endDate = obj.optString("endDate").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                        end = obj.optString("end").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                        repeat = repeat
                    )
                    if (draft.issue != null) continue
                    add(
                        Entry(
                            details = draft,
                            creator = creator,
                            id = id,
                            completed = obj.optBoolean("completed", false),
                            revision = obj.optLong("revision", 1L).coerceAtLeast(1L),
                            updatedAt = Instant.ofEpochMilli(obj.optLong("updatedAt", 0L)),
                            deletedAt = if (obj.has("deletedAt")) Instant.ofEpochMilli(obj.getLong("deletedAt")) else null
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeExceptions(exceptions: List<SeriesException>): String {
        val arr = JSONArray()
        for (ex in exceptions) {
            val obj = JSONObject()
                .put("seriesId", ex.seriesId.toString())
                .put("originalDate", ex.originalDate.toString())
                .put("skipped", ex.skipped)
                .put("completed", ex.completed)
                .put("revision", ex.revision)
                .put("updatedAt", ex.updatedAt.toEpochMilli())
            ex.overrideDetails?.let { d ->
                val oObj = JSONObject()
                    .put("title", d.title)
                    .put("participant", d.participant.name)
                d.date?.let { oObj.put("date", it.toString()) }
                d.start?.let { oObj.put("start", it.toString()) }
                d.endDate?.let { oObj.put("endDate", it.toString()) }
                d.end?.let { oObj.put("end", it.toString()) }
                obj.put("override", oObj)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeExceptions(raw: String?): List<SeriesException> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val seriesId = runCatching { UUID.fromString(obj.getString("seriesId")) }.getOrNull() ?: continue
                    val origDate = runCatching { LocalDate.parse(obj.getString("originalDate")) }.getOrNull() ?: continue
                    val overrideDraft = obj.optJSONObject("override")?.let { oObj ->
                        val title = oObj.optString("title").takeIf { it.isNotBlank() } ?: return@let null
                        val p = runCatching { Participant.valueOf(oObj.getString("participant")) }.getOrNull() ?: return@let null
                        Draft(
                            title = title,
                            participant = p,
                            date = oObj.optString("date").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            start = oObj.optString("start").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                            endDate = oObj.optString("endDate").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            end = oObj.optString("end").takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                        ).takeIf { it.issue == null }
                    }
                    add(
                        SeriesException(
                            seriesId = seriesId,
                            originalDate = origDate,
                            skipped = obj.optBoolean("skipped", false),
                            completed = obj.optBoolean("completed", false),
                            overrideDetails = overrideDraft,
                            revision = obj.optLong("revision", 1L).coerceAtLeast(1L),
                            updatedAt = Instant.ofEpochMilli(obj.optLong("updatedAt", 0L))
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeReminderMeta(map: Map<String, ReminderDisplayMeta>): String {
        val obj = JSONObject()
        map.forEach { (key, meta) ->
            obj.put(
                key,
                JSONObject()
                    .put("entryId", meta.entryId)
                    .put("occurrenceDate", meta.occurrenceDate)
                    .put("title", meta.title)
                    .put("startTime", meta.startTime ?: "")
                    .put("participant", meta.participant)
            )
        }
        return obj.toString()
    }

    private fun decodeReminderMeta(raw: String?): Map<String, ReminderDisplayMeta> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val m = obj.optJSONObject(key) ?: continue
                    put(
                        key,
                        ReminderDisplayMeta(
                            entryId = m.optString("entryId"),
                            occurrenceDate = m.optString("occurrenceDate"),
                            title = m.optString("title"),
                            startTime = m.optString("startTime").takeIf { it.isNotBlank() },
                            participant = m.optString("participant")
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    internal fun encodeWrite(write: PendingWrite): JSONObject {
        val action = write.action
        val obj = JSONObject()
            .put("operationId", write.operationId)
            .put("base", encodeEntries(listOf(action.base)))
            .put("expected", encodeEntries(listOf(write.expected)))
        action.target?.let { obj.put("scope", it.scope.name).put("originalDate", it.date.toString()) }
        write.exception?.let { obj.put("exception", encodeExceptions(listOf(it))) }
        return when (action) {
            is ConflictAction.SaveDraft -> obj.put("kind", "SAVE")
                .put("draft", encodeEntries(listOf(action.base.copy(details = action.draft))))
            is ConflictAction.SetCompleted -> obj.put("kind", "COMPLETE").put("done", action.done)
            is ConflictAction.DeleteEntry -> obj.put("kind", "DELETE")
        }
    }

    internal fun decodeWrite(obj: JSONObject): PendingWrite {
        if (!obj.has("base")) return decodeLegacyWrite(obj)
        val base = decodeEntries(obj.getString("base")).single()
        val target = if (obj.has("scope") || obj.has("originalDate")) {
            OccurrenceTarget(LocalDate.parse(obj.getString("originalDate")), EditScope.valueOf(obj.getString("scope")))
        } else null
        val action = when (obj.getString("kind")) {
            "SAVE" -> ConflictAction.SaveDraft(base, decodeEntries(obj.getString("draft")).single().details, target)
            "COMPLETE" -> ConflictAction.SetCompleted(base, obj.getBoolean("done"), target)
            "DELETE" -> ConflictAction.DeleteEntry(base, target)
            else -> error("Unknown pending operation")
        }
        return PendingWrite(
            obj.getString("operationId"), action, decodeEntries(obj.getString("expected")).single(),
            if (obj.has("exception")) decodeExceptions(obj.getString("exception")).single() else null
        )
    }

    // Pre-release records lacked scope and the expected server payload. Never infer a series target.
    private fun decodeLegacyWrite(obj: JSONObject): PendingWrite {
        val id = UUID.fromString(obj.getString("entryId"))
        val draft = Draft(
            title = obj.optString("title", "Activity"),
            participant = Participant.valueOf(obj.optString("participant", Participant.FIRST.name)),
            date = obj.optString("date").takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) },
            start = obj.optString("start").takeIf { it.isNotBlank() }?.let { LocalTime.parse(it) },
            end = obj.optString("end").takeIf { it.isNotBlank() }?.let { LocalTime.parse(it) },
            endDate = obj.optString("endDate").takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) }
        )
        val base = Entry(draft, Participant.FIRST, id, revision = obj.getLong("baseRevision"))
        val action = when (obj.getString("kind")) {
            "SAVE" -> ConflictAction.SaveDraft(base, draft)
            "COMPLETE" -> ConflictAction.SetCompleted(base, obj.getBoolean("done"))
            "DELETE" -> ConflictAction.DeleteEntry(base)
            else -> error("Unknown pending operation")
        }
        return PendingWrite(id.toString(), action, base)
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

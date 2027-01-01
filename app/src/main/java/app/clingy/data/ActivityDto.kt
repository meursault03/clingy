package app.clingy.data

import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.notifications.NotificationPreferences
import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.Participant
import app.clingy.schedule.RecurrenceFrequency
import app.clingy.schedule.RecurrenceRule
import app.clingy.schedule.SeriesException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

data class MemberDirectory(
    val selfUid: String,
    val partnerUid: String
) {
    init {
        require(selfUid.isNotBlank() && partnerUid.isNotBlank() && selfUid != partnerUid)
    }

    fun uidsFor(participant: Participant): List<String> = when (participant) {
        Participant.FIRST -> listOf(selfUid)
        Participant.SECOND -> listOf(partnerUid)
        Participant.TOGETHER -> listOf(selfUid, partnerUid).sorted()
    }

    fun uidForCreator(creator: Participant): String = when (creator) {
        Participant.FIRST -> selfUid
        Participant.SECOND -> partnerUid
        Participant.TOGETHER -> error("Creator cannot be TOGETHER")
    }

    fun participantFor(uids: List<String>): Participant? {
        if (uids.isEmpty() || uids.size > 2) return null
        val unique = uids.toSet()
        if (unique.size != uids.size) return null
        return when (unique) {
            setOf(selfUid) -> Participant.FIRST
            setOf(partnerUid) -> Participant.SECOND
            setOf(selfUid, partnerUid) -> Participant.TOGETHER
            else -> null
        }
    }

    fun creatorFor(uid: String): Participant? = when (uid) {
        selfUid -> Participant.FIRST
        partnerUid -> Participant.SECOND
        else -> null
    }
}

object ActivityMapper {
    fun toDocument(
        entry: Entry,
        directory: MemberDirectory,
        zoneId: ZoneId
    ): Map<String, Any?> {
        val base = mutableMapOf<String, Any?>(
            "title" to entry.details.title.trim(),
            "createdBy" to directory.uidForCreator(entry.creator),
            "participants" to directory.uidsFor(entry.details.participant),
            "date" to entry.details.date?.toString(),
            "start" to entry.details.start?.toString(),
            "endDate" to entry.details.endDate?.toString(),
            "end" to entry.details.end?.toString(),
            "zoneId" to zoneId.id,
            "completed" to entry.completed,
            "revision" to entry.revision,
            "updatedAt" to entry.updatedAt.toEpochMilli(),
            "deletedAt" to entry.deletedAt?.toEpochMilli()
        )
        base["repeat"] = entry.details.repeat?.normalized()?.let { rule ->
            mapOf(
                "frequency" to rule.frequency.name,
                "interval" to rule.interval,
                "weekdays" to rule.weekdays.sorted().map { it.name },
                "until" to rule.until?.toString()
            )
        }
        return base
    }

    fun toDomain(
        id: String,
        data: Map<String, Any?>,
        directory: MemberDirectory,
        pending: Boolean = false
    ): Entry? {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
        val title = data["title"] as? String ?: return null
        val createdByUid = data["createdBy"] as? String ?: return null
        val creator = directory.creatorFor(createdByUid) ?: return null
        val rawParticipants = (data["participants"] as? List<*>)?.mapNotNull { it as? String } ?: return null
        val participant = directory.participantFor(rawParticipants) ?: return null
        val date = (data["date"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
        val start = (data["start"] as? String)?.let { runCatching { LocalTime.parse(it) }.getOrNull() ?: return null }
        val endDate = (data["endDate"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
        val end = (data["end"] as? String)?.let { runCatching { LocalTime.parse(it) }.getOrNull() ?: return null }
        val completed = data["completed"] as? Boolean ?: return null
        val revision = (data["revision"] as? Number)?.toLong() ?: return null
        val updatedAtMillis = (data["updatedAt"] as? Number)?.toLong() ?: 0L
        val deletedAtMillis = (data["deletedAt"] as? Number)?.toLong()
        val repeat = parseRepeat(data["repeat"])
        if (data["repeat"] != null && repeat == null) return null

        val draft = Draft(
            title = title,
            participant = participant,
            date = date,
            start = start,
            end = end,
            endDate = endDate,
            repeat = repeat
        )
        if (draft.issue != null || revision < 1L) return null
        return Entry(
            details = draft,
            creator = creator,
            id = uuid,
            completed = completed,
            revision = revision,
            updatedAt = Instant.ofEpochMilli(updatedAtMillis),
            deletedAt = deletedAtMillis?.let(Instant::ofEpochMilli),
            pending = pending
        )
    }

    private fun parseRepeat(raw: Any?): RecurrenceRule? {
        val map = raw as? Map<*, *> ?: return null
        val freqName = map["frequency"] as? String ?: return null
        val freq = runCatching { RecurrenceFrequency.valueOf(freqName) }.getOrNull() ?: return null
        val interval = (map["interval"] as? Number)?.toInt() ?: return null
        if (interval < 1) return null
        val weekdays = (map["weekdays"] as? List<*>)
            ?.mapNotNull { (it as? String)?.let { name -> runCatching { DayOfWeek.valueOf(name) }.getOrNull() } }
            ?.toSet()
            ?: emptySet()
        val until = (map["until"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
        return RecurrenceRule(freq, interval, weekdays, until).normalized()
    }
}

object ExceptionMapper {
    fun toDocument(
        exception: SeriesException,
        directory: MemberDirectory
    ): Map<String, Any?> {
        val overrideMap = exception.overrideDetails?.let { draft ->
            mapOf(
                "title" to draft.title.trim(),
                "participants" to directory.uidsFor(draft.participant),
                "date" to draft.date?.toString(),
                "start" to draft.start?.toString(),
                "endDate" to draft.endDate?.toString(),
                "end" to draft.end?.toString()
            )
        }
        return mapOf(
            "activityId" to exception.seriesId.toString(),
            "originalDate" to exception.originalDate.toString(),
            "skipped" to exception.skipped,
            "completed" to exception.completed,
            "override" to overrideMap,
            "revision" to exception.revision,
            "updatedAt" to exception.updatedAt.toEpochMilli()
        )
    }

    fun toDomain(
        data: Map<String, Any?>,
        directory: MemberDirectory,
        pending: Boolean = false
    ): SeriesException? {
        val activityId = (data["activityId"] as? String)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return null
        val originalDate = (data["originalDate"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return null
        val skipped = data["skipped"] as? Boolean ?: return null
        val completed = data["completed"] as? Boolean ?: return null
        val revision = (data["revision"] as? Number)?.toLong() ?: return null
        if (revision < 1L) return null
        val updatedAtMillis = (data["updatedAt"] as? Number)?.toLong() ?: 0L
        val rawOverride = data["override"]
        val overrideDraft = if (rawOverride == null) {
            null
        } else {
            val map = rawOverride as? Map<*, *> ?: return null
            val title = map["title"] as? String ?: return null
            val rawParticipants = (map["participants"] as? List<*>)?.mapNotNull { it as? String } ?: return null
            val participant = directory.participantFor(rawParticipants) ?: return null
            val date = (map["date"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
            val start = (map["start"] as? String)?.let { runCatching { LocalTime.parse(it) }.getOrNull() ?: return null }
            val endDate = (map["endDate"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: return null }
            val end = (map["end"] as? String)?.let { runCatching { LocalTime.parse(it) }.getOrNull() ?: return null }
            Draft(title = title, participant = participant, date = date, start = start, end = end, endDate = endDate)
                .takeIf { it.issue == null } ?: return null
        }
        return SeriesException(
            seriesId = activityId,
            originalDate = originalDate,
            skipped = skipped,
            completed = completed,
            overrideDetails = overrideDraft,
            revision = revision,
            updatedAt = Instant.ofEpochMilli(updatedAtMillis),
            pending = pending
        )
    }
}

object NotificationPreferencesMapper {
    fun toDocument(
        prefs: NotificationPreferences,
        activityReminders: Map<UUID, Int>,
        updatedAtMs: Long
    ): Map<String, Any?> = mapOf(
        "notifyCreate" to prefs.notifyCreate,
        "notifyComplete" to prefs.notifyComplete,
        "notifyTogetherEdit" to prefs.notifyTogetherEdit,
        "remindersEnabled" to prefs.remindersEnabled,
        "dailySummaryEnabled" to prefs.dailySummaryEnabled,
        "dailySummaryTime" to String.format(java.util.Locale.ROOT, "%02d:%02d", prefs.dailySummaryTime.hour, prefs.dailySummaryTime.minute),
        "notifyAffection" to prefs.notifyAffection,
        "defaultReminderMinutes" to prefs.defaultReminderMinutes,
        "hideLockScreenDetails" to prefs.hideLockScreenDetails,
        "activityReminders" to activityReminders.entries.associate { it.key.toString() to it.value },
        "prefsUpdatedAt" to updatedAtMs
    )

    fun toPreferences(data: Map<String, Any?>?): NotificationPreferences {
        if (data == null) return NotificationPreferences()
        val time = (data["dailySummaryTime"] as? String)
            ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            ?: LocalTime.of(8, 0)
        val defaultMinutes = if (data.containsKey("defaultReminderMinutes")) {
            (data["defaultReminderMinutes"] as? Number)?.toInt()
        } else {
            30
        }
        return NotificationPreferences(
            notifyCreate = data["notifyCreate"] as? Boolean ?: false,
            notifyComplete = data["notifyComplete"] as? Boolean ?: false,
            notifyTogetherEdit = data["notifyTogetherEdit"] as? Boolean ?: true,
            remindersEnabled = data["remindersEnabled"] as? Boolean ?: true,
            dailySummaryEnabled = data["dailySummaryEnabled"] as? Boolean ?: false,
            dailySummaryTime = time,
            notifyAffection = data["notifyAffection"] as? Boolean ?: true,
            defaultReminderMinutes = defaultMinutes,
            hideLockScreenDetails = data["hideLockScreenDetails"] as? Boolean ?: true
        )
    }

    fun toActivityReminders(data: Map<String, Any?>?): Map<UUID, Int> {
        val raw = data?.get("activityReminders") as? Map<*, *> ?: return emptyMap()
        return buildMap {
            for ((k, v) in raw) {
                val id = (k as? String)?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                val minutes = (v as? Number)?.toInt() ?: continue
                if (minutes in 0..10080) put(id, minutes)
            }
        }
    }
}

object GestureMapper {
    fun toDocument(event: GestureEvent, directory: MemberDirectory): Map<String, Any?> {
        val fromUid = if (event.from == GestureActor.SELF) directory.selfUid else directory.partnerUid
        val toUid = if (event.from == GestureActor.SELF) directory.partnerUid else directory.selfUid
        return mapOf(
            "from" to fromUid,
            "to" to toUid,
            "kind" to event.kind.name,
            "occurrenceRef" to event.occurrenceRef,
            "createdAt" to event.createdAt.toEpochMilli()
        )
    }

    fun toDomain(id: String, data: Map<String, Any?>, directory: MemberDirectory): GestureEvent? {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
        val fromUid = data["from"] as? String ?: return null
        val toUid = data["to"] as? String ?: return null
        if (fromUid == toUid) return null
        val from = when (fromUid) {
            directory.selfUid -> GestureActor.SELF
            directory.partnerUid -> GestureActor.PARTNER
            else -> return null
        }
        val expectedTo = if (from == GestureActor.SELF) directory.partnerUid else directory.selfUid
        if (toUid != expectedTo) return null
        val kind = (data["kind"] as? String)
            ?.let { runCatching { GestureKind.valueOf(it) }.getOrNull() }
            ?: return null
        val occurrenceRef = data["occurrenceRef"] as? String
        val createdAtMs = (data["createdAt"] as? Number)?.toLong() ?: return null
        if (createdAtMs < 0L) return null
        val event = GestureEvent(
            id = uuid,
            from = from,
            kind = kind,
            occurrenceRef = occurrenceRef,
            createdAt = Instant.ofEpochMilli(createdAtMs)
        )
        return event.takeIf { it.isValid() }
    }
}

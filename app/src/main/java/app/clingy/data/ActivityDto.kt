package app.clingy.data

import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.Participant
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
    ): Map<String, Any?> = mapOf(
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
        val draft = Draft(
            title = title,
            participant = participant,
            date = date,
            start = start,
            end = end,
            endDate = endDate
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
}

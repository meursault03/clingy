package app.clingy.notifications

import app.clingy.schedule.Agenda
import app.clingy.schedule.Entry
import app.clingy.schedule.Participant
import app.clingy.schedule.SeriesException
import java.util.UUID

enum class AgendaNotice { CREATED, COMPLETED, SHARED_EDIT }

data class AgendaNoticeDetail(val notice: AgendaNotice, val title: String?)

// Both devices can identify a confirmed revision without sending document fields through FCM.
fun AgendaNotice.eventId(entry: Entry?, exception: SeriesException? = null): String {
    val key = if (exception != null) {
        "${exception.seriesId}/${exception.originalDate}/${exception.revision}/${exception.updatedAt.toEpochMilli()}"
    } else {
        requireNotNull(entry)
        "${entry.id}/${entry.revision}/${entry.updatedAt.toEpochMilli()}"
    }
    return UUID.nameUUIDFromBytes("$name/$key".toByteArray()).toString()
}

fun Agenda.noticeDetailFor(eventId: String, prefs: NotificationPreferences): AgendaNoticeDetail? {
    for (entry in entries) {
        if (entry.pending) continue
        if (prefs.notifyCreate && entry.revision == 1L && !entry.isDeleted &&
            AgendaNotice.CREATED.eventId(entry) == eventId) {
            return AgendaNoticeDetail(AgendaNotice.CREATED, entry.details.title)
        }
        if (prefs.notifyComplete && entry.completed && !entry.isDeleted &&
            AgendaNotice.COMPLETED.eventId(entry) == eventId) {
            return AgendaNoticeDetail(AgendaNotice.COMPLETED, entry.details.title)
        }
        if (prefs.notifyTogetherEdit && entry.details.participant == Participant.TOGETHER &&
            AgendaNotice.SHARED_EDIT.eventId(entry) == eventId) {
            return AgendaNoticeDetail(AgendaNotice.SHARED_EDIT, entry.details.title)
        }
    }
    for (ex in exceptions) {
        if (ex.pending) continue
        val series = find(ex.seriesId) ?: continue
        if (series.isDeleted || series.pending) continue
        val effective = ex.overrideDetails ?: series.details
        if (prefs.notifyComplete && ex.completed && !ex.skipped &&
            AgendaNotice.COMPLETED.eventId(series, ex) == eventId) {
            return AgendaNoticeDetail(AgendaNotice.COMPLETED, effective.title)
        }
        if (prefs.notifyTogetherEdit && effective.participant == Participant.TOGETHER &&
            AgendaNotice.SHARED_EDIT.eventId(series, ex) == eventId) {
            return AgendaNoticeDetail(AgendaNotice.SHARED_EDIT, effective.title)
        }
    }
    return null
}

fun Agenda.noticeFor(eventId: String, prefs: NotificationPreferences): AgendaNotice? =
    noticeDetailFor(eventId, prefs)?.notice

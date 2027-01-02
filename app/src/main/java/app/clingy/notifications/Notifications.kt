package app.clingy.notifications

import app.clingy.schedule.Agenda
import app.clingy.schedule.Participant
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

enum class ReminderOffset(val minutes: Int?) {
    NONE(null),
    AT_TIME(0),
    MIN_10(10),
    MIN_30(30),
    HOUR_1(60),
    DAY_1(1440);

    companion object {
        fun fromMinutes(minutes: Int?): ReminderOffset =
            entries.firstOrNull { it.minutes == minutes } ?: NONE
    }
}

data class NotificationPreferences(
    val notifyCreate: Boolean = false,
    val notifyComplete: Boolean = false,
    val notifyTogetherEdit: Boolean = true,
    val remindersEnabled: Boolean = true,
    val dailySummaryEnabled: Boolean = false,
    val dailySummaryTime: LocalTime = LocalTime.of(8, 0),
    val notifyAffection: Boolean = true,
    val defaultReminderMinutes: Int? = 30,
    val hideLockScreenDetails: Boolean = true
)

data class ScheduledReminder(
    val key: String,
    val entryId: UUID,
    val occurrenceDate: LocalDate,
    val triggerAt: Instant,
    val startTime: LocalTime?,
    val participant: Participant,
    val title: String
)

const val MAX_SCHEDULED_REMINDERS = 48
val ALL_DAY_DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(9, 0)

fun planUpcomingReminders(
    agenda: Agenda,
    zoneId: ZoneId,
    prefs: NotificationPreferences,
    activityReminders: Map<UUID, Int>,
    now: Instant,
    horizonDays: Long = 14L
): List<ScheduledReminder> {
    if (!prefs.remindersEnabled || activityReminders.isEmpty()) return emptyList()
    val today = now.atZone(zoneId).toLocalDate()
    val windowStart = today.minusDays(1)
    val windowEnd = today.plusDays(horizonDays.coerceAtLeast(1L))
    val occurrences = agenda.occurrencesIn(windowStart, windowEnd)

    val planned = mutableListOf<ScheduledReminder>()
    val seenKeys = mutableSetOf<String>()

    for (occ in occurrences) {
        if (occ.completed) continue
        val minutesBefore = activityReminders[occ.entry.id] ?: continue
        if (minutesBefore < 0) continue
        val occDate = occ.effectiveDetails.date ?: continue
        val startTime = occ.effectiveDetails.start
        val baseTime = startTime ?: ALL_DAY_DEFAULT_REMINDER_TIME
        val triggerAt = occDate.atTime(baseTime).atZone(zoneId).toInstant()
            .minusSeconds(minutesBefore.toLong() * 60L)
        if (!triggerAt.isAfter(now)) continue
        val key = "${occ.entry.id}:$occDate:${triggerAt.epochSecond}"
        if (!seenKeys.add(key)) continue
        planned += ScheduledReminder(
            key = key,
            entryId = occ.entry.id,
            occurrenceDate = occDate,
            triggerAt = triggerAt,
            startTime = startTime,
            participant = occ.effectiveDetails.participant,
            title = occ.effectiveDetails.title
        )
    }

    return planned
        .sortedWith(compareBy<ScheduledReminder>({ it.triggerAt }, { it.key }))
        .take(MAX_SCHEDULED_REMINDERS)
}

fun nextDailySummaryTrigger(
    prefs: NotificationPreferences,
    zoneId: ZoneId,
    now: Instant,
    lastFiredDate: LocalDate? = null
): Instant? {
    if (!prefs.dailySummaryEnabled) return null
    val zonedNow = now.atZone(zoneId)
    val today = zonedNow.toLocalDate()
    val todayCandidate = today.atTime(prefs.dailySummaryTime).atZone(zoneId).toInstant()
    return if (lastFiredDate != today && todayCandidate.isAfter(now)) {
        todayCandidate
    } else {
        today.plusDays(1).atTime(prefs.dailySummaryTime).atZone(zoneId).toInstant()
    }
}

fun nextMidnightRolloverTrigger(zoneId: ZoneId, now: Instant): Instant =
    now.atZone(zoneId).toLocalDate().plusDays(1).atStartOfDay(zoneId).toInstant().plusSeconds(5)

fun diffScheduledKeys(
    existingKeys: Set<String>,
    desired: List<ScheduledReminder>,
    restoreAlarms: Boolean = false
): Pair<Set<String>, List<ScheduledReminder>> {
    val desiredKeys = desired.map { it.key }.toSet()
    val toCancel = existingKeys - desiredKeys
    val toSchedule = desired.filter { restoreAlarms || it.key !in existingKeys }
    return toCancel to toSchedule
}

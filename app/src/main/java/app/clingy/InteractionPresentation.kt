package app.clingy

import android.content.Context
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.companions.InteractionDestination
import app.clingy.companions.destination
import app.clingy.notifications.AgendaNotice
import app.clingy.schedule.Agenda
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val SHORT_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

data class InteractionCopy(
    val symbol: String,
    val message: String,
    val accessibilityDescription: String,
    val destination: InteractionDestination
)

internal fun variationIndex(seed: String?, count: Int): Int {
    if (count <= 1 || seed.isNullOrEmpty()) return 0
    var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
    for (ch in seed) {
        hash = hash xor ch.code.toLong()
        hash *= 1099511628211L
    }
    val nonNegative = hash and Long.MAX_VALUE
    return (nonNegative % count.toLong()).toInt()
}

fun resolveGestureTaskTitle(agenda: Agenda, occurrenceRef: String?): String? {
    if (occurrenceRef.isNullOrBlank()) return null
    val rawId = occurrenceRef.substringBefore(':')
    val id = runCatching { UUID.fromString(rawId) }.getOrNull() ?: return null
    val entry = agenda.find(id) ?: return null
    val origDate = occurrenceRef.substringAfter(':', "").takeIf { it.isNotBlank() && it != "anytime" }
        ?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    val overrideTitle = origDate?.let { agenda.findException(id, it)?.overrideDetails?.title }
    return (overrideTitle ?: entry.details.title).takeIf { it.isNotBlank() }
}

fun gestureInteractionCopy(
    context: Context,
    kind: GestureKind?,
    from: GestureActor,
    partnerName: String?,
    taskTitle: String? = null,
    seed: String? = null
): InteractionCopy {
    val partner = partnerName?.trim()?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.second)
    val cleanTitle = taskTitle?.trim()?.takeIf { it.isNotEmpty() }
    val symbol = gestureSymbol(kind)
    val destination = kind.destination()

    val message = if (from == GestureActor.SELF) {
        when (kind) {
            GestureKind.HUG -> context.getString(R.string.interaction_sent_hug, partner)
            GestureKind.POKE -> context.getString(R.string.interaction_sent_poke, partner)
            GestureKind.SURPRISE -> context.getString(R.string.interaction_sent_surprise, partner)
            GestureKind.CHEER -> if (cleanTitle != null) {
                context.getString(R.string.interaction_sent_cheer_task, partner, cleanTitle)
            } else {
                context.getString(R.string.interaction_sent_cheer, partner)
            }
            GestureKind.GOODNIGHT -> context.getString(R.string.interaction_sent_goodnight, partner)
            null -> context.getString(R.string.interaction_sent_unknown, partner)
        }
    } else {
        val variants: List<Int> = when (kind) {
            GestureKind.HUG -> listOf(
                R.string.interaction_received_hug_1,
                R.string.interaction_received_hug_2,
                R.string.interaction_received_hug_3
            )
            GestureKind.POKE -> listOf(
                R.string.interaction_received_poke_1,
                R.string.interaction_received_poke_2,
                R.string.interaction_received_poke_3
            )
            GestureKind.SURPRISE -> listOf(
                R.string.interaction_received_surprise_1,
                R.string.interaction_received_surprise_2,
                R.string.interaction_received_surprise_3
            )
            GestureKind.CHEER -> if (cleanTitle != null) {
                listOf(
                    R.string.interaction_received_cheer_task_1,
                    R.string.interaction_received_cheer_task_2,
                    R.string.interaction_received_cheer_task_3
                )
            } else {
                listOf(
                    R.string.interaction_received_cheer_1,
                    R.string.interaction_received_cheer_2,
                    R.string.interaction_received_cheer_3
                )
            }
            GestureKind.GOODNIGHT -> listOf(
                R.string.interaction_received_goodnight_1,
                R.string.interaction_received_goodnight_2,
                R.string.interaction_received_goodnight_3
            )
            null -> listOf(R.string.interaction_received_unknown)
        }
        val resId = variants[variationIndex(seed, variants.size)]
        if (kind == GestureKind.CHEER && cleanTitle != null) {
            context.getString(resId, partner, cleanTitle)
        } else {
            context.getString(resId, partner)
        }
    }

    return InteractionCopy(
        symbol = symbol,
        message = message,
        accessibilityDescription = message,
        destination = destination
    )
}

fun gestureInteractionCopy(
    context: Context,
    event: GestureEvent,
    partnerName: String?,
    agenda: Agenda? = null
): InteractionCopy = gestureInteractionCopy(
    context = context,
    kind = event.kind,
    from = event.from,
    partnerName = partnerName,
    taskTitle = agenda?.let { resolveGestureTaskTitle(it, event.occurrenceRef) },
    seed = event.stableEventId()
)

fun gestureSymbol(kind: GestureKind?): String = when (kind) {
    GestureKind.HUG -> "\uD83E\uDEC2"
    GestureKind.POKE -> "\uD83D\uDC49"
    GestureKind.SURPRISE -> "✨"
    GestureKind.CHEER -> "\uD83D\uDCE3"
    GestureKind.GOODNIGHT -> "\uD83C\uDF19"
    null -> "\uD83D\uDC9B"
}

data class PushCopy(
    val title: String,
    val body: String
)

fun affectionPushCopy(
    context: Context,
    kind: GestureKind?,
    partnerName: String?,
    taskTitle: String? = null,
    seed: String? = null
): PushCopy {
    val copy = gestureInteractionCopy(
        context = context,
        kind = kind,
        from = GestureActor.PARTNER,
        partnerName = partnerName,
        taskTitle = taskTitle,
        seed = seed
    )
    val labelRes = when (kind) {
        GestureKind.HUG -> R.string.action_hug
        GestureKind.POKE -> R.string.action_poke
        GestureKind.SURPRISE -> R.string.action_surprise
        GestureKind.CHEER -> R.string.action_cheer
        GestureKind.GOODNIGHT -> R.string.action_goodnight
        null -> R.string.app_name
    }
    return PushCopy(
        title = "${copy.symbol} ${context.getString(labelRes)}",
        body = copy.message
    )
}

fun agendaChangePushCopy(
    context: Context,
    notice: AgendaNotice,
    partnerName: String?,
    taskTitle: String?
): PushCopy {
    val partner = partnerName?.trim()?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.second)
    val cleanTitle = taskTitle?.trim()?.takeIf { it.isNotEmpty() }
    val titleRes = when (notice) {
        AgendaNotice.CREATED -> R.string.notice_created
        AgendaNotice.COMPLETED -> R.string.notice_completed
        AgendaNotice.SHARED_EDIT -> R.string.notice_changed
    }
    val body = when (notice) {
        AgendaNotice.CREATED -> if (cleanTitle != null) {
            context.getString(R.string.notice_created_named, partner, cleanTitle)
        } else {
            context.getString(R.string.notice_created_partner, partner)
        }
        AgendaNotice.COMPLETED -> if (cleanTitle != null) {
            context.getString(R.string.notice_completed_named, partner, cleanTitle)
        } else {
            context.getString(R.string.notice_completed_partner, partner)
        }
        AgendaNotice.SHARED_EDIT -> if (cleanTitle != null) {
            context.getString(R.string.notice_changed_named, partner, cleanTitle)
        } else {
            context.getString(R.string.notice_changed_partner, partner)
        }
    }
    return PushCopy(title = context.getString(titleRes), body = body)
}

fun formatRelativeTimestamp(
    context: Context,
    createdAt: Instant,
    now: Instant,
    zoneId: ZoneId
): String {
    val diffSeconds = Duration.between(createdAt, now).seconds.coerceAtLeast(0L)
    return when {
        diffSeconds < 60L -> context.getString(R.string.time_just_now)
        diffSeconds < 3_600L -> {
            val mins = (diffSeconds / 60L).toInt().coerceAtLeast(1)
            context.resources.getQuantityString(R.plurals.time_minutes_ago, mins, mins)
        }
        diffSeconds < 86_400L -> {
            val hours = (diffSeconds / 3_600L).toInt().coerceAtLeast(1)
            context.resources.getQuantityString(R.plurals.time_hours_ago, hours, hours)
        }
        else -> {
            val eventDate = createdAt.atZone(zoneId).toLocalDate()
            val today = now.atZone(zoneId).toLocalDate()
            when {
                eventDate == today.minusDays(1) -> context.getString(R.string.yesterday)
                eventDate.year == today.year -> eventDate.format(SHORT_DATE_FORMAT)
                else -> "${eventDate.format(SHORT_DATE_FORMAT)}, ${eventDate.year}"
            }
        }
    }
}

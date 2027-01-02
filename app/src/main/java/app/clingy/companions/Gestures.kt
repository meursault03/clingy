package app.clingy.companions

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

enum class GestureKind { HUG, POKE, SURPRISE, CHEER, GOODNIGHT }

enum class GestureActor { SELF, PARTNER }

enum class InteractionDestination { US, TODAY }

fun GestureKind?.destination(): InteractionDestination = when (this) {
    GestureKind.CHEER -> InteractionDestination.TODAY
    else -> InteractionDestination.US
}

fun unreadPartnerGestureCount(events: List<GestureEvent>, seenIds: Set<UUID>): Int {
    val unread = HashSet<UUID>()
    for (event in events) {
        if (event.from == GestureActor.PARTNER && event.isValid() && event.id !in seenIds) {
            unread.add(event.id)
        }
    }
    return unread.size
}

data class GestureEvent(
    val id: UUID,
    val from: GestureActor,
    val kind: GestureKind,
    val occurrenceRef: String? = null,
    val createdAt: Instant
) {
    fun stableEventId(): String = "gesture:$id"

    fun isValid(): Boolean {
        val ref = occurrenceRef
        return if (kind == GestureKind.CHEER) {
            !ref.isNullOrBlank() && ref.length <= MAX_OCCURRENCE_REF_LENGTH
        } else {
            ref == null || (ref.isNotBlank() && ref.length <= MAX_OCCURRENCE_REF_LENGTH)
        }
    }

    companion object {
        const val MAX_OCCURRENCE_REF_LENGTH = 128
    }
}

enum class CompanionMood { IDLE, SLEEPING }

data class CompanionState(
    val mood: CompanionMood = CompanionMood.IDLE,
    val sleepingSince: Instant? = null,
    val activeReaction: GestureEvent? = null,
    val latestPartnerGesture: GestureEvent? = null
)

fun isSleepingActive(
    goodnightAt: Instant,
    now: Instant,
    zoneId: ZoneId,
    morningHour: Int = 7
): Boolean {
    if (now.isBefore(goodnightAt)) return false
    val zoned = goodnightAt.atZone(zoneId)
    val morningTime = LocalTime.of(morningHour, 0)
    val morningDate = if (zoned.toLocalTime().isBefore(morningTime)) {
        zoned.toLocalDate()
    } else {
        zoned.toLocalDate().plusDays(1)
    }
    val nextMorning = morningDate.atTime(morningTime).atZone(zoneId).toInstant()
    return now.isBefore(nextMorning)
}

fun resolveCompanionState(
    events: List<GestureEvent>,
    seenIds: Set<UUID>,
    now: Instant,
    zoneId: ZoneId,
    reactionMaxAgeSeconds: Long = 900L
): CompanionState {
    val sorted = events
        .filter { it.isValid() }
        .sortedWith(compareBy<GestureEvent>({ it.createdAt }, { it.id.toString() }))

    val latest = sorted.lastOrNull()
    val sleeping = latest != null &&
        latest.kind == GestureKind.GOODNIGHT &&
        isSleepingActive(latest.createdAt, now, zoneId)

    val latestPartner = sorted.lastOrNull { it.from == GestureActor.PARTNER }
    val cutoff = now.minusSeconds(reactionMaxAgeSeconds)
    val reaction = sorted.lastOrNull {
        it.from == GestureActor.PARTNER &&
            it.id !in seenIds &&
            !it.createdAt.isBefore(cutoff)
    }

    return CompanionState(
        mood = if (sleeping) CompanionMood.SLEEPING else CompanionMood.IDLE,
        sleepingSince = if (sleeping) latest?.createdAt else null,
        activeReaction = reaction,
        latestPartnerGesture = latestPartner
    )
}

fun cheeredOccurrenceRefs(events: List<GestureEvent>): Map<String, Set<GestureActor>> =
    buildMap<String, MutableSet<GestureActor>> {
        for (event in events) {
            if (event.kind != GestureKind.CHEER || !event.isValid()) continue
            val ref = event.occurrenceRef ?: continue
            getOrPut(ref) { mutableSetOf() }.add(event.from)
        }
    }

package app.clingy.relationship

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class DateIssue { FUTURE }
enum class NameIssue { BLANK, TOO_LONG }

const val MAX_DISPLAY_NAME_LENGTH = 40
val DEFAULT_COUPLE_ZONE: ZoneId = ZoneId.of("America/Fortaleza")

data class CoupleNames(
    val self: String? = null,
    val partner: String? = null
) {
    fun normalized(): CoupleNames = CoupleNames(
        self = self?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DISPLAY_NAME_LENGTH),
        partner = partner?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DISPLAY_NAME_LENGTH)
    )

    fun isComplete(): Boolean = !self.isNullOrBlank() && !partner.isNullOrBlank()
}

data class HomeSpace(
    val sinceDate: LocalDate? = null,
    val zoneId: ZoneId = DEFAULT_COUPLE_ZONE,
    val names: CoupleNames = CoupleNames()
)

fun HomeSpace.daysTogether(clock: Clock): Long? {
    val start = sinceDate ?: return null
    val coupleToday = clock.instant().atZone(zoneId).toLocalDate()
    if (start.isAfter(coupleToday)) return null
    return ChronoUnit.DAYS.between(start, coupleToday)
}

fun validateSinceDate(candidate: LocalDate?, clock: Clock, zoneId: ZoneId): DateIssue? {
    if (candidate == null) return null
    val coupleToday = clock.instant().atZone(zoneId).toLocalDate()
    return if (candidate.isAfter(coupleToday)) DateIssue.FUTURE else null
}

fun validateDisplayName(raw: String): NameIssue? {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> NameIssue.BLANK
        trimmed.length > MAX_DISPLAY_NAME_LENGTH -> NameIssue.TOO_LONG
        else -> null
    }
}

fun extractFirstName(displayName: String?): String? {
    val trimmed = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val firstToken = trimmed.split(Regex("\\s+")).firstOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    return firstToken.take(MAX_DISPLAY_NAME_LENGTH)
}

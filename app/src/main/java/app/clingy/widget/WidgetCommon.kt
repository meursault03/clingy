package app.clingy.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.updateAll
import androidx.glance.color.ColorProvider
import app.clingy.MainActivity
import app.clingy.R
import app.clingy.data.RemoteSyncEngine
import app.clingy.data.WidgetSnapshotStore
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.Participant
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

object WidgetColors {
    val Paper = Color(0xFFFFF4E4)
    val Navy = Color(0xFF20243D)
    val Ink = Color(0xFF211D20)
    val Honey = Color(0xFFFFE083)
    val CoralLight = Color(0xFFF35439)
    val CoralDark = Color(0xFFFF8068)
    val SecondaryLight = Color(0xFF574D49)
    val SecondaryDark = Color(0xFFDADBED)
    val DividerLight = Color(0x59756961)
    val DividerDark = Color(0x59989BB4)

    val surface = ColorProvider(day = Paper, night = Navy)
    val onSurface = ColorProvider(day = Ink, night = Paper)
    val onSurfaceSecondary = ColorProvider(day = SecondaryLight, night = SecondaryDark)
    val togetherSurface = ColorProvider(day = Honey, night = Honey)
    val onTogether = ColorProvider(day = Ink, night = Ink)
    val onTogetherSecondary = ColorProvider(day = SecondaryLight, night = SecondaryLight)
    val accent = ColorProvider(day = CoralLight, night = CoralDark)
    val divider = ColorProvider(day = DividerLight, night = DividerDark)
    val actionFill = ColorProvider(day = Color(0xFFA83221), night = Honey)
    val onAction = ColorProvider(day = Paper, night = Ink)
    val pillSurface = ColorProvider(day = Color(0x14211D20), night = Color(0x1FFFFFF4))
    val checkGlyphOnSurface = ColorProvider(day = Paper, night = Navy)
    val checkGlyphOnTogether = ColorProvider(day = Honey, night = Honey)
    val completedOnSurface = ColorProvider(day = Color(0x9E211D20), night = Color(0x9EFFF4E4))
    val completedOnTogether = ColorProvider(day = Color(0x9E211D20), night = Color(0x9E211D20))
}

const val EXTRA_OPEN_TAB = "open_tab"
const val EXTRA_OPEN_NEW_ACTIVITY = "open_new_activity"
const val TAB_TODAY = "today"
const val TAB_US = "us"

val ACTIVITY_ID_KEY = ActionParameters.Key<String>("activity_id")
val ORIGINAL_DATE_KEY = ActionParameters.Key<String>("original_date")
val IS_RECURRING_KEY = ActionParameters.Key<Boolean>("is_recurring")
val TARGET_DONE_KEY = ActionParameters.Key<Boolean>("target_done")

private const val STALE_THRESHOLD_MS = 5 * 60 * 1000L

fun openAppIntent(context: Context, tab: String): Intent =
    Intent(context, MainActivity::class.java).apply {
        action = "app.clingy.action.OPEN_$tab"
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_OPEN_TAB, tab)
    }

fun openNewActivityIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).apply {
        action = "app.clingy.action.NEW_ACTIVITY"
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_OPEN_TAB, TAB_TODAY)
        putExtra(EXTRA_OPEN_NEW_ACTIVITY, true)
    }

fun participantLabel(context: Context, participant: Participant, names: CoupleNames): String = when (participant) {
    Participant.FIRST -> names.self?.takeIf { it.isNotBlank() } ?: context.getString(R.string.first)
    Participant.SECOND -> names.partner?.takeIf { it.isNotBlank() } ?: context.getString(R.string.second)
    Participant.TOGETHER -> context.getString(R.string.together)
}

fun staleCaption(
    context: Context,
    updatedAtMs: Long,
    nowMs: Long,
    offline: Boolean,
    zoneId: ZoneId
): String? {
    if (updatedAtMs <= 0L) return null
    val isStale = offline || (nowMs - updatedAtMs) > STALE_THRESHOLD_MS
    if (!isStale) return null
    val formatted = Instant.ofEpochMilli(updatedAtMs)
        .atZone(zoneId)
        .toLocalTime()
        .format(DateTimeFormatter.ofPattern("HH:mm"))
    return if (offline) {
        context.getString(R.string.widget_offline_at, formatted)
    } else {
        context.getString(R.string.widget_updated_at, formatted)
    }
}

class RefreshWidgetsAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        RemoteSyncEngine.pullAndRefreshWidgets(context.applicationContext, preferServer = true)
    }
}

class ToggleWidgetActivityAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val rawId = parameters[ACTIVITY_ID_KEY] ?: return
        val id = runCatching { UUID.fromString(rawId) }.getOrNull() ?: return
        val originalDate = parameters[ORIGINAL_DATE_KEY]?.takeIf { it.isNotBlank() }
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val isRecurring = parameters[IS_RECURRING_KEY] ?: false
        val targetDone = parameters[TARGET_DONE_KEY] ?: return
        RemoteSyncEngine.toggleOccurrenceCompletion(
            context = context.applicationContext,
            entryId = id,
            originalDate = originalDate,
            isRecurring = isRecurring,
            targetCompleted = targetDone
        )
    }
}

object WidgetUpdater {
    suspend fun updateAll(context: Context) {
        val appContext = context.applicationContext
        runCatching { TodayWidget().updateAll(appContext) }
        runCatching { UsWidget().updateAll(appContext) }
        WidgetSnapshotStore.recordWidgetRendered(appContext, System.currentTimeMillis())
    }
}

fun formatWidgetTime(time: LocalTime?): String =
    time?.format(DateTimeFormatter.ofPattern("HH:mm")).orEmpty()

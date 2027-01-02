package app.clingy

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.clingy.companions.CompanionMood
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.companions.InteractionDestination
import app.clingy.relationship.DateIssue
import app.clingy.relationship.daysTogether
import app.clingy.relationship.validateSinceDate
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import kotlinx.coroutines.delay

private val US_SYNC_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsScreen(
    screen: Screen,
    clock: Clock,
    onUpdateSinceDate: (LocalDate?) -> Unit,
    onRefreshNow: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenNotifications: () -> Unit = onOpenSettings,
    onSendGesture: (GestureKind) -> Unit = {},
    onAcknowledgeReaction: (UUID) -> Unit = {},
    onAcknowledgeReactions: (Collection<UUID>) -> Unit = { ids -> ids.forEach(onAcknowledgeReaction) },
    onOpenToday: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val large = LocalDensity.current.fontScale > 1.3f
    val home = screen.home
    val days = remember(home, screen.today) { home.daysTogether(clock) }
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    var dateError by remember { mutableStateOf(false) }
    val activeReaction = screen.companionState.activeReaction
    // Ignore sends from before this screen opened. Partner reactions take priority.
    var playedSentId by remember { mutableStateOf(screen.lastSentGesture?.id) }
    val reaction = screen.duoReaction(playedSentId)
    val consumeReaction: (UUID) -> Unit = { id ->
        if (id == activeReaction?.id) onAcknowledgeReaction(id) else playedSentId = id
    }
    var localFeedbackKind by remember { mutableStateOf<GestureKind?>(null) }
    LaunchedEffect(reaction?.id) {
        if (reaction != null && activeReaction == null) localFeedbackKind = reaction.kind
        if (activeReaction != null) localFeedbackKind = null
        delay(2000L)
        localFeedbackKind = null
    }
    var showDatePicker by remember { mutableStateOf(false) }
    val sleeping = screen.companionState.mood == CompanionMood.SLEEPING

    val selfLabel = home.names.self ?: stringResource(R.string.first)
    val partnerLabel = home.names.partner ?: stringResource(R.string.second)
    val coupleLabel = "$selfLabel & $partnerLabel"

    val lastSyncText = screen.diagnostics.lastSyncedAt?.let { instant ->
        val time = instant.atZone(home.zoneId).toLocalTime().format(US_SYNC_TIME_FORMAT)
        stringResource(R.string.widget_updated_at, time)
    } ?: stringResource(R.string.sync_never)

    val notifSummary = if (screen.notificationPreferences.remindersEnabled) {
        stringResource(R.string.notifications_summary_on, reminderOffsetLabel(screen.notificationPreferences.defaultReminderMinutes))
    } else {
        stringResource(R.string.notifications_summary_off)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.us),
                modifier = Modifier.weight(1f).semantics { heading() },
                fontFamily = DisplayFont,
                fontSize = if (large) 28.sp else 36.sp,
                lineHeight = if (large) 32.sp else 40.sp,
                letterSpacing = (-0.02).em,
                fontWeight = FontWeight.ExtraBold
            )
            val settingsDesc = stringResource(R.string.settings)
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(48.dp).semantics { contentDescription = settingsDesc }
            ) {
                Text("⚙", fontSize = 22.sp)
            }
        }

        // Option A hero: counter + names + DuoScene carry primary visual weight.
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Honey)
                .padding(horizontal = 20.dp, vertical = 22.dp)
        ) {
            val stacked = maxWidth < 310.dp || large
            val counterBlock: @Composable (Modifier) -> Unit = { m ->
                Column(
                    modifier = m.clickable { showDatePicker = true }.heightIn(min = 48.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    if (days == null) {
                        Text(
                            text = stringResource(R.string.set_our_date),
                            color = Ink,
                            fontFamily = DisplayFont,
                            fontSize = 24.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.set_our_date_hint),
                            color = Ink.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        AnimatedContent(
                            targetState = days,
                            transitionSpec = {
                                if (reducedMotion) {
                                    fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                                } else {
                                    (slideInVertically(tween(220)) { it / 3 } + fadeIn(tween(180))) togetherWith
                                        (slideOutVertically(tween(180)) { -it / 3 } + fadeOut(tween(140)))
                                }
                            },
                            label = "daysTogetherCount"
                        ) { value ->
                            Text(
                                text = value.toString(),
                                color = Ink,
                                fontFamily = DisplayFont,
                                fontSize = if (large) 44.sp else 58.sp,
                                lineHeight = if (large) 46.sp else 60.sp,
                                letterSpacing = (-0.03).em,
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum")
                            )
                        }
                        Text(
                            text = stringResource(R.string.days_together),
                            color = Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        home.sinceDate?.let { start ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.since_date_label, start.format(dateFormat)),
                                color = Ink.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = coupleLabel,
                        color = Ink.copy(alpha = 0.88f),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            if (stacked) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    counterBlock(Modifier.fillMaxWidth())
                    DuoScene(
                        modifier = Modifier.width(172.dp),
                        onHug = {
                            onSendGesture(GestureKind.HUG)
                        },
                        sleeping = sleeping,
                        reaction = reaction,
                        onReactionConsumed = consumeReaction
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    counterBlock(Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    DuoScene(
                        modifier = Modifier.width(164.dp),
                        onHug = {
                            onSendGesture(GestureKind.HUG)
                        },
                        sleeping = sleeping,
                        reaction = reaction,
                        onReactionConsumed = consumeReaction
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // RF09 explicit duo interactions (Hug, Poke, Surprise, Goodnight).
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val actions = listOf(
                GestureKind.HUG to R.string.action_hug,
                GestureKind.POKE to R.string.action_poke,
                GestureKind.SURPRISE to R.string.action_surprise,
                GestureKind.GOODNIGHT to R.string.action_goodnight
            )
            actions.forEach { (kind, labelRes) ->
                val isSleepingActive = kind == GestureKind.GOODNIGHT && sleeping
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (isSleepingActive) Honey else colors.outline.copy(alpha = 0.14f))
                        .clickable {
                            onSendGesture(kind)
                        }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(labelRes),
                        color = if (isSleepingActive) Ink else colors.onSurface,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        val statusMessage = when {
            activeReaction != null -> {
                val copy = gestureInteractionCopy(
                    context = context,
                    event = activeReaction,
                    partnerName = partnerLabel,
                    agenda = screen.agenda
                )
                "${copy.symbol} ${copy.message}"
            }
            localFeedbackKind != null -> {
                val res = when (val kind = localFeedbackKind!!) {
                    GestureKind.HUG -> R.string.gesture_sent_hug
                    GestureKind.POKE -> R.string.gesture_sent_poke
                    GestureKind.SURPRISE -> R.string.gesture_sent_surprise
                    GestureKind.GOODNIGHT -> R.string.gesture_sent_goodnight
                    GestureKind.CHEER -> R.string.gesture_sent_cheer
                }
                stringResource(res)
            }
            sleeping -> stringResource(R.string.duo_sleeping_status)
            else -> null
        }

        if (statusMessage != null) {
            Text(
                text = statusMessage,
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (dateError) {
            Text(
                text = stringResource(R.string.since_date_future_error),
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (screen.homeSaveError) {
            Text(
                text = stringResource(R.string.save_failed),
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(Modifier.height(20.dp))

        // Option A: two focused rows; full editing remains inside counter tap & top-right Settings gear.
        UsRow(
            title = stringResource(R.string.notifications_section),
            subtitle = notifSummary,
            actionLabel = "›",
            onClick = onOpenNotifications
        )
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))

        UsRow(
            title = stringResource(R.string.sync_status_title),
            subtitle = if (screen.offline) stringResource(R.string.diag_offline) else lastSyncText,
            actionLabel = stringResource(R.string.refresh),
            onClick = onRefreshNow
        )
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))

        val recentMoments = remember(screen.gestures) {
            screen.gestures
                .filter { it.isValid() }
                .distinctBy { it.id }
                .sortedWith(compareByDescending<GestureEvent> { it.createdAt }.thenByDescending { it.id.toString() })
                .take(8)
        }
        if (recentMoments.isNotEmpty()) {
            val unreadIds = remember(screen.gestures, screen.seenGestureIds) {
                screen.gestures
                    .filter { it.from == GestureActor.PARTNER && it.isValid() && it.id !in screen.seenGestureIds }
                    .map { it.id }
                    .distinct()
            }
            val nowInstant = clock.instant()
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.recent_moments_title),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                if (unreadIds.isNotEmpty()) {
                    TextButton(
                        onClick = { onAcknowledgeReactions(unreadIds) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(stringResource(R.string.mark_all_read), fontWeight = FontWeight.Bold)
                    }
                }
            }
            recentMoments.forEach { event ->
                val isUnread = event.from == GestureActor.PARTNER && event.id !in screen.seenGestureIds
                val copy = gestureInteractionCopy(
                    context = context,
                    event = event,
                    partnerName = partnerLabel,
                    agenda = screen.agenda
                )
                val timeLabel = formatRelativeTimestamp(context, event.createdAt, nowInstant, home.zoneId)
                val unreadLabel = if (isUnread) ", ${stringResource(R.string.unread_moment_desc)}" else ""
                val a11y = "${copy.accessibilityDescription}, $timeLabel$unreadLabel"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (isUnread) onAcknowledgeReaction(event.id)
                            if (copy.destination == InteractionDestination.TODAY) onOpenToday()
                        }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 4.dp, vertical = 10.dp)
                        .semantics(mergeDescendants = true) { contentDescription = a11y },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = copy.symbol,
                        fontSize = 20.sp,
                        modifier = Modifier.width(34.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = copy.message,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                    if (isUnread) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(colors.primary, CircleShape)
                        )
                    }
                }
                HorizontalDivider(color = colors.outline.copy(alpha = 0.25f))
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDatePicker) {
        ClingyDatePickerDialog(
            initialDate = home.sinceDate ?: screen.today,
            maxDate = screen.today,
            onDismiss = { showDatePicker = false },
            onClear = if (home.sinceDate != null) {
                {
                    showDatePicker = false
                    dateError = false
                    onUpdateSinceDate(null)
                }
            } else null,
            onSelect = { picked ->
                showDatePicker = false
                if (validateSinceDate(picked, clock, home.zoneId) == DateIssue.FUTURE) {
                    dateError = true
                } else {
                    dateError = false
                    onUpdateSinceDate(picked)
                }
            }
        )
    }
}

@Composable
private fun UsRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 68.dp)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = actionLabel,
            color = colors.primary,
            fontWeight = FontWeight.Bold,
            fontSize = if (actionLabel == "›") 24.sp else 15.sp
        )
    }
}

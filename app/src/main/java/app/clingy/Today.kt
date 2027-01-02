package app.clingy

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.app.Activity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureKind
import app.clingy.companions.unreadPartnerGestureCount
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.*
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.launch

val Honey = Color(0xffffe083)
val Ink = Color(0xff211d20)
private val Paper = Color(0xfffff4e4)
private val Navy = Color(0xff20243d)

val DisplayFont = FontFamily(
    Font(R.font.bricolage_grotesque_bold, FontWeight.Bold),
    Font(R.font.bricolage_grotesque_extrabold, FontWeight.ExtraBold),
    Font(R.font.bricolage_grotesque_extrabold, FontWeight.Black)
)

val BodyFont = FontFamily(
    Font(R.font.dm_sans_regular, FontWeight.Normal),
    Font(R.font.dm_sans_medium, FontWeight.Medium),
    Font(R.font.dm_sans_semibold, FontWeight.SemiBold),
    Font(R.font.dm_sans_bold, FontWeight.Bold)
)

@Composable
fun ClingyTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    val colors = if (darkTheme) darkColorScheme(
        surface = Navy, onSurface = Paper, primary = Honey, onPrimary = Ink,
        onSurfaceVariant = Color(0xffdadbed), outline = Color(0xff989bb4), error = Color(0xffffa695)
    ) else lightColorScheme(
        surface = Paper, onSurface = Ink, primary = Color(0xffa83221), onPrimary = Paper,
        onSurfaceVariant = Color(0xff574d49), outline = Color(0xff756961)
    )
    val base = MaterialTheme.typography
    val typography = base.copy(
        displayLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp, lineHeight = 40.sp, letterSpacing = (-0.025).em),
        displayMedium = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.02).em),
        headlineLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.02).em),
        headlineMedium = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.02).em),
        headlineSmall = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.015).em),
        titleLarge = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
        titleMedium = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        bodyLarge = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp),
        labelSmall = TextStyle(fontFamily = BodyFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
    )
    MaterialTheme(colorScheme = colors, typography = typography) {
        Surface(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
fun Participant.label(names: CoupleNames = CoupleNames()) = when (this) {
    Participant.FIRST -> names.self?.takeIf { it.isNotBlank() } ?: stringResource(R.string.first)
    Participant.SECOND -> names.partner?.takeIf { it.isNotBlank() } ?: stringResource(R.string.second)
    Participant.TOGETHER -> stringResource(R.string.together)
}

private val DAY_LABEL_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d")
private val WEEKDAY_SHORT_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE")

fun LocalDate.label(): String = format(DAY_LABEL_FORMAT)

@Composable
fun Today(
    screen: Screen,
    show: (LocalDate?) -> Unit,
    edit: (Editor) -> Unit,
    complete: (Entry, Boolean) -> Unit,
    completeOccurrence: (Occurrence, Boolean) -> Unit = { occ, done -> complete(occ.entry, done) },
    clock: Clock = Clock.systemDefaultZone(),
    onOpenTab: (AppTab) -> Unit = { if (it == AppTab.TODAY) show(screen.today) },
    onChangeMonth: (YearMonth) -> Unit = {},
    onChangeFilter: (AgendaFilter) -> Unit = {},
    onUpdateSinceDate: (LocalDate?) -> Unit = {},
    onRefreshNow: () -> Unit = {},
    onOpenSettings: (Boolean) -> Unit = {},
    onUndoDelete: () -> Unit = {},
    onSendGesture: (GestureKind, String?) -> Unit = { _, _ -> },
    onAcknowledgeReaction: (UUID) -> Unit = {},
    onAcknowledgeReactions: (Collection<UUID>) -> Unit = { ids -> ids.forEach(onAcknowledgeReaction) }
) {
    val completed = stringResource(R.string.completed)
    val reopened = stringResource(R.string.reopened)
    val deletedMsg = stringResource(R.string.deleted)
    val undo = stringResource(R.string.undo)
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val add = {
        val defaultDate = when (screen.tab) {
            AppTab.CALENDAR -> screen.calendarDate
            AppTab.US -> screen.today
            AppTab.TODAY -> screen.date
        }
        edit(Editor(original = null, occurrence = null, draft = Draft(date = defaultDate)))
    }
    val colors = MaterialTheme.colorScheme
    val currentAgenda by rememberUpdatedState(screen.agenda)
    val toggleWithUndo: (Occurrence, Boolean) -> Unit = { occ, done ->
        completeOccurrence(occ, done)
        snack.currentSnackbarData?.dismiss()
        scope.launch {
            val message = if (done) completed else reopened
            val result = snack.showSnackbar(message, undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) {
                currentAgenda.completedVersion(occ, done)?.let { completeOccurrence(it, !done) }
            }
        }
    }

    LaunchedEffect(screen.lastDeleted?.id) {
        if (screen.lastDeleted != null) {
            snack.currentSnackbarData?.dismiss()
            val result = snack.showSnackbar(deletedMsg, undo, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoDelete()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = screen.tab,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(140)) togetherWith fadeOut(tween(140))
                    } else {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                    }
                },
                label = "activeTab"
            ) { tab ->
                when (tab) {
                    AppTab.TODAY -> TodayListContent(
                        screen = screen,
                        show = show,
                        edit = edit,
                        add = add,
                        toggleWithUndo = toggleWithUndo,
                        onChangeFilter = onChangeFilter,
                        onRefreshNow = onRefreshNow,
                        onOpenSettings = { onOpenSettings(false) },
                        onCheerOccurrence = { occ -> onSendGesture(GestureKind.CHEER, occ.stableKey) }
                    )
                    AppTab.CALENDAR -> CalendarScreen(
                        screen = screen,
                        onSelectDate = { day -> show(day) },
                        onChangeMonth = onChangeMonth,
                        onChangeFilter = onChangeFilter,
                        onEdit = edit,
                        onCompleteWithUndo = toggleWithUndo,
                        onRefreshNow = onRefreshNow,
                        onOpenAnytime = {
                            onOpenTab(AppTab.TODAY)
                            show(null)
                        },
                        onCheerOccurrence = { occ -> onSendGesture(GestureKind.CHEER, occ.stableKey) }
                    )
                    AppTab.US -> UsScreen(
                        screen = screen,
                        clock = clock,
                        onUpdateSinceDate = onUpdateSinceDate,
                        onRefreshNow = onRefreshNow,
                        onOpenSettings = { onOpenSettings(false) },
                        onOpenNotifications = { onOpenSettings(true) },
                        onSendGesture = { kind -> onSendGesture(kind, null) },
                        onAcknowledgeReaction = onAcknowledgeReaction,
                        onAcknowledgeReactions = onAcknowledgeReactions,
                        onOpenToday = { onOpenTab(AppTab.TODAY) }
                    )
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
        }
        HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = .35f))
        Row(Modifier.fillMaxWidth().padding(8.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val hasUnreadMoments = remember(screen.gestures, screen.seenGestureIds) {
                unreadPartnerGestureCount(screen.gestures, screen.seenGestureIds) > 0
            }
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                TabLabel(R.string.today, screen.tab == AppTab.TODAY, reducedMotion) { onOpenTab(AppTab.TODAY) }
                TabLabel(R.string.calendar, screen.tab == AppTab.CALENDAR, reducedMotion) { onOpenTab(AppTab.CALENDAR) }
                TabLabel(R.string.us, screen.tab == AppTab.US, reducedMotion, hasBadge = hasUnreadMoments) { onOpenTab(AppTab.US) }
            }
            Spacer(Modifier.width(10.dp))
            val desc = stringResource(R.string.add_activity)
            val fabInteraction = remember { MutableInteractionSource() }
            FilledIconButton(
                onClick = add,
                interactionSource = fabInteraction,
                modifier = Modifier
                    .pressScale(fabInteraction, reducedMotion = reducedMotion, targetScale = 0.92f)
                    .size(54.dp)
                    .semantics { contentDescription = desc }
            ) {
                Text(stringResource(R.string.add_symbol), fontSize = 32.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DayArrow(label: Int, glyph: String, onClick: () -> Unit) {
    val description = stringResource(label)
    IconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = description }) {
        Text(glyph, fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TodayListContent(
    screen: Screen,
    show: (LocalDate?) -> Unit,
    edit: (Editor) -> Unit,
    add: () -> Unit,
    toggleWithUndo: (Occurrence, Boolean) -> Unit,
    onChangeFilter: (AgendaFilter) -> Unit,
    onRefreshNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onCheerOccurrence: (Occurrence) -> Unit = {}
) {
    val day = screen.date
    var choosingDate by remember { mutableStateOf(false) }
    if (choosingDate && day != null) {
        ClingyDatePickerDialog(day, onDismiss = { choosingDate = false }) {
            choosingDate = false
            show(it)
        }
    }
    val colors = MaterialTheme.colorScheme
    val large = LocalDensity.current.fontScale > 1.3f
    val reducedMotion = rememberReducedMotion()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val artHeight = minOf(158.dp, maxHeight * 0.21f)
        val art = maxHeight >= 540.dp && !large && day != null
        val todayState = remember(
            screen.agenda,
            screen.tab,
            screen.date,
            screen.filter,
            screen.loadError,
            screen.emptyCacheOffline,
            screen.loading
        ) { screen.todayState }
        val cheeredByOccurrence = remember(screen.gestures) { screen.cheeredOccurrences }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, top = 12.dp, bottom = 6.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val heading = when (day) {
                        null -> R.string.anytime
                        screen.today -> R.string.today
                        screen.today.minusDays(1) -> R.string.yesterday
                        screen.today.plusDays(1) -> R.string.tomorrow
                        else -> R.string.agenda_day
                    }
                    Text(
                        stringResource(heading),
                        Modifier.weight(1f).semantics { heading() },
                        fontFamily = DisplayFont,
                        fontSize = if (large) 28.sp else 36.sp,
                        lineHeight = if (large) 32.sp else 40.sp,
                        letterSpacing = (-0.025).em,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (day != null && day != screen.today && !large) {
                        TextButton(onClick = { show(screen.today) }) { Text(stringResource(R.string.today)) }
                    }
                    val settingsDesc = stringResource(R.string.settings)
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = settingsDesc }
                    ) {
                        Text("⚙", fontSize = 20.sp)
                    }
                }
                if (day != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        DayArrow(R.string.previous_day, "‹") { show(day.minusDays(1)) }
                        TextButton(modifier = Modifier.weight(1f), onClick = { choosingDate = true }) {
                            val label = if (day.year == screen.today.year) day.label() else "${day.label()}, ${day.year}"
                            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        DayArrow(R.string.next_day, "›") { show(day.plusDays(1)) }
                    }
                }
                if (art) {
                    SofaScene(Modifier.fillMaxWidth().height(artHeight).padding(horizontal = 10.dp))
                    Spacer(Modifier.height(10.dp))
                }
                FilterStrip(
                    active = screen.filter,
                    names = screen.home.names,
                    onSelect = onChangeFilter,
                    reducedMotion = reducedMotion
                )
                Spacer(Modifier.height(8.dp))
            }
            when (todayState) {
                TodayState.Loading -> item {
                    AgendaStatusBox {
                        Text(stringResource(R.string.loading), color = colors.onSurfaceVariant)
                    }
                }
                TodayState.OfflineNoCache -> item {
                    AgendaStatusBox {
                        Text(stringResource(R.string.connect_to_load), color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = onRefreshNow) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold) }
                    }
                }
                TodayState.Error -> item {
                    AgendaStatusBox {
                        Text(stringResource(R.string.load_error), color = colors.error, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = onRefreshNow) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold) }
                    }
                }
                TodayState.Empty -> item {
                    AgendaStatusBox {
                        Text(stringResource(R.string.empty), color = colors.onSurfaceVariant)
                        TextButton(onClick = add) { Text(stringResource(R.string.add_activity), fontWeight = FontWeight.Bold) }
                    }
                }
                is TodayState.Content -> items(todayState.occurrences, key = { it.stableKey }) { occ ->
                    val cheers = cheeredByOccurrence[occ.stableKey].orEmpty()
                    ActivityRow(
                        occurrence = occ,
                        displayedDay = day,
                        names = screen.home.names,
                        hasReminder = screen.activityReminders.containsKey(occ.entry.id),
                        edit = {
                            edit(
                                Editor(
                                    original = occ.entry,
                                    occurrence = occ,
                                    draft = occ.effectiveDetails.copy(repeat = occ.entry.details.repeat),
                                    reminderMinutes = screen.activityReminders[occ.entry.id]
                                )
                            )
                        },
                        toggle = { done -> toggleWithUndo(occ, done) },
                        modifier = Modifier.animateItem(),
                        cheeredBySelf = GestureActor.SELF in cheers,
                        cheeredByPartner = GestureActor.PARTNER in cheers,
                        onCheer = { onCheerOccurrence(occ) }
                    )
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    if (day != null && screen.agenda.anytimeOccurrences(screen.filter).isNotEmpty()) {
                        TextButton(onClick = { show(null) }) { Text(stringResource(R.string.anytime), fontWeight = FontWeight.Bold) }
                    } else if (day == null) {
                        TextButton(onClick = { show(screen.today) }) { Text(stringResource(R.string.today), fontWeight = FontWeight.Bold) }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
internal fun AgendaStatusBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

@Composable
internal fun FilterStrip(
    active: AgendaFilter,
    names: CoupleNames,
    onSelect: (AgendaFilter) -> Unit,
    reducedMotion: Boolean
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val options = listOf(
            AgendaFilter.ALL to stringResource(R.string.filter_all),
            AgendaFilter.FIRST to (names.self ?: stringResource(R.string.first)),
            AgendaFilter.SECOND to (names.partner ?: stringResource(R.string.second))
        )
        options.forEach { (filter, label) ->
            val isSelected = active == filter
            val bg by animateColorAsState(
                targetValue = if (isSelected) Honey else colors.outline.copy(alpha = 0.14f),
                animationSpec = if (reducedMotion) tween(0) else tween(160),
                label = "filterBg"
            )
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .pressScale(interaction, reducedMotion = reducedMotion)
                    .clip(RoundedCornerShape(24.dp))
                    .background(bg)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab
                    ) { onSelect(filter) }
                    .semantics { selected = isSelected }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = label,
                        color = if (isSelected) Ink else colors.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                    if (isSelected) {
                        Spacer(Modifier.height(2.dp))
                        Box(
                            Modifier
                                .size(18.dp, 2.5.dp)
                                .background(Ink, CircleShape)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TabLabel(
    label: Int,
    active: Boolean,
    reducedMotion: Boolean,
    hasBadge: Boolean = false,
    click: () -> Unit
) {
    val barWidth by animateDpAsState(
        targetValue = if (active) 32.dp else 0.dp,
        animationSpec = if (reducedMotion) tween(0) else tween(200),
        label = "tabUnderline"
    )
    val interaction = remember { MutableInteractionSource() }
    val badgeDesc = stringResource(R.string.unread_moments_badge)
    Column(
        Modifier
            .pressScale(interaction, reducedMotion = reducedMotion, targetScale = 0.94f)
            .semantics { selected = active }
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = click)
            .sizeIn(minHeight = 48.dp, minWidth = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                stringResource(label),
                color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold
            )
            if (hasBadge) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .semantics { contentDescription = badgeDesc }
                )
            }
        }
        Box(
            Modifier
                .padding(top = 4.dp)
                .size(barWidth, 4.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
        )
    }
}

@Composable
internal fun ActivityRow(
    occurrence: Occurrence,
    displayedDay: LocalDate?,
    names: CoupleNames,
    hasReminder: Boolean,
    edit: () -> Unit,
    toggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    cheeredBySelf: Boolean = false,
    cheeredByPartner: Boolean = false,
    onCheer: (() -> Unit)? = null
) {
    val item = occurrence.effectiveDetails
    val shared = item.participant == Participant.TOGETHER
    val colors = MaterialTheme.colorScheme
    val ink = if (shared) Ink else colors.onSurface
    val subInk = if (shared) Color(0xff574d49) else colors.onSurfaceVariant
    val contentAlpha = if (occurrence.completed) 0.62f else 1f
    val large = LocalDensity.current.fontScale > 1.3f
    val reducedMotion = rememberReducedMotion()
    val haptics = LocalHapticFeedback.current

    val isContinuation = displayedDay != null && item.date != null && item.date != displayedDay
    val isOvernightStart = !isContinuation && item.end != null && item.endDate != null && item.endDate != item.date
    val startText = item.start?.toString().orEmpty()
    val endText = item.end?.let {
        if (item.endDate == null || item.endDate == item.date) it.toString()
        else if (isContinuation) it.toString()
        else "${item.endDate.label()} $it"
    }
    val interval = when {
        isContinuation && endText != null -> stringResource(R.string.until_time, endText)
        isOvernightStart -> startText
        endText != null && startText.isNotEmpty() -> stringResource(R.string.interval, startText, endText)
        else -> startText
    }
    val stacked = large || (!isOvernightStart && endText != null) || isContinuation

    val checkScale by animateFloatAsState(
        targetValue = if (occurrence.completed) 1.0f else 0.94f,
        animationSpec = if (reducedMotion) tween(0) else ClingySprings.Delight,
        label = "checkScale"
    )
    val checkFill by animateColorAsState(
        targetValue = if (occurrence.completed) ink else Color.Transparent,
        animationSpec = if (reducedMotion) tween(0) else tween(140),
        label = "checkFill"
    )
    val checkGlyphColor = if (shared) Honey else colors.surface

    Column(modifier = modifier) {
        Row(
            Modifier.fillMaxWidth()
                .padding(vertical = 2.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (shared) Honey else Color.Transparent)
                .heightIn(min = 76.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f)
                    .clickable(enabled = occurrence.allows(Participant.FIRST), onClick = edit)
                    .heightIn(min = 76.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .graphicsLayer { alpha = contentAlpha },
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!stacked) {
                    Text(
                        startText,
                        Modifier.width(72.dp),
                        color = ink,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
                    )
                }
                Column(Modifier.weight(1f)) {
                    if (stacked && interval.isNotEmpty()) {
                        Text(
                            interval,
                            color = ink,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            )
                        )
                    }
                    Text(
                        item.title,
                        color = ink,
                        fontFamily = BodyFont,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (occurrence.completed) TextDecoration.LineThrough else null
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val metaParts = buildList {
                            add(item.participant.label(names))
                            if (isOvernightStart) {
                                add(
                                    stringResource(
                                        R.string.ends_on_time,
                                        item.endDate.format(WEEKDAY_SHORT_FORMAT),
                                        item.end.toString()
                                    )
                                )
                            }
                            if (occurrence.isRecurring) {
                                val freqRes = when (occurrence.entry.details.repeat?.frequency) {
                                    RecurrenceFrequency.DAILY -> R.string.repeat_daily
                                    RecurrenceFrequency.WEEKLY -> R.string.repeat_weekly
                                    RecurrenceFrequency.MONTHLY -> R.string.repeat_monthly
                                    RecurrenceFrequency.YEARLY -> R.string.repeat_yearly
                                    null -> R.string.repeat_symbol
                                }
                                add(stringResource(freqRes))
                            }
                            if (hasReminder) add(stringResource(R.string.reminder_set_badge))
                            if (occurrence.completed && cheeredByPartner) {
                                add(
                                    stringResource(
                                        R.string.partner_cheered_badge,
                                        names.partner ?: stringResource(R.string.second)
                                    )
                                )
                            }
                        }
                        Text(
                            metaParts.joinToString(" · "),
                            color = subInk,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (shared) FontWeight.SemiBold else FontWeight.Normal
                            )
                        )
                    }
                }
            }
            val action = stringResource(if (occurrence.completed) R.string.reopen else R.string.complete, item.title)
            Box(
                Modifier.padding(end = 6.dp).size(48.dp)
                    .toggleable(occurrence.completed, enabled = occurrence.allows(Participant.FIRST), role = Role.Checkbox) { done ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        toggle(done)
                    }
                    .semantics { if (occurrence.allows(Participant.FIRST)) contentDescription = action },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .graphicsLayer { scaleX = checkScale; scaleY = checkScale }
                        .size(23.dp)
                        .background(checkFill, CircleShape)
                        .border(2.dp, if (occurrence.allows(Participant.FIRST)) ink else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (occurrence.completed) {
                        // Vector checkmark scales cleanly at all font scales (including 200%) without clipping.
                        Canvas(Modifier.size(13.dp)) {
                            val path = Path().apply {
                                moveTo(size.width * 0.14f, size.height * 0.52f)
                                lineTo(size.width * 0.40f, size.height * 0.78f)
                                lineTo(size.width * 0.88f, size.height * 0.24f)
                            }
                            drawPath(
                                path = path,
                                color = checkGlyphColor,
                                style = Stroke(
                                    width = 2.6.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                    }
                }
            }
        }
        if (occurrence.completed && onCheer != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.Start
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (cheeredBySelf) Honey else colors.outline.copy(alpha = 0.14f))
                        .clickable(enabled = !cheeredBySelf, onClick = onCheer)
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(if (cheeredBySelf) R.string.action_cheered else R.string.action_cheer),
                        color = if (cheeredBySelf) Ink else colors.onSurface,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
        if (!shared) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = .35f))
    }
}

@Composable
private fun SofaScene(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxHeight().aspectRatio(1920f / 819f)) {
            if (MaterialTheme.colorScheme.surface == Navy) {
                Image(
                    painter = painterResource(R.drawable.sofa_ear_outline),
                    contentDescription = null,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Fit
                )
            }
            Image(
                painter = painterResource(R.drawable.sofa),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Fit
            )
            Image(
                painter = painterResource(R.drawable.sofa_whiskers),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Fit
            )
        }
    }
}

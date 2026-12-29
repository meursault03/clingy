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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.*
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

val Honey = Color(0xffffe083)
val Ink = Color(0xff211d20)
private val Paper = Color(0xfffff4e4)
private val Navy = Color(0xff20243d)

@Composable
fun ClingyTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        surface = Navy, onSurface = Paper, primary = Honey, onPrimary = Ink,
        onSurfaceVariant = Color(0xffdadbed), outline = Color(0xff989bb4), error = Color(0xffffa695)
    ) else lightColorScheme(
        surface = Paper, onSurface = Ink, primary = Color(0xffa83221), onPrimary = Paper,
        onSurfaceVariant = Color(0xff574d49), outline = Color(0xff756961)
    )
    val base = MaterialTheme.typography
    val typography = base.copy(
        displayLarge = base.displayLarge.copy(letterSpacing = (-0.025).em, lineHeight = 40.sp),
        headlineMedium = base.headlineMedium.copy(letterSpacing = (-0.02).em, lineHeight = 30.sp),
        bodyLarge = base.bodyLarge.copy(letterSpacing = 0.em),
        bodyMedium = base.bodyMedium.copy(letterSpacing = 0.01.em)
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

fun LocalDate.label(): String = format(DateTimeFormatter.ofPattern("EEE, MMM d"))

@Composable
fun Today(
    screen: Screen,
    show: (LocalDate?) -> Unit,
    edit: (Editor) -> Unit,
    complete: (Entry, Boolean) -> Unit,
    clock: Clock = Clock.systemDefaultZone(),
    onOpenTab: (AppTab) -> Unit = { if (it == AppTab.TODAY) show(screen.today) },
    onChangeMonth: (YearMonth) -> Unit = {},
    onChangeFilter: (AgendaFilter) -> Unit = {},
    onUpdateSinceDate: (LocalDate?) -> Unit = {},
    onRefreshNow: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val completed = stringResource(R.string.completed)
    val reopened = stringResource(R.string.reopened)
    val undo = stringResource(R.string.undo)
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val add = {
        val defaultDate = if (screen.tab == AppTab.US) screen.today else screen.date
        edit(Editor(null, Draft(date = defaultDate)))
    }
    val colors = MaterialTheme.colorScheme
    val toggleWithUndo: (Entry, Boolean) -> Unit = { entry, done ->
        complete(entry, done)
        snack.currentSnackbarData?.dismiss()
        scope.launch {
            val message = if (done) completed else reopened
            val result = snack.showSnackbar(message, undo, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) complete(entry.copy(completed = done), !done)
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
                        onOpenSettings = onOpenSettings
                    )
                    AppTab.CALENDAR -> CalendarScreen(
                        screen = screen,
                        onSelectDate = { day -> show(day) },
                        onChangeMonth = onChangeMonth,
                        onChangeFilter = onChangeFilter,
                        onEdit = edit,
                        onCompleteWithUndo = toggleWithUndo,
                        onOpenAnytime = {
                            onOpenTab(AppTab.TODAY)
                            show(null)
                        }
                    )
                    AppTab.US -> UsScreen(
                        screen = screen,
                        clock = clock,
                        onUpdateSinceDate = onUpdateSinceDate,
                        onRefreshNow = onRefreshNow,
                        onOpenSettings = onOpenSettings
                    )
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
        }
        HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = .35f))
        Row(Modifier.fillMaxWidth().padding(8.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                TabLabel(R.string.today, screen.tab == AppTab.TODAY, reducedMotion) { onOpenTab(AppTab.TODAY) }
                TabLabel(R.string.calendar, screen.tab == AppTab.CALENDAR, reducedMotion) { onOpenTab(AppTab.CALENDAR) }
                TabLabel(R.string.us, screen.tab == AppTab.US, reducedMotion) { onOpenTab(AppTab.US) }
            }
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
private fun TodayListContent(
    screen: Screen,
    show: (LocalDate?) -> Unit,
    edit: (Editor) -> Unit,
    add: () -> Unit,
    toggleWithUndo: (Entry, Boolean) -> Unit,
    onOpenSettings: () -> Unit
) {
    val day = screen.date
    val colors = MaterialTheme.colorScheme
    val large = LocalDensity.current.fontScale > 1.3f

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val artHeight = minOf(164.dp, maxHeight * 0.22f)
        val art = maxHeight >= 540.dp && !large
        val entries = screen.visible
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 10.dp, top = 16.dp, bottom = 10.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val heading = when (day) {
                        null -> R.string.anytime
                        screen.today -> R.string.today
                        else -> R.string.calendar
                    }
                    Text(
                        stringResource(heading),
                        Modifier.weight(1f).semantics { heading() },
                        fontSize = if (large) 30.sp else 42.sp,
                        lineHeight = if (large) 34.sp else 48.sp,
                        letterSpacing = (-0.025).em,
                        fontWeight = FontWeight.Black
                    )
                    if (day != null && !large) {
                        Text(day.label(), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    val settingsDesc = stringResource(R.string.settings)
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = settingsDesc }
                    ) {
                        Text("⚙", fontSize = 20.sp)
                    }
                }
                if (large && day != null) Text(day.label(), Modifier.padding(start = 10.dp))
                if (screen.pendingSync) {
                    Text(
                        stringResource(R.string.waiting_to_sync),
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (screen.saveError) {
                    Text(
                        stringResource(R.string.save_failed),
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (art) {
                    SofaScene(Modifier.fillMaxWidth().height(artHeight).padding(horizontal = 10.dp))
                    Spacer(Modifier.height(22.dp))
                }
            }
            if (entries.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val emptyText = when {
                        screen.loading && screen.offline -> R.string.connect_to_load
                        screen.loading -> R.string.loading
                        else -> R.string.empty
                    }
                    Text(stringResource(emptyText))
                    if (!screen.loading) {
                        TextButton(onClick = add) { Text(stringResource(R.string.add_activity)) }
                    }
                }
            }
            items(entries, key = { it.id }) { entry ->
                ActivityRow(
                    entry = entry,
                    names = screen.home.names,
                    edit = { edit(Editor(entry, entry.details)) },
                    toggle = { done -> toggleWithUndo(entry, done) },
                    modifier = Modifier.animateItem()
                )
            }
            item {
                if (day != null && screen.agenda.anytime.isNotEmpty()) {
                    TextButton(onClick = { show(null) }) { Text(stringResource(R.string.anytime)) }
                } else if (day == null) {
                    TextButton(onClick = { show(screen.today) }) { Text(stringResource(R.string.today)) }
                }
            }
        }
    }
}

@Composable
private fun TabLabel(label: Int, active: Boolean, reducedMotion: Boolean, click: () -> Unit) {
    val barWidth by animateDpAsState(
        targetValue = if (active) 32.dp else 0.dp,
        animationSpec = if (reducedMotion) tween(0) else tween(200),
        label = "tabUnderline"
    )
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .pressScale(interaction, reducedMotion = reducedMotion, targetScale = 0.94f)
            .semantics { selected = active }
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = click)
            .sizeIn(minHeight = 48.dp, minWidth = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            stringResource(label),
            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold
        )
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
    entry: Entry,
    names: CoupleNames,
    edit: () -> Unit,
    toggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val item = entry.details
    val shared = item.participant == Participant.TOGETHER
    val colors = MaterialTheme.colorScheme
    val ink = if (shared) Ink else colors.onSurface
    val large = LocalDensity.current.fontScale > 1.3f
    val reducedMotion = rememberReducedMotion()
    val haptics = LocalHapticFeedback.current
    val time = item.start?.toString().orEmpty()
    val end = item.end?.let { if (item.endDate == null || item.endDate == item.date) it.toString() else "${item.endDate.label()} $it" }
    val interval = if (end == null) time else stringResource(R.string.interval, time, end)
    val stacked = large || end != null

    val checkScale by animateFloatAsState(
        targetValue = if (entry.completed) 1.0f else 0.94f,
        animationSpec = if (reducedMotion) tween(0) else ClingySprings.Delight,
        label = "checkScale"
    )
    val checkFill by animateColorAsState(
        targetValue = if (entry.completed) ink else Color.Transparent,
        animationSpec = if (reducedMotion) tween(0) else tween(140),
        label = "checkFill"
    )
    val checkGlyphColor = if (shared) Honey else colors.surface

    Column(modifier = modifier) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(18.dp))
                .background(if (shared) Honey else Color.Transparent).heightIn(min = 82.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).clickable(onClick = edit).heightIn(min = 82.dp).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!stacked) Text(
                    time, Modifier.width(78.dp), color = ink, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
                )
                Column {
                    if (stacked && interval.isNotEmpty()) {
                        Text(
                            interval, color = ink,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    Text(
                        item.title, color = ink, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold,
                        textDecoration = if (entry.completed) TextDecoration.LineThrough else null
                    )
                    Text(
                        item.participant.label(names),
                        color = if (shared) Color(0xff574d49) else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            val action = stringResource(if (entry.completed) R.string.reopen else R.string.complete, item.title)
            Box(
                Modifier.padding(end = 8.dp).size(48.dp)
                    .toggleable(entry.completed, role = Role.Checkbox) { done ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        toggle(done)
                    }
                    .semantics { contentDescription = action },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .graphicsLayer { scaleX = checkScale; scaleY = checkScale }
                        .size(23.dp)
                        .background(checkFill, CircleShape)
                        .border(2.dp, ink, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (entry.completed) {
                        Text(
                            stringResource(R.string.check_symbol),
                            color = checkGlyphColor,
                            fontSize = 14.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }
        }
        if (!shared) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = .35f))
    }
}

@Composable
private fun SofaScene(modifier: Modifier) {
    Box(modifier) {
        if (isSystemInDarkTheme()) {
            Image(painterResource(R.drawable.sofa_ear_outline), null, Modifier.matchParentSize())
        }
        Image(painterResource(R.drawable.sofa), null, Modifier.matchParentSize())
        Image(painterResource(R.drawable.sofa_whiskers), null, Modifier.matchParentSize())
    }
}

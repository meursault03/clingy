package app.clingy

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.clingy.companions.GestureActor
import app.clingy.schedule.AgendaFilter
import app.clingy.schedule.CalendarDayCell
import app.clingy.schedule.Draft
import app.clingy.schedule.Occurrence
import app.clingy.schedule.anytimeOccurrences
import app.clingy.schedule.buildMonthGrid
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

@Composable
fun CalendarScreen(
    screen: Screen,
    onSelectDate: (LocalDate) -> Unit,
    onChangeMonth: (YearMonth) -> Unit,
    onChangeFilter: (AgendaFilter) -> Unit,
    onEdit: (Editor) -> Unit,
    onCompleteWithUndo: (Occurrence, Boolean) -> Unit,
    onRefreshNow: () -> Unit,
    onOpenAnytime: () -> Unit,
    modifier: Modifier = Modifier,
    onCheerOccurrence: (Occurrence) -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val large = LocalDensity.current.fontScale > 1.3f
    val locale = remember { Locale.getDefault() }
    val firstDayOfWeek: DayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val selectedDate = screen.calendarDate
    val month = screen.calendarMonth
    val grid = remember(month, screen.agenda, screen.filter, firstDayOfWeek) {
        buildMonthGrid(month, screen.agenda, screen.filter, firstDayOfWeek)
    }
    val calendarState = remember(
        screen.agenda,
        screen.calendarDate,
        screen.filter,
        screen.loadError,
        screen.emptyCacheOffline,
        screen.loading
    ) { screen.calendarState }
    val cheeredByOccurrence = remember(screen.gestures) { screen.cheeredOccurrences }
    val monthTitle = remember(month, locale) {
        month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
    val fullDayTitle = remember(selectedDate, locale) {
        selectedDate.format(DateTimeFormatter.ofPattern("EEEE, MMM d", locale))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
    val showReturnToday = month != YearMonth.from(screen.today) || selectedDate != screen.today

    LazyColumn(modifier = modifier.fillMaxSize()) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.calendar),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    fontFamily = DisplayFont,
                    fontSize = if (large) 28.sp else 36.sp,
                    lineHeight = if (large) 32.sp else 40.sp,
                    letterSpacing = (-0.02).em,
                    fontWeight = FontWeight.ExtraBold
                )
                if (showReturnToday) {
                    TextButton(onClick = {
                        onChangeMonth(YearMonth.from(screen.today))
                        onSelectDate(screen.today)
                    }) {
                        Text(stringResource(R.string.today), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            FilterStrip(
                active = screen.filter,
                names = screen.home.names,
                onSelect = onChangeFilter,
                reducedMotion = reducedMotion
            )
            Spacer(Modifier.height(10.dp))
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = monthTitle,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    fontFamily = DisplayFont,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.01).em
                )
                val prevDesc = stringResource(R.string.previous_month)
                val nextDesc = stringResource(R.string.next_month)
                IconButton(
                    onClick = { onChangeMonth(month.minusMonths(1)) },
                    modifier = Modifier.size(48.dp).semantics { contentDescription = prevDesc }
                ) {
                    Text("‹", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(
                    onClick = { onChangeMonth(month.plusMonths(1)) },
                    modifier = Modifier.size(48.dp).semantics { contentDescription = nextDesc }
                ) {
                    Text("›", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                grid.weekdayHeaders.forEach { dayOfWeek ->
                    Text(
                        text = dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }

        item {
            AnimatedContent(
                targetState = grid,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                    } else {
                        val forward = targetState.month >= initialState.month
                        val dir = if (forward) 1 else -1
                        (slideInHorizontally(tween(220)) { it / 6 * dir } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(180)) { -it / 6 * dir } + fadeOut(tween(140)))
                    }
                },
                label = "calendarMonthGrid"
            ) { animatedGrid ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    animatedGrid.weeks.forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            week.forEach { cell ->
                                DayCell(
                                    cell = cell,
                                    isSelected = cell.date == selectedDate,
                                    isToday = cell.date == screen.today,
                                    locale = locale,
                                    onClick = {
                                        if (!cell.inMonth) {
                                            onChangeMonth(YearMonth.from(cell.date))
                                        }
                                        onSelectDate(cell.date)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = 0.25f))
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = fullDayTitle,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    fontFamily = DisplayFont,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                if (screen.agenda.anytimeOccurrences(screen.filter).isNotEmpty()) {
                    TextButton(onClick = onOpenAnytime) {
                        Text(stringResource(R.string.anytime), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        when (calendarState) {
            CalendarState.Loading -> item {
                AgendaStatusBox {
                    Text(stringResource(R.string.loading), color = colors.onSurfaceVariant)
                }
            }
            CalendarState.OfflineNoCache -> item {
                AgendaStatusBox {
                    Text(stringResource(R.string.connect_to_load), color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = onRefreshNow) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold) }
                }
            }
            CalendarState.Error -> item {
                AgendaStatusBox {
                    Text(stringResource(R.string.load_error), color = colors.error, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = onRefreshNow) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold) }
                }
            }
            CalendarState.Empty -> item {
                AgendaStatusBox {
                    Text(stringResource(R.string.empty), color = colors.onSurfaceVariant)
                    TextButton(onClick = { onEdit(Editor(null, null, Draft(date = selectedDate))) }) {
                        Text(stringResource(R.string.add_activity), fontWeight = FontWeight.Bold)
                    }
                }
            }
            is CalendarState.Content -> items(calendarState.occurrences, key = { it.stableKey }) { occ ->
                val cheers = cheeredByOccurrence[occ.stableKey].orEmpty()
                ActivityRow(
                    occurrence = occ,
                    displayedDay = selectedDate,
                    names = screen.home.names,
                    hasReminder = screen.activityReminders.containsKey(occ.entry.id),
                    edit = {
                        onEdit(
                            Editor(
                                original = occ.entry,
                                occurrence = occ,
                                draft = occ.effectiveDetails.copy(repeat = occ.entry.details.repeat),
                                reminderMinutes = screen.activityReminders[occ.entry.id]
                            )
                        )
                    },
                    toggle = { done -> onCompleteWithUndo(occ, done) },
                    modifier = Modifier.animateItem(),
                    cheeredBySelf = GestureActor.SELF in cheers,
                    cheeredByPartner = GestureActor.PARTNER in cheers,
                    onCheer = { onCheerOccurrence(occ) }
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun DayCell(
    cell: CalendarDayCell,
    isSelected: Boolean,
    isToday: Boolean,
    locale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val bg = if (isSelected) Honey else Color.Transparent
    val fg = when {
        isSelected -> Ink
        !cell.inMonth -> colors.onSurfaceVariant.copy(alpha = 0.4f)
        else -> colors.onSurface
    }
    val spokenDate = remember(cell.date, locale) {
        cell.date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale))
    }
    val a11yText = if (cell.activityCount > 0) {
        pluralStringResource(R.plurals.calendar_day_count, cell.activityCount, spokenDate, cell.activityCount)
    } else {
        spokenDate
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .padding(2.dp)
            .clip(CircleShape)
            .background(bg)
            .then(
                if (isToday && !isSelected) Modifier.border(1.5.dp, colors.primary, CircleShape)
                else Modifier
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                selected = isSelected
                contentDescription = a11yText
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = cell.date.dayOfMonth.toString(),
                color = fg,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isSelected || isToday) FontWeight.Black else FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                )
            )
            Spacer(Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.height(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (cell.activityCount > 0) {
                    val dotColor = when {
                        isSelected -> Ink
                        cell.hasTogether -> colors.primary
                        cell.hasOpen -> colors.onSurfaceVariant
                        else -> colors.outline.copy(alpha = 0.6f)
                    }
                    Box(Modifier.size(5.dp).background(dotColor, CircleShape))
                    if (cell.activityCount > 1) {
                        Box(Modifier.size(4.dp).background(dotColor.copy(alpha = 0.65f), CircleShape))
                    }
                }
            }
        }
    }
}

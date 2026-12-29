package app.clingy

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.AgendaFilter
import app.clingy.schedule.CalendarDayCell
import app.clingy.schedule.Draft
import app.clingy.schedule.Entry
import app.clingy.schedule.buildMonthGrid
import app.clingy.schedule.filtered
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
    onCompleteWithUndo: (Entry, Boolean) -> Unit,
    onOpenAnytime: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val large = LocalDensity.current.fontScale > 1.3f
    val locale = remember { Locale.getDefault() }
    val firstDayOfWeek: DayOfWeek = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val selectedDate = screen.date ?: screen.today
    val month = screen.calendarMonth
    val grid = remember(month, screen.agenda, screen.filter, firstDayOfWeek) {
        buildMonthGrid(month, screen.agenda, screen.filter, firstDayOfWeek)
    }
    val dayEntries = remember(selectedDate, screen.agenda, screen.filter) {
        screen.agenda.filtered(screen.filter).on(selectedDate)
    }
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
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.calendar),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    fontSize = if (large) 30.sp else 38.sp,
                    lineHeight = if (large) 34.sp else 42.sp,
                    letterSpacing = (-0.02).em,
                    fontWeight = FontWeight.Black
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
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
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
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = 0.25f))
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = fullDayTitle,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (screen.agenda.anytime.isNotEmpty()) {
                    TextButton(onClick = onOpenAnytime) {
                        Text(stringResource(R.string.anytime))
                    }
                }
            }
        }

        if (dayEntries.isEmpty()) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(stringResource(R.string.empty), color = colors.onSurfaceVariant)
                    TextButton(onClick = { onEdit(Editor(null, Draft(date = selectedDate))) }) {
                        Text(stringResource(R.string.add_activity))
                    }
                }
            }
        }

        items(dayEntries, key = { it.id }) { entry ->
            ActivityRow(
                entry = entry,
                names = screen.home.names,
                edit = { onEdit(Editor(entry, entry.details)) },
                toggle = { done -> onCompleteWithUndo(entry, done) },
                modifier = Modifier.animateItem()
            )
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun FilterStrip(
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
                Text(
                    text = label,
                    color = if (isSelected) Ink else colors.onSurface,
                    fontWeight = FontWeight.Bold,
                    textDecoration = if (isSelected) TextDecoration.Underline else null
                )
            }
        }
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
    val bg = when {
        isSelected -> Honey
        else -> Color.Transparent
    }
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

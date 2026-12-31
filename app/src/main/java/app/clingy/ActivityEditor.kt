package app.clingy

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import app.clingy.notifications.ReminderOffset
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

private enum class ActiveEditorPicker { DATE, START_TIME, END_TIME, END_DATE, REPEAT_UNTIL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityEditor(
    editor: Editor,
    today: LocalDate,
    names: CoupleNames = CoupleNames(),
    update: (Editor?) -> Unit,
    save: (EditScope) -> Unit,
    requestSave: () -> Unit,
    requestDelete: () -> Unit,
    delete: (EditScope) -> Unit,
    saveError: Boolean = false,
    saving: Boolean = false
) {
    val draft = editor.draft
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val locale = remember { Locale.getDefault() }
    var activePicker by remember { mutableStateOf<ActiveEditorPicker?>(null) }
    var repeatExpanded by remember { mutableStateOf(draft.repeat != null) }
    var reminderExpanded by remember { mutableStateOf(editor.reminderMinutes != null) }

    fun change(value: Draft) = update(editor.copy(draft = value))

    BackHandler { update(null) }
    LaunchedEffect(Unit) { if (editor.original == null) requester.requestFocus() }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (editor.original == null) R.string.new_activity else R.string.edit_activity),
                    Modifier.weight(1f).semantics { heading() },
                    fontFamily = DisplayFont,
                    fontSize = 32.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                val close = stringResource(R.string.close)
                IconButton(onClick = { update(null) }, modifier = Modifier.size(48.dp).semantics { contentDescription = close }) {
                    Text(stringResource(R.string.close_symbol), fontSize = 26.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            TextField(
                value = draft.title,
                onValueChange = { change(draft.copy(title = it)) },
                modifier = Modifier.fillMaxWidth().focusRequester(requester),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.title)) },
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontFamily = BodyFont, fontWeight = FontWeight.Bold),
                isError = draft.issue == Issue.TITLE && draft.title.isNotEmpty(),
                colors = TextFieldDefaults.colors(focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface)
            )
            if (draft.issue == Issue.TITLE && draft.title.isNotEmpty()) ErrorLabel(R.string.title_error)

            Text(stringResource(R.string.with_label), Modifier.padding(top = 20.dp, bottom = 8.dp), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            val shape = RoundedCornerShape(28.dp)
            Row(
                Modifier.fillMaxWidth()
                    .background(colors.outline.copy(alpha = .14f), shape)
                    .padding(3.dp)
                    .selectableGroup()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Participant.entries.forEach { person ->
                    val active = person == draft.participant
                    val style = if (active) Modifier.background(Honey, shape) else Modifier
                    Box(
                        style.selectable(active, role = Role.RadioButton) {
                            focus.clearFocus()
                            change(draft.copy(participant = person))
                        }.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            person.label(names),
                            color = if (active) Ink else colors.onSurface,
                            fontWeight = FontWeight.Bold,
                            textDecoration = if (active) TextDecoration.Underline else null
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Field(
                label = R.string.date,
                value = draft.date?.format(dateFormat),
                fallback = R.string.anytime,
                clear = { change(draft.copy(date = null, endDate = null, repeat = null)); repeatExpanded = false },
                choose = { focus.clearFocus(); activePicker = ActiveEditorPicker.DATE }
            )

            // Progressive disclosure for Time, End, and overnight End Date.
            Field(
                label = R.string.time,
                value = draft.start?.toString(),
                fallback = R.string.add_time,
                clear = { change(draft.copy(start = null, end = null, endDate = null)) },
                choose = { focus.clearFocus(); activePicker = ActiveEditorPicker.START_TIME }
            )
            if (draft.issue == Issue.START_REQUIRED) ErrorLabel(R.string.start_error)

            AnimatedVisibility(visible = draft.start != null || draft.end != null) {
                Column {
                    Field(
                        label = R.string.end,
                        value = draft.end?.toString(),
                        fallback = R.string.add_end,
                        clear = { change(draft.copy(end = null, endDate = null)) },
                        choose = { focus.clearFocus(); activePicker = ActiveEditorPicker.END_TIME }
                    )
                    if (draft.end != null && draft.date != null) {
                        val overnightSuggested = draft.start != null && draft.end <= draft.start && draft.endDate == null
                        Field(
                            label = R.string.end_date,
                            value = draft.endDate?.format(dateFormat),
                            fallback = R.string.same_day,
                            clear = { change(draft.copy(endDate = null)) },
                            choose = { focus.clearFocus(); activePicker = ActiveEditorPicker.END_DATE }
                        )
                        if (overnightSuggested) {
                            TextButton(onClick = { change(draft.copy(endDate = draft.date.plusDays(1))) }) {
                                Text(stringResource(R.string.next_day), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            when (draft.issue) {
                Issue.END_ORDER -> ErrorLabel(R.string.order_error)
                Issue.END_REQUIRED -> ErrorLabel(R.string.end_error)
                Issue.DATE_REQUIRED -> ErrorLabel(R.string.date_error)
                else -> Unit
            }

            if (editor.original == null && (draft.repeat == null || draft.repeat == RecurrenceRule(RecurrenceFrequency.DAILY))) {
                androidx.compose.material3.FilterChip(
                    selected = draft.repeat != null,
                    onClick = {
                        focus.clearFocus()
                        repeatExpanded = false
                        val next = if (draft.repeat == null) RecurrenceRule(RecurrenceFrequency.DAILY) else null
                        change(draft.copy(date = draft.date ?: today, repeat = next))
                    },
                    label = { Text(stringResource(R.string.daily_routine)) }
                )
            }
            // Progressive disclosure for Recurrence.
            val repeatSummary = formatRepeatSummary(draft.repeat, locale)
            Field(
                label = R.string.repeat_label,
                value = if (draft.repeat != null) repeatSummary else null,
                fallback = R.string.repeat_never,
                clear = {
                    change(draft.copy(repeat = null))
                    repeatExpanded = false
                },
                choose = {
                    focus.clearFocus()
                    repeatExpanded = !repeatExpanded
                    if (repeatExpanded && draft.repeat == null) {
                        val startDate = draft.date ?: today
                        change(
                            draft.copy(
                                date = startDate,
                                repeat = RecurrenceRule(
                                    frequency = RecurrenceFrequency.WEEKLY,
                                    interval = 1,
                                    weekdays = setOf(startDate.dayOfWeek)
                                )
                            )
                        )
                    }
                }
            )
            AnimatedVisibility(visible = repeatExpanded && draft.repeat != null) {
                draft.repeat?.let { rule ->
                    RecurrenceControls(
                        rule = rule,
                        startDate = draft.date,
                        locale = locale,
                        dateFormat = dateFormat,
                        onUpdate = { next -> change(draft.copy(repeat = next)) },
                        onPickUntil = { activePicker = ActiveEditorPicker.REPEAT_UNTIL }
                    )
                }
            }
            when (draft.issue) {
                Issue.REPEAT_DATE_REQUIRED -> ErrorLabel(R.string.repeat_date_error)
                Issue.REPEAT_INTERVAL -> ErrorLabel(R.string.repeat_interval_error)
                Issue.REPEAT_WEEKDAYS -> ErrorLabel(R.string.repeat_weekdays_error)
                Issue.REPEAT_UNTIL_ORDER -> ErrorLabel(R.string.repeat_until_error)
                else -> Unit
            }

            // Progressive disclosure for personal Reminder.
            val reminderValue = editor.reminderMinutes?.let { reminderOffsetLabel(it) }
            Field(
                label = R.string.reminder_label,
                value = reminderValue,
                fallback = R.string.reminder_none,
                clear = {
                    update(editor.copy(reminderMinutes = null))
                    reminderExpanded = false
                },
                choose = {
                    focus.clearFocus()
                    reminderExpanded = !reminderExpanded
                }
            )
            AnimatedVisibility(visible = reminderExpanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReminderOffset.entries.forEach { offset ->
                        val active = editor.reminderMinutes == offset.minutes
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(if (active) Honey else colors.outline.copy(alpha = 0.14f))
                                .clickable { update(editor.copy(reminderMinutes = offset.minutes)) }
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = reminderOffsetLabel(offset.minutes),
                                color = if (active) Ink else colors.onSurface,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            if (editor.original != null) {
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = requestDelete,
                    enabled = !saving,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.delete), color = colors.error, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (saveError) ErrorLabel(R.string.save_failed)
        Button(
            onClick = requestSave,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            enabled = draft.issue == null && !saving
        ) {
            Text(
                stringResource(if (saving) R.string.saving else R.string.save),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        }
    }

    when (activePicker) {
        ActiveEditorPicker.DATE -> ClingyDatePickerDialog(
            initialDate = draft.date ?: today,
            onDismiss = { activePicker = null },
            onClear = if (draft.date != null) {
                {
                    change(draft.copy(date = null, endDate = null, repeat = null))
                    repeatExpanded = false
                    activePicker = null
                }
            } else null,
            onSelect = { date ->
                val shifted = draft.endDate?.let { date.plusDays(it.toEpochDay() - (draft.date ?: date).toEpochDay()) }
                val updatedRepeat = draft.repeat?.let { rule ->
                    if (rule.until != null && rule.until < date) rule.copy(until = date) else rule
                }
                change(draft.copy(date = date, endDate = shifted, repeat = updatedRepeat))
                activePicker = null
            }
        )
        ActiveEditorPicker.START_TIME -> ClingyTimePickerDialog(
            initialTime = draft.start ?: LocalTime.of(19, 30),
            onDismiss = { activePicker = null },
            onSelect = { time ->
                change(draft.copy(start = time))
                activePicker = null
            }
        )
        ActiveEditorPicker.END_TIME -> ClingyTimePickerDialog(
            initialTime = draft.end ?: draft.start?.plusHours(1) ?: LocalTime.of(20, 30),
            onDismiss = { activePicker = null },
            onSelect = { time ->
                change(draft.copy(end = time))
                activePicker = null
            }
        )
        ActiveEditorPicker.END_DATE -> ClingyDatePickerDialog(
            initialDate = draft.endDate ?: draft.date?.plusDays(1) ?: today,
            minDate = draft.date,
            onDismiss = { activePicker = null },
            onClear = if (draft.endDate != null) {
                {
                    change(draft.copy(endDate = null))
                    activePicker = null
                }
            } else null,
            onSelect = { date ->
                change(draft.copy(endDate = date))
                activePicker = null
            }
        )
        ActiveEditorPicker.REPEAT_UNTIL -> ClingyDatePickerDialog(
            initialDate = draft.repeat?.until ?: draft.date?.plusMonths(1) ?: today,
            minDate = draft.date,
            onDismiss = { activePicker = null },
            onClear = if (draft.repeat?.until != null) {
                {
                    change(draft.copy(repeat = draft.repeat.copy(until = null)))
                    activePicker = null
                }
            } else null,
            onSelect = { date ->
                draft.repeat?.let { change(draft.copy(repeat = it.copy(until = date))) }
                activePicker = null
            }
        )
        null -> Unit
    }

    editor.pendingScopeAction?.let { action ->
        val dismissScope = { update(editor.copy(pendingScopeAction = null)) }
        val titleRes = if (action == PendingScopeAction.SAVE) R.string.repeat_scope_save_title else R.string.repeat_scope_delete_title
        ModalBottomSheet(
            onDismissRequest = dismissScope,
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(titleRes),
                    modifier = Modifier.padding(bottom = 12.dp).semantics { heading() },
                    fontFamily = DisplayFont,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                ScopeOptionRow(R.string.scope_this_only) {
                    if (action == PendingScopeAction.SAVE) save(EditScope.THIS_ONLY) else delete(EditScope.THIS_ONLY)
                }
                HorizontalDivider(color = colors.outline.copy(alpha = 0.25f))
                ScopeOptionRow(R.string.scope_this_and_following) {
                    if (action == PendingScopeAction.SAVE) save(EditScope.THIS_AND_FOLLOWING) else delete(EditScope.THIS_AND_FOLLOWING)
                }
                HorizontalDivider(color = colors.outline.copy(alpha = 0.25f))
                ScopeOptionRow(R.string.scope_entire_series) {
                    if (action == PendingScopeAction.SAVE) save(EditScope.ENTIRE_SERIES) else delete(EditScope.ENTIRE_SERIES)
                }
                Spacer(Modifier.height(10.dp))
                TextButton(
                    onClick = dismissScope,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.cancel), color = colors.error, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ScopeOptionRow(labelRes: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(labelRes), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun RecurrenceControls(
    rule: RecurrenceRule,
    startDate: LocalDate?,
    locale: Locale,
    dateFormat: DateTimeFormatter,
    onUpdate: (RecurrenceRule) -> Unit,
    onPickUntil: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                RecurrenceFrequency.DAILY to R.string.repeat_daily,
                RecurrenceFrequency.WEEKLY to R.string.repeat_weekly,
                RecurrenceFrequency.MONTHLY to R.string.repeat_monthly,
                RecurrenceFrequency.YEARLY to R.string.repeat_yearly
            ).forEach { (freq, labelRes) ->
                val active = rule.frequency == freq
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (active) Honey else colors.outline.copy(alpha = 0.14f))
                        .clickable {
                            val nextDays = if (freq == RecurrenceFrequency.WEEKLY && rule.weekdays.isEmpty()) {
                                setOf(startDate?.dayOfWeek ?: DayOfWeek.MONDAY)
                            } else rule.weekdays
                            onUpdate(rule.copy(frequency = freq, weekdays = nextDays))
                        }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(labelRes),
                        color = if (active) Ink else colors.onSurface,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.repeat_every), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            val decDesc = stringResource(R.string.repeat_decrease)
            val incDesc = stringResource(R.string.repeat_increase)
            FilledTonalIconButton(
                onClick = { if (rule.interval > 1) onUpdate(rule.copy(interval = rule.interval - 1)) },
                enabled = rule.interval > 1,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = colors.outline.copy(alpha = 0.14f),
                    contentColor = colors.onSurface
                ),
                modifier = Modifier.size(48.dp).semantics { contentDescription = decDesc }
            ) { Text("−", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
            Text(
                rule.interval.toString(),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
            )
            FilledTonalIconButton(
                onClick = { onUpdate(rule.copy(interval = (rule.interval + 1).coerceAtMost(366))) },
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = colors.outline.copy(alpha = 0.14f),
                    contentColor = colors.onSurface
                ),
                modifier = Modifier.size(48.dp).semantics { contentDescription = incDesc }
            ) { Text("+", fontWeight = FontWeight.Bold, fontSize = 18.sp) }
            val unitPluralsRes = when (rule.frequency) {
                RecurrenceFrequency.DAILY -> R.plurals.repeat_unit_days
                RecurrenceFrequency.WEEKLY -> R.plurals.repeat_unit_weeks
                RecurrenceFrequency.MONTHLY -> R.plurals.repeat_unit_months
                RecurrenceFrequency.YEARLY -> R.plurals.repeat_unit_years
            }
            Text(
                pluralStringResource(unitPluralsRes, rule.interval),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }

        if (rule.frequency == RecurrenceFrequency.WEEKLY) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DayOfWeek.entries.forEach { dow ->
                    val selected = dow in rule.weekdays
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(if (selected) Honey else colors.outline.copy(alpha = 0.14f))
                            .clickable {
                                val next = if (selected) rule.weekdays - dow else rule.weekdays + dow
                                onUpdate(rule.copy(weekdays = next))
                            }
                            .semantics {
                                contentDescription = dow.getDisplayName(TextStyle.FULL, locale)
                                this.selected = selected
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dow.getDisplayName(TextStyle.NARROW, locale),
                            color = if (selected) Ink else colors.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Field(
            label = R.string.repeat_until,
            value = rule.until?.format(dateFormat),
            fallback = R.string.repeat_no_end,
            clear = { onUpdate(rule.copy(until = null)) },
            choose = onPickUntil
        )
    }
}

@Composable
private fun formatRepeatSummary(rule: RecurrenceRule?, locale: Locale): String {
    if (rule == null) return stringResource(R.string.repeat_never)
    val pluralRes = when (rule.frequency) {
        RecurrenceFrequency.DAILY -> R.plurals.repeat_every_day
        RecurrenceFrequency.WEEKLY -> R.plurals.repeat_every_week
        RecurrenceFrequency.MONTHLY -> R.plurals.repeat_every_month
        RecurrenceFrequency.YEARLY -> R.plurals.repeat_every_year
    }
    val base = pluralStringResource(pluralRes, rule.interval, rule.interval)
    return if (rule.frequency == RecurrenceFrequency.WEEKLY && rule.weekdays.isNotEmpty()) {
        val days = rule.weekdays.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
        "$base · $days"
    } else {
        base
    }
}

@Composable
internal fun reminderOffsetLabel(minutes: Int?): String = when (minutes) {
    null -> stringResource(R.string.reminder_none)
    0 -> stringResource(R.string.reminder_at_time)
    10 -> stringResource(R.string.reminder_10m)
    30 -> stringResource(R.string.reminder_30m)
    60 -> stringResource(R.string.reminder_1h)
    1440 -> stringResource(R.string.reminder_1d)
    else -> stringResource(R.string.reminder_30m)
}

@Composable
private fun ErrorLabel(id: Int) {
    Text(
        stringResource(id),
        Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun Field(label: Int, value: String?, fallback: Int, clear: () -> Unit, choose: () -> Unit) {
    val title = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clickable(onClick = choose).heightIn(min = 60.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            Text(
                value ?: stringResource(fallback),
                Modifier.weight(1.6f, fill = false),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
            )
        }
        if (value != null) {
            val description = stringResource(R.string.clear_field, title)
            IconButton(clear, Modifier.size(48.dp).semantics { contentDescription = description }) {
                Text(stringResource(R.string.close_symbol))
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .35f))
}

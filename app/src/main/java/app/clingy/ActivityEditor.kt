package app.clingy

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun pickDate(context: Context, day: LocalDate, select: (LocalDate) -> Unit) {
    DatePickerDialog(context, { _, y, m, d -> select(LocalDate.of(y, m + 1, d)) },
        day.year, day.monthValue - 1, day.dayOfMonth).show()
}

private fun pickTime(context: Context, time: LocalTime?, select: (LocalTime) -> Unit) {
    val initial = time ?: LocalTime.now()
    TimePickerDialog(context, { _, h, m -> select(LocalTime.of(h, m)) },
        initial.hour, initial.minute, true).show()
}

@Composable
fun ActivityEditor(
    editor: Editor,
    today: LocalDate,
    names: CoupleNames = CoupleNames(),
    update: (Editor?) -> Unit,
    save: () -> Unit,
    delete: () -> Unit,
    saveError: Boolean = false
) {
    val draft = editor.draft
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    fun change(value: Draft) = update(editor.copy(draft = value))
    BackHandler { update(null) }
    LaunchedEffect(Unit) { if (editor.original == null) requester.requestFocus() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (editor.original == null) R.string.new_activity else R.string.edit_activity),
                    Modifier.weight(1f).semantics { heading() }, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Black)
                val close = stringResource(R.string.close)
                IconButton(onClick = { update(null) }, modifier = Modifier.semantics { contentDescription = close }) {
                    Text(stringResource(R.string.close_symbol), fontSize = 26.sp)
                }
            }
            Spacer(Modifier.height(26.dp))
            TextField(draft.title, { change(draft.copy(title = it)) },
                Modifier.fillMaxWidth().focusRequester(requester), singleLine = true,
                placeholder = { Text(stringResource(R.string.title)) },
                textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Black),
                isError = draft.issue == Issue.TITLE && draft.title.isNotEmpty(),
                colors = TextFieldDefaults.colors(focusedContainerColor = colors.surface, unfocusedContainerColor = colors.surface))
            if (draft.issue == Issue.TITLE && draft.title.isNotEmpty()) ErrorLabel(R.string.title_error)
            Text(stringResource(R.string.with_label), Modifier.padding(top = 28.dp, bottom = 12.dp), color = colors.onSurfaceVariant)
            val shape = RoundedCornerShape(28.dp)
            Row(Modifier.fillMaxWidth().background(colors.outline.copy(alpha = .14f), shape)
                .padding(3.dp).selectableGroup().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                Participant.entries.forEach { person ->
                    val active = person == draft.participant
                    val style = if (active) Modifier.background(Honey, shape) else Modifier
                    Box(style.selectable(active, role = Role.RadioButton) {
                        focus.clearFocus()
                        change(draft.copy(participant = person))
                    }.heightIn(min = 48.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(person.label(names), color = if (active) Ink else colors.onSurface,
                            fontWeight = FontWeight.Bold, textDecoration = if (active)
                                androidx.compose.ui.text.style.TextDecoration.Underline else null)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Field(R.string.date, draft.date?.format(dateFormat), R.string.anytime,
                { change(draft.copy(date = null, endDate = null)) }) {
                focus.clearFocus()
                pickDate(context, draft.date ?: today) { date ->
                    val shifted = draft.endDate?.let { date.plusDays(it.toEpochDay() - (draft.date ?: date).toEpochDay()) }
                    change(draft.copy(date = date, endDate = shifted))
                }
            }
            Field(R.string.time, draft.start?.toString(), R.string.add_time,
                { change(draft.copy(start = null)) }) {
                focus.clearFocus()
                pickTime(context, draft.start) { change(draft.copy(start = it)) }
            }
            if (draft.issue == Issue.START_REQUIRED) ErrorLabel(R.string.start_error)
            Field(R.string.end, draft.end?.toString(), R.string.add_end,
                { change(draft.copy(end = null, endDate = null)) }) {
                focus.clearFocus()
                pickTime(context, draft.end ?: draft.start) { change(draft.copy(end = it)) }
            }
            if (draft.end != null && draft.date != null) {
                Field(R.string.end_date, draft.endDate?.format(dateFormat), R.string.same_day,
                    { change(draft.copy(endDate = null)) }) {
                    pickDate(context, draft.endDate ?: draft.date) { change(draft.copy(endDate = it)) }
                }
            }
            when (draft.issue) {
                Issue.END_ORDER -> ErrorLabel(R.string.order_error)
                Issue.END_REQUIRED -> ErrorLabel(R.string.end_error)
                Issue.DATE_REQUIRED -> ErrorLabel(R.string.date_error)
                else -> Unit
            }
            if (editor.original != null) {
                TextButton(onClick = { update(editor.copy(deleting = true)) }) {
                    Text(stringResource(R.string.delete), color = colors.error)
                }
            }
        }
        if (saveError) ErrorLabel(R.string.save_failed)
        Button(save, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = draft.issue == null) {
            Text(stringResource(R.string.save), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
    if (editor.deleting) {
        val undo = { update(editor.copy(deleting = false)) }
        AlertDialog(onDismissRequest = undo, title = { Text(stringResource(R.string.confirm_delete)) },
            confirmButton = { TextButton(delete) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(undo) { Text(stringResource(R.string.undo)) } })
    }
}

@Composable
private fun ErrorLabel(id: Int) {
    Text(stringResource(id), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Field(label: Int, value: String?, fallback: Int, clear: () -> Unit, choose: () -> Unit) {
    val title = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = choose).heightIn(min = 68.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            Text(value ?: stringResource(fallback), Modifier.weight(1.6f, fill = false),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value != null) {
            val description = stringResource(R.string.clear_field, title)
            IconButton(clear, Modifier.semantics { contentDescription = description }) {
                Text(stringResource(R.string.close_symbol))
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .35f))
}

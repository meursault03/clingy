package app.clingy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * Material 3 DatePicker operates in UTC midnight millis. Always convert via ZoneOffset.UTC
 * so negative-UTC timezones (e.g. America/Fortaleza, UTC-3) never shift selected dates back 1 day.
 */
internal fun localDateToUtcMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun utcMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClingyDatePickerDialog(
    initialDate: LocalDate,
    maxDate: LocalDate? = null,
    minDate: LocalDate? = null,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)? = null,
    onSelect: (LocalDate) -> Unit
) {
    val maxMillis = maxDate?.let(::localDateToUtcMillis)
    val minMillis = minDate?.let(::localDateToUtcMillis)
    val selectable = object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean {
            if (maxMillis != null && utcTimeMillis > maxMillis) return false
            if (minMillis != null && utcTimeMillis < minMillis) return false
            return true
        }
    }
    val initialClamped = when {
        maxDate != null && initialDate.isAfter(maxDate) -> maxDate
        minDate != null && initialDate.isBefore(minDate) -> minDate
        else -> initialDate
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = localDateToUtcMillis(initialClamped),
        selectableDates = selectable
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis ?: return@TextButton
                    onSelect(utcMillisToLocalDate(millis))
                },
                enabled = state.selectedDateMillis != null
            ) {
                Text(stringResource(R.string.save), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.Start) {
                if (onClear != null) {
                    TextButton(onClick = onClear) {
                        Text(stringResource(R.string.clear_date), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        }
    ) {
        DatePicker(state = state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClingyTimePickerDialog(
    initialTime: LocalTime,
    onDismiss: () -> Unit,
    onSelect: (LocalTime) -> Unit
) {
    val state = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = true
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onSelect(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.ok), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
        text = {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TimePicker(state = state)
            }
        }
    )
}

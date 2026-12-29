package app.clingy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.DateIssue
import app.clingy.relationship.NameIssue
import app.clingy.relationship.validateDisplayName
import app.clingy.relationship.validateSinceDate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun SettingsScreen(
    screen: Screen,
    clock: Clock,
    onClose: () -> Unit,
    onSaveNames: (CoupleNames) -> Unit,
    onUpdateSinceDate: (LocalDate?) -> Unit,
    onUpdateZoneId: (ZoneId) -> Unit,
    onRefreshNow: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val home = screen.home
    val diag = screen.diagnostics
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }

    var selfName by remember(home.names.self) { mutableStateOf(home.names.self.orEmpty()) }
    var partnerName by remember(home.names.partner) { mutableStateOf(home.names.partner.orEmpty()) }
    var nameFeedback by remember { mutableStateOf<String?>(null) }
    var dateError by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }

    val selfIssue = validateDisplayName(selfName)
    val partnerIssue = validateDisplayName(partnerName)
    val namesValid = selfIssue == null && partnerIssue == null

    fun formatInstant(instant: Instant?): String {
        if (instant == null) return "—"
        return instant.atZone(home.zoneId).toLocalTime()
            .format(DateTimeFormatter.ofPattern("HH:mm:ss"))
    }

    BackHandler(onBack = onClose)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings),
                modifier = Modifier.weight(1f).semantics { heading() },
                fontSize = 34.sp,
                lineHeight = 38.sp,
                letterSpacing = (-0.02).em,
                fontWeight = FontWeight.Black
            )
            val closeDesc = stringResource(R.string.close)
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(48.dp).semantics { contentDescription = closeDesc }
            ) {
                Text(stringResource(R.string.close_symbol), fontSize = 26.sp)
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionHeader(stringResource(R.string.names_section))
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = selfName,
            onValueChange = {
                selfName = it
                nameFeedback = null
            },
            label = { Text(stringResource(R.string.your_name)) },
            singleLine = true,
            isError = selfName.isNotEmpty() && selfIssue != null,
            modifier = Modifier.fillMaxWidth()
        )
        if (selfName.isNotEmpty() && selfIssue == NameIssue.TOO_LONG) {
            Text(stringResource(R.string.name_too_long), color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = partnerName,
            onValueChange = {
                partnerName = it
                nameFeedback = null
            },
            label = { Text(stringResource(R.string.partner_name)) },
            singleLine = true,
            isError = partnerName.isNotEmpty() && partnerIssue != null,
            modifier = Modifier.fillMaxWidth()
        )
        if (partnerName.isNotEmpty() && partnerIssue == NameIssue.TOO_LONG) {
            Text(stringResource(R.string.name_too_long), color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(10.dp))
        val savedLabel = stringResource(R.string.names_saved)
        Button(
            onClick = {
                onSaveNames(CoupleNames(self = selfName, partner = partnerName).normalized())
                nameFeedback = savedLabel
            },
            enabled = namesValid,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text(stringResource(R.string.save_names), fontWeight = FontWeight.Bold)
        }
        nameFeedback?.let { msg ->
            Text(
                text = msg,
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))
        Spacer(Modifier.height(16.dp))

        SectionHeader(stringResource(R.string.relationship_section))
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.our_date), fontWeight = FontWeight.SemiBold)
                Text(
                    home.sinceDate?.format(dateFormat) ?: stringResource(R.string.set_our_date),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Row {
                if (home.sinceDate != null) {
                    TextButton(onClick = {
                        dateError = false
                        onUpdateSinceDate(null)
                    }) {
                        Text(stringResource(R.string.clear_date), color = colors.error)
                    }
                }
                TextButton(onClick = {
                    pickDate(context, home.sinceDate ?: screen.today) { picked ->
                        if (validateSinceDate(picked, clock, home.zoneId) == DateIssue.FUTURE) {
                            dateError = true
                        } else {
                            dateError = false
                            onUpdateSinceDate(picked)
                        }
                    }
                }) {
                    Text(stringResource(R.string.choose_date), fontWeight = FontWeight.Bold)
                }
            }
        }
        if (dateError) {
            Text(
                stringResource(R.string.since_date_future_error),
                color = colors.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.time_zone_label), fontWeight = FontWeight.SemiBold)
                Text(
                    home.zoneId.id,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            val deviceZone = ZoneId.systemDefault()
            if (deviceZone != home.zoneId) {
                TextButton(onClick = { onUpdateZoneId(deviceZone) }) {
                    Text(stringResource(R.string.use_device_zone), fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))
        Spacer(Modifier.height(16.dp))

        SectionHeader(stringResource(R.string.widgets_and_sync))
        Spacer(Modifier.height(8.dp))
        DiagRow(
            stringResource(R.string.diag_connection),
            stringResource(if (screen.offline) R.string.diag_offline else R.string.diag_online)
        )
        DiagRow(
            stringResource(R.string.diag_fcm),
            stringResource(if (diag.fcmRegistered) R.string.diag_registered else R.string.diag_not_registered)
        )
        DiagRow(
            stringResource(R.string.diag_worker),
            stringResource(if (diag.workerConfigured) R.string.diag_configured else R.string.diag_local_only)
        )
        DiagRow(stringResource(R.string.diag_last_sync), formatInstant(diag.lastSyncedAt))
        DiagRow(stringResource(R.string.diag_last_commit), formatInstant(diag.lastCommitSentAt))
        DiagRow(stringResource(R.string.diag_last_push), formatInstant(diag.lastPushReceivedAt))
        DiagRow(stringResource(R.string.diag_last_widget), formatInstant(diag.lastWidgetRenderedAt))
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onRefreshNow,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text(stringResource(R.string.refresh_widgets_now), fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(24.dp))
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))
        Spacer(Modifier.height(16.dp))

        SectionHeader(stringResource(R.string.account_section))
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = {
                if (screen.pendingSync) confirmSignOut = true else onSignOut()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text(stringResource(R.string.sign_out), color = colors.error, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.sign_out)) },
            text = { Text(stringResource(R.string.sign_out_pending_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    onSignOut()
                }) {
                    Text(stringResource(R.string.sign_out), color = colors.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        modifier = Modifier.semantics { heading() },
        fontSize = 14.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.04.em,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

package app.clingy

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.clingy.notifications.NotificationPreferences
import app.clingy.notifications.ReminderOffset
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

private val TIME_SECONDS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
fun SettingsScreen(
    theme: ThemeChoice = ThemeChoice.SYSTEM,
    selectTheme: (ThemeChoice) -> Unit = {},
    screen: Screen,
    clock: Clock,
    focusNotifications: Boolean = false,
    onClose: () -> Unit,
    onSaveNames: (CoupleNames) -> Unit,
    onUpdateSinceDate: (LocalDate?) -> Unit,
    onUpdateZoneId: (ZoneId) -> Unit,
    onUpdateNotificationPreferences: (NotificationPreferences) -> Unit = {},
    onRefreshNow: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val home = screen.home
    val diag = screen.diagnostics
    val prefs = screen.notificationPreferences
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val scrollState = rememberScrollState()

    var selfName by remember(home.names.self) { mutableStateOf(home.names.self.orEmpty()) }
    var partnerName by remember(home.names.partner) { mutableStateOf(home.names.partner.orEmpty()) }
    var nameFeedback by remember { mutableStateOf<String?>(null) }
    var dateError by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showSummaryTimePicker by remember { mutableStateOf(false) }

    var hasNotifPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) true
            else ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hasNotifPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(focusNotifications) {
        if (focusNotifications) {
            scrollState.animateScrollTo(scrollState.maxValue / 2)
        }
    }

    val selfIssue = if (selfName.isBlank()) null else validateDisplayName(selfName)
    val partnerIssue = if (partnerName.isBlank()) null else validateDisplayName(partnerName)
    val hasAnyName = selfName.trim().isNotEmpty() || partnerName.trim().isNotEmpty()
    val namesValid = hasAnyName && selfIssue == null && partnerIssue == null

    fun formatInstant(instant: Instant?): String {
        if (instant == null) return "—"
        return instant.atZone(home.zoneId).toLocalTime().format(TIME_SECONDS_FORMAT)
    }

    BackHandler(onBack = onClose)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings),
                modifier = Modifier.weight(1f).semantics { heading() },
                fontFamily = DisplayFont,
                fontSize = 32.sp,
                lineHeight = 36.sp,
                letterSpacing = (-0.02).em,
                fontWeight = FontWeight.ExtraBold
            )
            val closeDesc = stringResource(R.string.close)
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(48.dp).semantics { contentDescription = closeDesc }
            ) {
                Text(stringResource(R.string.close_symbol), fontSize = 26.sp)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scrollState)
        ) {
        if (screen.homeSaveError) {
            Text(
                text = stringResource(R.string.save_failed),
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.error,
                style = MaterialTheme.typography.bodySmall
            )
        }

        Spacer(Modifier.height(18.dp))
        SectionHeader(stringResource(R.string.theme_section))
        ThemePicker(theme, selectTheme)
        Spacer(Modifier.height(18.dp))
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
            isError = selfIssue != null,
            modifier = Modifier.fillMaxWidth()
        )
        if (selfIssue == NameIssue.TOO_LONG) {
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
            isError = partnerIssue != null,
            modifier = Modifier.fillMaxWidth()
        )
        if (partnerIssue == NameIssue.TOO_LONG) {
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

        Spacer(Modifier.height(22.dp))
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
                TextButton(onClick = { showDatePicker = true }) {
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

        Spacer(Modifier.height(22.dp))
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))
        Spacer(Modifier.height(16.dp))

        SectionHeader(stringResource(R.string.notifications_section))
        Spacer(Modifier.height(8.dp))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.notifications_permission_title), fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(
                            if (hasNotifPermission) R.string.notifications_permission_allowed
                            else R.string.notifications_permission_denied
                        ),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (!hasNotifPermission) {
                    TextButton(onClick = {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) {
                        Text(stringResource(R.string.notifications_enable), fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (!hasNotifPermission) {
                TextButton(onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    runCatching { context.startActivity(intent) }
                }) {
                    Text(stringResource(R.string.notifications_open_settings))
                }
            }
        }

        PrefToggleRow(R.string.pref_reminders, prefs.remindersEnabled) {
            onUpdateNotificationPreferences(prefs.copy(remindersEnabled = it))
        }
        Text(
            stringResource(R.string.pref_default_reminder),
            Modifier.padding(top = 6.dp, bottom = 6.dp),
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium
        )
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReminderOffset.entries.forEach { offset ->
                val active = prefs.defaultReminderMinutes == offset.minutes
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (active) Honey else colors.outline.copy(alpha = 0.14f))
                        .clickable { onUpdateNotificationPreferences(prefs.copy(defaultReminderMinutes = offset.minutes)) }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        reminderOffsetLabel(offset.minutes),
                        color = if (active) Ink else colors.onSurface,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        PrefToggleRow(R.string.pref_together_edit, prefs.notifyTogetherEdit) {
            onUpdateNotificationPreferences(prefs.copy(notifyTogetherEdit = it))
        }
        PrefToggleRow(R.string.pref_create, prefs.notifyCreate) {
            onUpdateNotificationPreferences(prefs.copy(notifyCreate = it))
        }
        PrefToggleRow(R.string.pref_complete, prefs.notifyComplete) {
            onUpdateNotificationPreferences(prefs.copy(notifyComplete = it))
        }
        PrefToggleRow(R.string.pref_affection, prefs.notifyAffection) {
            onUpdateNotificationPreferences(prefs.copy(notifyAffection = it))
        }
        PrefToggleRow(R.string.pref_daily_summary, prefs.dailySummaryEnabled) {
            onUpdateNotificationPreferences(prefs.copy(dailySummaryEnabled = it))
        }
        if (prefs.dailySummaryEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { showSummaryTimePicker = true }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.pref_daily_summary_time), fontWeight = FontWeight.SemiBold)
                Text(
                    String.format(java.util.Locale.US, "%02d:%02d", prefs.dailySummaryTime.hour, prefs.dailySummaryTime.minute),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold)
                )
            }
        }
        PrefToggleRow(R.string.pref_hide_lockscreen, prefs.hideLockScreenDetails) {
            onUpdateNotificationPreferences(prefs.copy(hideLockScreenDetails = it))
        }
        Text(
            stringResource(R.string.notif_timing_note),
            modifier = Modifier.padding(top = 6.dp),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall
        )

        Spacer(Modifier.height(22.dp))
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

        Spacer(Modifier.height(22.dp))
        HorizontalDivider(color = colors.outline.copy(alpha = 0.3f))
        Spacer(Modifier.height(16.dp))

        SectionHeader(stringResource(R.string.updates_section))
        AppUpdateSection()
        Spacer(Modifier.height(22.dp))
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

    if (showSummaryTimePicker) {
        ClingyTimePickerDialog(
            initialTime = prefs.dailySummaryTime,
            onDismiss = { showSummaryTimePicker = false },
            onSelect = { time ->
                showSummaryTimePicker = false
                onUpdateNotificationPreferences(prefs.copy(dailySummaryTime = time))
            }
        )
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
private fun PrefToggleRow(labelRes: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            stringResource(labelRes),
            modifier = Modifier.weight(1f).padding(end = 12.dp),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        modifier = Modifier.semantics { heading() },
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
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

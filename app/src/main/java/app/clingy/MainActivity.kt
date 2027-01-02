package app.clingy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.clingy.data.requestGoogleIdToken
import app.clingy.relationship.CoupleNames
import app.clingy.schedule.ConflictAction
import app.clingy.schedule.ConflictReason
import app.clingy.schedule.EditScope
import app.clingy.schedule.RecurrenceFrequency
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.widget.EXTRA_OPEN_NEW_ACTIVITY
import app.clingy.widget.EXTRA_OPEN_TAB
import java.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingTab by mutableStateOf<String?>(null)
    private var pendingNewActivity by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingTab = intent?.getStringExtra(EXTRA_OPEN_TAB)
            pendingNewActivity = intent?.getBooleanExtra(EXTRA_OPEN_NEW_ACTIVITY, false) == true
        }
        enableEdgeToEdge()
        setContent {
            DeviceTheme { theme, selectTheme ->
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val context = LocalContext.current
                    val clock = remember { Clock.systemDefaultZone() }
                    val model = viewModel<AgendaModel> {
                        AgendaModel(clock, createAgendaGateway(context.applicationContext, clock))
                    }
                    val screen by model.screen.collectAsStateWithLifecycle()
                    LaunchedEffect(pendingTab) {
                        val tab = pendingTab ?: return@LaunchedEffect
                        model.openTabFromExternal(tab)
                        pendingTab = null
                        intent?.removeExtra(EXTRA_OPEN_TAB)
                    }
                    LaunchedEffect(pendingNewActivity, screen.access) {
                        if (pendingNewActivity && screen.access is SpaceAccess.Authorized) {
                            model.openNewActivityFromExternal()
                            pendingNewActivity = false
                            intent?.removeExtra(EXTRA_OPEN_NEW_ACTIVITY)
                        }
                    }
                    AgendaContent(model, clock, theme, selectTheme)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTab = intent.getStringExtra(EXTRA_OPEN_TAB)
        pendingNewActivity = intent.getBooleanExtra(EXTRA_OPEN_NEW_ACTIVITY, false)
    }
}

@Composable
private fun AgendaContent(model: AgendaModel, clock: Clock, theme: ThemeChoice, selectTheme: (ThemeChoice) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.refreshDay()
                delay(60_000)
            }
        }
    }
    val screen by model.screen.collectAsStateWithLifecycle()
    when (screen.access) {
        SpaceAccess.Unavailable -> CenteredMessage(stringResource(R.string.unavailable))
        SpaceAccess.Checking -> CenteredMessage(stringResource(R.string.loading))
        SpaceAccess.SignedOut -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.app_name), fontFamily = DisplayFont, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
                Button(onClick = {
                    scope.launch {
                        requestGoogleIdToken(context)?.let(model::signInWithGoogleIdToken)
                    }
                }) {
                    Text(stringResource(R.string.sign_in_google))
                }
            }
        }
        SpaceAccess.Denied -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(stringResource(R.string.access_denied), fontWeight = FontWeight.Bold)
                TextButton(onClick = model::signOut) {
                    Text(stringResource(R.string.sign_out))
                }
            }
        }
        is SpaceAccess.Authorized -> {
            val editor = screen.editor
            when {
                screen.settingsOpen -> SettingsScreen(
                    theme = theme,
                    selectTheme = selectTheme,
                    screen = screen,
                    clock = clock,
                    focusNotifications = screen.settingsFocusNotifications,
                    onClose = { model.openSettings(false) },
                    onSaveNames = model::updateNames,
                    onUpdateSinceDate = model::updateSinceDate,
                    onUpdateZoneId = model::updateZoneId,
                    onUpdateNotificationPreferences = model::updateNotificationPreferences,
                    onRefreshNow = model::refreshNow,
                    onSignOut = model::signOut
                )
                editor != null -> ActivityEditor(
                    editor = editor,
                    today = screen.today,
                    names = screen.home.names,
                    update = model::edit,
                    save = model::save,
                    requestSave = model::requestSave,
                    requestDelete = model::requestDelete,
                    delete = model::delete,
                    saveError = screen.saveError,
                    saving = screen.saving
                )
                else -> Today(
                    screen = screen,
                    show = model::show,
                    edit = model::edit,
                    complete = model::complete,
                    completeOccurrence = model::completeOccurrence,
                    clock = clock,
                    onOpenTab = model::openTab,
                    onChangeMonth = model::changeCalendarMonth,
                    onChangeFilter = model::setFilter,
                    onUpdateSinceDate = model::updateSinceDate,
                    onRefreshNow = model::refreshNow,
                    onOpenSettings = { focusNotifs -> model.openSettings(true, focusNotifs) },
                    onUndoDelete = model::undoLastDelete,
                    onSendGesture = { kind, ref -> model.sendGesture(kind, ref) },
                    onAcknowledgeReaction = model::acknowledgeReaction,
                    onAcknowledgeReactions = model::acknowledgeReactions
                )
            }
            screen.conflict?.let { conflict ->
                ConflictDialog(conflict, screen, model::reapplyConflict, model::dismissConflict, model::editConflictCopy)
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text)
    }
}

@Composable
internal fun ConflictDialog(
    conflict: SyncConflict,
    screen: Screen,
    reapply: () -> Unit,
    dismiss: () -> Unit,
    editCopy: () -> Unit
) {
    val deleted = conflict.reason == ConflictReason.DELETED
    val action = conflict.action
    val target = action.target
    val remote = conflict.latest
    val occurrence = remote?.let { target?.resolve(screen.agenda, it) }
    val canRetry = conflict.canRetry(screen.agenda)
    val scope = when (target?.scope) {
        EditScope.THIS_ONLY -> R.string.scope_this_only
        EditScope.THIS_AND_FOLLOWING -> R.string.scope_this_and_following
        else -> if (action.base.details.repeat != null) R.string.scope_entire_series else R.string.conflict_activity
    }
    val names = screen.home.names
    val local = when (action) {
        is ConflictAction.SaveDraft -> action.draft.summary(names)
        is ConflictAction.DeleteEntry -> stringResource(R.string.delete)
        is ConflictAction.SetCompleted -> stringResource(if (action.done) R.string.conflict_done else R.string.conflict_open)
    }
    val latest = when {
        deleted -> stringResource(R.string.conflict_gone)
        target != null && (occurrence == null || occurrence.exception?.skipped == true) -> stringResource(R.string.conflict_skipped)
        else -> (occurrence?.effectiveDetails ?: remote?.details)?.summary(names).orEmpty() + " · " +
            stringResource(if (occurrence?.completed ?: (remote?.completed == true)) R.string.conflict_done else R.string.conflict_open)
    }
    val message = listOfNotNull(
        stringResource(scope) + (target?.let { " · ${it.date}" } ?: ""),
        stringResource(R.string.conflict_local, local),
        stringResource(R.string.conflict_remote, latest),
        if (!deleted && !canRetry) stringResource(R.string.conflict_scope_changed) else null,
        if (screen.saveError) stringResource(R.string.save_failed) else null
    ).joinToString("\n\n")
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.conflict_title)) },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            if (canRetry) TextButton(onClick = reapply, enabled = !screen.saving) {
                val label = when {
                    deleted -> R.string.recreate
                    action is ConflictAction.DeleteEntry -> R.string.delete
                    else -> R.string.reapply
                }
                val isDestructive = !deleted && action is ConflictAction.DeleteEntry
                Text(
                    text = stringResource(label),
                    color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            } else if (action is ConflictAction.SaveDraft) {
                TextButton(onClick = editCopy, enabled = !screen.saving) { Text(stringResource(R.string.edit_copy)) }
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = !screen.saving) { Text(stringResource(R.string.keep_latest)) }
        }
    )
}

@Composable
private fun app.clingy.schedule.Draft.summary(names: CoupleNames): String {
    val freqLabel = when (repeat?.frequency) {
        RecurrenceFrequency.DAILY -> stringResource(R.string.repeat_daily)
        RecurrenceFrequency.WEEKLY -> stringResource(R.string.repeat_weekly)
        RecurrenceFrequency.MONTHLY -> stringResource(R.string.repeat_monthly)
        RecurrenceFrequency.YEARLY -> stringResource(R.string.repeat_yearly)
        null -> null
    }
    return listOfNotNull(title, date, start, endDate, end, participant.label(names), freqLabel).joinToString(" · ")
}

package app.clingy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import app.clingy.schedule.ConflictReason
import app.clingy.schedule.SpaceAccess
import app.clingy.schedule.SyncConflict
import app.clingy.widget.EXTRA_OPEN_TAB
import java.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var pendingTab by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingTab = intent?.getStringExtra(EXTRA_OPEN_TAB)
        enableEdgeToEdge()
        setContent {
            ClingyTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val context = LocalContext.current
                    val clock = remember { Clock.systemDefaultZone() }
                    val model = viewModel<AgendaModel> {
                        AgendaModel(clock, createAgendaGateway(context.applicationContext, clock))
                    }
                    LaunchedEffect(pendingTab) {
                        val tab = pendingTab ?: return@LaunchedEffect
                        model.openTabFromExternal(tab)
                        pendingTab = null
                    }
                    AgendaContent(model, clock)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTab = intent.getStringExtra(EXTRA_OPEN_TAB)
    }
}

@Composable
private fun AgendaContent(model: AgendaModel, clock: Clock) {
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
                    onUndoDelete = model::undoLastDelete
                )
            }
            screen.conflict?.let { conflict ->
                ConflictDialog(conflict, model::reapplyConflict, model::dismissConflict)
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
private fun ConflictDialog(conflict: SyncConflict, reapply: () -> Unit, dismiss: () -> Unit) {
    val deleted = conflict.reason == ConflictReason.DELETED
    val message = if (deleted) stringResource(R.string.conflict_deleted) else stringResource(R.string.conflict_updated)
    val confirmLabel = if (deleted) stringResource(R.string.recreate) else stringResource(R.string.reapply)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.conflict_title)) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = reapply) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.keep_latest)) } }
    )
}

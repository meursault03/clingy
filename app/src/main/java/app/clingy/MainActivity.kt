package app.clingy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.clingy.schedule.Agenda
import java.time.Clock
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ClingyTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val clock = remember { Clock.systemDefaultZone() }
                    val initial: Agenda? = remember { initialAgenda(clock) }
                    if (initial == null) {
                        Text(stringResource(R.string.unavailable), Modifier.align(Alignment.Center))
                    } else {
                        AgendaContent(viewModel<AgendaModel> { AgendaModel(clock, initial) })
                    }
                }
            }
        }
    }
}

@Composable
private fun AgendaContent(model: AgendaModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                model.refreshDay()
                delay(60_000)
            }
        }
    }
    val screen by model.screen.collectAsStateWithLifecycle()
    val editor = screen.editor
    if (editor == null) {
        Today(screen, model::show, model::edit, model::complete)
    } else {
        ActivityEditor(editor, screen.today, model::edit, model::save, model::delete)
    }
}

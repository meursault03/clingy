package app.clingy

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import app.clingy.schedule.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

val Honey = Color(0xffffe083)
val Ink = Color(0xff211d20)
private val Paper = Color(0xfffff4e4)
private val Navy = Color(0xff20243d)

@Composable
fun ClingyTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        surface = Navy, onSurface = Paper, primary = Honey, onPrimary = Ink,
        onSurfaceVariant = Color(0xffdadbed), outline = Color(0xff989bb4), error = Color(0xffffa695)
    ) else lightColorScheme(
        surface = Paper, onSurface = Ink, primary = Color(0xffa83221), onPrimary = Paper,
        onSurfaceVariant = Color(0xff574d49), outline = Color(0xff756961)
    )
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
fun Participant.label() = stringResource(when (this) {
    Participant.FIRST -> R.string.first
    Participant.SECOND -> R.string.second
    Participant.TOGETHER -> R.string.together
})

fun LocalDate.label(): String = format(DateTimeFormatter.ofPattern("EEE, MMM d"))

@Composable
fun Today(screen: Screen, show: (LocalDate?) -> Unit, edit: (Editor) -> Unit, complete: (Entry, Boolean) -> Unit) {
    val context = LocalContext.current
    val completed = stringResource(R.string.completed)
    val reopened = stringResource(R.string.reopened)
    val undo = stringResource(R.string.undo)
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val add = { edit(Editor(null, Draft(date = screen.date))) }
    val day = screen.date
    val colors = MaterialTheme.colorScheme
    val large = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val artHeight = minOf(164.dp, maxHeight * 0.22f)
            val art = maxHeight >= 540.dp && !large
            val entries = screen.visible
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(10.dp, 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        val heading = when (day) {
                            null -> R.string.anytime
                            screen.today -> R.string.today
                            else -> R.string.calendar
                        }
                        Text(stringResource(heading), Modifier.weight(1f).semantics { heading() },
                            fontSize = if (large) 30.sp else 44.sp, lineHeight = if (large) 34.sp else 52.sp,
                            fontWeight = FontWeight.Black)
                        if (day != null && !large) Text(day.label(), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                    if (large && day != null) Text(day.label(), Modifier.padding(start = 10.dp))
                    if (screen.pendingSync) {
                        Text(
                            stringResource(R.string.waiting_to_sync),
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (screen.saveError) {
                        Text(
                            stringResource(R.string.save_failed),
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            color = colors.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (art) {
                        SofaScene(Modifier.fillMaxWidth().height(artHeight).padding(horizontal = 10.dp))
                        Spacer(Modifier.height(26.dp))
                    }
                }
                if (entries.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val emptyText = when {
                            screen.loading && screen.offline -> R.string.connect_to_load
                            screen.loading -> R.string.loading
                            else -> R.string.empty
                        }
                        Text(stringResource(emptyText))
                        if (!screen.loading) {
                            TextButton(onClick = add) { Text(stringResource(R.string.add_activity)) }
                        }
                    }
                }
                items(entries, key = { it.id }) { entry ->
                    ActivityRow(entry, { edit(Editor(entry, entry.details)) }) { done ->
                        complete(entry, done)
                        snack.currentSnackbarData?.dismiss()
                        scope.launch {
                            val message = if (done) completed else reopened
                            val result = snack.showSnackbar(message, undo,
                                duration = SnackbarDuration.Short)
                            if (result == SnackbarResult.ActionPerformed) complete(entry.copy(completed = done), !done)
                        }
                    }
                }
                item {
                    if (day != null && screen.agenda.anytime.isNotEmpty()) {
                        TextButton(onClick = { show(null) }) { Text(stringResource(R.string.anytime)) }
                    }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
        }
        HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = .35f))
        Row(Modifier.fillMaxWidth().padding(8.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TabLabel(R.string.today, day == screen.today) { show(screen.today) }
                TabLabel(R.string.calendar, day != null && day != screen.today) {
                    pickDate(context, day ?: screen.today, show)
                }
                TabLabel(R.string.us, false, enabled = false) {}
            }
            val desc = stringResource(R.string.add_activity)
            FilledIconButton(onClick = add, modifier = Modifier.size(54.dp).semantics { contentDescription = desc }) {
                Text(stringResource(R.string.add_symbol), fontSize = 32.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TabLabel(label: Int, active: Boolean, enabled: Boolean = true, click: () -> Unit) {
    Column(Modifier.semantics { selected = active }.clickable(enabled, role = Role.Tab, onClick = click)
        .sizeIn(minHeight = 48.dp, minWidth = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Text(stringResource(label), color = if (enabled) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold)
        if (active) Box(Modifier.padding(top = 4.dp).size(32.dp, 4.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}

@Composable
private fun ActivityRow(entry: Entry, edit: () -> Unit, toggle: (Boolean) -> Unit) {
    val item = entry.details
    val shared = item.participant == Participant.TOGETHER
    val colors = MaterialTheme.colorScheme
    val ink = if (shared) Ink else colors.onSurface
    val large = LocalDensity.current.fontScale > 1.3f
    val time = item.start?.toString().orEmpty()
    val end = item.end?.let { if (item.endDate == null || item.endDate == item.date) it.toString() else "${item.endDate.label()} $it" }
    val interval = if (end == null) time else stringResource(R.string.interval, time, end)
    val stacked = large || end != null
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(18.dp))
        .background(if (shared) Honey else Color.Transparent).heightIn(min = 82.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = edit).heightIn(min = 82.dp).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!stacked) Text(time, Modifier.width(78.dp), color = ink, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
            Column {
                if (stacked && interval.isNotEmpty()) Text(interval, color = ink)
                Text(item.title, color = ink, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold,
                    textDecoration = if (entry.completed) TextDecoration.LineThrough else null)
                Text(item.participant.label(), color = if (shared) Color(0xff574d49) else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        val action = stringResource(if (entry.completed) R.string.reopen else R.string.complete, item.title)
        Box(Modifier.padding(end = 8.dp).size(48.dp).toggleable(entry.completed, role = Role.Checkbox, onValueChange = toggle)
            .semantics { contentDescription = action }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(23.dp).border(2.dp, ink, CircleShape), contentAlignment = Alignment.Center) {
                if (entry.completed) Text(stringResource(R.string.check_symbol), color = ink, fontSize = 16.sp, lineHeight = 18.sp)
            }
        }
    }
    if (!shared) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = colors.outline.copy(alpha = .35f))
}

@Composable
private fun SofaScene(modifier: Modifier) {
    Box(modifier) {
        if (isSystemInDarkTheme()) {
            Image(painterResource(R.drawable.sofa_ear_outline), null, Modifier.matchParentSize())
        }
        Image(painterResource(R.drawable.sofa), null, Modifier.matchParentSize())
        Image(painterResource(R.drawable.sofa_whiskers), null, Modifier.matchParentSize())
    }
}

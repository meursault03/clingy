package app.clingy

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.clingy.data.AgendaGateway
import app.clingy.data.LocalAgendaGateway
import app.clingy.data.createFirebaseGateway
import app.clingy.schedule.*
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

fun initialAgenda(clock: Clock): Agenda {
    val day = LocalDate.now(clock)
    return Agenda(listOf(
        Entry(Draft("Appointment", Participant.SECOND, day, LocalTime.of(8, 0)), Participant.FIRST),
        Entry(Draft("Team meeting", Participant.FIRST, day, LocalTime.of(10, 30)), Participant.SECOND),
        Entry(Draft("Study", Participant.SECOND, day, LocalTime.of(14, 0)), Participant.SECOND)
    ))
}

fun createAgendaGateway(context: Context, clock: Clock): AgendaGateway =
    createFirebaseGateway(context, clock) ?: LocalAgendaGateway(clock, initialAgenda(clock))

@Preview(widthDp = 390, heightDp = 844)
@Preview(widthDp = 320, heightDp = 568, fontScale = 1.5f)
@Preview(widthDp = 390, heightDp = 844, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TodayPreview() {
    val clock = Clock.systemDefaultZone()
    val day = LocalDate.now(clock)
    val agenda = initialAgenda(clock).save(Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30)))
    ClingyTheme { Today(Screen(SpaceAccess.Authorized(Participant.FIRST), agenda, day), {}, {}, { _, _ -> }) }
}

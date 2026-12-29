package app.clingy

import android.content.Context
import app.clingy.data.AgendaGateway
import app.clingy.data.UnavailableAgendaGateway
import app.clingy.data.createFirebaseGateway
import app.clingy.schedule.Agenda
import java.time.Clock

@Suppress("UNUSED_PARAMETER")
fun initialAgenda(clock: Clock): Agenda? = null

fun createAgendaGateway(context: Context, clock: Clock): AgendaGateway =
    createFirebaseGateway(context, clock) ?: UnavailableAgendaGateway()

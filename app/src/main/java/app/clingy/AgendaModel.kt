package app.clingy

import androidx.lifecycle.ViewModel
import app.clingy.schedule.*
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Editor(val original: Entry?, val draft: Draft, val deleting: Boolean = false)

data class Screen(
    val agenda: Agenda,
    val today: LocalDate,
    val date: LocalDate? = today,
    val editor: Editor? = null
) {
    val visible get() = date?.let(agenda::on) ?: agenda.anytime
}

class AgendaModel(private val clock: Clock, initial: Agenda) : ViewModel() {
    private val state = MutableStateFlow(Screen(initial, LocalDate.now(clock)))
    val screen = state.asStateFlow()

    fun refreshDay() {
        val current = state.value
        val now = LocalDate.now(clock)
        state.value = current.copy(today = now, date = if (current.date == current.today) now else current.date)
    }

    fun show(day: LocalDate?) { state.value = state.value.copy(date = day) }
    fun edit(editor: Editor?) { state.value = state.value.copy(editor = editor) }

    fun complete(entry: Entry, done: Boolean) {
        val current = state.value
        if (entry in current.agenda.entries) {
            state.value = current.copy(agenda = current.agenda.complete(entry, done))
        }
    }

    fun save() {
        val current = state.value
        val editor = current.editor ?: return
        if (editor.draft.issue != null) return
        state.value = current.copy(
            agenda = current.agenda.save(editor.draft, editor.original),
            date = editor.draft.date,
            editor = null
        )
    }

    fun delete() {
        val current = state.value
        val editor = current.editor ?: return
        if (editor.deleting && editor.original != null) {
            state.value = current.copy(agenda = current.agenda.remove(editor.original), editor = null)
        }
    }
}

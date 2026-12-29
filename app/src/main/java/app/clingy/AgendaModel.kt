package app.clingy

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.clingy.data.AgendaGateway
import app.clingy.data.LocalAgendaGateway
import app.clingy.data.SyncDiagnostics
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.*
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AppTab { TODAY, CALENDAR, US }

data class Editor(val original: Entry?, val draft: Draft, val deleting: Boolean = false)

data class Screen(
    val access: SpaceAccess,
    val agenda: Agenda,
    val today: LocalDate,
    val date: LocalDate? = today,
    val editor: Editor? = null,
    val loading: Boolean = false,
    val offline: Boolean = false,
    val pendingSync: Boolean = false,
    val conflict: SyncConflict? = null,
    val saveError: Boolean = false,
    val tab: AppTab = AppTab.TODAY,
    val settingsOpen: Boolean = false,
    val calendarMonth: YearMonth = YearMonth.from(today),
    val filter: AgendaFilter = AgendaFilter.ALL,
    val home: HomeSpace = HomeSpace(),
    val diagnostics: SyncDiagnostics = SyncDiagnostics()
) {
    val visible get() = date?.let(agenda::on) ?: agenda.anytime
}

class AgendaModel(
    private val clock: Clock,
    private val gateway: AgendaGateway
) : ViewModel() {
    constructor(clock: Clock, initial: Agenda) : this(clock, LocalAgendaGateway(clock, initial))

    private val state = MutableStateFlow(
        gateway.snapshots.value.let { snap ->
            val today = LocalDate.now(clock)
            Screen(
                access = snap.access,
                agenda = snap.agenda,
                today = today,
                loading = snap.loading,
                offline = snap.offline,
                pendingSync = snap.pendingSync,
                calendarMonth = YearMonth.from(today),
                home = gateway.home.value,
                diagnostics = gateway.diagnostics.value
            )
        }
    )
    val screen = state.asStateFlow()

    init {
        viewModelScope.launch {
            gateway.snapshots.collect { snap ->
                val current = state.value
                val authorized = snap.access is SpaceAccess.Authorized
                state.value = current.copy(
                    access = snap.access,
                    agenda = if (authorized) snap.agenda else Agenda(),
                    loading = snap.loading,
                    offline = snap.offline,
                    pendingSync = snap.pendingSync,
                    editor = if (authorized) current.editor else null,
                    conflict = if (authorized) current.conflict else null,
                    saveError = if (authorized) current.saveError else false,
                    settingsOpen = if (authorized) current.settingsOpen else false
                )
            }
        }
        viewModelScope.launch {
            gateway.home.collect { home ->
                state.value = state.value.copy(home = home)
            }
        }
        viewModelScope.launch {
            gateway.diagnostics.collect { diag ->
                state.value = state.value.copy(diagnostics = diag)
            }
        }
        viewModelScope.launch {
            gateway.lateConflicts.collect { conflict ->
                val current = state.value
                val restoredEditor = when (val action = conflict.action) {
                    is ConflictAction.SaveDraft -> Editor(action.base, action.draft)
                    else -> current.editor
                }
                state.value = current.copy(
                    editor = restoredEditor,
                    conflict = conflict,
                    saveError = false
                )
            }
        }
    }

    fun refreshDay() {
        val current = state.value
        val now = LocalDate.now(clock)
        val dateChanged = current.date == current.today && current.today != now
        state.value = current.copy(
            today = now,
            date = if (dateChanged) now else current.date,
            calendarMonth = if (dateChanged && current.calendarMonth == YearMonth.from(current.today)) {
                YearMonth.from(now)
            } else {
                current.calendarMonth
            }
        )
    }

    fun show(day: LocalDate?) {
        val current = state.value
        state.value = current.copy(
            date = day,
            calendarMonth = if (day != null) YearMonth.from(day) else current.calendarMonth
        )
    }

    fun openTab(tab: AppTab) {
        val current = state.value
        val nextDate = when (tab) {
            AppTab.TODAY -> current.today
            AppTab.CALENDAR -> current.date ?: current.today
            AppTab.US -> current.date
        }
        state.value = current.copy(
            tab = tab,
            settingsOpen = false,
            date = nextDate,
            calendarMonth = if (tab == AppTab.CALENDAR && nextDate != null) {
                YearMonth.from(nextDate)
            } else {
                current.calendarMonth
            }
        )
    }

    fun openTabFromExternal(rawTab: String?) {
        when (rawTab) {
            "today" -> openTab(AppTab.TODAY)
            "calendar" -> openTab(AppTab.CALENDAR)
            "us" -> openTab(AppTab.US)
        }
    }

    fun openSettings(open: Boolean) {
        state.value = state.value.copy(settingsOpen = open)
    }

    fun changeCalendarMonth(month: YearMonth) {
        state.value = state.value.copy(calendarMonth = month)
    }

    fun setFilter(filter: AgendaFilter) {
        state.value = state.value.copy(filter = filter)
    }

    fun edit(editor: Editor?) { state.value = state.value.copy(editor = editor, saveError = false) }
    fun clearError() { state.value = state.value.copy(saveError = false) }

    fun complete(entry: Entry, done: Boolean) {
        viewModelScope.launch {
            val current = state.value
            val latest = current.agenda.find(entry.id) ?: entry
            when (val result = gateway.setCompleted(latest, done)) {
                is WriteResult.Applied -> state.value = state.value.copy(saveError = false)
                is WriteResult.Conflict -> state.value = state.value.copy(
                    conflict = SyncConflict(ConflictAction.SetCompleted(latest, done), result.latest, result.reason),
                    saveError = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(saveError = true)
            }
        }
    }

    fun save() {
        val current = state.value
        val editor = current.editor ?: return
        if (editor.draft.issue != null) return
        viewModelScope.launch {
            val result = if (editor.original == null) {
                gateway.create(editor.draft)
            } else {
                gateway.update(editor.original, editor.draft)
            }
            when (result) {
                is WriteResult.Applied -> state.value = state.value.copy(
                    date = editor.draft.date,
                    calendarMonth = editor.draft.date?.let(YearMonth::from) ?: state.value.calendarMonth,
                    editor = null,
                    conflict = null,
                    saveError = false
                )
                is WriteResult.Conflict -> state.value = state.value.copy(
                    conflict = SyncConflict(
                        ConflictAction.SaveDraft(editor.original!!, editor.draft),
                        result.latest,
                        result.reason
                    ),
                    saveError = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(saveError = true)
            }
        }
    }

    fun delete() {
        val current = state.value
        val editor = current.editor ?: return
        if (!editor.deleting || editor.original == null) return
        viewModelScope.launch {
            when (val result = gateway.delete(editor.original)) {
                is WriteResult.Applied -> state.value = state.value.copy(
                    editor = null,
                    conflict = null,
                    saveError = false
                )
                is WriteResult.Conflict -> {
                    if (result.reason == ConflictReason.DELETED) {
                        state.value = state.value.copy(editor = null, conflict = null, saveError = false)
                    } else {
                        state.value = state.value.copy(
                            editor = editor.copy(deleting = false),
                            conflict = SyncConflict(ConflictAction.DeleteEntry(editor.original), result.latest, result.reason),
                            saveError = false
                        )
                    }
                }
                is WriteResult.Failed -> state.value = state.value.copy(
                    editor = editor.copy(deleting = false),
                    saveError = true
                )
            }
        }
    }

    fun updateSinceDate(date: LocalDate?) {
        viewModelScope.launch {
            gateway.updateSinceDate(date)
        }
    }

    fun updateZoneId(zoneId: ZoneId) {
        viewModelScope.launch {
            gateway.updateZoneId(zoneId)
        }
    }

    fun updateNames(names: CoupleNames) {
        viewModelScope.launch {
            gateway.updateNames(names)
        }
    }

    fun refreshNow() {
        viewModelScope.launch {
            gateway.refreshNow()
        }
    }

    fun reapplyConflict() {
        val conflict = state.value.conflict ?: return
        viewModelScope.launch {
            val result = when (val action = conflict.action) {
                is ConflictAction.SaveDraft -> {
                    val latest = conflict.latest
                    if (latest != null && !latest.isDeleted) {
                        gateway.update(latest, action.draft)
                    } else {
                        gateway.create(action.draft)
                    }
                }
                is ConflictAction.SetCompleted -> {
                    val latest = conflict.latest
                    if (latest != null && !latest.isDeleted) {
                        gateway.setCompleted(latest, action.done)
                    } else {
                        state.value = state.value.copy(conflict = null)
                        return@launch
                    }
                }
                is ConflictAction.DeleteEntry -> {
                    val latest = conflict.latest
                    if (latest != null && !latest.isDeleted) {
                        gateway.delete(latest)
                    } else {
                        state.value = state.value.copy(editor = null, conflict = null)
                        return@launch
                    }
                }
            }
            when (result) {
                is WriteResult.Applied -> {
                    val nextDate = (conflict.action as? ConflictAction.SaveDraft)?.draft?.date ?: state.value.date
                    state.value = state.value.copy(
                        date = nextDate,
                        editor = null,
                        conflict = null,
                        saveError = false
                    )
                }
                is WriteResult.Conflict -> state.value = state.value.copy(
                    conflict = conflict.copy(latest = result.latest, reason = result.reason),
                    saveError = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(saveError = true)
            }
        }
    }

    fun dismissConflict() {
        val current = state.value
        val conflict = current.conflict ?: return
        val nextEditor = when {
            conflict.action !is ConflictAction.SaveDraft -> current.editor
            conflict.latest != null && !conflict.latest.isDeleted -> Editor(conflict.latest, conflict.latest.details)
            else -> null
        }
        state.value = current.copy(editor = nextEditor, conflict = null, saveError = false)
    }

    fun signInWithGoogleIdToken(idToken: String) {
        viewModelScope.launch {
            gateway.signInWithGoogleIdToken(idToken)
        }
    }

    fun signOut() {
        viewModelScope.launch {
            state.value = state.value.copy(
                editor = null,
                conflict = null,
                saveError = false,
                settingsOpen = false,
                tab = AppTab.TODAY
            )
            gateway.signOut()
        }
    }

    override fun onCleared() {
        gateway.close()
    }
}

package app.clingy

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.clingy.companions.CompanionState
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.companions.cheeredOccurrenceRefs
import app.clingy.companions.resolveCompanionState
import app.clingy.data.AgendaGateway
import app.clingy.data.LocalAgendaGateway
import app.clingy.data.SyncDiagnostics
import app.clingy.notifications.NotificationPreferences
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.*
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab { TODAY, CALENDAR, US }

sealed interface TodayState {
    data object Loading : TodayState
    data object OfflineNoCache : TodayState
    data object Empty : TodayState
    data object Error : TodayState
    data class Content(val occurrences: List<Occurrence>) : TodayState
}

sealed interface CalendarState {
    data object Loading : CalendarState
    data object OfflineNoCache : CalendarState
    data object Empty : CalendarState
    data object Error : CalendarState
    data class Content(val occurrences: List<Occurrence>) : CalendarState
}

enum class PendingScopeAction { SAVE, DELETE }

data class Editor(
    val original: Entry?,
    val occurrence: Occurrence? = null,
    val draft: Draft,
    val reminderMinutes: Int? = null,
    val pendingScopeAction: PendingScopeAction? = null
) {
    val isRecurringOccurrence: Boolean
        get() = occurrence?.isRecurring == true && occurrence.originalDate != null
}

data class Screen(
    val access: SpaceAccess,
    val agenda: Agenda,
    val today: LocalDate,
    val date: LocalDate? = today,
    val calendarDate: LocalDate = today,
    val editor: Editor? = null,
    val loading: Boolean = false,
    val offline: Boolean = false,
    val pendingSync: Boolean = false,
    val loadError: Boolean = false,
    val emptyCacheOffline: Boolean = false,
    val conflict: SyncConflict? = null,
    val saveError: Boolean = false,
    val homeSaveError: Boolean = false,
    val saving: Boolean = false,
    val tab: AppTab = AppTab.TODAY,
    val settingsOpen: Boolean = false,
    val settingsFocusNotifications: Boolean = false,
    val calendarMonth: YearMonth = YearMonth.from(today),
    val filter: AgendaFilter = AgendaFilter.ALL,
    val home: HomeSpace = HomeSpace(),
    val diagnostics: SyncDiagnostics = SyncDiagnostics(),
    val notificationPreferences: NotificationPreferences = NotificationPreferences(),
    val activityReminders: Map<UUID, Int> = emptyMap(),
    val lastDeleted: Entry? = null,
    val gestures: List<GestureEvent> = emptyList(),
    val seenGestureIds: Set<UUID> = emptySet(),
    val companionState: CompanionState = CompanionState(),
    val lastSentGesture: GestureEvent? = null
) {
    fun duoReaction(playedSentId: UUID?): GestureEvent? =
        companionState.activeReaction ?: lastSentGesture?.takeIf {
            it.id != playedSentId && it.kind != GestureKind.CHEER
        }

    val cheeredOccurrences: Map<String, Set<GestureActor>>
        get() = cheeredOccurrenceRefs(gestures)

    val visibleOccurrences: List<Occurrence>
        get() = when {
            tab == AppTab.CALENDAR -> agenda.occurrencesOn(calendarDate, filter)
            date == null -> agenda.anytimeOccurrences(filter)
            else -> agenda.occurrencesOn(date, filter)
        }

    val visible: List<Entry>
        get() = visibleOccurrences.map { it.entry }.distinctBy { it.id }

    val calendarOccurrences: List<Occurrence>
        get() = agenda.occurrencesOn(calendarDate, filter)

    val todayState: TodayState
        get() {
            val occurrences = visibleOccurrences
            return when {
                occurrences.isNotEmpty() -> TodayState.Content(occurrences)
                loadError -> TodayState.Error
                emptyCacheOffline -> TodayState.OfflineNoCache
                loading -> TodayState.Loading
                else -> TodayState.Empty
            }
        }

    val calendarState: CalendarState
        get() {
            val occurrences = calendarOccurrences
            return when {
                occurrences.isNotEmpty() -> CalendarState.Content(occurrences)
                loadError -> CalendarState.Error
                emptyCacheOffline -> CalendarState.OfflineNoCache
                loading -> CalendarState.Loading
                else -> CalendarState.Empty
            }
        }
}

class AgendaModel(
    private val clock: Clock,
    private val gateway: AgendaGateway
) : ViewModel() {
    constructor(clock: Clock, initial: Agenda) : this(clock, LocalAgendaGateway(clock, initial))

    private fun currentToday(zoneId: ZoneId): LocalDate = clock.instant().atZone(zoneId).toLocalDate()

    private val state = MutableStateFlow(
        gateway.snapshots.value.let { snap ->
            val initialHome = gateway.home.value
            val today = currentToday(initialHome.zoneId)
            Screen(
                access = snap.access,
                agenda = snap.agenda,
                today = today,
                date = today,
                calendarDate = today,
                loading = snap.loading,
                offline = snap.offline,
                pendingSync = snap.pendingSync,
                loadError = snap.loadError,
                emptyCacheOffline = snap.emptyCacheOffline,
                calendarMonth = YearMonth.from(today),
                home = initialHome,
                diagnostics = gateway.diagnostics.value,
                notificationPreferences = gateway.notificationPreferences.value,
                activityReminders = gateway.activityReminders.value,
                gestures = gateway.gestures.value,
                seenGestureIds = gateway.seenGestureIds.value,
                companionState = resolveCompanionState(
                    events = gateway.gestures.value,
                    seenIds = gateway.seenGestureIds.value,
                    now = clock.instant(),
                    zoneId = initialHome.zoneId
                )
            )
        }
    )
    val screen = state.asStateFlow()

    init {
        viewModelScope.launch {
            gateway.snapshots.collect { snap ->
                state.update { current ->
                    val authorized = snap.access is SpaceAccess.Authorized
                    val nextGestures = if (authorized) current.gestures else emptyList()
                    val nextSeen = if (authorized) current.seenGestureIds else emptySet()
                    current.copy(
                        access = snap.access,
                        agenda = if (authorized) snap.agenda else Agenda(),
                        loading = snap.loading,
                        offline = snap.offline,
                        pendingSync = snap.pendingSync,
                        loadError = snap.loadError,
                        emptyCacheOffline = snap.emptyCacheOffline,
                        editor = if (authorized) current.editor else null,
                        conflict = if (authorized) current.conflict else null,
                        saveError = if (authorized) current.saveError else false,
                        homeSaveError = if (authorized) current.homeSaveError else false,
                        settingsOpen = if (authorized) current.settingsOpen else false,
                        gestures = nextGestures,
                        seenGestureIds = nextSeen,
                        companionState = if (authorized) current.companionState else CompanionState(),
                        lastSentGesture = if (authorized) current.lastSentGesture else null
                    )
                }
            }
        }
        viewModelScope.launch {
            gateway.home.collect { home ->
                state.update { current ->
                    val zoneToday = currentToday(home.zoneId)
                    val dateChanged = current.today != zoneToday
                    current.copy(
                        home = home,
                        today = zoneToday,
                        date = if (dateChanged && current.date == current.today) zoneToday else current.date,
                        calendarDate = if (dateChanged && current.calendarDate == current.today) zoneToday else current.calendarDate,
                        calendarMonth = if (dateChanged && current.calendarMonth == YearMonth.from(current.today)) {
                            YearMonth.from(zoneToday)
                        } else {
                            current.calendarMonth
                        },
                        companionState = resolveCompanionState(
                            events = current.gestures,
                            seenIds = current.seenGestureIds,
                            now = clock.instant(),
                            zoneId = home.zoneId
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            gateway.gestures.collect { gestures ->
                state.update { current ->
                    current.copy(
                        gestures = gestures,
                        companionState = resolveCompanionState(
                            events = gestures,
                            seenIds = current.seenGestureIds,
                            now = clock.instant(),
                            zoneId = current.home.zoneId
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            gateway.seenGestureIds.collect { seenIds ->
                state.update { current ->
                    current.copy(
                        seenGestureIds = seenIds,
                        companionState = resolveCompanionState(
                            events = current.gestures,
                            seenIds = seenIds,
                            now = clock.instant(),
                            zoneId = current.home.zoneId
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            gateway.diagnostics.collect { diag ->
                state.update { it.copy(diagnostics = diag) }
            }
        }
        viewModelScope.launch {
            gateway.notificationPreferences.collect { prefs ->
                state.update { it.copy(notificationPreferences = prefs) }
            }
        }
        viewModelScope.launch {
            gateway.activityReminders.collect { reminders ->
                state.update { it.copy(activityReminders = reminders) }
            }
        }
        viewModelScope.launch {
            gateway.lateConflicts.collect { conflict ->
                state.first { it.conflict == null && !it.saving && it.editor == null }
                state.update { current ->
                    val restoredEditor = when (val action = conflict.action) {
                        is ConflictAction.SaveDraft -> Editor(
                            action.base, action.target?.resolve(current.agenda, action.base), action.draft,
                            current.activityReminders[action.base.id]
                        )
                        else -> current.editor
                    }
                    current.copy(
                        editor = restoredEditor,
                        conflict = conflict,
                        saveError = false,
                        saving = false
                    )
                }
            }
        }
    }

    fun refreshDay() {
        state.update { current ->
            val now = currentToday(current.home.zoneId)
            val dateChanged = current.today != now
            val nextCompanion = resolveCompanionState(
                events = current.gestures,
                seenIds = current.seenGestureIds,
                now = clock.instant(),
                zoneId = current.home.zoneId
            )
            if (!dateChanged && nextCompanion == current.companionState) {
                current
            } else {
                current.copy(
                    today = now,
                    date = if (dateChanged && current.date == current.today) now else current.date,
                    calendarDate = if (dateChanged && current.calendarDate == current.today) now else current.calendarDate,
                    calendarMonth = if (dateChanged && current.calendarMonth == YearMonth.from(current.today)) {
                        YearMonth.from(now)
                    } else {
                        current.calendarMonth
                    },
                    companionState = nextCompanion
                )
            }
        }
    }

    fun sendGesture(
        kind: GestureKind,
        occurrenceRef: String? = null,
        id: UUID = UUID.randomUUID()
    ) {
        val current = state.value
        if (current.access !is SpaceAccess.Authorized) return
        val event = GestureEvent(
            id = id,
            from = GestureActor.SELF,
            kind = kind,
            occurrenceRef = occurrenceRef,
            createdAt = clock.instant()
        )
        if (!event.isValid()) return
        viewModelScope.launch {
            if (gateway.sendGesture(kind, occurrenceRef, id)) {
                gateway.markGesturesSeen(listOf(id))
                state.update { it.copy(lastSentGesture = event) }
            }
        }
    }

    fun acknowledgeReaction(gestureId: UUID) {
        viewModelScope.launch {
            gateway.markGesturesSeen(listOf(gestureId))
        }
    }

    fun acknowledgeReactions(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            gateway.markGesturesSeen(ids)
        }
    }

    fun show(day: LocalDate?) {
        val current = state.value
        state.value = if (current.tab == AppTab.CALENDAR && day != null) {
            current.copy(
                calendarDate = day,
                calendarMonth = YearMonth.from(day)
            )
        } else {
            current.copy(date = day)
        }
    }

    fun openTab(tab: AppTab) {
        val current = state.value
        state.value = current.copy(
            tab = tab,
            settingsOpen = false,
            settingsFocusNotifications = false,
            date = if (tab == AppTab.TODAY) current.today else current.date
        )
    }

    fun openTabFromExternal(rawTab: String?) {
        when (rawTab) {
            "today" -> openTab(AppTab.TODAY)
            "calendar" -> openTab(AppTab.CALENDAR)
            "us" -> openTab(AppTab.US)
        }
    }

    fun openNewActivityFromExternal() {
        val current = state.value
        if (current.access !is SpaceAccess.Authorized) return
        val today = current.today
        state.value = current.copy(
            tab = AppTab.TODAY,
            date = today,
            settingsOpen = false,
            settingsFocusNotifications = false
        )
        edit(Editor(original = null, occurrence = null, draft = Draft(date = today)))
    }

    fun openSettings(open: Boolean, focusNotifications: Boolean = false) {
        state.value = state.value.copy(
            settingsOpen = open,
            settingsFocusNotifications = open && focusNotifications,
            homeSaveError = if (open) false else state.value.homeSaveError
        )
    }

    fun changeCalendarMonth(month: YearMonth) {
        state.value = state.value.copy(calendarMonth = month)
    }

    fun setFilter(filter: AgendaFilter) {
        state.value = state.value.copy(filter = filter)
    }

    fun edit(editor: Editor?) {
        val current = state.value
        val updated = if (editor != null && editor.original == null && current.editor == null && editor.reminderMinutes == null) {
            editor.copy(reminderMinutes = current.notificationPreferences.defaultReminderMinutes)
        } else editor
        state.value = current.copy(editor = updated, saveError = false)
    }

    fun clearError() {
        state.value = state.value.copy(saveError = false, homeSaveError = false)
    }

    fun complete(entry: Entry, done: Boolean) {
        viewModelScope.launch {
            val current = state.value
            val latest = current.agenda.find(entry.id) ?: entry
            when (val result = gateway.setCompleted(latest, done)) {
                is WriteResult.Applied -> state.value = state.value.copy(saveError = false)
                is WriteResult.Conflict -> state.value = state.value.copy(
                    conflict = SyncConflict(ConflictAction.SetCompleted(latest, done), result.latest, result.reason, result.operationId),
                    saveError = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(saveError = true)
            }
        }
    }

    fun completeOccurrence(occurrence: Occurrence, done: Boolean) {
        viewModelScope.launch {
            when (val result = gateway.setOccurrenceCompleted(occurrence, done)) {
                is WriteResult.Applied -> state.value = state.value.copy(saveError = false)
                is WriteResult.Conflict -> state.value = state.value.copy(
                    conflict = SyncConflict(
                        ConflictAction.SetCompleted(occurrence.entry, done, occurrence.target()),
                        result.latest,
                        result.reason, result.operationId
                    ),
                    saveError = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(saveError = true)
            }
        }
    }

    fun requestSave() {
        val current = state.value
        val editor = current.editor ?: return
        if (editor.draft.issue != null || current.saving) return
        if (editor.isRecurringOccurrence) {
            state.value = current.copy(editor = editor.copy(pendingScopeAction = PendingScopeAction.SAVE))
        } else {
            save(EditScope.ENTIRE_SERIES)
        }
    }

    fun save(scope: EditScope = EditScope.ENTIRE_SERIES) {
        val current = state.value
        val editor = current.editor ?: return
        if (editor.draft.issue != null || current.saving) return
        state.value = current.copy(saving = true, saveError = false)
        viewModelScope.launch {
            val result = when {
                editor.original == null -> gateway.create(editor.draft)
                editor.isRecurringOccurrence && editor.occurrence != null ->
                    gateway.updateOccurrence(editor.occurrence, editor.draft, scope)
                else -> gateway.update(editor.original, editor.draft)
            }
            when (result) {
                is WriteResult.Applied -> {
                    val targetId = result.entry.id
                    gateway.setActivityReminder(targetId, editor.reminderMinutes)
                    val savedDate = editor.draft.date
                    val nextTabDate = if (current.tab == AppTab.CALENDAR) current.date else savedDate
                    state.value = state.value.copy(
                        date = nextTabDate,
                        calendarDate = savedDate ?: state.value.calendarDate,
                        calendarMonth = savedDate?.let(YearMonth::from) ?: state.value.calendarMonth,
                        editor = null,
                        conflict = null,
                        saveError = false,
                        saving = false
                    )
                }
                is WriteResult.Conflict -> state.value = state.value.copy(
                    editor = editor.copy(pendingScopeAction = null),
                    conflict = SyncConflict(
                        ConflictAction.SaveDraft(
                            editor.original ?: result.latest ?: Entry(editor.draft, Participant.FIRST),
                            if (scope == EditScope.ENTIRE_SERIES) editor.occurrence?.seriesDraft(editor.draft) ?: editor.draft
                            else editor.draft,
                            editor.occurrence?.target(scope)
                        ),
                        result.latest,
                        result.reason, result.operationId
                    ),
                    saveError = false,
                    saving = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(
                    editor = editor.copy(pendingScopeAction = null),
                    saveError = true,
                    saving = false
                )
            }
        }
    }

    fun requestDelete() {
        val current = state.value
        val editor = current.editor ?: return
        if (editor.original == null || current.saving) return
        if (editor.isRecurringOccurrence) {
            state.value = current.copy(editor = editor.copy(pendingScopeAction = PendingScopeAction.DELETE))
        } else {
            delete(EditScope.ENTIRE_SERIES)
        }
    }

    fun delete(scope: EditScope = EditScope.ENTIRE_SERIES) {
        val current = state.value
        val editor = current.editor ?: return
        val original = editor.original ?: return
        if (current.saving) return
        state.value = current.copy(saving = true, saveError = false)
        viewModelScope.launch {
            val result = if (editor.isRecurringOccurrence && editor.occurrence != null) {
                gateway.deleteOccurrence(editor.occurrence, scope)
            } else {
                gateway.delete(original)
            }
            when (result) {
                is WriteResult.Applied -> {
                    val keepDeleted = if (!editor.isRecurringOccurrence || scope == EditScope.ENTIRE_SERIES) original else null
                    state.value = state.value.copy(
                        editor = null,
                        conflict = null,
                        saveError = false,
                        saving = false,
                        lastDeleted = keepDeleted
                    )
                }
                is WriteResult.Conflict -> {
                    if (result.reason == ConflictReason.DELETED) {
                        result.operationId?.let { gateway.resolveConflict(it) }
                        state.value = state.value.copy(editor = null, conflict = null, saveError = false, saving = false)
                    } else {
                        state.value = state.value.copy(
                            editor = editor.copy(pendingScopeAction = null),
                            conflict = SyncConflict(ConflictAction.DeleteEntry(original, editor.occurrence?.target(scope)), result.latest, result.reason, result.operationId),
                            saveError = false,
                            saving = false
                        )
                    }
                }
                is WriteResult.Failed -> state.value = state.value.copy(
                    editor = editor.copy(pendingScopeAction = null),
                    saveError = true,
                    saving = false
                )
            }
        }
    }

    fun undoLastDelete() {
        val deleted = state.value.lastDeleted ?: return
        state.value = state.value.copy(lastDeleted = null)
        viewModelScope.launch {
            gateway.create(deleted.details)
        }
    }

    fun updateNotificationPreferences(prefs: NotificationPreferences) {
        viewModelScope.launch {
            gateway.updateNotificationPreferences(prefs)
        }
    }

    fun updateSinceDate(date: LocalDate?) {
        viewModelScope.launch {
            val ok = gateway.updateSinceDate(date)
            state.value = state.value.copy(homeSaveError = !ok)
        }
    }

    fun updateZoneId(zoneId: ZoneId) {
        viewModelScope.launch {
            val ok = gateway.updateZoneId(zoneId)
            state.value = state.value.copy(homeSaveError = !ok)
        }
    }

    fun updateNames(names: CoupleNames) {
        viewModelScope.launch {
            val ok = gateway.updateNames(names)
            state.value = state.value.copy(homeSaveError = !ok)
        }
    }

    fun refreshNow() {
        viewModelScope.launch {
            gateway.refreshNow()
        }
    }

    fun reapplyConflict() {
        val conflict = state.value.conflict ?: return
        if (state.value.saving || !conflict.canRetry(state.value.agenda)) return
        state.value = state.value.copy(saving = true, saveError = false)
        viewModelScope.launch {
            val target = conflict.action.target
            val latest = conflict.latest
            val action = conflict.action
            val result = when {
                latest == null || latest.isDeleted -> {
                    val draft = (action as ConflictAction.SaveDraft).draft
                    gateway.create(if (target?.scope == EditScope.THIS_ONLY) draft.copy(repeat = null) else draft)
                }
                target != null -> {
                    val occurrence = target.resolve(state.value.agenda, latest)
                    if (occurrence == null) {
                        state.value = state.value.copy(saveError = true, saving = false)
                        return@launch
                    }
                    when (action) {
                        is ConflictAction.SaveDraft -> gateway.updateOccurrence(occurrence, action.draft, target.scope)
                        is ConflictAction.SetCompleted -> gateway.setOccurrenceCompleted(occurrence, action.done)
                        is ConflictAction.DeleteEntry -> gateway.deleteOccurrence(occurrence, target.scope)
                    }
                }
                else -> when (action) {
                    is ConflictAction.SaveDraft -> gateway.update(latest, action.draft)
                    is ConflictAction.SetCompleted -> gateway.setCompleted(latest, action.done)
                    is ConflictAction.DeleteEntry -> gateway.delete(latest)
                }
            }
            if (result !is WriteResult.Failed && (result !is WriteResult.Conflict || result.operationId != null)) {
                conflict.operationId?.let { gateway.resolveConflict(it) }
            }
            state.value = state.value.copy(saving = false)
            when (result) {
                is WriteResult.Applied -> {
                    val editor = state.value.editor
                    if (action is ConflictAction.SaveDraft && editor?.original?.id == action.base.id) {
                        gateway.setActivityReminder(result.entry.id, editor.reminderMinutes)
                    }
                    val nextDate = (conflict.action as? ConflictAction.SaveDraft)?.draft?.date ?: state.value.date
                    state.value = state.value.copy(
                        date = nextDate,
                        editor = unrelatedEditor(conflict),
                        conflict = null,
                        saveError = false
                    )
                }
                is WriteResult.Conflict -> state.value = state.value.copy(
                    conflict = conflict.copy(latest = result.latest, reason = result.reason, operationId = result.operationId ?: conflict.operationId),
                    saveError = false
                )
                is WriteResult.Failed -> state.value = state.value.copy(saveError = true)
            }
        }
    }

    fun editConflictCopy() {
        val current = state.value
        val conflict = current.conflict ?: return
        val action = conflict.action as? ConflictAction.SaveDraft ?: return
        if (current.saving) return
        val copy = if (action.target?.scope == EditScope.THIS_ONLY) action.draft.copy(repeat = null) else action.draft
        state.value = current.copy(
            editor = Editor(null, draft = copy, reminderMinutes = current.editor?.reminderMinutes),
            conflict = null,
            saveError = false
        )
        conflict.operationId?.let { viewModelScope.launch { gateway.resolveConflict(it) } }
    }

    fun dismissConflict() {
        val current = state.value
        val conflict = current.conflict ?: return
        if (current.saving) return
        conflict.operationId?.let { viewModelScope.launch { gateway.resolveConflict(it) } }
        state.value = current.copy(editor = unrelatedEditor(conflict), conflict = null, saveError = false)
    }

    private fun unrelatedEditor(conflict: SyncConflict): Editor? =
        state.value.editor?.takeIf { it.original?.id != conflict.action.base.id }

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
                homeSaveError = false,
                settingsOpen = false,
                settingsFocusNotifications = false,
                tab = AppTab.TODAY,
                lastDeleted = null
            )
            gateway.signOut()
        }
    }

    override fun onCleared() {
        gateway.close()
    }
}

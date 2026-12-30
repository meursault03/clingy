package app.clingy

import app.clingy.data.AgendaGateway
import app.clingy.data.SyncDiagnostics
import app.clingy.notifications.NotificationPreferences
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedSyncTest {
    private val clock = Clock.fixed(Instant.parse("2030-01-01T12:00:00Z"), ZoneOffset.UTC)
    private val day = LocalDate.of(2030, 1, 1)

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After fun teardown() {
        Dispatchers.resetMain()
    }

    @Test fun concurrentTimeEditAndCompletionFromStaleRevisionPreservesBothChanges() {
        val server = FakeSharedServer()
        val deviceA = FakeDeviceGateway(server, clock, "uid-a", Participant.FIRST)
        val deviceB = FakeDeviceGateway(server, clock, "uid-b", Participant.SECOND)
        val modelA = AgendaModel(clock, deviceA)
        val modelB = AgendaModel(clock, deviceB)

        // Device A creates "Movie night" at 19:30 for Together
        modelA.edit(Editor(original = null, draft = Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30))))
        modelA.save()

        val seenByA = modelA.screen.value.visible.single()
        val seenByB = modelB.screen.value.visible.single()
        assertEquals("Movie night", seenByB.details.title)
        assertEquals(1L, seenByB.revision)

        // Hold B's stale snapshot (rev 1) while A edits time to 20:00 (rev 2)
        val staleB = seenByB
        modelA.edit(Editor(original = seenByA, draft = seenByA.details.copy(start = LocalTime.of(20, 0))))
        modelA.save()
        assertEquals(2L, modelA.screen.value.visible.single().revision)

        // B attempts to complete using its stale revision 1 (simulating concurrent click before push arrived)
        deviceB.pauseSync = true
        val staleResult = kotlinx.coroutines.runBlocking { deviceB.setCompleted(staleB, true) }
        assertTrue(staleResult is WriteResult.Conflict)
        val conflict = staleResult as WriteResult.Conflict
        assertEquals(ConflictReason.STALE_REVISION, conflict.reason)
        assertEquals(LocalTime.of(20, 0), conflict.latest?.details?.start)

        // Now verify through ViewModel conflict resolution without silent loss
        deviceB.pauseSync = false
        deviceB.forceStaleNextWrite = true
        modelB.complete(staleB, true)
        assertNotNull(modelB.screen.value.conflict)
        assertEquals(ConflictReason.STALE_REVISION, modelB.screen.value.conflict?.reason)

        // B reapplies completion on top of rev 2 -> rev 3 has BOTH 20:00 and completed = true
        modelB.reapplyConflict()
        assertNull(modelB.screen.value.conflict)
        val finalOnA = modelA.screen.value.visible.single()
        val finalOnB = modelB.screen.value.visible.single()
        assertEquals(3L, finalOnA.revision)
        assertEquals(LocalTime.of(20, 0), finalOnA.details.start)
        assertTrue(finalOnA.completed)
        assertEquals(finalOnA, finalOnB)
    }

    @Test fun offlineWriteSurvivesProcessDeathAndSyncsOnReconnect() {
        val server = FakeSharedServer()
        val diskB = FakeLocalDiskCache()
        val deviceA = FakeDeviceGateway(server, clock, "uid-a", Participant.FIRST)
        val deviceB1 = FakeDeviceGateway(server, clock, "uid-b", Participant.SECOND, diskB)
        val modelA = AgendaModel(clock, deviceA)
        val modelB1 = AgendaModel(clock, deviceB1)

        // Device B goes offline and creates "Movie night" at 19:30 for Together
        deviceB1.setOffline(true)
        modelB1.edit(Editor(original = null, draft = Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30))))
        modelB1.save()
        assertTrue(modelB1.screen.value.pendingSync)
        assertEquals("Movie night", modelB1.screen.value.visible.single().details.title)
        assertTrue(modelA.screen.value.visible.isEmpty())

        // Process death on Device B: old ViewModel/gateway discarded, new instance loads from local disk cache
        deviceB1.close()
        val deviceB2 = FakeDeviceGateway(server, clock, "uid-b", Participant.SECOND, diskB, startOffline = true)
        val modelB2 = AgendaModel(clock, deviceB2)
        assertTrue(modelB2.screen.value.pendingSync)
        assertEquals("Movie night", modelB2.screen.value.visible.single().details.title)

        // Device B reconnects -> queued write flushes to server and appears on Device A
        deviceB2.setOffline(false)
        assertFalse(modelB2.screen.value.pendingSync)
        assertEquals("Movie night", modelA.screen.value.visible.single().details.title)
        assertEquals(LocalTime.of(19, 30), modelA.screen.value.visible.single().details.start)
    }

    @Test fun concurrentDeleteWhileOfflineTriggersLateConflictPreservingDraft() {
        val server = FakeSharedServer()
        val diskB = FakeLocalDiskCache()
        val deviceA = FakeDeviceGateway(server, clock, "uid-a", Participant.FIRST)
        val deviceB = FakeDeviceGateway(server, clock, "uid-b", Participant.SECOND, diskB)
        val modelA = AgendaModel(clock, deviceA)
        val modelB = AgendaModel(clock, deviceB)

        modelA.edit(Editor(original = null, draft = Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30))))
        modelA.save()
        val entryB = modelB.screen.value.visible.single()

        // Device B goes offline and edits title to "Cinema night"
        deviceB.setOffline(true)
        modelB.edit(Editor(original = entryB, draft = entryB.details.copy(title = "Cinema night")))
        modelB.save()
        assertTrue(modelB.screen.value.pendingSync)

        // Meanwhile Device A deletes the activity online
        val entryA = modelA.screen.value.visible.single()
        modelA.edit(Editor(original = entryA, draft = entryA.details))
        modelA.delete()
        assertTrue(modelA.screen.value.visible.isEmpty())

        // Device B reconnects -> server rejects queued update because item was deleted; draft is restored!
        deviceB.setOffline(false)
        val conflict = modelB.screen.value.conflict
        assertNotNull(conflict)
        assertEquals(ConflictReason.DELETED, conflict?.reason)
        assertEquals("Cinema night", modelB.screen.value.editor?.draft?.title)

        // Device B chooses to recreate as new activity -> both devices see "Cinema night"
        modelB.reapplyConflict()
        assertNull(modelB.screen.value.conflict)
        assertEquals("Cinema night", modelA.screen.value.visible.single().details.title)
        assertEquals("Cinema night", modelB.screen.value.visible.single().details.title)
    }

    @Test fun deniedUserAndSignOutHideAllAgendaData() {
        val server = FakeSharedServer()
        val deviceA = FakeDeviceGateway(server, clock, "uid-a", Participant.FIRST)
        val modelA = AgendaModel(clock, deviceA)
        modelA.edit(Editor(original = null, draft = Draft("Movie night", Participant.TOGETHER, day, LocalTime.of(19, 30))))
        modelA.save()
        assertEquals(1, modelA.screen.value.visible.size)

        // Third unauthorized user gets SpaceAccess.Denied and zero entries
        val intruderGateway = FakeDeviceGateway(server, clock, "uid-intruder", Participant.FIRST)
        val intruderModel = AgendaModel(clock, intruderGateway)
        assertEquals(SpaceAccess.Denied, intruderModel.screen.value.access)
        assertTrue(intruderModel.screen.value.agenda.entries.isEmpty())

        // Authorized user signs out -> all visible agenda data cleared
        modelA.signOut()
        assertEquals(SpaceAccess.SignedOut, modelA.screen.value.access)
        assertTrue(modelA.screen.value.agenda.entries.isEmpty())
    }
}

private class FakeLocalDiskCache {
    var cachedEntries: List<Entry> = emptyList()
    val pendingQueue: MutableList<Pair<Entry, ConflictAction?>> = mutableListOf()
}

private class FakeSharedServer {
    private val allowedUids = setOf("uid-a", "uid-b")
    private val entries = linkedMapOf<UUID, Entry>()
    private val listeners = mutableListOf<() -> Unit>()

    fun isAllowed(uid: String) = uid in allowedUids
    fun all(): List<Entry> = entries.values.toList()
    fun get(id: UUID): Entry? = entries[id]

    fun subscribe(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    fun create(uid: String, entry: Entry): WriteResult {
        if (!isAllowed(uid)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (entries.containsKey(entry.id)) return WriteResult.Conflict(entries[entry.id], ConflictReason.STALE_REVISION)
        val stored = entry.copy(pending = false)
        entries[stored.id] = stored
        notifyListeners()
        return WriteResult.Applied(stored, pending = false)
    }

    fun conditionalWrite(uid: String, expectedRevision: Long, candidate: Entry): WriteResult {
        if (!isAllowed(uid)) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val current = entries[candidate.id]
        if (current == null || current.isDeleted || current.revision != expectedRevision) {
            return WriteResult.Conflict(current, conflictReasonFor(current))
        }
        val stored = candidate.copy(pending = false)
        entries[stored.id] = stored
        notifyListeners()
        return WriteResult.Applied(stored, pending = false)
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it() }
    }
}

private class FakeDeviceGateway(
    private val server: FakeSharedServer,
    private val clock: Clock,
    private val uid: String,
    private val member: Participant,
    private val disk: FakeLocalDiskCache = FakeLocalDiskCache(),
    startOffline: Boolean = false
) : AgendaGateway {
    private var offline: Boolean = startOffline
    var pauseSync: Boolean = false
    var forceStaleNextWrite: Boolean = false
    private val allowed = server.isAllowed(uid)
    private var unsubscribe: (() -> Unit)? = null

    private val state = MutableStateFlow(initialSnapshot())
    override val snapshots: StateFlow<SyncSnapshot> = state.asStateFlow()

    override val home: StateFlow<HomeSpace> = MutableStateFlow(HomeSpace()).asStateFlow()
    override val diagnostics: StateFlow<SyncDiagnostics> = MutableStateFlow(SyncDiagnostics()).asStateFlow()
    override val notificationPreferences: StateFlow<NotificationPreferences> =
        MutableStateFlow(NotificationPreferences()).asStateFlow()
    override val activityReminders: StateFlow<Map<UUID, Int>> = MutableStateFlow(emptyMap<UUID, Int>()).asStateFlow()

    private val conflicts = MutableSharedFlow<SyncConflict>(extraBufferCapacity = 8)
    override val lateConflicts: SharedFlow<SyncConflict> = conflicts.asSharedFlow()

    init {
        if (allowed) {
            unsubscribe = server.subscribe {
                if (!offline && !pauseSync) emitMerged()
            }
            if (!offline) emitMerged()
        }
    }

    private fun initialSnapshot(): SyncSnapshot {
        if (!allowed) return SyncSnapshot(SpaceAccess.Denied)
        val merged = mergedEntries()
        return SyncSnapshot(
            access = SpaceAccess.Authorized(member),
            agenda = Agenda(merged),
            offline = offline,
            pendingSync = disk.pendingQueue.isNotEmpty()
        )
    }

    fun setOffline(value: Boolean) {
        offline = value
        if (!offline && allowed) {
            val queued = disk.pendingQueue.toList()
            disk.pendingQueue.clear()
            for ((candidate, action) in queued) {
                val res = if (action == null) {
                    server.create(uid, candidate)
                } else {
                    server.conditionalWrite(uid, action.base.revision, candidate)
                }
                if (res is WriteResult.Conflict && action != null) {
                    conflicts.tryEmit(SyncConflict(action, res.latest, res.reason))
                }
            }
            emitMerged()
        } else if (allowed) {
            emitMerged()
        }
    }

    private fun mergedEntries(): List<Entry> {
        val base = if (offline) disk.cachedEntries else server.all().also { disk.cachedEntries = it }
        val byId = base.associateBy { it.id }.toMutableMap()
        for ((pending, _) in disk.pendingQueue) {
            byId[pending.id] = pending.copy(pending = true)
        }
        return byId.values.toList()
    }

    private fun emitMerged() {
        if (!allowed || state.value.access is SpaceAccess.SignedOut) return
        state.value = SyncSnapshot(
            access = SpaceAccess.Authorized(member),
            agenda = Agenda(mergedEntries()),
            offline = offline,
            pendingSync = disk.pendingQueue.isNotEmpty()
        )
    }

    override suspend fun create(draft: Draft): WriteResult {
        if (!allowed) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val entry = Entry(draft.copy(title = draft.title.trim()), member, revision = 1L, updatedAt = clock.instant(), pending = offline)
        if (offline) {
            disk.pendingQueue += entry to null
            emitMerged()
            return WriteResult.Applied(entry, pending = true)
        }
        return server.create(uid, entry)
    }

    override suspend fun update(base: Entry, draft: Draft): WriteResult {
        if (!allowed) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        if (draft.issue != null) return WriteResult.Failed(FailureReason.INVALID)
        val expected = if (forceStaleNextWrite) { forceStaleNextWrite = false; base.revision - 1 } else base.revision
        val next = base.copy(details = draft.copy(title = draft.title.trim()), revision = base.nextRevision(), updatedAt = clock.instant(), pending = offline)
        val action = ConflictAction.SaveDraft(base, draft)
        if (offline) {
            disk.pendingQueue += next to action
            emitMerged()
            return WriteResult.Applied(next, pending = true)
        }
        return server.conditionalWrite(uid, expected, next)
    }

    override suspend fun setCompleted(base: Entry, done: Boolean): WriteResult {
        if (!allowed) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val expected = if (forceStaleNextWrite) { forceStaleNextWrite = false; 1L } else base.revision
        val next = base.copy(completed = done, revision = base.nextRevision(), updatedAt = clock.instant(), pending = offline)
        val action = ConflictAction.SetCompleted(base, done)
        if (offline) {
            disk.pendingQueue += next to action
            emitMerged()
            return WriteResult.Applied(next, pending = true)
        }
        return server.conditionalWrite(uid, expected, next)
    }

    override suspend fun delete(base: Entry): WriteResult {
        if (!allowed) return WriteResult.Failed(FailureReason.UNAUTHORIZED)
        val now = clock.instant()
        val next = base.copy(deletedAt = now, revision = base.nextRevision(), updatedAt = now, pending = offline)
        val action = ConflictAction.DeleteEntry(base)
        if (offline) {
            disk.pendingQueue += next to action
            emitMerged()
            return WriteResult.Applied(next, pending = true)
        }
        return server.conditionalWrite(uid, base.revision, next)
    }

    override suspend fun signInWithGoogleIdToken(idToken: String): SpaceAccess = state.value.access

    override suspend fun signOut() {
        unsubscribe?.invoke()
        unsubscribe = null
        disk.cachedEntries = emptyList()
        disk.pendingQueue.clear()
        state.value = SyncSnapshot(SpaceAccess.SignedOut)
    }

    override fun close() {
        unsubscribe?.invoke()
        unsubscribe = null
    }
}

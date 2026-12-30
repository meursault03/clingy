package app.clingy

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.clingy.data.PendingWrite
import app.clingy.data.WidgetSnapshotStore
import app.clingy.schedule.*
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Run each phase in a fresh instrumentation process on an isolated emulator. */
class RecoveryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restart() {
        val phase = InstrumentationRegistry.getArguments().getString("recoveryPhase")
        assumeTrue(phase in listOf("write", "recover", "resolve"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val options = FirebaseOptions.Builder().setProjectId("demo-clingy")
            .setApplicationId("1:123:android:demo").setApiKey("demo-only").build()
        val app = FirebaseApp.initializeApp(context, options, "recovery-test")
        val db = FirebaseFirestore.getInstance(app)
        db.useEmulator("127.0.0.1", 18080)
        runBlocking { db.disableNetwork().await() }
        val ref = db.collection("activities").document("restart-test")
        val date = LocalDate.of(2030, 1, 1)
        val draft = Draft("Offline", date = date, repeat = RecurrenceRule(RecurrenceFrequency.DAILY))
        val target = OccurrenceTarget(date.plusDays(2), EditScope.THIS_ONLY)
        compose.setContent { DeviceTheme { choice, select -> ThemePicker(choice, select) } }
        if (phase == "write") {
            compose.onNodeWithText("Dark").performClick().assertIsSelected()
            val entry = Entry(draft, Participant.FIRST)
            runBlocking {
                WidgetSnapshotStore.removePendingWrite(context, "delete")
                WidgetSnapshotStore.removePendingWrite(context, "edit")
            }
            val task = ref.set(mapOf("revision" to 1))
            runBlocking {
                assertTrue(ref.get(Source.CACHE).await().metadata.hasPendingWrites())
                assertFalse(task.isComplete)
            }
            val exception = SeriesException(entry.id, target.date, skipped = true)
            runBlocking {
                WidgetSnapshotStore.savePendingWrite(context, PendingWrite("delete",
                    ConflictAction.DeleteEntry(entry, target), entry, exception))
                WidgetSnapshotStore.savePendingWrite(context, PendingWrite("edit",
                    ConflictAction.SaveDraft(entry, draft.copy(title = "Edited"), target), entry.copy(revision = 2)))
            }
        } else {
            compose.onNodeWithText("Dark").assertIsSelected()
            runBlocking {
                if (phase == "recover") {
                    assertTrue(ref.get(Source.CACHE).await().metadata.hasPendingWrites())
                    db.enableNetwork().await()
                    // An unauthenticated write must roll back under the repository's emulator rules.
                    withTimeout(20000) { db.waitForPendingWrites().await() }
                    assertTrue(ref.parent.get(Source.CACHE).await().isEmpty)
                }
                val writes = WidgetSnapshotStore.pendingWrites(context)
                assertEquals(2, writes.size)
                val deletion = writes.first()
                assertEquals(target, deletion.action.target)
                val agenda = Agenda(listOf(deletion.action.base))
                assertFalse(deletion.confirmedBy(agenda))
                assertTrue(deletion.confirmedBy(agenda.upsertException(requireNotNull(deletion.exception))))
                val saved = writes.last().action as ConflictAction.SaveDraft
                assertEquals(draft.copy(title = "Edited"), saved.draft)
                assertEquals(target, saved.target)
                if (phase == "resolve") {
                    writes.forEach { WidgetSnapshotStore.removePendingWrite(context, it.operationId) }
                    assertTrue(WidgetSnapshotStore.pendingWrites(context).isEmpty())
                }
            }
        }
    }
}

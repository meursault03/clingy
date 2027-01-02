package app.clingy

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.companions.InteractionDestination
import app.clingy.companions.unreadPartnerGestureCount
import app.clingy.notifications.AgendaNotice
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Agenda
import app.clingy.schedule.Draft
import app.clingy.schedule.Participant
import app.clingy.schedule.SpaceAccess
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class InteractionPresentationTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("America/Fortaleza")
    private val now = Instant.parse("2030-05-10T15:00:00Z")
    private val today = LocalDate.of(2030, 5, 10)
    private val clock = Clock.fixed(now, zone)

    @Test
    fun allGestureKindsExposeThreeDeterministicReachableVariations() {
        for (kind in GestureKind.entries) {
            val messages = mutableSetOf<String>()
            var attempt = 0
            while (messages.size < 3 && attempt < 200) {
                val seed = "gesture:${UUID(0L, attempt.toLong())}"
                val task = if (kind == GestureKind.CHEER) "Morning run" else null
                val first = gestureInteractionCopy(context, kind, GestureActor.PARTNER, "Bia", task, seed)
                val second = gestureInteractionCopy(context, kind, GestureActor.PARTNER, "Bia", task, seed)
                assertEquals("Copy must be deterministic for seed $seed", first.message, second.message)
                assertTrue(first.message.contains("Bia"))
                if (task != null) assertTrue(first.message.contains(task))
                messages += first.message
                attempt++
            }
            assertEquals("Expected 3 distinct variations for $kind, got $messages", 3, messages.size)
        }
        val fallback = gestureInteractionCopy(context, null, GestureActor.PARTNER, "Bia", seed = "legacy-1")
        assertTrue(fallback.message.contains("Bia"))
        assertEquals(InteractionDestination.US, fallback.destination)
    }

    @Test
    fun cheerRoutesToTodayAndUsesSameCopyAsPush() {
        val agenda = Agenda().save(Draft("Buy flowers", Participant.FIRST, today))
        val entry = agenda.entries.single()
        val event = GestureEvent(
            id = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            from = GestureActor.PARTNER,
            kind = GestureKind.CHEER,
            occurrenceRef = "${entry.id}:$today",
            createdAt = now.minusSeconds(120)
        )
        val inApp = gestureInteractionCopy(context, event, "Bia", agenda)
        val push = gestureInteractionCopy(context, event.kind, GestureActor.PARTNER, "Bia", "Buy flowers", event.stableEventId())
        assertEquals(push.message, inApp.message)
        assertEquals(InteractionDestination.TODAY, inApp.destination)
        assertTrue(inApp.message.contains("Buy flowers"))
    }

    @Test
    fun relativeTimestampsFormatAcrossRanges() {
        assertEquals("Just now", formatRelativeTimestamp(context, now.minusSeconds(20), now, zone))
        assertEquals("5 min ago", formatRelativeTimestamp(context, now.minusSeconds(300), now, zone))
        assertEquals("2 h ago", formatRelativeTimestamp(context, now.minusSeconds(7200), now, zone))
        assertEquals("Yesterday", formatRelativeTimestamp(context, now.minusSeconds(86_400), now, zone))
        assertEquals("May 1", formatRelativeTimestamp(context, Instant.parse("2030-05-01T15:00:00Z"), now, zone))
    }

    @Test
    fun usScreenRendersRecentMomentsAndMarkAllRead() {
        val hug = GestureEvent(
            id = UUID.fromString("00000000-0000-0000-0000-000000000001"),
            from = GestureActor.PARTNER,
            kind = GestureKind.HUG,
            createdAt = now.minusSeconds(180)
        )
        val selfPoke = GestureEvent(
            id = UUID.fromString("00000000-0000-0000-0000-000000000002"),
            from = GestureActor.SELF,
            kind = GestureKind.POKE,
            createdAt = now.minusSeconds(60)
        )
        val screen = Screen(
            access = SpaceAccess.Authorized(Participant.FIRST),
            agenda = Agenda(),
            today = today,
            home = HomeSpace(sinceDate = today.minusDays(10), zoneId = zone, names = CoupleNames("Sam", "Bia")),
            gestures = listOf(hug, selfPoke),
            seenGestureIds = setOf(selfPoke.id)
        )
        assertEquals(1, unreadPartnerGestureCount(screen.gestures, screen.seenGestureIds))
        var marked: Collection<UUID> = emptyList()
        compose.setContent {
            ClingyTheme(darkTheme = false) {
                UsScreen(
                    screen = screen,
                    clock = clock,
                    onUpdateSinceDate = {},
                    onRefreshNow = {},
                    onOpenSettings = {},
                    onAcknowledgeReactions = { marked = it }
                )
            }
        }
        compose.onNodeWithText("Recent moments").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(gestureInteractionCopy(context, hug, "Bia").message, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("3 min ago", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Mark read").performScrollTo().performClick()
        assertEquals(listOf(hug.id), marked)
    }

    @Test
    fun todayShowsUnreadDotOnlyWhenPartnerMomentIsUnread() {
        val hug = GestureEvent(UUID.randomUUID(), GestureActor.PARTNER, GestureKind.HUG, createdAt = now)
        val unreadScreen = Screen(
            access = SpaceAccess.Authorized(Participant.FIRST),
            agenda = Agenda(),
            today = today,
            home = HomeSpace(zoneId = zone, names = CoupleNames("Sam", "Bia")),
            gestures = listOf(hug),
            seenGestureIds = emptySet()
        )
        compose.setContent {
            ClingyTheme(darkTheme = false) {
                Today(screen = unreadScreen, show = {}, edit = {}, complete = { _, _ -> }, clock = clock)
            }
        }
        compose.onNodeWithContentDescription("New moments", useUnmergedTree = true).assertExists()
    }

    @Test
    fun pushCopyHelpersNeverReturnGenericBodyText() {
        val genericBodies = setOf("Open clingy to see details", "Tap to open clingy")
        for (kind in GestureKind.entries) {
            val copy = affectionPushCopy(context, kind, "Bia", if (kind == GestureKind.CHEER) "Run" else null, "seed-1")
            assertFalse("Unexpected generic body for $kind: ${copy.body}", copy.body in genericBodies)
            assertTrue(copy.body.contains("Bia"))
        }
        val nullKindCopy = affectionPushCopy(context, null, "Bia", null, "seed-null")
        assertFalse(nullKindCopy.body in genericBodies)
        assertTrue(nullKindCopy.body.contains("Bia"))

        for (notice in AgendaNotice.entries) {
            for (title in listOf("Doctor", null, "   ")) {
                val copy = agendaChangePushCopy(context, notice, "Bia", title)
                assertFalse("Unexpected generic title for $notice/$title: ${copy.title}", copy.title in genericBodies)
                assertFalse("Unexpected generic body for $notice/$title: ${copy.body}", copy.body in genericBodies)
                assertTrue(copy.body.contains("Bia"))
                if (!title.isNullOrBlank()) assertTrue(copy.body.contains(title))
            }
        }
    }
}

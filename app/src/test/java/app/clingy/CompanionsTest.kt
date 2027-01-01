package app.clingy

import app.clingy.companions.CompanionMood
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureEvent
import app.clingy.companions.GestureKind
import app.clingy.companions.cheeredOccurrenceRefs
import app.clingy.companions.isSleepingActive
import app.clingy.companions.resolveCompanionState
import app.clingy.data.LocalAgendaGateway
import app.clingy.schedule.Agenda
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionsTest {
    private val zone = ZoneId.of("America/Fortaleza") // UTC-3

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After fun teardown() {
        Dispatchers.resetMain()
    }

    @Test fun sleepingWindowRespectsCoupleTimezoneAndMorningWake() {
        // 23:00 local (02:00 UTC next day) -> sleeps until 07:00 local (10:00 UTC)
        val goodnight = Instant.parse("2030-01-10T02:00:00Z")
        assertTrue(isSleepingActive(goodnight, Instant.parse("2030-01-10T02:00:00Z"), zone))
        assertTrue(isSleepingActive(goodnight, Instant.parse("2030-01-10T09:59:59Z"), zone))
        assertFalse(isSleepingActive(goodnight, Instant.parse("2030-01-10T10:00:00Z"), zone))
        assertFalse(isSleepingActive(goodnight, Instant.parse("2030-01-10T01:59:59Z"), zone))

        // 01:30 local (04:30 UTC) -> sleeps until 07:00 same local morning (10:00 UTC)
        val lateNight = Instant.parse("2030-01-10T04:30:00Z")
        assertTrue(isSleepingActive(lateNight, Instant.parse("2030-01-10T08:00:00Z"), zone))
        assertFalse(isSleepingActive(lateNight, Instant.parse("2030-01-10T10:00:00Z"), zone))
    }

    @Test fun resolveCompanionStateHandlesWakeNoReplayAndStaleWindow() {
        val now = Instant.parse("2030-01-10T05:00:00Z") // 02:00 local
        val goodnightId = UUID.randomUUID()
        val hugId = UUID.randomUUID()
        val oldPokeId = UUID.randomUUID()

        val goodnight = GestureEvent(goodnightId, GestureActor.PARTNER, GestureKind.GOODNIGHT, createdAt = now.minusSeconds(120))
        val stateSleeping = resolveCompanionState(listOf(goodnight), emptySet(), now, zone)
        assertEquals(CompanionMood.SLEEPING, stateSleeping.mood)
        assertEquals(goodnight.createdAt, stateSleeping.sleepingSince)
        assertEquals(goodnightId, stateSleeping.activeReaction?.id)

        // Marking seen prevents replay on reconnect / redelivery
        val afterSeen = resolveCompanionState(listOf(goodnight), setOf(goodnightId), now, zone)
        assertEquals(CompanionMood.SLEEPING, afterSeen.mood)
        assertNull(afterSeen.activeReaction)

        // Newer interaction wakes the duo
        val hug = GestureEvent(hugId, GestureActor.SELF, GestureKind.HUG, createdAt = now.minusSeconds(30))
        val woken = resolveCompanionState(listOf(goodnight, hug), setOf(goodnightId, hugId), now, zone)
        assertEquals(CompanionMood.IDLE, woken.mood)
        assertNull(woken.sleepingSince)

        // Stale historical partner gesture older than reactionMaxAgeSeconds never replays
        val oldPoke = GestureEvent(oldPokeId, GestureActor.PARTNER, GestureKind.POKE, createdAt = now.minusSeconds(3600))
        val withOld = resolveCompanionState(listOf(oldPoke), emptySet(), now, zone, reactionMaxAgeSeconds = 900L)
        assertNull(withOld.activeReaction)
        assertEquals(oldPokeId, withOld.latestPartnerGesture?.id)
    }

    @Test fun cheerValidationAndGroupingByOccurrenceRef() {
        val invalidCheer = GestureEvent(UUID.randomUUID(), GestureActor.SELF, GestureKind.CHEER, occurrenceRef = null, createdAt = Instant.EPOCH)
        val validSelf = GestureEvent(UUID.randomUUID(), GestureActor.SELF, GestureKind.CHEER, occurrenceRef = "a:2030-01-10", createdAt = Instant.EPOCH)
        val validPartner = GestureEvent(UUID.randomUUID(), GestureActor.PARTNER, GestureKind.CHEER, occurrenceRef = "a:2030-01-10", createdAt = Instant.EPOCH)
        assertFalse(invalidCheer.isValid())
        assertTrue(validSelf.isValid())

        val map = cheeredOccurrenceRefs(listOf(invalidCheer, validSelf, validPartner))
        assertEquals(setOf(GestureActor.SELF, GestureActor.PARTNER), map["a:2030-01-10"])
    }

    @Test fun confirmedDuoActionsPlayOnceAfterIncomingReactions() {
        val clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
        val gateway = LocalAgendaGateway(clock, Agenda())
        val model = AgendaModel(clock, gateway)
        val poke = GestureEvent(UUID.randomUUID(), GestureActor.PARTNER, GestureKind.POKE, createdAt = clock.instant())
        gateway.receivePartnerGesture(poke)
        model.sendGesture(GestureKind.HUG)
        assertEquals(poke, model.screen.value.duoReaction(null))
        model.acknowledgeReaction(poke.id)
        var played: UUID? = null
        for (kind in listOf(GestureKind.HUG, GestureKind.POKE, GestureKind.POKE, GestureKind.SURPRISE, GestureKind.GOODNIGHT)) {
            if (kind != GestureKind.HUG) model.sendGesture(kind)
            val reaction = requireNotNull(model.screen.value.duoReaction(played))
            assertEquals(kind, reaction.kind)
            played = reaction.id
            assertNull(model.screen.value.duoReaction(played))
        }
        model.sendGesture(GestureKind.CHEER, "a:2030-01-10")
        assertNull(model.screen.value.duoReaction(played))
    }

    @Test fun agendaModelSendAcknowledgeAndIdempotentRetry() {
        val now = Instant.parse("2030-01-10T15:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val gateway = LocalAgendaGateway(clock, Agenda())
        val model = AgendaModel(clock, gateway)

        val retryId = UUID.randomUUID()
        model.sendGesture(GestureKind.HUG, id = retryId)
        model.sendGesture(GestureKind.HUG, id = retryId)
        assertEquals(1, model.screen.value.gestures.size)
        assertEquals(GestureKind.HUG, model.screen.value.lastSentGesture?.kind)
        assertTrue(retryId in model.screen.value.seenGestureIds)

        // Incoming partner poke triggers activeReaction once
        val partnerPoke = GestureEvent(UUID.randomUUID(), GestureActor.PARTNER, GestureKind.POKE, createdAt = now)
        gateway.receivePartnerGesture(partnerPoke)
        assertNotNull(model.screen.value.companionState.activeReaction)
        assertEquals(partnerPoke.id, model.screen.value.companionState.activeReaction?.id)

        // Acknowledge marks seen and prevents replay even if redelivered
        model.acknowledgeReaction(partnerPoke.id)
        gateway.receivePartnerGesture(partnerPoke)
        assertNull(model.screen.value.companionState.activeReaction)
    }
}

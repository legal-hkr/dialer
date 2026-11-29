package sh.hnet.dialer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The in-call screen's rules (SPEC §4.3, §10.3, §13.3), row by row. */
class InCallScreenTest {
    private val earpiece = AudioRoute("e", RouteType.EARPIECE, "Earpiece")
    private val speaker = AudioRoute("s", RouteType.SPEAKER, "Speaker")
    private val buds = AudioRoute("b", RouteType.BLUETOOTH, "Pixel Buds Pro")
    private val twoRoutes = AudioState(listOf(earpiece, speaker), earpiece)

    private fun call(phase: CallPhase, id: Long = 1, hold: Boolean = true, emergency: Boolean = false, end: EndReason? = null, connectedAt: Long = 0, endedAt: Long = 0) =
        CallModel(id, phase, "+48601234567", supportsHold = hold, canHold = hold, emergency = emergency, end = end, connectedAt = connectedAt, endedAt = endedAt)

    private fun layout(vararg calls: CallModel, audio: AudioState = twoRoutes, canAdd: Boolean = true) = InCallScreen.of(calls.toList(), audio, muted = false, canAddCall = canAdd)!!

    private fun InCallLayout.tile(tile: Tile) = tiles.firstOrNull { it.tile == tile }

    @Test
    fun dialingAllowsMuteKeypadAndSpeakerOnly() {
        val dialing = layout(call(CallPhase.DIALING))
        assertEquals(StateLine.Dialing, dialing.state)
        assertTrue(dialing.tile(Tile.MUTE)!!.enabled)
        assertTrue(dialing.tile(Tile.KEYPAD)!!.enabled)
        assertTrue(dialing.tile(Tile.AUDIO)!!.enabled)
        assertFalse(dialing.tile(Tile.HOLD)!!.enabled)
        assertFalse(dialing.tile(Tile.ADD_CALL)!!.enabled)
        assertTrue(dialing.endEnabled)
        assertNull(dialing.finishAfterMs)
    }

    @Test
    fun activeShowsTheRunningTimeAndAllItCanDo() {
        val active = layout(call(CallPhase.ACTIVE, connectedAt = 1000))
        assertEquals(StateLine.Running(1000), active.state)
        assertEquals(listOf(Tile.MUTE, Tile.KEYPAD, Tile.AUDIO, Tile.HOLD, Tile.ADD_CALL), active.tiles.map { it.tile })
        assertTrue(active.tiles.all { it.enabled })
        // Add call waits for Telecom
        assertFalse(layout(call(CallPhase.ACTIVE), canAdd = false).tile(Tile.ADD_CALL)!!.enabled)
    }

    @Test
    fun aCallThatCanNeverBeHeldHasNoHoldTile() {
        assertNull(layout(call(CallPhase.ACTIVE, hold = false)).tile(Tile.HOLD))
    }

    @Test
    fun heldChecksHold() {
        val held = layout(call(CallPhase.HOLDING))
        assertEquals(StateLine.OnHold, held.state)
        assertTrue(held.tile(Tile.HOLD)!!.checked)
        assertTrue(held.tile(Tile.HOLD)!!.enabled)
    }

    @Test
    fun anEmergencyCallHasSpeakerKeypadAndMuteOnly() {
        val emergency = layout(call(CallPhase.ACTIVE, emergency = true))
        assertEquals(Layout.EMERGENCY, emergency.layout)
        assertEquals(listOf(Tile.AUDIO, Tile.KEYPAD, Tile.MUTE), emergency.tiles.map { it.tile })
        // Its normal end stays in its own layout; a failure gets the card
        assertEquals(Layout.EMERGENCY, layout(call(CallPhase.DISCONNECTED, emergency = true, end = EndReason(2, null, null))).layout)
        assertEquals(Layout.FAILED, layout(call(CallPhase.DISCONNECTED, emergency = true, end = EndReason(1, "Error", null))).layout)
    }

    @Test
    fun aCallRingingWhileAnotherGoesOnIsCallWaiting() {
        val active = call(CallPhase.ACTIVE, id = 1)
        val ringing = call(CallPhase.RINGING, id = 2)
        val waiting = layout(active, ringing)
        assertEquals(Layout.WAITING, waiting.layout)
        assertEquals(2L, waiting.call.id)
        assertEquals(1L, waiting.other?.id)
        assertTrue(waiting.holdAndAnswer)
        // A call that can't be held would end on answering: only End and answer
        assertFalse(layout(call(CallPhase.ACTIVE, id = 1, hold = false), ringing).holdAndAnswer)
        // One already held and one active: a second hold is more than the line keeps
        val held = call(CallPhase.HOLDING, id = 3)
        val two = layout(held, active, ringing)
        assertEquals(1L, two.other?.id)
        assertFalse(two.holdAndAnswer)
        // A held call alone can stay held while the new one is answered
        assertTrue(layout(held, ringing).holdAndAnswer)
        // A call already ending is no call going on: the new one rings alone
        assertEquals(Layout.INCOMING, layout(call(CallPhase.DISCONNECTING, id = 1), ringing).layout)
    }

    @Test
    fun theBoardOfACallNoScreenShowsHasEveryControlOff() {
        val board = InCallScreen.noScreen(since = 5_000, number = "112")
        assertEquals(Layout.EMERGENCY, board.layout)
        assertEquals(StateLine.Running(5_000), board.state)
        assertEquals(listOf(Tile.AUDIO, Tile.KEYPAD, Tile.MUTE), board.tiles.map { it.tile })
        assertTrue(board.tiles.none { it.enabled })
        assertFalse(board.endEnabled)
        assertNull(board.finishAfterMs)
    }

    @Test
    fun endingDisablesEverything() {
        val ending = layout(call(CallPhase.DISCONNECTING))
        assertEquals(StateLine.Ending, ending.state)
        assertTrue(ending.tiles.none { it.enabled })
        assertFalse(ending.endEnabled)
    }

    @Test
    fun aNormalEndShowsTheLengthAndClosesAfterAMoment() {
        val ended = layout(call(CallPhase.DISCONNECTED, end = EndReason(2, null, null), connectedAt = 1_000, endedAt = 401_000))
        assertEquals(Layout.CALL, ended.layout)
        assertEquals(StateLine.Ended(400), ended.state)
        assertEquals(InCallScreen.ENDED_MS, ended.finishAfterMs)
        assertTrue(ended.tiles.none { it.enabled })
        // Never connected: no length
        assertEquals(StateLine.Ended(null), layout(call(CallPhase.DISCONNECTED, end = EndReason(4, null, null))).state)
    }

    @Test
    fun busyAndErrorsAreFailuresAndOtherOnlyWithALabel() {
        val busy = layout(call(CallPhase.DISCONNECTED, end = EndReason(7, "Busy", "The number you called is busy.")))
        assertEquals(Layout.FAILED, busy.layout)
        assertEquals(InCallScreen.FAILED_MS, busy.finishAfterMs)
        assertTrue(InCallScreen.isFailure(EndReason(1, null, null)))
        assertTrue(InCallScreen.isFailure(EndReason(8, null, null)))
        assertTrue(InCallScreen.isFailure(EndReason(9, "Network error", null)))
        assertFalse(InCallScreen.isFailure(EndReason(9, null, null)))
        // Local, remote, canceled, missed, rejected, answered elsewhere: normal ends
        for (code in listOf(2, 3, 4, 5, 6, 11, 12, 0)) assertFalse("$code", InCallScreen.isFailure(EndReason(code, "x", null)))
    }

    @Test
    fun theScreenIsAboutTheCallBeingPlacedThenTheActiveOne() {
        val active = call(CallPhase.ACTIVE, id = 1)
        val dialing = call(CallPhase.DIALING, id = 2)
        val held = call(CallPhase.HOLDING, id = 3)
        assertEquals(2L, InCallScreen.primary(listOf(active, dialing))?.id)
        assertEquals(1L, InCallScreen.primary(listOf(held, active))?.id)
        // A live call before an ended one
        assertEquals(1L, InCallScreen.primary(listOf(call(CallPhase.DISCONNECTED, id = 4, endedAt = 9), active))?.id)
        assertNull(InCallScreen.of(emptyList(), twoRoutes, false, true))
    }

    @Test
    fun aRingingCallShowsTheIncomingLayout() {
        assertEquals(Layout.INCOMING, layout(call(CallPhase.RINGING)).layout)
        // An ended call still on the screen is no call going on
        assertEquals(Layout.INCOMING, layout(call(CallPhase.DISCONNECTED, id = 4, end = EndReason(3, null, null), endedAt = 9), call(CallPhase.RINGING, id = 5)).layout)
    }

    @Test
    fun runningTimeFormat() {
        assertEquals("00:07", InCallScreen.time(7))
        assertEquals("02:14", InCallScreen.time(134))
        assertEquals("1:02:14", InCallScreen.time(3734))
    }

    @Test
    fun twoRoutesToggleTheSpeakerMoreOpenAMenu() {
        assertFalse(twoRoutes.menu)
        assertEquals(speaker, twoRoutes.toggleTarget())
        assertEquals(earpiece, twoRoutes.copy(current = speaker).toggleTarget())
        assertTrue(twoRoutes.copy(current = speaker).checked)
        val three = AudioState(listOf(earpiece, speaker, buds), buds)
        assertTrue(three.menu)
        // On whenever the sound isn't in the earpiece
        assertTrue(three.checked)
        assertFalse(three.copy(current = earpiece).checked)
    }

    @Test
    fun aSecondCallThatFailedShowsItsCardBeforeTheHeldOne() {
        val held = call(CallPhase.HOLDING, id = 1)
        val busy = call(CallPhase.DISCONNECTED, id = 2, end = EndReason(7, "Busy", null), endedAt = 5)
        assertEquals(2L, InCallScreen.primary(listOf(held, busy))?.id)
        assertEquals(Layout.FAILED, layout(held, busy).layout)
        // Once dismissed, the held call is back
        assertEquals(1L, InCallScreen.primary(listOf(held))?.id)
    }

    @Test
    fun aCallEndAndAnswerIsAnsweringIsNoRingingScreenAgain() {
        // The call going on is ending: without the mark the ringing call would ring alone, its slider live
        val ending = call(CallPhase.DISCONNECTING, id = 1)
        val ringing = call(CallPhase.RINGING, id = 2)
        assertEquals(Layout.INCOMING, layout(ending, ringing).layout)
        val answering = layout(ending, ringing.copy(answering = true))
        assertEquals(Layout.CALL, answering.layout)
        assertEquals(2L, answering.call.id)
        assertEquals(StateLine.Incoming, answering.state)
        assertTrue(answering.tiles.none { it.enabled })
        assertTrue(answering.endEnabled)
        // A held third call keeps its row
        assertEquals(3L, layout(call(CallPhase.HOLDING, id = 3), ending, ringing.copy(answering = true)).held?.id)
    }

    @Test
    fun twoCallsShowTheHeldOneOverTheActiveWithSwapAndMerge() {
        val held = call(CallPhase.HOLDING, id = 1)
        val active = call(CallPhase.ACTIVE, id = 2).copy(canMerge = true)
        val two = layout(held, active)
        assertEquals(Layout.CALL, two.layout)
        assertEquals(2L, two.call.id)
        assertEquals(1L, two.held?.id)
        assertEquals(listOf(Tile.MUTE, Tile.KEYPAD, Tile.AUDIO, Tile.SWAP, Tile.MERGE), two.tiles.map { it.tile })
        // A network that doesn't merge: no Merge
        assertEquals(listOf(Tile.MUTE, Tile.KEYPAD, Tile.AUDIO, Tile.SWAP), layout(held, active.copy(canMerge = false)).tiles.map { it.tile })
        // The active one ended: the held one alone, still held (no resume), with Hold again
        val alone = layout(held, call(CallPhase.DISCONNECTED, id = 2, end = EndReason(2, null, null), endedAt = 9))
        assertEquals(1L, InCallScreen.primary(listOf(held))?.id)
        assertEquals(null, layout(held).held)
        assertTrue(layout(held).tile(Tile.HOLD)!!.checked)
        assertEquals(2L, alone.call.id)
    }

    @Test
    fun aConferenceListsItsParticipantsAndOffersThem() {
        val conference = call(CallPhase.ACTIVE, id = 10).copy(conference = true, number = null)
        val anna = call(CallPhase.ACTIVE, id = 11).copy(parentId = 10, canSeparate = true, canHangUpParticipant = true)
        val ben = call(CallPhase.ACTIVE, id = 12).copy(parentId = 10)
        val gone = call(CallPhase.DISCONNECTED, id = 13, end = EndReason(3, null, null), endedAt = 5).copy(parentId = 10)
        val screen = layout(anna, conference, ben, gone)
        assertEquals(Layout.CONFERENCE, screen.layout)
        assertEquals(10L, screen.call.id)
        assertEquals(listOf(11L, 12L), screen.participants.map { it.id })
        assertEquals(Tile.PARTICIPANTS, screen.tiles.last().tile)
        assertFalse(screen.tiles.any { it.tile == Tile.ADD_CALL })
        // A participant leaving is no ended call of the screen
        assertEquals(10L, InCallScreen.primary(listOf(conference, gone).filter { it.parentId == null })?.id)
    }

    @Test
    fun aConferenceHeldBesideANewCallSwapsAndMerges() {
        val conference = call(CallPhase.HOLDING, id = 10).copy(conference = true, number = null)
        val active = call(CallPhase.ACTIVE, id = 20).copy(canMerge = true)
        val screen = layout(conference, active)
        assertEquals(20L, screen.call.id)
        assertEquals(10L, screen.held?.id)
        assertTrue(screen.tiles.any { it.tile == Tile.MERGE })
    }

    @Test
    fun aConferenceIsNamedByItsOwnParticipantsWhereverItShows() {
        val conference = call(CallPhase.HOLDING, id = 10).copy(conference = true, number = null, canManage = true)
        val a = call(CallPhase.ACTIVE, id = 11).copy(parentId = 10)
        val b = call(CallPhase.ACTIVE, id = 12).copy(parentId = 10)
        val active = call(CallPhase.ACTIVE, id = 20)
        val screen = layout(conference, a, b, active)
        assertEquals(20L, screen.call.id)
        assertEquals(10L, screen.held?.id)
        // The held conference's count is its own, not the active call's (which has none)
        assertEquals(2, screen.sizes[10])
        assertTrue(screen.participants.isEmpty())
    }

    @Test
    fun anEndedConferenceKeepsItsLayout() {
        val ended = call(CallPhase.DISCONNECTED, id = 10, end = EndReason(2, null, null), endedAt = 9).copy(conference = true, number = null)
        assertEquals(Layout.CONFERENCE, layout(ended).layout)
    }

    @Test
    fun aLeavingParticipantAndOneNotYetNamedAreNoCallsOfTheScreen() {
        val conference = call(CallPhase.HOLDING, id = 10).copy(conference = true, number = null)
        // Taken out of its conference before it ends: still marked as its participant
        val leaving = call(CallPhase.DISCONNECTED, id = 11, end = EndReason(3, null, null), endedAt = 9).copy(parentId = 10)
        assertEquals(10L, layout(conference, leaving).call.id)
        // Added by Telecom before it names the conference: not a call being placed
        val provisional = call(CallPhase.CONNECTING, id = 12).copy(provisional = true)
        assertEquals(10L, layout(conference, provisional).call.id)
    }

    @Test
    fun midSwapBothHeldKeepTheTwoCallLayout() {
        val first = call(CallPhase.HOLDING, id = 1)
        val second = call(CallPhase.HOLDING, id = 2)
        val swapping = layout(first, second)
        assertEquals(2L, swapping.call.id)
        assertEquals(1L, swapping.held?.id)
        assertTrue(swapping.tiles.any { it.tile == Tile.SWAP })
    }

    @Test
    fun aMergeUnderWayHoldsMergeAndSwap() {
        val held = call(CallPhase.HOLDING, id = 1)
        val active = call(CallPhase.ACTIVE, id = 2).copy(canMerge = true, merging = true)
        val screen = layout(held, active)
        assertFalse(screen.tile(Tile.MERGE)!!.enabled)
        assertFalse(screen.tile(Tile.SWAP)!!.enabled)
        // The held call being merged leaves its row
        assertNull(layout(held.copy(merging = true), active).held)
    }

    @Test
    fun participantsOnlyWhenTheyAreKnownElseAddCall() {
        val unknown = call(CallPhase.ACTIVE, id = 10).copy(conference = true, number = null)
        assertTrue(layout(unknown).tiles.any { it.tile == Tile.ADD_CALL })
        val managed = unknown.copy(canManage = true)
        assertTrue(layout(managed).tiles.any { it.tile == Tile.PARTICIPANTS })
        // A managed conference with a call held beside it keeps Participants
        val held = call(CallPhase.HOLDING, id = 1)
        assertTrue(layout(held, managed.copy(canMerge = true)).tiles.any { it.tile == Tile.PARTICIPANTS })
    }

    @Test
    fun rttTileOnlyWhereTheCallCanBecomeRtt() {
        // Orange: no upgrade, no tile (LOGIKA D17)
        assertNull(layout(call(CallPhase.ACTIVE)).tile(Tile.RTT))
        val can = call(CallPhase.ACTIVE).copy(rttUpgrade = true)
        assertEquals(listOf(Tile.MUTE, Tile.KEYPAD, Tile.AUDIO, Tile.HOLD, Tile.ADD_CALL, Tile.RTT), layout(can).tiles.map { it.tile })
        assertEquals(TileState(Tile.RTT, enabled = true, checked = false), layout(can).tile(Tile.RTT))
        // Asked: on, waiting for the other side
        assertEquals(TileState(Tile.RTT, enabled = false, checked = true), layout(can.copy(rttRequested = true)).tile(Tile.RTT))
        // Held: there, but not now
        assertFalse(layout(can.copy(phase = CallPhase.HOLDING)).tile(Tile.RTT)!!.enabled)
        // Two calls: Swap and Merge take the grid
        assertNull(layout(call(CallPhase.HOLDING, id = 2), can).tile(Tile.RTT))
    }

    @Test
    fun rttConversationOnlyForAnRttCallGoingOn() {
        val rtt = call(CallPhase.ACTIVE).copy(rtt = true)
        assertTrue(layout(rtt).showsRtt)
        // Beside a held call, and an emergency call
        assertTrue(layout(call(CallPhase.HOLDING, id = 2), rtt).showsRtt)
        assertTrue(layout(rtt.copy(emergency = true)).showsRtt)
        // Not a plain call, not while dialing, held or ended
        assertFalse(layout(call(CallPhase.ACTIVE)).showsRtt)
        assertFalse(layout(rtt.copy(phase = CallPhase.DIALING)).showsRtt)
        assertFalse(layout(rtt.copy(phase = CallPhase.HOLDING)).showsRtt)
        assertFalse(layout(rtt.copy(phase = CallPhase.DISCONNECTED)).showsRtt)
        // Not a conference
        assertFalse(layout(rtt.copy(conference = true)).showsRtt)
    }
}

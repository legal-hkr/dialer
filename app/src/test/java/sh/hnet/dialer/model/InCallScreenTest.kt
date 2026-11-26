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
        assertEquals(listOf(Tile.MUTE, Tile.KEYPAD, Tile.AUDIO), layout(call(CallPhase.ACTIVE, emergency = true)).tiles.map { it.tile })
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
}

package sh.hnet.dialer.debug

import android.os.SystemClock
import android.telecom.Connection
import android.telecom.DisconnectCause
import android.util.Log
import java.io.IOException
import kotlin.concurrent.thread

/** One call through the test account: the other side, played from adb. */
class RttTestConnection : Connection() {
    @Volatile
    private var stream: RttTextStream? = null

    /** When the other side's typing queued so far ends (uptime): a new text is typed after it, not into it. */
    private var typedUntil = 0L

    init {
        connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_SUPPORT_HOLD or CAPABILITY_MUTE
        audioModeIsVoip = true
    }

    /** The call is RTT from now on, over [stream]: what we type is written to the log. */
    fun startRtt(stream: RttTextStream) {
        this.stream = stream
        connectionProperties = connectionProperties or PROPERTY_IS_RTT
        thread(name = "rtt-test-read", isDaemon = true) {
            while (true) {
                val text = try {
                    stream.read()
                } catch (_: IOException) {
                    null
                } ?: break
                Log.i(RttTest.TAG, "We typed: ${RttTest.visible(text)}")
            }
            Log.i(RttTest.TAG, "Our RTT stream closed")
        }
    }

    private fun endRtt() {
        stream = null
        connectionProperties = connectionProperties and PROPERTY_IS_RTT.inv()
    }

    /** The other side types [text], a character (code point) at a time. */
    fun type(text: String) {
        val out = stream ?: run {
            Log.w(RttTest.TAG, "Not an RTT call: nothing typed")
            return
        }
        var at = maxOf(SystemClock.uptimeMillis(), typedUntil)
        text.codePoints().forEach { point ->
            at += TYPING_MS
            RttTest.typing.postAtTime({
                try {
                    out.write(String(Character.toChars(point)))
                } catch (_: IOException) {
                    // RTT ended meanwhile
                }
            }, at)
        }
        typedUntil = at
    }

    /** The other side goes back to voice. */
    fun remoteVoice() {
        if (stream == null) return
        endRtt()
        sendRttSessionRemotelyTerminated()
    }

    /** The other side hangs up. */
    fun hangUp() = end(DisconnectCause(DisconnectCause.REMOTE))

    private fun end(cause: DisconnectCause) {
        endRtt()
        setDisconnected(cause)
        destroy()
        if (RttTest.connection === this) RttTest.connection = null
    }

    override fun onAnswer() = setActive()

    override fun onReject() = end(DisconnectCause(DisconnectCause.REJECTED))

    override fun onDisconnect() = end(DisconnectCause(DisconnectCause.LOCAL))

    override fun onAbort() = end(DisconnectCause(DisconnectCause.LOCAL))

    override fun onHold() = setOnHold()

    override fun onUnhold() = setActive()

    // Our ask for RTT: answered as set from adb (accept by default). Telecom also calls it whenever the RTT property turns on,
    // as an echo of RTT already started here: then nothing is answered
    override fun onStartRtt(rttTextStream: RttTextStream) {
        if (connectionProperties and PROPERTY_IS_RTT != 0) return
        Log.i(RttTest.TAG, "We asked for RTT: ${RttTest.upgradeReply}")
        when (RttTest.upgradeReply) {
            "decline" -> sendRttInitiationFailure(RttModifyStatus.SESSION_MODIFY_REQUEST_REJECTED_BY_REMOTE)
            "fail" -> sendRttInitiationFailure(RttModifyStatus.SESSION_MODIFY_REQUEST_FAIL)
            else -> {
                startRtt(rttTextStream)
                sendRttInitiationSuccess()
            }
        }
    }

    // Back to voice from our side
    override fun onStopRtt() {
        Log.i(RttTest.TAG, "We went back to voice")
        endRtt()
    }

    // Our answer to the other side's ask: a stream when accepted
    override fun handleRttUpgradeResponse(rttTextStream: RttTextStream?) {
        Log.i(RttTest.TAG, if (rttTextStream == null) "We declined RTT" else "We accepted RTT")
        rttTextStream?.let(::startRtt)
    }

    private companion object {
        const val TYPING_MS = 120L
    }
}

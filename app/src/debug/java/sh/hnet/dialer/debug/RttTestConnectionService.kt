package sh.hnet.dialer.debug

import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/** The test account's calls (LOGIKA §20.6): incoming from adb, outgoing placed in the app with the test account. */
class RttTestConnectionService : ConnectionService() {
    override fun onCreateIncomingConnection(connectionManagerPhoneAccount: PhoneAccountHandle?, request: ConnectionRequest): Connection =
        RttTestConnection().apply {
            setAddress(request.address, TelecomManager.PRESENTATION_ALLOWED)
            setRinging()
            started(request)
        }

    override fun onCreateOutgoingConnection(connectionManagerPhoneAccount: PhoneAccountHandle?, request: ConnectionRequest): Connection =
        RttTestConnection().apply {
            setAddress(request.address, TelecomManager.PRESENTATION_ALLOWED)
            setDialing()
            started(request)
            Log.i(RttTest.TAG, "Outgoing to ${request.address?.schemeSpecificPart}: answer with the command answer")
        }

    private fun RttTestConnection.started(request: ConnectionRequest) {
        // RTT from the start: Telecom gives the stream with the request
        if (request.isRequestingRtt) request.rttTextStream?.let(::startRtt)
        RttTest.connection = this
    }

    override fun onCreateIncomingConnectionFailed(connectionManagerPhoneAccount: PhoneAccountHandle?, request: ConnectionRequest?) {
        Log.w(RttTest.TAG, "Incoming call refused by Telecom")
    }

    override fun onCreateOutgoingConnectionFailed(connectionManagerPhoneAccount: PhoneAccountHandle?, request: ConnectionRequest?) {
        Log.w(RttTest.TAG, "Outgoing call refused by Telecom")
    }
}

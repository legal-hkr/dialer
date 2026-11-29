package sh.hnet.dialer.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.AccessNetworkConstants
import android.telephony.CarrierConfigManager
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The phone's state for the keypad's problem cards (SPEC §11): the service state from Telephony's
 * callback (no permission needed for it), airplane mode from the global setting, the SIM's state read
 * again with every change. A phone without calling has no problems to show.
 */
class PhoneStateWatcher(private val context: Context) {

    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)

    fun signals(): Flow<PhoneSignals?> = callbackFlow {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_CALLING)) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        var service: ServiceState? = null
        // The service state comes from Telephony at once on registering, but not always without a SIM: the SIM's
        // own problems are told without waiting, the rest waits for it (a guess would flash "No service")
        fun emit() {
            val sim = sim()
            val state = service
            if (state == null && sim != SimCard.ABSENT && sim != SimCard.LOCKED) return
            trySend(PhoneSignals(airplaneMode = airplaneMode(), sim = sim, inService = state?.state == ServiceState.STATE_IN_SERVICE, wifiCalling = state?.let(::wifiCalling) == true && WifiCalling.offered(context, voiceSubscription())))
        }
        val callback = object : TelephonyCallback(), TelephonyCallback.ServiceStateListener {
            override fun onServiceStateChanged(state: ServiceState) {
                service = state
                emit()
            }
        }
        val airplane = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = emit()
        }
        // A SIM put in or taken out changes the subscriptions; its state is read again then
        val subscriptions = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() = emit()
        }
        // The carrier's config (whether it offers Wi-Fi calling) comes some time after the boot or a new SIM
        val carrierConfig = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = emit()
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, airplane)
        telephony.registerTelephonyCallback(context.mainExecutor, callback)
        subscriptionManager.addOnSubscriptionsChangedListener(context.mainExecutor, subscriptions)
        // Sent by the phone process, not the system's own: an exported receiver, for a broadcast only the system may send
        context.registerReceiver(carrierConfig, IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED), Context.RECEIVER_EXPORTED)
        emit()
        awaitClose {
            telephony.unregisterTelephonyCallback(callback)
            subscriptionManager.removeOnSubscriptionsChangedListener(subscriptions)
            context.contentResolver.unregisterContentObserver(airplane)
            context.unregisterReceiver(carrierConfig)
        }
    }.distinctUntilChanged()

    private fun airplaneMode() = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    private fun sim(): SimCard = when (telephony.simState) {
        TelephonyManager.SIM_STATE_READY -> SimCard.READY
        TelephonyManager.SIM_STATE_ABSENT -> SimCard.ABSENT
        // Network-locked SIMs are not "unlock it with the PIN": no card of their own
        TelephonyManager.SIM_STATE_PIN_REQUIRED, TelephonyManager.SIM_STATE_PUK_REQUIRED -> SimCard.LOCKED
        else -> SimCard.OTHER
    }

    /** The SIM calls go out on: the default for calls, else the default one. */
    private fun voiceSubscription(): Int = SubscriptionManager.getDefaultVoiceSubscriptionId().takeIf(SubscriptionManager::isValidSubscriptionId) ?: SubscriptionManager.getDefaultSubscriptionId()

    /**
     * The packet registration over Wi-Fi (`iwlan`) the carrier's IMS rides on: on the owner's phone it stays in airplane mode with Wi-Fi and goes without it.
     * It stands whenever Wi-Fi is the default network (AOSP's IwlanNetworkService), so it counts only with a carrier that offers Wi-Fi calling; the user's switch can't be read.
     */
    private fun wifiCalling(state: ServiceState): Boolean = state.networkRegistrationInfoList.any {
        it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WLAN && it.domain and NetworkRegistrationInfo.DOMAIN_PS != 0 && it.isNetworkRegistered
    }
}

package sh.hnet.dialer.diag

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.AccessNetworkConstants
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.telephony.ims.ImsManager
import android.telephony.ims.ImsMmTelManager
import android.telephony.ims.RegistrationManager
import android.telephony.ims.feature.MmTelFeature
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * One reading of what the phone can call through right now (LOGIKA D1): airplane mode, Wi-Fi, each SIM's service state and network registrations, and what the public IMS API says about voice over LTE and over Wi-Fi.
 * The owner reads it in several situations (normal, airplane mode with and without Wi-Fi, no service); each reading is kept, so one report shows which public signals tell Wi-Fi calling in airplane mode apart.
 * Calls a permission refuses are kept as their error: that the dialer can't read something is part of the answer.
 */
// MissingPermission: the SIM part runs only with READ_PHONE_STATE granted; the network part only reads the active network. InlinedApi: newer constants only name values in the report
@SuppressLint("MissingPermission", "InlinedApi")
class PhoneStateProbe(private val context: Context) {

    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val ims = context.getSystemService(ImsManager::class.java)
    private val telecom = context.getSystemService(TelecomManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()

    fun read(): JsonObject = try {
        buildJsonObject {
            put("readAt", LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))
            put("airplaneMode", Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1)
            put("network", attempt { network() })
            put("systemDialer", attempt { systemDialer() })
            if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                put("skipped", "${Manifest.permission.READ_PHONE_STATE} not granted")
            } else {
                put("inCall", attempt { JsonPrimitive(telecom.isInCall) })
                putJsonArray("sims") { subscriptions.activeSubscriptionInfoList.orEmpty().forEach { add(attempt { sim(it) }) } }
            }
        }
    } finally {
        executor.shutdown()
    }

    private fun attempt(block: () -> JsonElement): JsonElement = runCatching(block).getOrElse { e -> buildJsonObject { put("error", "${e.javaClass.simpleName}: ${e.message}") } }

    /** The active network only: whether it is Wi-Fi, validated, and whether there is a cellular one. */
    private fun network() = buildJsonObject {
        val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        put("active", caps != null)
        put("wifi", caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
        put("cellular", caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
        put("validated", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
    }

    /** The preloaded dialer Telecom falls back to (LOGIKA D6): whether it is installed and enabled for this user. */
    private fun systemDialer() = buildJsonObject {
        val name = telecom.systemDialerPackage
        put("package", name)
        if (name != null) {
            val pm = context.packageManager
            val flags = (PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES).toLong()
            val info = runCatching { pm.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(flags)) }.getOrNull()
            put("visible", info != null)
            put("installedForUser", info?.let { it.flags and ApplicationInfo.FLAG_INSTALLED != 0 })
            put("enabled", info?.enabled)
            put("enabledSetting", attempt { JsonPrimitive(Names.value(pm.getApplicationEnabledSetting(name), ENABLED_SETTINGS)) })
        }
    }

    private fun sim(info: SubscriptionInfo): JsonObject {
        val id = info.subscriptionId
        val tm = telephony.createForSubscriptionId(id)
        return buildJsonObject {
            put("slot", info.simSlotIndex)
            put("carrierName", info.carrierName?.toString())
            put("simState", Names.value(tm.simState, SIM_STATES))
            put("voiceNetwork", attempt { JsonPrimitive(Names.value(tm.voiceNetworkType, TelephonyProbe.NETWORK_TYPES)) })
            put("dataNetwork", attempt { JsonPrimitive(Names.value(tm.dataNetworkType, TelephonyProbe.NETWORK_TYPES)) })
            put("serviceState", attempt { serviceState(tm.serviceState) })
            put("ims", attempt { ims(ims.getImsMmTelManager(id)) })
        }
    }

    private fun serviceState(state: ServiceState?): JsonElement {
        if (state == null) return JsonPrimitive("null")
        return buildJsonObject {
            put("state", Names.value(state.state, SERVICE_STATES))
            put("roaming", state.roaming)
            put("searching", state.isSearching)
            putJsonArray("registrations") {
                state.networkRegistrationInfoList.forEach { reg ->
                    addJsonObject {
                        put("domain", Names.flags(reg.domain, DOMAINS).joinToString("+"))
                        put("transport", Names.value(reg.transportType, TRANSPORTS))
                        put("registered", reg.isNetworkRegistered)
                        put("searching", reg.isNetworkSearching)
                        put("technology", Names.value(reg.accessNetworkTechnology, TelephonyProbe.NETWORK_TYPES))
                        put("services", reg.availableServices.joinToString(",") { Names.value(it, SERVICES) })
                    }
                }
            }
        }
    }

    /** What the public IMS API answers to an app without carrier privileges; each call separately, as each may need a different permission. */
    private fun ims(mmtel: ImsMmTelManager) = buildJsonObject {
        put("advancedCalling", attempt { JsonPrimitive(mmtel.isAdvancedCallingSettingEnabled) })
        put("wifiCallingSetting", attempt { JsonPrimitive(mmtel.isVoWiFiSettingEnabled) })
        put("wifiCallingMode", attempt { JsonPrimitive(Names.value(mmtel.voWiFiModeSetting, WFC_MODES)) })
        put("crossSimCalling", attempt { JsonPrimitive(mmtel.isCrossSimCallingEnabled) })
        put("registration", attempt { JsonPrimitive(Names.value(await { done -> mmtel.getRegistrationState(executor) { done(it) } }, REGISTRATION_STATES)) })
        put("registrationTransport", attempt { JsonPrimitive(Names.value(await { done -> mmtel.getRegistrationTransportType(executor) { done(it) } }, TRANSPORTS)) })
        put("voiceCapable", attempt { JsonPrimitive(voiceCapable(mmtel)) })
    }

    /** Whether MMTEL voice is available now, from the first answer of the capability callback (it reports the current state at once). */
    private fun voiceCapable(mmtel: ImsMmTelManager): Boolean {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Boolean>()
        val callback = object : ImsMmTelManager.CapabilityCallback() {
            override fun onCapabilitiesStatusChanged(capabilities: MmTelFeature.MmTelCapabilities) {
                result.set(capabilities.isCapable(MmTelFeature.MmTelCapabilities.CAPABILITY_TYPE_VOICE))
                latch.countDown()
            }
        }
        mmtel.registerMmTelCapabilityCallback(executor, callback)
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) error("no answer in $TIMEOUT_SECONDS s")
        } finally {
            mmtel.unregisterMmTelCapabilityCallback(callback)
        }
        return result.get()
    }

    /** Waits for one asynchronous answer, so a reading is complete when it is saved. */
    private fun await(request: (done: (Int) -> Unit) -> Unit): Int {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Int>()
        request { result.set(it); latch.countDown() }
        if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) error("no answer in $TIMEOUT_SECONDS s")
        return result.get()
    }

    companion object {
        private const val TIMEOUT_SECONDS = 2L

        private val ENABLED_SETTINGS = listOf(
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT to "default",
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED to "enabled",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED to "disabled",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER to "disabledUser",
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED to "disabledUntilUsed",
        )

        private val SIM_STATES = listOf(
            TelephonyManager.SIM_STATE_UNKNOWN to "unknown",
            TelephonyManager.SIM_STATE_ABSENT to "absent",
            TelephonyManager.SIM_STATE_PIN_REQUIRED to "pinRequired",
            TelephonyManager.SIM_STATE_PUK_REQUIRED to "pukRequired",
            TelephonyManager.SIM_STATE_NETWORK_LOCKED to "networkLocked",
            TelephonyManager.SIM_STATE_READY to "ready",
            TelephonyManager.SIM_STATE_NOT_READY to "notReady",
            TelephonyManager.SIM_STATE_PERM_DISABLED to "permDisabled",
            TelephonyManager.SIM_STATE_CARD_IO_ERROR to "cardIoError",
            TelephonyManager.SIM_STATE_CARD_RESTRICTED to "cardRestricted",
        )

        private val SERVICE_STATES = listOf(
            ServiceState.STATE_IN_SERVICE to "inService",
            ServiceState.STATE_OUT_OF_SERVICE to "outOfService",
            ServiceState.STATE_EMERGENCY_ONLY to "emergencyOnly",
            ServiceState.STATE_POWER_OFF to "powerOff",
        )

        private val DOMAINS = listOf(NetworkRegistrationInfo.DOMAIN_CS to "cs", NetworkRegistrationInfo.DOMAIN_PS to "ps")

        private val TRANSPORTS = listOf(
            // TRANSPORT_TYPE_INVALID (-1) is not public; Telephony reports it when IMS is not registered
            -1 to "invalid",
            AccessNetworkConstants.TRANSPORT_TYPE_WWAN to "cellular",
            AccessNetworkConstants.TRANSPORT_TYPE_WLAN to "wlan",
        )

        private val SERVICES = listOf(
            NetworkRegistrationInfo.SERVICE_TYPE_VOICE to "voice",
            NetworkRegistrationInfo.SERVICE_TYPE_DATA to "data",
            NetworkRegistrationInfo.SERVICE_TYPE_SMS to "sms",
            NetworkRegistrationInfo.SERVICE_TYPE_VIDEO to "video",
            NetworkRegistrationInfo.SERVICE_TYPE_EMERGENCY to "emergency",
            NetworkRegistrationInfo.SERVICE_TYPE_MMS to "mms",
        )

        private val REGISTRATION_STATES = listOf(
            RegistrationManager.REGISTRATION_STATE_NOT_REGISTERED to "notRegistered",
            RegistrationManager.REGISTRATION_STATE_REGISTERING to "registering",
            RegistrationManager.REGISTRATION_STATE_REGISTERED to "registered",
        )

        private val WFC_MODES = listOf(
            ImsMmTelManager.WIFI_MODE_WIFI_ONLY to "wifiOnly",
            ImsMmTelManager.WIFI_MODE_CELLULAR_PREFERRED to "cellularPreferred",
            ImsMmTelManager.WIFI_MODE_WIFI_PREFERRED to "wifiPreferred",
        )
    }
}

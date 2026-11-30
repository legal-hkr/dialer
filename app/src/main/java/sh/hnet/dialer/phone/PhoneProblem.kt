package sh.hnet.dialer.phone

/** The state of the phone's SIM card as the keypad cares about it. */
enum class SimCard { READY, ABSENT, LOCKED, OTHER }

/**
 * What the phone can call through right now, from public signals only (LOGIKA §3, the `:diag` readings of 26 Nov 2026).
 *
 * @param inService The cellular network gives voice service
 * @param wifiCalling The carrier offers Wi-Fi calling and its tunnel over Wi-Fi is registered (the `wlan`/`iwlan` registration Wi-Fi calling uses, there whenever Wi-Fi is the default network); the user's switch and the IMS registration are not readable by apps, so it means "may call over Wi-Fi"
 */
data class PhoneSignals(val airplaneMode: Boolean, val sim: SimCard, val inService: Boolean, val wifiCalling: Boolean)

/** A problem card over the keypad (SPEC §11); calling stays possible under every one of them, as emergency numbers must pass. */
enum class PhoneProblem { NO_SIM, SIM_LOCKED, AIRPLANE_WIFI_CALLING, AIRPLANE, NO_SERVICE }

object PhoneProblems {
    /**
     * The SIM state of a phone with [slots] (SPEC §11: "two SIMs, one off" is no card): ready when any SIM is, else locked when any is,
     * else absent when every slot is empty (none at all counts as absent), else in between (a SIM being read, a network-locked one).
     */
    fun simOf(slots: List<SimCard>): SimCard = when {
        SimCard.READY in slots -> SimCard.READY
        SimCard.LOCKED in slots -> SimCard.LOCKED
        slots.all { it == SimCard.ABSENT } -> SimCard.ABSENT
        else -> SimCard.OTHER
    }

    /**
     * The one card to show, in this order: no SIM, SIM locked, airplane mode (with or without Wi-Fi
     * calling), no service. None while calls can go out normally, including over Wi-Fi alone.
     */
    fun of(signals: PhoneSignals): PhoneProblem? = when {
        signals.sim == SimCard.ABSENT -> PhoneProblem.NO_SIM
        signals.sim == SimCard.LOCKED -> PhoneProblem.SIM_LOCKED
        signals.airplaneMode -> if (signals.wifiCalling) PhoneProblem.AIRPLANE_WIFI_CALLING else PhoneProblem.AIRPLANE
        !signals.inService && !signals.wifiCalling -> PhoneProblem.NO_SERVICE
        else -> null
    }
}

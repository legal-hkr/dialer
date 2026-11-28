package sh.hnet.dialer.model

/**
 * A calling account as the app shows it (LOGIKA §3): its [key] (the account handle's component and id,
 * stable across restarts), the SIM's [name], [slot] (1-based, null when not a SIM), whether it is an
 * eSIM, the SIM's own [number] when known, and whether it can call now.
 */
data class SimAccount(val key: String, val name: String, val slot: Int?, val esim: Boolean, val number: String?, val enabled: Boolean)

/**
 * A SIM remembered for a contact (LOGIKA §5): the account's [accountKey], plus its [slot] and [name] to
 * find it again where the key no longer matches (a backup restored on another phone).
 */
data class RememberedSim(val lookupKey: String, val accountKey: String, val slot: Int?, val name: String)

/** Which account a call goes out with (LOGIKA §5). */
sealed interface SimPick {
    /** One account or none: no choice at all, Telecom's own. */
    data object Only : SimPick

    /** This account: the remembered one, or the system's default. */
    data class Account(val key: String, val remembered: Boolean) : SimPick

    /** No remembered and no default: the "Call with" sheet. */
    data object Ask : SimPick
}

/** The choice of a SIM for a call (LOGIKA §5, SPEC §10); pure, tested on the JVM. */
object SimChoice {
    /**
     * Two or more accounts: the SIM remembered for the contact (while it is in the phone and on), else
     * the system's default (while on), else asking. One account: no choice.
     */
    fun pick(accounts: List<SimAccount>, remembered: RememberedSim?, systemDefault: String?): SimPick {
        if (accounts.size < 2) return SimPick.Only
        resolve(remembered, accounts)?.takeIf { it.enabled }?.let { return SimPick.Account(it.key, remembered = true) }
        accounts.firstOrNull { it.key == systemDefault && it.enabled }?.let { return SimPick.Account(it.key, remembered = false) }
        return SimPick.Ask
    }

    /** The account [remembered] means: by its key, else the one in the same slot with the same name. */
    fun resolve(remembered: RememberedSim?, accounts: List<SimAccount>): SimAccount? {
        remembered ?: return null
        return accounts.firstOrNull { it.key == remembered.accountKey }
            ?: accounts.firstOrNull { remembered.slot != null && it.slot == remembered.slot && it.name == remembered.name }
    }

    /** The accounts in slot order (SPEC §10.1, §10.2), those without a slot last. */
    fun ordered(accounts: List<SimAccount>): List<SimAccount> = accounts.sortedWith(compareBy(nullsLast()) { it.slot })
}

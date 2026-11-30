package sh.hnet.dialer.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.dialer.model.SimAccount
import sh.hnet.dialer.model.SimChoice

/** The calling accounts now: the SIMs in slot order, the system's default (null: it asks), and their handles to call with. */
data class SimState(val accounts: List<SimAccount>, val defaultKey: String?, val handles: Map<String, PhoneAccountHandle>) {
    fun account(key: String?): SimAccount? = accounts.firstOrNull { it.key == key }

    companion object {
        val NONE = SimState(emptyList(), null, emptyMap())
    }
}

/**
 * The phone's calling accounts (LOGIKA §3): Telecom's call-capable accounts with the SIM behind each
 * (slot, eSIM, name, own number), and the default the user chose in the system. Followed while someone
 * looks (the SIMs' changes) and read again on [refresh]; [now] reads at once, for a call being placed.
 */
class SimAccounts(private val context: Context, scope: CoroutineScope) {
    private val telecom = context.getSystemService(TelecomManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)

    private val changes = callbackFlow {
        val listener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                trySend(Unit)
            }
        }
        try {
            subscriptions?.addOnSubscriptionsChangedListener(context.mainExecutor, listener)
        } catch (_: RuntimeException) {
            // No telephony: read on refresh
        }
        awaitClose { subscriptions?.removeOnSubscriptionsChangedListener(listener) }
    }

    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    @Volatile
    private var read = false

    /** Followed for the whole process (a call asks for it at once); the system's default changes are caught on [refresh] (every return to the app). */
    val state: StateFlow<SimState> = merge(changes, refreshes).onStart { emit(Unit) }
        .map { now().also { read = true } }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.Eagerly, SimState.NONE)

    /** The accounts for a call being placed: as last read, or read now when nothing was read yet. */
    fun current(): SimState = if (read) state.value else now()

    fun refresh() {
        refreshes.tryEmit(Unit)
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Read now. Without the phone permission nothing (Telecom then calls as it would anyway). */
    @SuppressLint("MissingPermission")
    fun now(): SimState {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return SimState.NONE
        return try {
            val handles = telecom.callCapablePhoneAccounts
            val numbers = granted(Manifest.permission.READ_PHONE_NUMBERS)
            val telephony = context.getSystemService(TelephonyManager::class.java)
            val accounts = handles.map { handle -> describe(handle, telephony, numbers) }
            SimState(
                SimChoice.ordered(accounts),
                telecom.userSelectedOutgoingPhoneAccount?.let(::keyOf)?.takeIf { key -> accounts.any { it.key == key } },
                handles.associateBy(::keyOf),
            )
        } catch (_: RuntimeException) {
            // No telephony (UnsupportedOperationException), a permission taken away meanwhile (SecurityException)
            SimState.NONE
        }
    }

    @SuppressLint("MissingPermission")
    private fun describe(handle: PhoneAccountHandle, telephony: TelephonyManager?, numbers: Boolean): SimAccount {
        // The default phone app may read it without READ_PHONE_NUMBERS (Telecom's canGetPhoneAccount); another app may not (found by :diag)
        val account: PhoneAccount? = runCatching { telecom.getPhoneAccount(handle) }.getOrNull()
        val subscription = runCatching { telephony?.getSubscriptionId(handle) }.getOrNull()
            ?.takeIf { it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
            ?.let { id -> runCatching { subscriptions?.getActiveSubscriptionInfo(id) }.getOrNull() }
        val slot = subscription?.simSlotIndex?.takeIf { it >= 0 }?.plus(1)
        val own = if (numbers && subscription != null) runCatching { subscriptions?.getPhoneNumber(subscription.subscriptionId) }.getOrNull()?.takeIf { it.isNotBlank() } else null
        val name = subscription?.displayName?.toString()?.takeIf { it.isNotBlank() }
            ?: account?.label?.toString()?.takeIf { it.isNotBlank() }
            ?: slot?.let { "SIM $it" }
            ?: handle.id
        return SimAccount(keyOf(handle), name, slot, subscription?.isEmbedded == true, own, account?.isEnabled ?: true)
    }

    companion object {
        /** An account's key: its component and id, stable across restarts. */
        fun keyOf(handle: PhoneAccountHandle): String = "${handle.componentName.flattenToShortString()}/${handle.id}"

        /** The same key from the call log's columns (`PHONE_ACCOUNT_COMPONENT_NAME`, kept flattened in full, and `PHONE_ACCOUNT_ID`); null without either. */
        fun keyOf(component: String?, id: String?): String? {
            if (component.isNullOrBlank() || id.isNullOrBlank()) return null
            val name = ComponentName.unflattenFromString(component) ?: return null
            return "${name.flattenToShortString()}/$id"
        }
    }
}

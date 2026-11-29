package sh.hnet.dialer.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Whether the user has unlocked the phone since it started (direct boot): before that the app's files, the contacts and the call history are locked
 * away, and the in-call screen and service run all the same (AndroidManifest). Nothing the app stores is read before then, not even to find it empty:
 * DataStore would keep that empty read as the store's content after the unlock.
 */
class UserUnlock(private val context: Context) {
    private val users = context.getSystemService(UserManager::class.java)
    private val _unlocked = MutableStateFlow(users.isUserUnlocked)
    val unlocked: StateFlow<Boolean> = _unlocked

    init {
        if (!_unlocked.value) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!users.isUserUnlocked) return
                    _unlocked.value = true
                    context.applicationContext.unregisterReceiver(this)
                }
            }
            // Sent by the system only
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), Context.RECEIVER_NOT_EXPORTED)
            // Unlocked between the first look and the registering
            if (users.isUserUnlocked) _unlocked.value = true
        }
    }

    /** True once unlocked; asked again each time (a receiver can come late). */
    fun isUnlocked(): Boolean = _unlocked.value || users.isUserUnlocked.also { if (it) _unlocked.value = true }

    /** [flow] once unlocked; [locked] alone before. The phone is asked again as each collection starts: the broadcast may come later than the unlock. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> gate(flow: Flow<T>, locked: T): Flow<T> = flow {
        isUnlocked()
        emitAll(unlocked)
    }.flatMapLatest { if (it) flow else flowOf(locked) }
}

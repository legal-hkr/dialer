package sh.hnet.dialer.ui.blocking

import android.content.res.Resources
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BlockedEntry
import sh.hnet.dialer.data.BlockedNumbers
import sh.hnet.dialer.data.BlockedState

/**
 * Blocks [numbers] on the system's list at once (SPEC §18.2: from Recents, the details, the person
 * page – no dialog) and offers Undo, which takes off again exactly the rows it added. Nothing added:
 * says why (on the list already, or refused).
 */
fun blockWithUndo(blocked: BlockedNumbers, numbers: List<String>, resources: Resources, snackbars: SnackbarHostState, scope: CoroutineScope) {
    scope.launch {
        val result = blocked.block(numbers)
        snackbars.currentSnackbarData?.dismiss()
        if (result.added.isEmpty()) {
            when {
                result.failed -> snackbars.showSnackbar(resources.getString(R.string.msg_block_failed), duration = SnackbarDuration.Short)
                result.already > 0 -> snackbars.showSnackbar(resources.getString(R.string.error_already_blocked), duration = SnackbarDuration.Short)
                result.emergency > 0 -> snackbars.showSnackbar(resources.getString(R.string.error_emergency_number), duration = SnackbarDuration.Short)
            }
            return@launch
        }
        val message = if (result.added.size == 1) resources.getString(R.string.msg_number_blocked) else resources.getString(R.string.msg_numbers_blocked, result.added.size)
        if (snackbars.showSnackbar(message, actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) blocked.unblock(result.added)
    }
}

/** Takes [entries] off the system's list at once and offers Undo, which puts back the rows it took off; [message] says it (the list page has its own key). */
fun unblockWithUndo(blocked: BlockedNumbers, entries: List<BlockedEntry>, resources: Resources, snackbars: SnackbarHostState, scope: CoroutineScope, message: Int = R.string.msg_number_unblocked) {
    scope.launch {
        val removed = blocked.unblock(entries)
        snackbars.currentSnackbarData?.dismiss()
        if (removed.isEmpty()) {
            snackbars.showSnackbar(resources.getString(R.string.msg_unblock_failed), duration = SnackbarDuration.Short)
            return@launch
        }
        if (snackbars.showSnackbar(resources.getString(message), actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) blocked.block(removed)
    }
}

/**
 * What a page can block (SPEC §6.6, §7.2): [numbers] without the emergency ones, the list's rows that
 * block them, as the system matches, and whether every one is blocked (then the page offers Unblock).
 */
class BlockTargets(val numbers: List<String>, val onList: List<BlockedEntry>, val allBlocked: Boolean) {
    /** Block number, Block numbers (n), or their Unblock. */
    @Composable
    fun label(): String = when {
        allBlocked && numbers.size > 1 -> stringResource(R.string.button_unblock_numbers, numbers.size)
        allBlocked -> stringResource(R.string.button_unblock_number)
        numbers.size > 1 -> stringResource(R.string.button_block_numbers, numbers.size)
        else -> stringResource(R.string.button_block_number)
    }

    /** Blocks them all, or unblocks them all when every one is blocked; with Undo. */
    fun toggle(blocked: BlockedNumbers, resources: Resources, snackbars: SnackbarHostState, scope: CoroutineScope) {
        if (allBlocked) unblockWithUndo(blocked, onList, resources, snackbars, scope) else blockWithUndo(blocked, numbers, resources, snackbars, scope)
    }
}

/** The [BlockTargets] of [numbers], worked out off the main thread; null while the list can't be read or there is nothing to block. */
@Composable
fun rememberBlockTargets(numbers: List<String>): BlockTargets? {
    val app = LocalContext.current.applicationContext as DialerApplication
    val state by app.blocked.state.collectAsStateWithLifecycle()
    val region = remember { app.contactSource.region() }
    val targets by produceState<BlockTargets?>(null, numbers, state) {
        val ready = state as? BlockedState.Ready ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val allowed = numbers.filter { it.isNotBlank() && !app.blocked.isEmergency(it) }.distinct()
            if (allowed.isEmpty()) return@withContext null
            val matches = allowed.map { ready.matching(it, region) }
            BlockTargets(allowed, matches.flatten().distinctBy { it.id }, matches.all { it.isNotEmpty() })
        }
    }
    return targets
}

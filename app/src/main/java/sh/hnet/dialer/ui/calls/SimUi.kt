@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.calls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.model.SimAccount
import sh.hnet.dialer.ui.components.RowIcon
import sh.hnet.dialer.ui.components.SettingsSwitchRow
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors

/** The name of the SIM with key [account] (a call's, a history entry's) while the phone has two or more (SPEC §6.2, §6.6, §12.1, §13.1); null with one SIM, or for one no longer in the phone. */
@Composable
fun simNameOf(account: String?): String? {
    val app = LocalContext.current.applicationContext as DialerApplication
    val sims by app.sims.state.collectAsStateWithLifecycle()
    if (account == null || sims.accounts.size < 2) return null
    return sims.account(account)?.name
}

/** The SIM a call rings on or goes on with, at the top of the incoming and in-call screens with two SIMs (SPEC §12.1, §13.1): `sim_card` and its name on a pill. */
@Composable
fun SimChip(name: String, modifier: Modifier = Modifier) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier) {
        Row(Modifier.height(32.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_sim_card), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** An account's slot: "SIM 1", "SIM 2 (eSIM)"; null when it isn't a SIM. */
@Composable
fun slotLabel(account: SimAccount): String? = account.slot?.let { stringResource(if (account.esim) R.string.label_sim_slot_esim else R.string.label_sim_slot, it) }

/**
 * "Call with" (SPEC §10.2): one row per account in slot order – its name, the slot and own number, or
 * "Off" (then not to be chosen); a tap chooses at once. For a contact's call [remember] adds "Remember
 * for this person", on by default; from the person page ([askEveryTime]) choosing is remembering, and
 * "Ask every time" forgets.
 *
 * @param target The line under the title ("Anna Nowak, komórka +48 601 234 567"); none from the person page
 * @param defaultName The system's default SIM: forgetting then means calling with it, said as "Default SIM (Orange)" instead of "Ask every time"
 */
@Composable
fun SimSheet(
    accounts: List<SimAccount>,
    target: String?,
    remember: Boolean,
    onPick: (key: String, remember: Boolean) -> Unit,
    onDismiss: () -> Unit,
    askEveryTime: (() -> Unit)? = null,
    defaultName: String? = null,
) {
    var keep by rememberSaveable { mutableStateOf(true) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text(stringResource(R.string.title_call_with), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp).semantics { heading() })
            target?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
            }
            val rows = accounts.size + if (askEveryTime != null) 1 else 0
            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                accounts.forEachIndexed { index, account ->
                    val slot = slotLabel(account)
                    val line = when {
                        !account.enabled -> stringResource(R.string.label_sim_off)
                        slot != null && account.number != null -> stringResource(R.string.label_sim_line, slot, account.number)
                        else -> slot ?: account.number
                    }
                    SegmentedListItem(
                        onClick = { onPick(account.key, remember && keep) },
                        enabled = account.enabled,
                        shapes = groupShapes(index, rows),
                        colors = settingsRowColors(),
                        leadingContent = { RowIcon(R.drawable.ic_sim_card) },
                        supportingContent = line?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                    ) {
                        Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                askEveryTime?.let { forget ->
                    SegmentedListItem(
                        onClick = forget,
                        shapes = groupShapes(rows - 1, rows),
                        colors = settingsRowColors(),
                        leadingContent = { RowIcon(if (defaultName != null) R.drawable.ic_sim_card else R.drawable.ic_help) },
                    ) {
                        Text(defaultName?.let { stringResource(R.string.label_sim_use_default, it) } ?: stringResource(R.string.label_sim_ask_every_time), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (remember) {
                Column(Modifier.padding(top = 16.dp)) {
                    SettingsSwitchRow(groupShapes(0, 1), R.drawable.ic_contacts, stringResource(R.string.label_remember_for_person), keep, { keep = it })
                }
            }
        }
    }
}

/** The calls' "Call with" sheet, while a call waits for its SIM (one host for the whole app). */
@Composable
fun SimRequestHost(calls: CallViewModel) {
    val request by calls.simRequest.collectAsStateWithLifecycle()
    val current = request ?: return
    // The accounts the choice was made from: never an empty sheet while they are read again
    SimSheet(
        accounts = current.sims.accounts,
        target = current.target,
        remember = current.lookupKey != null,
        onPick = calls::chooseSim,
        onDismiss = calls::dismissSimRequest,
    )
}

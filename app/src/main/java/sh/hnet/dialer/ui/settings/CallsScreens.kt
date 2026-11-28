@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telecom.TelecomManager
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.SimChoice
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.components.Avatar
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.SettingsLinkRow
import sh.hnet.dialer.ui.components.SettingsNavigationRow
import sh.hnet.dialer.ui.components.SettingsPage
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors

/** Settings' Wi-Fi calling page: no public constant names it, so the row shows only where the system answers it. */
private const val ACTION_WIFI_CALLING_SETTINGS = "android.settings.WIFI_CALLING_SETTINGS"

/**
 * Settings › Calls (SPEC §21.2): SIM cards – the system's calling accounts with the default SIM, and
 * the SIM card for contacts (two SIMs or more); Carrier – the system's call settings and, where the
 * carrier offers it and the system has the page, Wi-Fi calling; Other – quick responses and the
 * call accessibility settings. Every system page opens outside the app.
 */
@Composable
fun CallsSettingsScreen(onBack: () -> Unit, onOpenSimForPeople: () -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val memory by app.simMemory.all.collectAsStateWithLifecycle(emptyMap())
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    // Those the list shows: contacts still in the book
    val remembered = (book as? BookState.Ready)?.contacts?.let { list -> list.count { it.row.lookupKey in memory } } ?: memory.size
    val missing = stringResource(R.string.msg_system_page_missing)
    val open: (Intent) -> Unit = { intent -> if (!openPage(context, intent)) messageScope.showMessage(snackbars, missing) }
    val wifiCalling by produceState(false) { value = withContext(Dispatchers.IO) { wifiCallingOffered(context) } }
    SettingsPage(title = stringResource(R.string.title_calls_settings), onBack = onBack) {
        SettingsGroup(stringResource(R.string.title_sim_cards)) {
            row { shapes ->
                val default = sims.account(sims.defaultKey)
                // One SIM: no default to name; several: the default, or that the system asks
                val second = when {
                    sims.accounts.size < 2 -> sims.accounts.firstOrNull()?.name
                    default != null -> stringResource(R.string.desc_default_sim, default.name)
                    else -> stringResource(R.string.label_sim_ask_every_time)
                }
                SettingsLinkRow(shapes, R.drawable.ic_sim_card, stringResource(R.string.title_calling_accounts), second, onClick = { open(Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS)) })
            }
            if (sims.accounts.size > 1) {
                row { shapes ->
                    SettingsNavigationRow(shapes, R.drawable.ic_contacts, stringResource(R.string.title_sim_for_people), stringResource(R.string.desc_sim_for_people, remembered), onClick = onOpenSimForPeople)
                }
            }
        }
        SettingsGroup(stringResource(R.string.title_carrier)) {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_settings_phone, stringResource(R.string.title_carrier_settings), stringResource(R.string.desc_carrier_settings), onClick = { open(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)) })
            }
            if (wifiCalling) {
                row { shapes ->
                    SettingsLinkRow(shapes, R.drawable.ic_wifi_calling, stringResource(R.string.title_wifi_calling), onClick = { open(Intent(ACTION_WIFI_CALLING_SETTINGS)) })
                }
            }
        }
        SettingsGroup(stringResource(R.string.title_other)) {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_quickreply, stringResource(R.string.title_quick_responses), stringResource(R.string.desc_quick_responses_row), onClick = { open(Intent(TelecomManager.ACTION_SHOW_RESPOND_VIA_SMS_SETTINGS)) })
            }
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_accessibility_new, stringResource(R.string.title_accessibility), stringResource(R.string.desc_accessibility), onClick = { open(Intent(TelecomManager.ACTION_SHOW_CALL_ACCESSIBILITY_SETTINGS)) })
            }
        }
    }
}

private fun openPage(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}

/** Whether a SIM's carrier offers Wi-Fi calling and the system has its page (the owner: the row only when it opens). */
// MissingPermission: READ_PHONE_STATE is checked first
@SuppressLint("MissingPermission")
private fun wifiCallingOffered(context: Context): Boolean {
    if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return false
    if (context.packageManager.resolveActivity(Intent(ACTION_WIFI_CALLING_SETTINGS), PackageManager.ResolveInfoFlags.of(0)) == null) return false
    return try {
        val subscriptions = context.getSystemService(SubscriptionManager::class.java)
        val carrier = context.getSystemService(CarrierConfigManager::class.java)
        subscriptions.activeSubscriptionInfoList.orEmpty().any { info ->
            carrier.getConfigForSubId(info.subscriptionId, CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL).getBoolean(CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL)
        }
    } catch (_: RuntimeException) {
        // No telephony, no permission
        false
    }
}

/**
 * SIM card for contacts (SPEC §21.2): each contact with a remembered SIM – avatar, name, the SIM's name
 * – with Forget at the end, at once with Undo. Joined or deleted contacts are matched again first.
 */
@Composable
fun SimForPeopleScreen(onBack: () -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as DialerApplication
    val memory by app.simMemory.all.collectAsStateWithLifecycle(emptyMap())
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val contacts = (book as? BookState.Ready)?.contacts
    LaunchedEffect(contacts) { contacts?.let { list -> app.simMemory.tidy(list.map { it.row.lookupKey }.toSet()) } }
    SettingsPage(title = stringResource(R.string.title_sim_for_people), onBack = onBack) {
        val byKey = contacts?.associateBy { it.row.lookupKey }.orEmpty()
        val rows = memory.values.mapNotNull { sim -> byKey[sim.lookupKey]?.let { it to sim } }.sortedBy { it.first.row.sortName }
        if (contacts != null && rows.isEmpty()) {
            Text(
                stringResource(R.string.msg_empty_sim_for_people),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(32.dp),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                rows.forEachIndexed { index, (contact, sim) ->
                    val row = contact.row
                    SegmentedListItem(
                        shapes = groupShapes(index, rows.size),
                        colors = settingsRowColors(),
                        leadingContent = { Avatar(row.name, row.lookupKey, row.photo, 40.dp, initials = row.initials, large = row.largePhoto) },
                        supportingContent = { Text(SimChoice.resolve(sim, sims.accounts)?.name ?: sim.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingContent = {
                            TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_forget), {
                                messageScope.launch {
                                    app.simMemory.forget(sim.lookupKey)
                                    snackbars.currentSnackbarData?.dismiss()
                                    val result = snackbars.showSnackbar(resources.getString(R.string.msg_sim_forgotten, row.name), actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short)
                                    if (result == SnackbarResult.ActionPerformed) app.simMemory.put(sim)
                                }
                            })
                        },
                    ) {
                        Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

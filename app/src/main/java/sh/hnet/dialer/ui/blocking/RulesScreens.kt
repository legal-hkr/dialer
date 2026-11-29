@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.blocking

import android.app.LocaleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.model.BlockingRules
import sh.hnet.dialer.model.EmergencyPause
import sh.hnet.dialer.model.NumberRule
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.RuleAction
import sh.hnet.dialer.model.RulePrefixes
import sh.hnet.dialer.phone.Access
import sh.hnet.dialer.ui.components.DialogConfirmButton
import sh.hnet.dialer.ui.components.DialogDismissButton
import sh.hnet.dialer.ui.components.LocalSnackbarLift
import sh.hnet.dialer.ui.components.ProblemCard
import sh.hnet.dialer.ui.components.SettingsGroup
import sh.hnet.dialer.ui.components.SettingsPage
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.menuScroll
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.people.ContactsAccessCard

/**
 * The caller ID and spam role as the rules need it (LOGIKA §19.3, D9): whether Dialer holds it,
 * read again on every return, and the system's dialog asking for it. [needed] only where the role
 * exists and Dialer doesn't hold it. [ask] from the card ([fromCard]) opens the system's Default apps
 * when the system answers without its dialog ("Don't ask again" ticked), as the dialer role's Set does.
 */
internal class ScreeningRole(val needed: Boolean, val ask: (fromCard: Boolean) -> Unit)

@Composable
internal fun rememberScreeningRole(): ScreeningRole {
    val context = LocalContext.current
    var held by remember { mutableStateOf(Access.isScreeningApp(context)) }
    val available = remember { Access.screeningRequest(context) != null }
    // When the pending request went out (elapsed time; 0 with none) and whether the card sent it
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    var fromCard by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        held = Access.isScreeningApp(context)
        onPauseOrDispose {}
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val noDialog = SystemClock.elapsedRealtime() - askedAt < Access.NO_DIALOG_MS
        askedAt = 0L
        held = Access.isScreeningApp(context)
        if (!held && noDialog && fromCard) Access.openDefaultApps(context)
    }
    return ScreeningRole(available && !held) { card ->
        val request = Access.screeningRequest(context)
        // One request at a time (a double tap, the card while the first rule's request is out); one whose answer never came
        // (the process went meanwhile) doesn't block the next for long, as the dialer role's
        if (request != null && (askedAt == 0L || SystemClock.elapsedRealtime() - askedAt !in 0..PENDING_MS)) {
            askedAt = SystemClock.elapsedRealtime()
            fromCard = card
            try {
                launcher.launch(request)
            } catch (_: ActivityNotFoundException) {
                askedAt = 0L
                if (card) Access.openDefaultApps(context)
            }
        }
    }
}

/**
 * The rules' part of Settings › Blocking (SPEC §18.1, board 10): the card asking for the caller ID
 * and spam role while a rule is on without it, then the group Rules – private numbers and numbers
 * not in contacts, each with Allow, Silence and Block, and the row to the prefixes and countries.
 * Turning the first rule on asks for the role (D9).
 */
@Composable
internal fun RulesSection(onOpenPrefixes: () -> Unit) {
    val app = LocalContext.current.applicationContext as DialerApplication
    val rules by app.preferences.blockingRules.collectAsStateWithLifecycle(null)
    val role = rememberScreeningRole()
    val scope = rememberCoroutineScope()
    val current = rules ?: return
    val summary = numbersSummary(current)
    fun change(action: RuleAction, set: suspend (RuleAction) -> Unit) {
        if (!current.active && action != RuleAction.ALLOW && role.needed) role.ask(false)
        scope.launch { set(action) }
    }
    // Rules over numbers need the contacts, or no number could be told apart from a contact's (they let everything through then)
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    if ((current.unknown != RuleAction.ALLOW || current.numbers.isNotEmpty()) && book is BookState.NoAccess) {
        ContactsAccessCard(text = stringResource(R.string.msg_rules_need_contacts))
    }
    if (current.active && role.needed) {
        ProblemCard(R.drawable.ic_block, stringResource(R.string.title_screening_role), stringResource(R.string.msg_rules_need_screening_role), action = stringResource(R.string.button_set_screening_app), onAction = { role.ask(true) })
    }
    SettingsGroup(title = stringResource(R.string.title_rules)) {
        row { shapes ->
            // D14: silencing a private number never loses emergency services calling back after an emergency call Dialer didn't see
            RuleRow(shapes, stringResource(R.string.label_rule_hidden), current.hidden, note = stringResource(R.string.desc_rule_hidden_safer)) { change(it, app.preferences::setHiddenRule) }
        }
        row { shapes ->
            RuleRow(shapes, stringResource(R.string.label_rule_unknown), current.unknown) { change(it, app.preferences::setUnknownRule) }
        }
        row { shapes ->
            SegmentedListItem(
                onClick = onOpenPrefixes,
                shapes = shapes,
                colors = settingsRowColors(),
                trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
                supportingContent = summary?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            ) {
                Text(stringResource(R.string.label_rule_prefixes))
            }
        }
    }
}

/** A rule of three choices (board 10): its title, the choices as connected toggle buttons, and an optional [note] under them. */
@Composable
private fun RuleRow(shapes: ListItemShapes, title: String, action: RuleAction, note: String? = null, onChoose: (RuleAction) -> Unit) {
    SegmentedListItem(shapes = shapes, colors = settingsRowColors()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            Text(title)
            ActionToggles(listOf(RuleAction.ALLOW, RuleAction.SILENCE, RuleAction.BLOCK), action, onChoose)
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** [choices] as connected toggle buttons (as Appearance's choices), [selected] checked. */
@Composable
private fun ActionToggles(choices: List<RuleAction>, selected: RuleAction, onChoose: (RuleAction) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        choices.forEachIndexed { index, choice ->
            ToggleButton(
                checked = selected == choice,
                onCheckedChange = { if (it && selected != choice) onChoose(choice) },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                // One container level above the row, as Appearance's (decisions-m3 item 4)
                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
            ) {
                Text(stringResource(choice.label()), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun RuleAction.label(): Int = when (this) {
    RuleAction.ALLOW -> R.string.label_rule_ring
    RuleAction.SILENCE -> R.string.label_rule_silence
    RuleAction.BLOCK -> R.string.label_rule_block
}

/** A number rule's name: the prefix grouped ("+48 22 800") or the country in the app's language. */
private fun NumberRule.name(locale: Locale): String = when (this) {
    is NumberRule.Prefix -> RulePrefixes.format(prefix)
    is NumberRule.Country -> PhoneNumbers.country(region, locale).name
}

/** The prefixes and countries comma-joined (board 10: "+48 22 800, Wielka Brytania"); null with none. */
@Composable
private fun numbersSummary(rules: BlockingRules): String? {
    val locale = LocalConfiguration.current.locales[0]
    return rules.numbers.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name(locale) }
}

/**
 * The Blocking row's second line in Settings (SPEC §21.1): the first rule that is on with its state
 * ("Private numbers: silenced"), else "No rules"; null until the rules are read.
 */
@Composable
fun rulesSummary(): String? {
    val app = LocalContext.current.applicationContext as DialerApplication
    val rules by app.preferences.blockingRules.collectAsStateWithLifecycle(null)
    val current = rules ?: return null
    val locale = LocalConfiguration.current.locales[0]
    val first = when {
        current.hidden != RuleAction.ALLOW -> stringResource(R.string.label_rule_hidden) to current.hidden
        current.unknown != RuleAction.ALLOW -> stringResource(R.string.label_rule_unknown) to current.unknown
        else -> current.numbers.firstOrNull()?.let { it.name(locale) to it.action }
    } ?: return stringResource(R.string.label_rules_summary_none)
    val state = stringResource(if (first.second == RuleAction.BLOCK) R.string.label_rule_state_blocked else R.string.label_rule_state_silenced)
    return stringResource(R.string.label_rule_summary, first.first, state)
}

/**
 * Prefixes and countries (SPEC §18.3): a row each – the prefix or the country, Silenced or Blocked
 * under it, Delete at the end with Undo –, Add prefix and Add country at the bottom end, each opening
 * its dialog. Empty: one sentence. The first rule added asks for the caller ID and spam role (D9).
 */
@Composable
fun PrefixesScreen(onBack: () -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as DialerApplication
    val rules by app.preferences.blockingRules.collectAsStateWithLifecycle(null)
    val role = rememberScreeningRole()
    val locale = LocalConfiguration.current.locales[0]
    var adding by rememberSaveable { mutableStateOf<Adding?>(null) }
    val pinned = remember { pinnedRegions(context) }
    val add: (NumberRule) -> Unit = { rule ->
        if (rules?.active == false && role.needed) role.ask(false)
        messageScope.launch { app.preferences.putNumberRule(rule) }
        adding = null
    }
    Box(Modifier.fillMaxSize()) {
        SettingsPage(title = stringResource(R.string.label_rule_prefixes), onBack = onBack) {
            val numbers = rules?.numbers
            when {
                numbers == null -> {}
                numbers.isEmpty() -> Text(
                    stringResource(R.string.msg_empty_prefixes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        numbers.forEachIndexed { index, rule ->
                            SegmentedListItem(
                                shapes = groupShapes(index, numbers.size),
                                colors = settingsRowColors(),
                                supportingContent = { Text(stringResource(if (rule.action == RuleAction.BLOCK) R.string.label_rule_blocked else R.string.label_rule_silenced)) },
                                trailingContent = {
                                    TooltipIconButton(R.drawable.ic_close, stringResource(R.string.button_delete), {
                                        messageScope.launch {
                                            val at = app.preferences.removeNumberRule(rule) ?: return@launch
                                            snackbars.currentSnackbarData?.dismiss()
                                            val result = snackbars.showSnackbar(resources.getString(R.string.msg_rule_deleted), actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short)
                                            if (result == SnackbarResult.ActionPerformed) app.preferences.restoreNumberRule(rule, at)
                                        }
                                    })
                                },
                            ) {
                                Text(rule.name(locale), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    // Room for the buttons over the last row
                    Spacer(Modifier.height(72.dp))
                }
            }
        }
        // Above a showing snackbar, as the family's FABs
        val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp + lift),
        ) {
            AddButton(R.string.button_add_prefix) { adding = Adding.PREFIX }
            AddButton(R.string.button_add_country) { adding = Adding.COUNTRY }
        }
    }
    when (adding) {
        Adding.PREFIX -> AddPrefixDialog(onAdd = add, onDismiss = { adding = null })
        Adding.COUNTRY -> AddCountryDialog(pinned, onAdd = add, onDismiss = { adding = null })
        null -> {}
    }
}

private enum class Adding { PREFIX, COUNTRY }

@Composable
private fun AddButton(label: Int, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(stringResource(label))
    }
}

/**
 * Add a prefix (SPEC §18.3): the prefix in a field with the phone keyboard ("+48 22 800", or national
 * in the phone's region, D13), Silence or Block, Cancel and Add. What isn't a prefix says so in the field.
 */
@Composable
private fun AddPrefixDialog(onAdd: (NumberRule) -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as DialerApplication
    var text by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    var action by rememberSaveable { mutableStateOf(RuleAction.SILENCE) }
    val home = remember { PhoneNumbers.homeRegion ?: app.contactSource.region() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_add_prefix)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = false
                    },
                    label = { Text(stringResource(R.string.hint_prefix)) },
                    singleLine = true,
                    isError = error,
                    // How the prefix will be read (D13: without "+" in the phone's region), else the example
                    supportingText = {
                        val read = remember(text, home) { RulePrefixes.parse(text, home)?.let(RulePrefixes::format) }
                        Text(
                            when {
                                error -> stringResource(R.string.error_prefix)
                                read != null -> stringResource(R.string.label_prefix_read_as, read)
                                else -> stringResource(R.string.desc_prefix_example)
                            },
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                ActionToggles(listOf(RuleAction.SILENCE, RuleAction.BLOCK), action) { action = it }
            }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(onClick = {
                val prefix = RulePrefixes.parse(text, home)
                if (prefix == null) error = true else onAdd(NumberRule.Prefix(prefix, action))
            }) { Text(stringResource(R.string.button_add)) }
        },
    )
}

/**
 * Add a country (SPEC §18.3): the country field opening the countries' menu (as Contacts' phone field:
 * the network's and the phone region's first, then every country by name), Silence or Block, Cancel
 * and Add, which waits for a country.
 */
@Composable
private fun AddCountryDialog(pinned: List<String>, onAdd: (NumberRule) -> Unit, onDismiss: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var action by rememberSaveable { mutableStateOf(RuleAction.SILENCE) }
    // No country until one is picked: a rule over a whole country is never added by a tap on Add alone
    var region by rememberSaveable { mutableStateOf<String?>(null) }
    val country = remember(region, locale) { region?.let { PhoneNumbers.country(it, locale) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_add_country)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CountryField(country, pinned, locale) { region = it.region }
                ActionToggles(listOf(RuleAction.SILENCE, RuleAction.BLOCK), action) { action = it }
            }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(enabled = region != null, onClick = { region?.let { onAdd(NumberRule.Country(it, action)) } }) { Text(stringResource(R.string.button_add)) }
        },
    )
}

/**
 * The country as a read-only field that opens the countries' menu (as Calendar's `DropdownField`), the menu held to the room below
 * the field on the screen, so it opens under the field rather than over the whole dialog. (Its rows that took no taps were another
 * matter: the long group's clip, see `menuScroll`.)
 */
@Composable
private fun CountryField(country: PhoneNumbers.Country?, pinned: List<String>, locale: Locale, onPick: (PhoneNumbers.Country) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val view = LocalView.current
    val density = LocalDensity.current
    var room by remember { mutableStateOf(Dp.Unspecified) }
    val label = stringResource(R.string.hint_country)
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned { field ->
            // Both on the screen: the field's bottom and the visible display (positionInWindow would be the dialog's window)
            val visible = Rect().also(view::getWindowVisibleDisplayFrame)
            val bottom = field.positionOnScreen().y + field.size.height
            room = with(density) { (visible.bottom - bottom).toDp() } - MENU_MARGIN
        },
    ) {
        OutlinedTextField(
            value = country?.name.orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            leadingIcon = country?.let { { Text(it.flag, fontSize = 20.sp) } },
            trailingIcon = { Icon(painterResource(if (picking) R.drawable.ic_arrow_drop_up else R.drawable.ic_arrow_drop_down), contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.matchParentSize().padding(top = 8.dp).clip(MaterialTheme.shapes.extraSmall).clickable(role = Role.DropdownList, onClickLabel = label) { picking = true })
        CountryMenu(picking, pinned, locale, onDismiss = { picking = false }, modifier = Modifier.heightIn(max = room.coerceAtLeast(MENU_MIN))) {
            picking = false
            onPick(it)
        }
    }
}

/** M3's margin between a menu and the screen's edge (`MenuVerticalMargin`, internal). */
private val MENU_MARGIN = 48.dp

/** At least a few rows, also low on the screen. */
private val MENU_MIN = 168.dp

/** The countries pinned at the menu's top, as Contacts' (the owner, 18 Nov 2026): the mobile network's, then the phone's region setting's, once when the same. */
private fun pinnedRegions(context: Context): List<String> {
    val settings = context.getSystemService(LocaleManager::class.java)?.systemLocales?.get(0)?.country
    val network = try {
        context.getSystemService(TelephonyManager::class.java)?.networkCountryIso
    } catch (_: UnsupportedOperationException) {
        null
    }
    return listOfNotNull(network, settings).map { it.uppercase(Locale.ROOT) }.filter { it.length == 2 }.distinct()
}

/** The countries' menu (Contacts' `CountryMenu` without "No country code"): the pinned ones, then every country by name, "Polska (+48)" after its flag. */
@Composable
private fun CountryMenu(expanded: Boolean, pinned: List<String>, locale: Locale, onDismiss: () -> Unit, modifier: Modifier = Modifier, onPick: (PhoneNumbers.Country) -> Unit) {
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss, modifier = modifier) {
        val countries = remember(locale) { PhoneNumbers.countries(locale) }
        val pinnedCountries = remember(countries, pinned) { pinned.mapNotNull { region -> countries.firstOrNull { it.region == region } } }
        val groups = listOfNotNull(pinnedCountries.ifEmpty { null }, countries)
        groups.forEachIndexed { group, items ->
            if (group > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            // The countries, last, scroll within their group; the pinned ones above stay
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(group, groups.size), modifier = if (group == groups.lastIndex) Modifier.menuScroll() else Modifier) {
                items.forEachIndexed { index, country ->
                    DropdownMenuItem(
                        text = { Text("${country.name} (+${country.code})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Text(country.flag, fontSize = 20.sp) },
                        shape = MenuDefaults.itemShape(index, items.size).shape,
                        onClick = { onPick(country) },
                    )
                }
            }
        }
    }
}

/** How long a role request without an answer blocks the next one (as `AccessUi`'s). */
private const val PENDING_MS = 60_000L

/**
 * The end of the emergency pause going on (LOGIKA §19.4), or null: read again when a pause is recorded
 * and on every return, and gone by itself when it ends.
 */
@Composable
fun rememberEmergencyPause(): Long? {
    val app = LocalContext.current.applicationContext as DialerApplication
    val recorded by app.screeningJournal.pauseEnd.collectAsStateWithLifecycle()
    // Read again on every return but the first (the first read is the state's own)
    var resumed by remember { mutableIntStateOf(0) }
    var first by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        if (first) first = false else resumed++
        onPauseOrDispose {}
    }
    // At once from the pause recorded here, so the card doesn't come in late; then with the call log too (carriers that log
    // emergency calls), off the main thread
    val end by produceState(EmergencyPause.current(listOfNotNull(recorded), System.currentTimeMillis()), recorded, resumed) {
        value = withContext(Dispatchers.IO) { app.screeningJournal.pauseEndAt(System.currentTimeMillis()) }
        value?.let {
            delay((it - System.currentTimeMillis()).coerceAtLeast(0))
            value = null
        }
    }
    return end
}

/** When the pause ends: "16:40", with the day when that is another day. */
@Composable
fun pauseEndText(end: Long): String {
    val context = LocalContext.current
    val sameDay = DateUtils.isToday(end)
    return DateUtils.formatDateTime(context, end, DateUtils.FORMAT_SHOW_TIME or if (sameDay) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
}

/** The card at the top of Settings › Blocking while the rules are paused (SPEC §18.1 point 1, board 10). */
@Composable
internal fun EmergencyPauseCard() {
    val end = rememberEmergencyPause() ?: return
    ProblemCard(R.drawable.ic_emergency_filled, stringResource(R.string.title_blocking_paused, pauseEndText(end)), stringResource(R.string.msg_blocking_paused))
}

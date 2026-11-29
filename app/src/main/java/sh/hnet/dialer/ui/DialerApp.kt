@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.about.WhatsNew
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.Recents
import sh.hnet.dialer.model.RecentsFilter
import sh.hnet.dialer.phone.Access
import sh.hnet.dialer.ui.blocking.BlockedNumbersScreen
import sh.hnet.dialer.ui.blocking.BlockingScreen
import sh.hnet.dialer.ui.blocking.PrefixesScreen
import sh.hnet.dialer.ui.calls.CallHost
import sh.hnet.dialer.ui.calls.CallViewModel
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.components.LocalAvatarColors
import sh.hnet.dialer.ui.components.LocalSnackbarLift
import sh.hnet.dialer.ui.incall.CallBar
import sh.hnet.dialer.ui.incall.FailedCallDialog
import sh.hnet.dialer.ui.keypad.KeypadScreen
import sh.hnet.dialer.ui.people.ContactsScreen
import sh.hnet.dialer.ui.people.FavoritesScreen
import sh.hnet.dialer.ui.people.PersonScreen
import sh.hnet.dialer.ui.people.SearchScreen
import sh.hnet.dialer.ui.recents.CallDetailsScreen
import sh.hnet.dialer.ui.recents.RecentsScreen
import sh.hnet.dialer.ui.recents.deleteWithUndo
import sh.hnet.dialer.ui.settings.AboutScreen
import sh.hnet.dialer.ui.settings.AppLicenseScreen
import sh.hnet.dialer.ui.settings.AppearanceScreen
import sh.hnet.dialer.ui.settings.BackupScreen
import sh.hnet.dialer.ui.settings.CallsSettingsScreen
import sh.hnet.dialer.ui.settings.LanguageScreen
import sh.hnet.dialer.ui.settings.LicensesScreen
import sh.hnet.dialer.ui.settings.ResetScreen
import sh.hnet.dialer.ui.settings.SettingsRootScreen
import sh.hnet.dialer.ui.settings.SimForPeopleScreen
import sh.hnet.dialer.ui.settings.VoicemailSettingsScreen
import sh.hnet.dialer.ui.settings.WhatsNewScreen
import sh.hnet.dialer.ui.welcome.WizardScreen

/** A destination asked for from outside (a `tel:` link, the dial intent): shown over whatever was open; [serial] tells two equal requests apart. */
data class DestinationRequest(val tab: Tab, val serial: Int, val callBack: CallBack? = null)

/** Call back from a missed-call notification: the number, and its missed calls, seen by calling back. */
data class CallBack(val number: String, val seen: List<Long>)

/**
 * The app's shell, as Clock's (SPEC §3): the four destinations under the navigation bar on one back
 * stack, Search, the person page, Settings and their pages pushed over them without the bar, one
 * snackbar host, and what every screen shares: the calls (with their permission dialog and messages),
 * the contacts read once, the avatars' colors.
 *
 * @param startTab The destination to open on
 * @param request A destination asked for from outside
 */
@Composable
fun DialerApp(startTab: Tab, request: DestinationRequest?) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val scope = rememberCoroutineScope()
    val stack = rememberNavBackStack(Screen.Home)
    // One per activity, above the entries' own view model stores
    val calls: CallViewModel = viewModel()
    val listSettings by app.preferences.listSettings.collectAsStateWithLifecycle(ListSettings())
    // The contacts are read in the app's language, and again once access may have changed (the system's settings, the dialog)
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(locale) { app.contactBook.setLocale(locale) }
    LifecycleResumeEffect(Unit) {
        app.contactBook.refreshAccess()
        // The history's too: Keypad, Search and Favorites read it as well as Recents
        app.history.refreshAccess()
        // The blocked list too: the role may have come or gone meanwhile
        app.blocked.refresh()
        // And the calling accounts (a SIM added, a default chosen in the system)
        app.sims.refresh()
        app.voicemailStatus.refresh()
        onPauseOrDispose {}
    }

    var tab by rememberSaveable { mutableStateOf(startTab) }
    // System back on a destination returns to the one before it, once, then leaves the app (SPEC §3.2)
    var previousTab by rememberSaveable { mutableStateOf<Tab?>(null) }
    fun select(next: Tab) {
        if (next == tab) return
        previousTab = tab
        tab = next
        scope.launch { app.preferences.setLastDestination(next) }
    }
    // Asked for from outside (a tel: link): shown, but neither remembered for the launcher nor a step for Back, which returns to the app that asked
    LaunchedEffect(request) {
        val wanted = request?.tab ?: return@LaunchedEffect
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        // Recents from outside (a missed call's notification, the history's intent) with filter All (SPEC §3.2): the missed call is in it
        if (wanted == Tab.RECENTS) app.recentsFilter.value = RecentsFilter.ALL
        tab = wanted
        previousTab = null
        // Call back from a missed-call notification: called the app's way (permission, emergency rules); its calls seen, as the user acted on them
        request.callBack?.let { callBack ->
            calls.call(callBack.number)
            app.history.markSeen(callBack.seen)
        }
    }

    val snackbars = remember { SnackbarHostState() }
    // A failed call whose card closed by itself while the user was in the app (SPEC §10.3): said once, with Show
    val failure by app.calls.failure.collectAsStateWithLifecycle()
    var failedCall by remember { mutableStateOf<CallStore.FailureNotice?>(null) }
    val failedReason = stringResource(R.string.msg_call_failed_reason)
    val show = stringResource(R.string.button_show)
    LaunchedEffect(failure) {
        val notice = failure ?: return@LaunchedEffect
        app.calls.failure.value = null
        val label = notice.call.end?.label?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        // Only just now: not when the app is opened later
        if (System.currentTimeMillis() - notice.at > FAILURE_FRESH_MS) return@LaunchedEffect
        snackbars.currentSnackbarData?.dismiss()
        if (snackbars.showSnackbar(failedReason.format(label.trimEnd('.')), actionLabel = show, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) failedCall = notice
    }
    failedCall?.let { notice -> FailedCallDialog(notice.call, onDismiss = { failedCall = null }, onCallAgain = { failedCall = null; app.calls.callAgain(notice.call, notice.account) }) }
    // After an update, once: "Updated to x.y.z" with What's new (as ComfyChair)
    val updatedTo = stringResource(R.string.whats_new_updated_snackbar)
    val whatsNew = stringResource(R.string.whats_new_title)
    // The first run (SPEC §20): the wizard instead of the app until it is done
    var wizard by rememberSaveable { mutableStateOf(!Access.wizardDone(app)) }
    // An install that had the role before the SIMs came (4b): the phone numbers asked once, outside the wizard
    val askNumbers = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // An empty answer is a request the system dropped (another was showing): asked again on the next start
        if (result.isNotEmpty()) Access.markPhoneNumbersAsked(app)
        app.sims.refresh()
    }
    LaunchedEffect(wizard) {
        if (!wizard && Access.isDefaultDialer(app) && !Access.phoneNumbersGranted(app) && !Access.phoneNumbersAsked(app)) {
            askNumbers.launch(arrayOf(Manifest.permission.READ_PHONE_NUMBERS))
        }
    }
    // Not over the wizard: the notice waits for the app
    LaunchedEffect(wizard) {
        if (wizard) return@LaunchedEffect
        val version = WhatsNew.takeUpdateNotice(app) ?: return@LaunchedEffect
        if (snackbars.showSnackbar(updatedTo.format(version), actionLabel = whatsNew, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            stack.add(Screen.Settings)
            stack.add(Screen.SettingsAbout)
            stack.add(Screen.SettingsWhatsNew)
        }
    }

    val motion = MaterialTheme.motionScheme
    val spatial: FiniteAnimationSpec<IntOffset> = motion.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = motion.defaultEffectsSpec()
    val fastEffects: FiniteAnimationSpec<Float> = motion.fastEffectsSpec()
    val density = LocalDensity.current
    val shift = with(density) { 30.dp.roundToPx() }

    val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    // A page's own Back leaves only while it is on top: a fast double tap during the pop doesn't take the page under it too
    val backFrom: (NavKey) -> () -> Unit = { key -> { if (stack.size > 1 && stack.lastOrNull() == key) stack.removeAt(stack.lastIndex) } }
    // A fast double tap pushes a page once
    val open: (Screen) -> Unit = { if (stack.lastOrNull() != it) stack.add(it) }
    val openSettings = { open(Screen.Settings) }
    val openSearch: (String) -> Unit = { open(Screen.Search(it)) }
    val openT9Results: (String) -> Unit = { open(Screen.Search(it, t9 = true)) }
    val openPerson: (ContactRow) -> Unit = { open(Screen.Person(it.lookupKey, it.id)) }
    val contactGone = stringResource(R.string.msg_contact_gone)
    val noContactsApp = stringResource(R.string.msg_contacts_app_missing)
    // Edit before calling (SPEC §7.2): the number on the keypad, the pages over the destinations closed
    val editBeforeCalling: (String) -> Unit = { number ->
        app.keypadNumber.value = NumberInput.ofStored(number)
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        select(Tab.KEYPAD)
    }
    // The navigation bar's height (with the system's navigation area), which snackbars stay above on the destinations
    var barHeight by remember { mutableStateOf(0.dp) }
    // A showing snackbar's height, which a page's FAB rises by
    var snackbarHeight by remember { mutableStateOf(0.dp) }
    val snackbarLift = if (snackbars.currentSnackbarData != null) snackbarHeight else 0.dp
    val resources = LocalResources.current
    // Recents is selecting: no navigation bar meanwhile
    var selecting by remember { mutableStateOf(false) }
    // A delete waiting for its Undo is carried out when the app leaves (as Contacts)
    // Not for a recreation (dark mode, the language): the delete keeps waiting, and is carried out at the next real stop
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) app.history.commit() }

    if (wizard) {
        Box(Modifier.fillMaxSize()) {
            WizardScreen(snackbars, scope, onDone = {
                Access.markWizardDone(app)
                scope.launch {
                    // The first destination ever (SPEC §3.2): chosen now, with the role the wizard may have just brought, before the app shows
                    if (request == null && app.preferences.lastDestination.first() == null) tab = if (Access.isDefaultDialer(app)) Tab.RECENTS else Tab.CONTACTS
                    wizard = false
                }
            })
            // The restore's messages over the wizard: above its page's button, never over it (the family's decision of 28 Nov 2026: 88 dp –
            // the button's 56 dp, 16 dp under it and as much between it and the snackbar)
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp)) { data ->
                Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
        return
    }

    CompositionLocalProvider(LocalCalls provides calls, LocalAvatarColors provides listSettings.avatarColors, LocalSnackbarLift provides snackbarLift) {
        CallHost(calls, snackbars, scope)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxSize()) {
                NavDisplay(
                    backStack = stack,
                    onBack = back,
                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>(), rememberViewModelStoreNavEntryDecorator()),
                    // Shared axis X between the destinations and the pages over them
                    transitionSpec = {
                        (slideInHorizontally(spatial) { shift } + fadeIn(effects)) togetherWith
                            (slideOutHorizontally(spatial) { -shift } + fadeOut(fastEffects))
                    },
                    popTransitionSpec = {
                        (slideInHorizontally(spatial) { -shift } + fadeIn(effects)) togetherWith
                            (slideOutHorizontally(spatial) { shift } + fadeOut(fastEffects))
                    },
                    predictivePopTransitionSpec = {
                        (slideInHorizontally(spatial) { -shift } + fadeIn(effects)) togetherWith
                            (slideOutHorizontally(spatial) { shift } + fadeOut(fastEffects))
                    },
                    entryProvider = entryProvider<NavKey> {
                        entry<Screen.Home> {
                            BackHandler(enabled = previousTab != null) {
                                previousTab?.let { tab = it; scope.launch { app.preferences.setLastDestination(it) } }
                                previousTab = null
                            }
                            Column(Modifier.fillMaxSize()) {
                                AnimatedContent(
                                    targetState = tab,
                                    // Fade through between destinations
                                    transitionSpec = { (fadeIn(effects) + scaleIn(initialScale = 0.92f)) togetherWith fadeOut(fastEffects) },
                                    modifier = Modifier.weight(1f),
                                    label = "destination",
                                ) { current ->
                                    when (current) {
                                        Tab.FAVORITES -> FavoritesScreen({ openSearch("") }, openSettings, openPerson, onOpenDetails = { open(Screen.CallDetails(it)) }, snackbars = snackbars, messageScope = scope)
                                        Tab.RECENTS -> RecentsScreen(
                                            { openSearch("") },
                                            openSettings,
                                            onOpenDetails = { open(Screen.CallDetails(it)) },
                                            snackbars = snackbars,
                                            messageScope = scope,
                                            onSelecting = { selecting = it },
                                        )
                                        Tab.CONTACTS -> ContactsScreen({ openSearch("") }, openSettings, openPerson, snackbars, scope)
                                        Tab.KEYPAD -> KeypadScreen(snackbars, messageScope = scope, onOpenSearch = openT9Results, onOpenPerson = openPerson, onOpenDetails = { open(Screen.CallDetails(it)) })
                                    }
                                }
                                // The call bar over the navigation bar while a call exists (SPEC §3.4); snackbars stay above both.
                                // Both hidden while Recents selects (its floating toolbar takes the bottom, SPEC §6.5)
                                if (!selecting) Column(Modifier.onSizeChanged { barHeight = with(density) { it.height.toDp() } }) {
                                    CallBar()
                                    ShortNavigationBar {
                                        Tab.entries.forEach { item ->
                                            val selected = item == tab
                                            ShortNavigationBarItem(
                                                selected = selected,
                                                onClick = { select(item) },
                                                icon = {
                                                    val icon = painterResource(if (selected) item.selectedIcon else item.icon)
                                                    if (item == Tab.RECENTS) RecentsTabIcon(icon) else Icon(icon, contentDescription = null)
                                                },
                                                label = { Text(stringResource(item.label), maxLines = 1) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        entry<Screen.Search> { key -> SearchScreen(key.query, key.t9, onBack = backFrom(key), onOpenPerson = openPerson, onOpenDetails = { open(Screen.CallDetails(it)) }) }
                        entry<Screen.Person> { key ->
                            PersonScreen(
                                key.lookupKey,
                                key.id,
                                // Only the page on top leaves (a page under another never pops the one above it)
                                onBack = { if (stack.lastOrNull() == key) stack.removeAt(stack.lastIndex) },
                                onGone = {
                                    // Only the page that found its contact gone closes, once
                                    if (stack.lastOrNull() == key) {
                                        stack.removeAt(stack.lastIndex)
                                        scope.showMessage(snackbars, contactGone)
                                    }
                                },
                                onNoContactsApp = { scope.showMessage(snackbars, noContactsApp) },
                                onEditBeforeCalling = editBeforeCalling,
                                onOpenCalls = { first, numbers -> open(Screen.CallDetails(first, numbers)) },
                                snackbars = snackbars,
                                messageScope = scope,
                            )
                        }
                        entry<Screen.CallDetails> { key ->
                            CallDetailsScreen(
                                key.key,
                                key.numbers,
                                snackbars = snackbars,
                                messageScope = scope,
                                onBack = { if (stack.lastOrNull() == key) stack.removeAt(stack.lastIndex) },
                                onOpenPerson = openPerson,
                                onEditBeforeCalling = editBeforeCalling,
                                onNoContactsApp = { scope.showMessage(snackbars, noContactsApp) },
                                // Back where the page was opened from; the app-wide snackbar offers Undo there (SPEC §6.6)
                                onDeleted = { ids ->
                                    if (stack.lastOrNull() == key) stack.removeAt(stack.lastIndex)
                                    deleteWithUndo(app.history, ids, ids.size, resources, snackbars, scope)
                                },
                            )
                        }
                        entry<Screen.SettingsCalls> { CallsSettingsScreen(onBack = backFrom(Screen.SettingsCalls), onOpenSimForPeople = { open(Screen.SimForPeople) }, snackbars = snackbars, messageScope = scope) }
                        entry<Screen.SimForPeople> { SimForPeopleScreen(onBack = backFrom(Screen.SimForPeople), snackbars = snackbars, messageScope = scope) }
                        entry<Screen.SettingsVoicemail> { VoicemailSettingsScreen(onBack = backFrom(Screen.SettingsVoicemail), snackbars = snackbars, messageScope = scope) }
                        entry<Screen.SettingsBlocking> { BlockingScreen(onBack = backFrom(Screen.SettingsBlocking), onOpenList = { open(Screen.BlockedNumbers) }, onOpenPrefixes = { open(Screen.BlockingPrefixes) }) }
                        entry<Screen.BlockedNumbers> { BlockedNumbersScreen(onBack = backFrom(Screen.BlockedNumbers), snackbars = snackbars, messageScope = scope) }
                        entry<Screen.BlockingPrefixes> { PrefixesScreen(onBack = backFrom(Screen.BlockingPrefixes), snackbars = snackbars, messageScope = scope) }
                        entry<Screen.Settings> {
                            SettingsRootScreen(
                                onBack = backFrom(Screen.Settings),
                                onOpenCalls = { open(Screen.SettingsCalls) },
                                onOpenAppearance = { open(Screen.SettingsAppearance) },
                                onOpenBlocking = { open(Screen.SettingsBlocking) },
                                onOpenVoicemail = { open(Screen.SettingsVoicemail) },
                                onOpenLanguage = { open(Screen.SettingsLanguage) },
                                onOpenBackup = { open(Screen.SettingsBackup) },
                                onOpenReset = { open(Screen.SettingsReset) },
                                onOpenAbout = { open(Screen.SettingsAbout) },
                            )
                        }
                        entry<Screen.SettingsBackup> { BackupScreen(onBack = backFrom(Screen.SettingsBackup), snackbars = snackbars, messageScope = scope) }
                        entry<Screen.SettingsAbout> {
                            AboutScreen(
                                onBack = backFrom(Screen.SettingsAbout),
                                onOpenWhatsNew = { open(Screen.SettingsWhatsNew) },
                                onOpenLicense = { open(Screen.SettingsLicense) },
                                onOpenLicenses = { open(Screen.SettingsLicenses) },
                            )
                        }
                        entry<Screen.SettingsAppearance> { AppearanceScreen(onBack = backFrom(Screen.SettingsAppearance)) }
                        entry<Screen.SettingsLicenses> { LicensesScreen(onBack = backFrom(Screen.SettingsLicenses)) }
                        entry<Screen.SettingsLanguage> { LanguageScreen(onBack = backFrom(Screen.SettingsLanguage)) }
                        entry<Screen.SettingsReset> { ResetScreen(onBack = backFrom(Screen.SettingsReset)) }
                        entry<Screen.SettingsWhatsNew> { WhatsNewScreen(onBack = backFrom(Screen.SettingsWhatsNew)) }
                        entry<Screen.SettingsLicense> { AppLicenseScreen(onBack = backFrom(Screen.SettingsLicense)) }
                    },
                )
                // One host for every page: above the navigation bar on the destinations, above the system's area elsewhere
                val onHome = stack.lastOrNull() == Screen.Home
                val systemBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).padding(bottom = if (!onHome) systemBar else if (selecting) systemBar + 88.dp else barHeight)) { data ->
                    Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp).onSizeChanged { snackbarHeight = with(density) { it.height.toDp() } })
                }
            }
        }
    }
}

/** A failure notice older than this is not shown (the user came back to the app later). */
private const val FAILURE_FRESH_MS = 10_000L

/** Recents' tab icon with the new missed calls' count (SPEC §6.3), until they are seen; reads the history itself, so a change redraws only the icon. */
@Composable
private fun RecentsTabIcon(icon: Painter) {
    val app = LocalContext.current.applicationContext as DialerApplication
    val history by app.history.state.collectAsStateWithLifecycle()
    val unseen = (history as? HistoryState.Ready)?.calls?.let(Recents::unseenCount) ?: 0
    BadgedBox(badge = { if (unseen > 0) Badge { Text(unseen.toString()) } }) {
        Icon(icon, contentDescription = null)
    }
}

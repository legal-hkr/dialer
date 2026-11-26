@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.launch
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.about.WhatsNew
import sh.hnet.dialer.ui.keypad.KeypadScreen
import sh.hnet.dialer.ui.settings.AboutScreen
import sh.hnet.dialer.ui.settings.AppLicenseScreen
import sh.hnet.dialer.ui.settings.LanguageScreen
import sh.hnet.dialer.ui.settings.LicensesScreen
import sh.hnet.dialer.ui.settings.ResetScreen
import sh.hnet.dialer.ui.settings.SettingsRootScreen
import sh.hnet.dialer.ui.settings.WhatsNewScreen

/** A destination asked for from outside (a `tel:` link, the dial intent): shown over whatever was open; [serial] tells two equal requests apart. */
data class DestinationRequest(val tab: Tab, val serial: Int)

/**
 * The app's shell, as Clock's (SPEC §3): the four destinations under the navigation bar on one back
 * stack, Settings and their pages pushed over them without the bar, one snackbar host.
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
        tab = wanted
        previousTab = null
    }

    val snackbars = remember { SnackbarHostState() }
    // After an update, once: "Updated to x.y.z" with What's new (as ComfyChair)
    val updatedTo = stringResource(R.string.whats_new_updated_snackbar)
    val whatsNew = stringResource(R.string.whats_new_title)
    LaunchedEffect(Unit) {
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
    val open: (Screen) -> Unit = { stack.add(it) }
    val openSettings = { open(Screen.Settings) }
    // The navigation bar's height (with the system's navigation area), which snackbars stay above on the destinations
    var barHeight by remember { mutableStateOf(0.dp) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            NavDisplay(
                backStack = stack,
                onBack = back,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>()),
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
                                    // Favorites and Contacts come with part 1b, Recents with stage 3
                                    Tab.FAVORITES, Tab.RECENTS, Tab.CONTACTS -> PlaceholderScreen(stringResource(current.label), onOpenSettings = openSettings)
                                    Tab.KEYPAD -> KeypadScreen(snackbars, messageScope = scope)
                                }
                            }
                            ShortNavigationBar(Modifier.onSizeChanged { barHeight = with(density) { it.height.toDp() } }) {
                                Tab.entries.forEach { item ->
                                    val selected = item == tab
                                    ShortNavigationBarItem(
                                        selected = selected,
                                        onClick = { select(item) },
                                        icon = { Icon(painterResource(if (selected) item.selectedIcon else item.icon), contentDescription = null) },
                                        label = { Text(stringResource(item.label), maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                    entry<Screen.Settings> {
                        SettingsRootScreen(
                            onBack = back,
                            onOpenLanguage = { open(Screen.SettingsLanguage) },
                            onOpenReset = { open(Screen.SettingsReset) },
                            onOpenAbout = { open(Screen.SettingsAbout) },
                        )
                    }
                    entry<Screen.SettingsAbout> {
                        AboutScreen(
                            onBack = back,
                            onOpenWhatsNew = { open(Screen.SettingsWhatsNew) },
                            onOpenLicense = { open(Screen.SettingsLicense) },
                            onOpenLicenses = { open(Screen.SettingsLicenses) },
                        )
                    }
                    entry<Screen.SettingsLicenses> { LicensesScreen(onBack = back) }
                    entry<Screen.SettingsLanguage> { LanguageScreen(onBack = back) }
                    entry<Screen.SettingsReset> { ResetScreen(onBack = back) }
                    entry<Screen.SettingsWhatsNew> { WhatsNewScreen(onBack = back) }
                    entry<Screen.SettingsLicense> { AppLicenseScreen(onBack = back) }
                },
            )
            // One host for every page: above the navigation bar on the destinations, above the system's area elsewhere
            val onHome = stack.lastOrNull() == Screen.Home
            val systemBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).padding(bottom = if (onHome) barHeight else systemBar)) { data ->
                Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

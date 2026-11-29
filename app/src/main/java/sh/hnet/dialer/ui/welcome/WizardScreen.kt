@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.welcome

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import sh.hnet.dialer.R
import sh.hnet.dialer.phone.Access
import sh.hnet.dialer.ui.components.AppLogo
import sh.hnet.dialer.ui.components.FormPage
import sh.hnet.dialer.ui.components.RowIcon
import sh.hnet.dialer.ui.components.SettingsRadioRow
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.settings.rememberRestoreAction

private enum class Step { ACCESS, BACKUP }

/**
 * The first run (SPEC §20, board 11; the family's wizard as Camera's): Access with the app's mark, what
 * the role is for, and a row for each access – done, or its button – then the backup or a fresh start
 * (LOGIKA §21.4). Next is always enabled: the app works without the role too, as a phone book with a
 * keypad calling through the system's phone app. Full-screen calls has a row only when the system
 * doesn't give it (LOGIKA D3). Everything already given at the start skips the access step. Lies over
 * the app until it is done.
 */
@Composable
fun WizardScreen(snackbars: SnackbarHostState, messageScope: CoroutineScope, onDone: () -> Unit) {
    val access = rememberAccess()
    val startedWithAccess = rememberSaveable { access.state.let { it.role && it.notifications && it.fullScreen } }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val steps = buildList {
        if (!startedWithAccess) add(Step.ACCESS)
        add(Step.BACKUP)
    }
    val step = steps.getOrElse(index) { steps.last() }
    val next: () -> Unit = { if (index >= steps.lastIndex) onDone() else index++ }
    val label = stringResource(R.string.label_step, index + 1, steps.size)
    when (step) {
        Step.ACCESS -> AccessStep(label, onNext = next)
        Step.BACKUP -> BackupStep(label, snackbars, messageScope, onNext = next)
    }
}

/** A step's frame: the app's mark, "Step n of 2", the title and its paragraph, then the step's own content. */
@Composable
private fun WizardStep(step: String, title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    FormPage(title = null, confirmLabel = confirmLabel, onConfirm = onConfirm, contentSpacing = 0.dp) {
        Spacer(Modifier.height(16.dp))
        AppLogo(titleInset = TITLE_INSET)
        Text(step, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = TITLE_INSET))
        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 4.dp).semantics { heading() })
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 12.dp, bottom = 20.dp))
        content()
    }
}

/** Step 1 (SPEC §20): what the role is for, and a row for each access. */
@Composable
private fun AccessStep(step: String, onNext: () -> Unit) {
    val context = LocalContext.current
    val access = rememberAccess()
    val state = access.state
    val askRole = rememberRoleAsk(access)
    val askNotifications = rememberNotificationsAsk(access)
    // The full-screen row, once shown, stays (with its check once given) so the rows don't jump
    val fullScreenRow = rememberSaveable { !state.fullScreen }
    val rows = if (fullScreenRow) 3 else 2
    WizardStep(step, stringResource(R.string.app_name), stringResource(R.string.msg_welcome), stringResource(R.string.button_next), onNext) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AccessRow(
                0,
                rows,
                R.drawable.ic_phone_in_talk,
                stringResource(R.string.label_default_phone_app),
                stringResource(if (!state.role && state.roleRefused) R.string.desc_default_phone_app_refused else R.string.desc_default_phone_app),
                done = state.role,
                action = stringResource(R.string.button_set),
                onAction = askRole,
            )
            AccessRow(
                1,
                rows,
                R.drawable.ic_notifications,
                stringResource(R.string.label_notifications),
                stringResource(if (!state.notifications && Access.requestedNotifications(context)) R.string.desc_notifications_refused else R.string.desc_notifications),
                done = state.notifications,
                action = stringResource(R.string.button_allow),
                onAction = askNotifications,
            )
            if (fullScreenRow) {
                AccessRow(
                    2,
                    rows,
                    R.drawable.ic_fullscreen,
                    stringResource(R.string.label_full_screen_calls),
                    stringResource(if (state.fullScreen) R.string.desc_full_screen_calls else R.string.desc_full_screen_calls_off),
                    done = state.fullScreen,
                    action = stringResource(R.string.button_allow),
                    onAction = { Access.openFullScreenSettings(context) },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Step 2 (the family's question, LOGIKA §21.4): start fresh or restore a backup, and Start, which acts on the choice. */
@Composable
private fun BackupStep(step: String, snackbars: SnackbarHostState, messageScope: CoroutineScope, onNext: () -> Unit) {
    var restore by rememberSaveable { mutableStateOf(false) }
    val restoreAction = rememberRestoreAction(snackbars, messageScope, onRestored = onNext)
    WizardStep(step, stringResource(R.string.title_backup), stringResource(R.string.msg_wizard_backup), stringResource(R.string.button_start), onConfirm = { if (restore) restoreAction.pick() else onNext() }) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsRadioRow(groupShapes(0, 2), stringResource(R.string.title_start_fresh), selected = !restore, onSelect = { restore = false }, supporting = stringResource(R.string.desc_start_fresh))
            SettingsRadioRow(groupShapes(1, 2), stringResource(R.string.title_restore_backup), selected = restore, onSelect = { restore = true }, supporting = stringResource(R.string.desc_restore_backup_wizard))
        }
    }
}

/** A segmented row of an access (SPEC §20): its icon and what it is for (or what is missing), then a check when given, else its button. */
@Composable
private fun AccessRow(index: Int, count: Int, @DrawableRes icon: Int, title: String, supporting: String, done: Boolean, action: String, onAction: () -> Unit) {
    SegmentedListItem(
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { RowIcon(icon) },
        trailingContent = {
            if (done) {
                Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            } else {
                FilledTonalButton(onClick = onAction) { Text(action) }
            }
        },
        supportingContent = { Text(supporting) },
    ) {
        Text(title)
    }
}

/** Start inset of the title and texts, which the logo lines up with. */
private val TITLE_INSET = 8.dp

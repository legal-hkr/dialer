@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.welcome

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.phone.Access
import sh.hnet.dialer.ui.components.AppLogo
import sh.hnet.dialer.ui.components.FormPage
import sh.hnet.dialer.ui.components.RowIcon
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.settingsRowColors

/**
 * The first run (SPEC §20, board 11; the family's wizard as Camera's): the app's mark and name, what
 * the role is for, and a row for each access – done, or its button – then Next, always enabled: the
 * app works without the role too, as a phone book with a keypad calling through the system's phone
 * app. Full-screen calls has a row only when the system doesn't give it (LOGIKA D3). The family's
 * backup step comes with stage 7. Lies over the app until it is done.
 */
@Composable
fun WizardScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val access = rememberAccess()
    val state = access.state
    val askRole = rememberRoleAsk(access)
    val askNotifications = rememberNotificationsAsk(access)
    // The full-screen row, once shown, stays (with its check once given) so the rows don't jump
    val fullScreenRow = rememberSaveable { !state.fullScreen }
    val rows = if (fullScreenRow) 3 else 2
    FormPage(title = null, confirmLabel = stringResource(R.string.button_next), onConfirm = onDone, contentSpacing = 0.dp) {
        Spacer(Modifier.height(16.dp))
        AppLogo(titleInset = TITLE_INSET)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = TITLE_INSET).semantics { heading() })
        Text(
            stringResource(R.string.msg_welcome),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 12.dp, bottom = 20.dp),
        )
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

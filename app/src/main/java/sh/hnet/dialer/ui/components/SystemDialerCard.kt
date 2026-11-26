package sh.hnet.dialer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import sh.hnet.dialer.R

/**
 * The system's phone app is disabled or gone (LOGIKA D6): emergency calls, which Telecom always gives
 * to it, would run with no screen and couldn't be ended on the phone (Telecom refuses the power
 * button's end call for emergency calls; a headset button or the other side ends it). Only in
 * Settings › App (owner, 26 Nov 2026: not on the keypad); Enable opens its page in the system's settings.
 */
@Composable
fun SystemDialerCard(onEnable: () -> Unit, modifier: Modifier = Modifier) {
    ProblemCard(
        R.drawable.ic_phone_disabled,
        stringResource(R.string.title_system_dialer_disabled),
        stringResource(R.string.msg_system_dialer_disabled),
        modifier,
        action = stringResource(R.string.button_enable),
        onAction = onEnable,
    )
}

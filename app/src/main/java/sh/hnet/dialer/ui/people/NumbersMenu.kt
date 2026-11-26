@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.people

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.PhoneEntry

/**
 * A contact's numbers to call (SPEC §7.1, §8.1), the family's menu: one item per number (the number,
 * its type under it), and with [onOpenPerson] a second group with Open contact (Favorites' long press).
 */
@Composable
fun NumbersMenu(expanded: Boolean, phones: List<PhoneEntry>, onDismiss: () -> Unit, onCall: (PhoneEntry) -> Unit, onOpenPerson: (() -> Unit)? = null) {
    val groups = if (onOpenPerson != null) 2 else 1
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, groups)) {
            phones.forEachIndexed { index, phone ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(phone.display, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val type = typeLabel(phone)
                            if (type.isNotEmpty()) Text(type, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_call), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(index, phones.size).shape,
                    onClick = {
                        onDismiss()
                        onCall(phone)
                    },
                )
            }
        }
        if (onOpenPerson != null) {
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(1, groups)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_open_person), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_contacts), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    onClick = {
                        onDismiss()
                        onOpenPerson()
                    },
                )
            }
        }
    }
}

/**
 * The trailing call button of a contact's row (SPEC §7.1): tonal, calls the default number, the only
 * one, or opens the menu of numbers. A tooltip names it (SPEC §24).
 */
@Composable
fun ContactCallButton(contact: BookContact, onCall: (PhoneEntry) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val label = stringResource(R.string.content_description_call)
    Box {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
        ) {
            FilledTonalIconButton(onClick = { contact.callTarget?.let(onCall) ?: run { menu = true } }) {
                Icon(painterResource(R.drawable.ic_call), contentDescription = label)
            }
        }
        NumbersMenu(menu, contact.phones, onDismiss = { menu = false }, onCall = onCall)
    }
}

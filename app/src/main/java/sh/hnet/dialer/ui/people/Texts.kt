package sh.hnet.dialer.ui.people

import android.content.res.Resources
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import sh.hnet.dialer.R
import sh.hnet.dialer.model.PhoneEntry

/**
 * A number's type as Contacts names it (its DetailTexts.typeLabel): the app's own name of the
 * storage's type, the user's label for a custom one, the system's name for the rare types neither
 * app names itself.
 */
@Composable
fun typeLabel(type: Int, label: String?): String = typeLabel(LocalResources.current, type, label)

/** [typeLabel] outside a composition (the call notification). */
fun typeLabel(resources: Resources, type: Int, label: String?): String {
    if (type == 0) return label.orEmpty()
    val ours = when (type) {
        Phone.TYPE_MOBILE -> R.string.label_type_phone_mobile
        Phone.TYPE_HOME -> R.string.label_type_phone_home
        Phone.TYPE_WORK -> R.string.label_type_phone_work
        Phone.TYPE_FAX_WORK -> R.string.label_type_phone_work_fax
        Phone.TYPE_FAX_HOME -> R.string.label_type_phone_home_fax
        Phone.TYPE_PAGER -> R.string.label_type_phone_pager
        Phone.TYPE_MAIN -> R.string.label_type_phone_main
        Phone.TYPE_OTHER -> R.string.label_type_phone_other
        else -> null
    }
    return if (ours != null) resources.getString(ours) else Phone.getTypeLabel(resources, type, label).toString()
}

@Composable
fun typeLabel(phone: PhoneEntry): String = typeLabel(phone.type, phone.label)

/** The matched part in the primary color, medium weight (SPEC §5.4, §9; as Contacts' search). */
@Composable
fun highlighted(text: String, range: IntRange?): AnnotatedString {
    val style = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    return buildAnnotatedString {
        if (range == null || range.first < 0 || range.last >= text.length) {
            append(text)
        } else {
            append(text.substring(0, range.first))
            withStyle(style) { append(text.substring(range)) }
            append(text.substring(range.last + 1))
        }
    }
}

/** "Mobile: 601 234 567" (as Contacts' search lines), the number's matched digits highlighted; the type alone missing, the number alone. */
@Composable
fun phoneLine(phone: PhoneEntry, range: IntRange?): AnnotatedString {
    val type = typeLabel(phone)
    val number = highlighted(phone.display, range)
    if (type.isEmpty()) return number
    val marker = "\u0000"
    val template = stringResource(R.string.label_match_phone, type, marker)
    return buildAnnotatedString {
        append(template.substringBefore(marker))
        append(number)
        append(template.substringAfter(marker, ""))
    }
}

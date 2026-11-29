package sh.hnet.dialer.ui.people

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

/**
 * What belongs to the contacts app (Product rules: the list is only for calling): adding, editing and
 * opening a contact, and Contacts itself. Each returns false when no app takes it, for the snackbar
 * `msg_no_contacts_app` (adding) or `msg_contacts_app_missing` (the rest).
 */
object ContactIntents {
    /** The family's Contacts, opened for Favorites' empty state (SPEC §8.3) before any other contacts app. */
    private const val FAMILY_CONTACTS = "sh.hnet.contacts"

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        // A contacts app whose page isn't open to others (not exported, a permission of its own): as if there were none
        false
    }

    private fun lookupUri(lookupKey: String, id: Long): Uri = ContactsContract.Contacts.getLookupUri(id, lookupKey)

    /** The contacts app's new contact, with [number] filled in when given. */
    fun newContact(context: Context, number: String? = null): Boolean {
        val intent = Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
        if (number != null) intent.putExtra(ContactsContract.Intents.Insert.PHONE, number)
        return start(context, intent)
    }

    /** The contact in the contacts app (Open in Contacts, the star on the person page). */
    fun view(context: Context, lookupKey: String, id: Long): Boolean = start(context, Intent(Intent.ACTION_VIEW, lookupUri(lookupKey, id)))

    /** The contacts app's editor on the contact. */
    fun edit(context: Context, lookupKey: String, id: Long): Boolean =
        start(context, Intent(Intent.ACTION_EDIT, lookupUri(lookupKey, id)).putExtra("finishActivityOnSaveCompleted", true))

    /** Contacts: the family's if installed, else the phone's default contacts app. */
    fun openContactsApp(context: Context): Boolean {
        context.packageManager.getLaunchIntentForPackage(FAMILY_CONTACTS)?.let { if (start(context, it)) return true }
        return start(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** A message to [number], or null when no app sends messages (the owner's phone: SPEC §23). */
    fun message(context: Context, number: String): Intent? {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
        return intent.takeIf { context.packageManager.resolveActivity(it, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())) != null }
    }

    fun send(context: Context, intent: Intent): Boolean = start(context, intent)
}

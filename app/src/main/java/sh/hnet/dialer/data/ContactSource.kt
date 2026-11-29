package sh.hnet.dialer.data

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import sh.hnet.dialer.model.Avatars
import sh.hnet.dialer.model.BookContact
import sh.hnet.dialer.model.ContactList
import sh.hnet.dialer.model.ContactRow
import sh.hnet.dialer.model.ListSettings
import sh.hnet.dialer.model.MatchKind
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneEntry
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.SearchField

/**
 * A contact as the person page shows it (SPEC §7.2).
 *
 * @param photo The large photo's address; [thumbnail] the list's, shown while the large one is read
 */
data class PersonDetails(
    val id: Long,
    val lookupKey: String,
    val name: String,
    val photo: String?,
    val thumbnail: String?,
    val starred: Boolean,
    val initials: String?,
    val phones: List<PhoneEntry>,
)

/**
 * The system's contacts storage, read for the lists, search, T9 and the person page; only contacts
 * with a phone number (SPEC §7.1). The app never keeps a copy and never writes: everything is read
 * when shown and again when the storage says it changed. The names, letters and avatars are read as
 * Contacts reads them (its data/ContactSource.kt), so a person looks the same in both apps.
 */
class ContactSource(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    fun hasAccess(): Boolean = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Emits whenever the storage changes; not at once – readers start with `onStart`. Without access it never emits: the system refuses to watch the storage then. */
    val changes: Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        val watching = hasAccess() && try {
            resolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer)
            true
        } catch (_: SecurityException) {
            false
        }
        awaitClose { if (watching) resolver.unregisterContentObserver(observer) }
    }

    /** Every contact with a number, unsorted (the book sorts in the app's language), with its numbers and what search looks in. */
    suspend fun contacts(settings: ListSettings): List<BookContact> = withContext(Dispatchers.IO) {
        val region = region()
        val data = data(region)
        val result = ArrayList<BookContact>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                ContactsContract.Contacts.DISPLAY_NAME_ALTERNATIVE,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
                ContactsContract.Contacts.STARRED,
                ContactsContract.Contacts.PHOTO_FILE_ID,
                ContactsContract.Contacts.PHOTO_ID,
                ContactsContract.Contacts.PHOTO_URI,
            ),
            "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1", null, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val read = data[id] ?: continue
                val phones = PhoneBook.distinct(read.phones)
                // A number the storage counts but no row of which is readable (gone meanwhile): nothing to call
                if (phones.isEmpty()) continue
                val primary = cursor.getString(2).orEmpty()
                val alternative = cursor.getString(3)?.takeIf { it.isNotBlank() } ?: primary
                val parts = read.name
                val row = ContactRow(
                    id = id,
                    lookupKey = cursor.getString(1).orEmpty(),
                    name = if (settings.lastFirst) alternative else primary,
                    sortName = ContactList.sortName(parts?.given, parts?.middle, parts?.family, settings.sortByLast, if (settings.sortByLast) alternative else primary),
                    photo = photoAddress(cursor.getString(4), cursor.getString(6), cursor.getString(7)),
                    starred = cursor.getInt(5) != 0,
                    initials = parts?.let { Avatars.initials(it.given, it.family, Locale.getDefault()) },
                    largePhoto = photoAddress(cursor.getString(8), cursor.getString(6), cursor.getString(7)),
                )
                result += BookContact(row, phones, read.fields + phones.map { SearchField(MatchKind.PHONE, it.display, it.type, it.label) })
            }
        }
        result
    }

    private class NameParts(val given: String?, val middle: String?, val family: String?)

    private class ContactData {
        var name: NameParts? = null
        var nameFromShown = false
        val phones = ArrayList<PhoneEntry>()
        val fields = ArrayList<SearchField>()
    }

    /** Names, nicknames, companies and numbers of every contact, in one pass over the storage's data rows. */
    private fun data(region: String): Map<Long, ContactData> {
        val result = HashMap<Long, ContactData>()
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(
                ContactsContract.Data.CONTACT_ID, ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA3, ContactsContract.Data.DATA4,
                ContactsContract.Data.DATA5, ContactsContract.Data.DATA7, ContactsContract.Data.DATA8, ContactsContract.Data.DATA9,
                ContactsContract.Data._ID, ContactsContract.Data.IS_SUPER_PRIMARY, ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Contacts.NAME_RAW_CONTACT_ID,
            ),
            "${ContactsContract.Data.MIMETYPE} IN (?, ?, ?, ?) AND ${ContactsContract.Data.HAS_PHONE_NUMBER} = 1",
            arrayOf(StructuredName.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE),
            ContactsContract.Data._ID,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val read = result.getOrPut(cursor.getLong(0)) { ContactData() }
                fun text(column: Int) = cursor.getString(column)?.trim()?.takeIf { it.isNotEmpty() }
                fun add(kind: MatchKind, column: Int) = text(column)?.let { read.fields += SearchField(kind, it) }
                when (cursor.getString(1)) {
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        // Given, family, middle; then the phonetic given, middle, family
                        for (column in intArrayOf(3, 4, 6)) add(MatchKind.NAME, column)
                        listOfNotNull(text(7), text(8), text(9)).joinToString(" ").takeIf { it.isNotEmpty() }?.let { read.fields += SearchField(MatchKind.PHONETIC, it) }
                        // As Contacts: the entry the shown name comes from wins (a joined "Anna Nowak" with a local "Mama" files under N)
                        val shown = !cursor.isNull(13) && cursor.getLong(12) == cursor.getLong(13)
                        if (!read.nameFromShown && (read.name == null || shown)) {
                            val parts = NameParts(cursor.getString(3), cursor.getString(6), cursor.getString(4))
                            if (listOf(parts.given, parts.middle, parts.family).any { !it.isNullOrBlank() }) {
                                read.name = parts
                                read.nameFromShown = shown
                            }
                        }
                    }
                    Nickname.CONTENT_ITEM_TYPE -> add(MatchKind.NICKNAME, 2)
                    Organization.CONTENT_ITEM_TYPE -> {
                        // The company and the title (DATA4), as Contacts
                        add(MatchKind.COMPANY, 2)
                        add(MatchKind.COMPANY, 5)
                    }
                    Phone.CONTENT_ITEM_TYPE -> phone(cursor.getLong(10), text(2), if (cursor.isNull(3)) 0 else cursor.getInt(3), text(4), cursor.getInt(11) != 0, region)?.let { read.phones += it }
                }
            }
        }
        return result
    }

    private fun phone(dataId: Long, number: String?, type: Int, label: String?, isDefault: Boolean, region: String): PhoneEntry? {
        number ?: return null
        return PhoneEntry(dataId, number, displayNumber(number, region), type, label, isDefault)
    }

    /**
     * The contact a lookup key points to now – after a sync or a join it may have another id – with
     * what the person page shows; null when it is gone (SPEC §7.2). A contact whose numbers were all
     * removed (in Contacts, from Edit) stays, without numbers.
     */
    suspend fun details(lookupKey: String, id: Long, settings: ListSettings): PersonDetails? = withContext(Dispatchers.IO) {
        val uri = ContactsContract.Contacts.lookupContact(resolver, ContactsContract.Contacts.getLookupUri(id, lookupKey)) ?: return@withContext null
        val contactId = ContentUris.parseId(uri)
        var name = ""
        var photo: String? = null
        var thumbnail: String? = null
        var starred = false
        var key = lookupKey
        resolver.query(
            uri,
            arrayOf(
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.DISPLAY_NAME_ALTERNATIVE, ContactsContract.Contacts.PHOTO_URI,
                ContactsContract.Contacts.STARRED, ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.PHOTO_FILE_ID, ContactsContract.Contacts.PHOTO_ID,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ),
            null, null, null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@withContext null
            val primary = cursor.getString(0).orEmpty()
            name = if (settings.lastFirst) cursor.getString(1)?.takeIf { it.isNotBlank() } ?: primary else primary
            photo = photoAddress(cursor.getString(2), cursor.getString(5), cursor.getString(6))
            thumbnail = photoAddress(cursor.getString(7), cursor.getString(5), cursor.getString(6))
            starred = cursor.getInt(3) != 0
            key = cursor.getString(4) ?: lookupKey
        } ?: return@withContext null

        val region = region()
        val phones = ArrayList<PhoneEntry>()
        var parts: NameParts? = null
        var partsFromShown = false
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(
                ContactsContract.Data._ID, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA3,
                ContactsContract.Data.DATA5, ContactsContract.Data.IS_SUPER_PRIMARY, ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Contacts.NAME_RAW_CONTACT_ID,
            ),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?)", arrayOf(contactId.toString(), StructuredName.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE),
            ContactsContract.Data._ID,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                when (cursor.getString(1)) {
                    Phone.CONTENT_ITEM_TYPE -> phone(cursor.getLong(0), cursor.getString(2)?.trim()?.takeIf { it.isNotEmpty() }, if (cursor.isNull(3)) 0 else cursor.getInt(3), cursor.getString(4)?.takeIf { it.isNotBlank() }, cursor.getInt(6) != 0, region)?.let { phones += it }
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        // The same choice as the list's: the entry the shown name comes from
                        val shown = !cursor.isNull(8) && cursor.getLong(7) == cursor.getLong(8)
                        if (partsFromShown || (parts != null && !shown)) continue
                        // DATA2 given, DATA3 family, DATA5 middle
                        val read = NameParts(cursor.getString(3), cursor.getString(5), cursor.getString(4))
                        if (listOf(read.given, read.middle, read.family).any { !it.isNullOrBlank() }) {
                            parts = read
                            partsFromShown = shown
                        }
                    }
                }
            }
        }
        val distinct = PhoneBook.distinct(phones)
        PersonDetails(contactId, key, name, photo, thumbnail, starred, parts?.let { Avatars.initials(it.given, it.family, Locale.getDefault()) }, distinct)
    }

    /** The country calling code of the phone's region ("48"), for numbers typed with or without it; null when unknown. As Contacts. */
    fun countryCode(region: String = region()): String? {
        val national = "600000000"
        val international = PhoneNumberUtils.formatNumberToE164(national, region) ?: return null
        return international.removePrefix("+").removeSuffix(national.trimStart('0')).takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.length <= 3 }
    }

    /**
     * A photo's address with what tells this photo from the next (as Contacts): the storage keeps the
     * same address when a contact's photo is replaced, so the file's and the row's ids go into the
     * fragment, which [sh.hnet.dialer.ui.components.Avatar] drops before reading.
     */
    private fun photoAddress(uri: String?, fileId: String?, photoId: String?): String? = uri?.let { "$it#${fileId.orEmpty()}.${photoId.orEmpty()}" }

    /** The region numbers' keys read national numbers in ([sh.hnet.dialer.model.PhoneBook.region]): the SIM's country, which roaming doesn't change, else [region]. */
    fun keyRegion(): String {
        val sim = try {
            context.getSystemService(TelephonyManager::class.java)?.simCountryIso.orEmpty()
        } catch (_: UnsupportedOperationException) {
            ""
        }
        return sim.uppercase(Locale.ROOT).ifEmpty { region() }
    }

    /** The phone's region for numbers without a country code (as Contacts): the network's country, else the phone's region setting, else the app's language's (a language alone, "pl", has none). */
    fun region(): String {
        val network = try {
            context.getSystemService(TelephonyManager::class.java)?.networkCountryIso.orEmpty()
        } catch (_: UnsupportedOperationException) {
            // A device without telephony
            ""
        }
        return network.ifEmpty { PhoneNumbers.homeRegion ?: Locale.getDefault().country }.uppercase(Locale.ROOT)
    }

    /** A number as the lists and the page show it (as Contacts); as stored when it can't be formatted. */
    fun displayNumber(number: String, region: String = region()): String = formatDialable(number, region)
}

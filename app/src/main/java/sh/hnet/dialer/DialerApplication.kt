package sh.hnet.dialer

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import sh.hnet.dialer.backup.BackupManager
import sh.hnet.dialer.calls.CallStore
import sh.hnet.dialer.calls.Calling
import sh.hnet.dialer.calls.NoScreenWatch
import sh.hnet.dialer.data.BlockedNumbers
import sh.hnet.dialer.data.CallHistory
import sh.hnet.dialer.data.ContactBook
import sh.hnet.dialer.data.ContactSource
import sh.hnet.dialer.data.ScreeningJournal
import sh.hnet.dialer.data.SimMemory
import sh.hnet.dialer.data.UserUnlock
import sh.hnet.dialer.data.VoicemailStatusSource
import sh.hnet.dialer.model.BlockingRules
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.RecentsFilter
import sh.hnet.dialer.notify.CallNotifications
import sh.hnet.dialer.phone.SimAccounts
import sh.hnet.dialer.phone.VoicemailPlayback

class DialerApplication : Application() {
    /** Work that outlives a screen; lives as long as the process. A failure in one piece of it is that piece's alone: it never takes the process down, a call going on with it (as the call service's scope). */
    val appScope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, _ -> })

    /** Whether the phone was unlocked since it started: before, nothing the app stores is read (the in-call screen runs then too). */
    val unlock: UserUnlock by lazy { UserUnlock(this) }

    val preferences: Preferences by lazy { Preferences(this, unlock) }

    val contactSource: ContactSource by lazy { ContactSource(this) }

    /**
     * The blocking rules as last read, kept for the process (LOGIKA §19): the screening service answers
     * Telecom at once from them, since a late answer may reach another call's filter. Null until read.
     */
    val blockingRules: StateFlow<BlockingRules?> by lazy { preferences.blockingRulesKept.stateIn(appScope, SharingStarted.Eagerly, null) }

    /** The contacts for every destination, read once (LOGIKA §7). */
    val contactBook: ContactBook by lazy { ContactBook(contactSource, preferences, appScope, unlock) }

    /** Placing calls and the phone's facts (emergency numbers, the voicemail number). */
    val calling: Calling by lazy { Calling(this) }

    /** The calls Telecom gave the in-call service (LOGIKA §6.1). */
    val calls: CallStore by lazy { CallStore(this) }

    /** The call history (LOGIKA §9.1), for Recents, its badge and the details. */
    val history: CallHistory by lazy { CallHistory(this, appScope, screeningJournal.records) }

    /** The emergency pause and the rules' records (LOGIKA §19.4, §19.6). */
    val screeningJournal: ScreeningJournal by lazy { ScreeningJournal(this, appScope, unlock) }

    /** The calling accounts (LOGIKA §3) and the SIM remembered per contact (§5). */
    val sims: SimAccounts by lazy { SimAccounts(this, appScope) }
    val simMemory: SimMemory by lazy { SimMemory(this, appScope, unlock) }

    /** The app's one voicemail player, on the main thread (SPEC §17.3). */
    val voicemailPlayback: VoicemailPlayback by lazy { VoicemailPlayback(this, history, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }

    /** The visual voicemail sources' states (SPEC §17.3). */
    val voicemailStatus: VoicemailStatusSource by lazy { VoicemailStatusSource(this, appScope) }

    /** The system's blocked numbers (LOGIKA §10). */
    val blocked: BlockedNumbers by lazy { BlockedNumbers(this, appScope) }

    /** Backup and restore (LOGIKA §21); the date of the last backup kept beside the settings, not in them. */
    val backup: BackupManager by lazy { BackupManager(this, getSharedPreferences("backup", MODE_PRIVATE)) }

    /** Recents' filter: remembered while the app runs, All after a restart (SPEC §6.1). */
    val recentsFilter = MutableStateFlow(RecentsFilter.ALL)

    /** An emergency call this app placed that no screen shows (LOGIKA D7). */
    val noScreen: NoScreenWatch by lazy { NoScreenWatch(this) }

    /** The keypad's number, kept for the process (SPEC §3.1): it survives switching destinations and leaving the app for a moment. */
    val keypadNumber = MutableStateFlow(NumberInput())

    override fun onCreate() {
        PhoneNumbers.homeRegion = systemRegion()
        super.onCreate()
        // The region the numbers' keys read national numbers in (before anything works one out)
        PhoneBook.region = contactSource.keyRegion()
        CallNotifications.createChannels(this)
        // libphonenumber's metadata for the phone's country read once in the background: the keypad's first key doesn't wait for it
        appScope.launch(Dispatchers.Default) { PhoneNumbers.formatTyped("1", contactSource.region()) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The phone's region setting may have changed, or the SIM (its country comes with a configuration change): the history's keys follow
        val home = systemRegion()
        val homeChanged = home != PhoneNumbers.homeRegion
        // Set first: the keys' region falls back to it
        PhoneNumbers.homeRegion = home
        val keys = contactSource.keyRegion()
        if (homeChanged || keys != PhoneBook.region) {
            PhoneBook.region = keys
            // Before the first unlock the history isn't read yet: it is read with the new keys once it is
            if (unlock.isUnlocked()) history.rekey()
        }
    }

    /** The region of the phone's first language (not the app's own language, which may have none). */
    private fun systemRegion(): String? = Resources.getSystem().configuration.locales[0]?.country?.takeIf { it.length == 2 }
}

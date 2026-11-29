package sh.hnet.dialer.backup

import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import sh.hnet.dialer.BuildConfig
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.phone.Access

/**
 * Backup and restore (LOGIKA §21), as Contacts': writes a file the user picked and reads one back; a
 * restore replaces the settings and the blocking rules with the file's and adds its numbers to the
 * system's blocked list. Nothing is logged – least of all the numbers.
 */
class BackupManager(private val app: DialerApplication, private val stamps: SharedPreferences) {
    private val resolver = app.contentResolver
    private val _lastBackup = MutableStateFlow(stamps.getLong(LAST_BACKUP, 0L).takeIf { it > 0 })

    /** When the last backup was saved on this phone; null before the first. Not a setting. */
    val lastBackup: StateFlow<Long?> = _lastBackup.asStateFlow()

    sealed interface Created {
        /** [withoutBlocked]: the blocked list couldn't be read (not the default phone app), the file has none. */
        data class Saved(val fileName: String, val withoutBlocked: Boolean) : Created
        data class Failed(val fileName: String, val details: String) : Created
    }

    /** A picked file: checked ([check]), or not readable at all ([check] null, with [details]). */
    data class Picked(val fileName: String, val check: BackupCheck?, val details: String? = null)

    /** What became of the backup's blocked numbers in a restore. */
    enum class Restored {
        /** All added (or none in the backup). */
        DONE,

        /** None could be added: not the default phone app. */
        NO_ROLE,

        /** Some the system wouldn't take. */
        SOME_FAILED,

        /** The settings couldn't be written: nothing restored. */
        FAILED,
    }

    suspend fun create(uri: Uri): Created = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val backup = snapshot()
            val text = Backup.encode(backup)
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("No output")).use { it.write(text.toByteArray()) }
            val now = System.currentTimeMillis()
            stamps.edit { putLong(LAST_BACKUP, now) }
            _lastBackup.value = now
            Created.Saved(fileName, withoutBlocked = backup.blocked == null)
        } catch (e: IllegalArgumentException) {
            // A provider without the truncating mode
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: IOException) {
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Created.Failed(fileName, e.javaClass.simpleName)
        }
    }

    /** Reads the picked file once and checks it; nothing changes yet. */
    suspend fun read(uri: Uri): Picked = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val bytes = (resolver.openInputStream(uri) ?: throw IOException("No input")).use { input ->
                val read = input.readNBytes(MAX_BYTES + 1)
                if (read.size > MAX_BYTES) return@withContext Picked(fileName, BackupCheck.NotOurs("Larger than ${MAX_BYTES / 1_048_576} MB"))
                read
            }
            Picked(fileName, Backup.check(bytes.toString(Charsets.UTF_8)))
        } catch (e: IOException) {
            Picked(fileName, null, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Picked(fileName, null, e.javaClass.simpleName)
        }
    }

    /**
     * Replaces the settings and the blocking rules with the backup's (what it leaves out returns to its
     * default) and adds its blocked numbers to the system's list; nothing is taken off the list.
     */
    suspend fun restore(backup: BackupFile): Restored {
        try {
            app.preferences.replace(Backup.listSettings(backup.settings), Backup.blockingRules(backup.rules))
        } catch (_: IOException) {
            return Restored.FAILED
        }
        val numbers = backup.blocked?.let(Backup::blockedNumbers).orEmpty()
        if (numbers.isEmpty()) return Restored.DONE
        val result = app.blocked.block(numbers)
        return when {
            !result.failed -> Restored.DONE
            result.added.isEmpty() && !Access.isDefaultDialer(app) -> Restored.NO_ROLE
            else -> Restored.SOME_FAILED
        }
    }

    private suspend fun snapshot(): BackupFile = BackupFile(
        appVersion = BuildConfig.VERSION_NAME.removePrefix("v"),
        appVersionCode = BuildConfig.VERSION_CODE.toLong(),
        createdAt = Instant.now().toString(),
        settings = Backup.settingsOf(app.preferences.listSettings.first()),
        rules = Backup.rulesOf(app.preferences.blockingRules.first()),
        // Oldest first, so a restore adds them in the order they were blocked (the list shows the newest on top)
        blocked = app.blocked.numbers()?.asReversed(),
    )

    /** The name the picker shows for [uri]; null when its provider doesn't say. Never logged. */
    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val LAST_BACKUP = "last_backup"

        /** Far above any real backup: a few settings, the rules and the blocked list. */
        const val MAX_BYTES = 1_048_576
    }
}

package sh.hnet.dialer.diag

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class DiagState(
    val busy: Boolean = false,
    val summary: List<String> = emptyList(),
    val reportName: String? = null,
)

/** Reads the probe and keeps one report file per app run in Download/DialerDiag, rewritten after every reading. */
class DiagViewModel(application: Application) : AndroidViewModel(application) {

    private val resolver = application.contentResolver
    private val json = Json { prettyPrint = true }
    private var reportUri: Uri? = null
    private val reportName = "dialer-diag_${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.json"

    /** Every phone-state reading of this run, oldest first: the owner reads in several situations (LOGIKA D1) and one report keeps them all. */
    private val phoneStates = mutableListOf<JsonElement>()

    private val _state = MutableStateFlow(DiagState())
    val state: StateFlow<DiagState> = _state.asStateFlow()

    fun read() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val (sections, phoneState) = withContext(Dispatchers.IO) { TelephonyProbe(getApplication()).run() to PhoneStateProbe(getApplication()).read() }
                phoneStates += phoneState
                _state.update { it.copy(summary = summarize(sections) + summarizePhoneStates()) }
                save(JsonObject(sections + ("phoneStates" to JsonArray(phoneStates.toList()))))
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun text(@StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    private fun JsonElement?.obj(key: String): JsonElement? = (this as? JsonObject)?.get(key)

    private fun JsonElement?.str(key: String): String? = (obj(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

    private fun yesNo(value: String?): String = when (value) {
        "true" -> text(R.string.label_yes)
        "false" -> text(R.string.label_no)
        null -> "?"
        else -> value
    }

    /** The facts that decide the design, one line each; everything else is in the report. A section without access says so. */
    private fun summarize(sections: Map<String, JsonElement>): List<String> = buildList {
        val device = sections["device"]
        add(text(R.string.msg_summary_android, device.str("release") ?: "?", listOfNotNull(device.str("sdk"), device.str("sdkMinor")).joinToString(".").ifEmpty { "?" }, device.str("display") ?: "?"))
        val telecom = sections["telecom"]
        add(text(R.string.msg_summary_dialers, telecom.str("defaultDialer") ?: "?", telecom.str("systemDialer") ?: "?"))
        when (val accounts = sections["accounts"]) {
            is JsonArray -> accounts.forEach { account ->
                val capabilities = (account.obj("capabilities") as? JsonArray)?.joinToString { (it as JsonPrimitive).content } ?: "?"
                add(text(R.string.msg_summary_account, account.str("label") ?: "?", capabilities))
            }
            else -> add(text(R.string.msg_summary_no_access, text(R.string.label_section_phone)))
        }
        (sections["subscriptions"].obj("subscriptions") as? JsonArray)?.forEach { sub ->
            val config = sub.obj("carrierConfig").obj("summary")
            val voicemail = config.str("vvm_type_string")?.takeIf { it.isNotEmpty() } ?: text(R.string.label_no)
            add(text(R.string.msg_summary_sim, sub.str("slot") ?: "?", sub.str("carrierName") ?: "?", yesNo(config.str("carrier_volte_available_bool")), yesNo(config.str("carrier_wfc_ims_available_bool")), yesNo(config.str("carrier_vt_available_bool")), yesNo(config.str("rtt_supported_bool")), voicemail))
        }
        val routes = (sections["audio"].obj("communicationDevices") as? JsonArray)?.joinToString { (it as JsonPrimitive).content } ?: "?"
        add(text(R.string.msg_summary_audio, routes))
        add(text(R.string.msg_summary_proximity, yesNo(if (sections["sensors"].obj("proximity") is JsonObject) "true" else "false")))
        val contacts = sections["contacts"]
        if (contacts.str("skipped") != null) add(text(R.string.msg_summary_no_access, text(R.string.label_section_contacts)))
        else add(text(R.string.msg_summary_contacts, contacts.str("contactsWithNumber") ?: "?", contacts.str("starred") ?: "?", contacts.str("numbers") ?: "?"))
        val calls = sections["callLog"]
        if (calls.str("skipped") != null) add(text(R.string.msg_summary_no_access, text(R.string.label_section_call_log)))
        else {
            val features = calls.obj("features")
            add(text(R.string.msg_summary_call_log, calls.str("entries") ?: "?", features.str("volte") ?: "0", features.str("wifi") ?: "0", features.str("hd") ?: "0"))
        }
        sections.forEach { (name, section) -> section.str("error")?.let { add(text(R.string.msg_summary_error, name, it)) } }
    }

    /** One line per reading of this run, so the owner sees that each situation was caught. */
    private fun summarizePhoneStates(): List<String> = phoneStates.mapIndexed { index, reading ->
        val sims = (reading.obj("sims") as? JsonArray)?.joinToString("; ") { sim ->
            val ims = sim.obj("ims")
            text(R.string.msg_summary_phone_state_sim, sim.str("slot") ?: "?", sim.obj("serviceState").str("state") ?: "?", ims.str("registration") ?: ims.obj("registration").str("error")?.substringBefore(':') ?: "?", ims.str("registrationTransport") ?: "?")
        } ?: text(R.string.msg_summary_no_access, text(R.string.label_section_phone))
        val network = reading.obj("network")
        text(R.string.msg_summary_phone_state, index + 1, reading.str("readAt") ?: "?", yesNo(reading.str("airplaneMode")), yesNo(network.str("wifi")), sims)
    }

    private suspend fun save(report: JsonObject) = withContext(Dispatchers.IO) {
        val uri = reportUri ?: resolver.insert(
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, reportName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, REPORT_DIR)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        )?.also { reportUri = it } ?: error("MediaStore refused $reportName")
        resolver.openOutputStream(uri, "wt")!!.use { it.write(json.encodeToString(JsonObject.serializer(), report).toByteArray()) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        _state.update { it.copy(reportName = "$REPORT_DIR/$reportName") }
    }

    companion object {
        const val REPORT_DIR = "Download/DialerDiag"
    }
}

package sh.hnet.dialer.diag

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.ResolveInfoFlags
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.os.VibratorManager
import android.provider.BlockedNumberContract
import android.provider.CallLog.Calls
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.Settings
import android.provider.Telephony
import android.telecom.CallRedirectionService
import android.telecom.CallScreeningService
import android.telecom.ConnectionService
import android.telecom.InCallService
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.telephony.VisualVoicemailService
import androidx.core.net.toUri
import java.lang.reflect.Modifier
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Reads what the phone and its carriers offer a dialer, without the dialer role: features, Telecom's accounts, SIM cards with their carrier configuration, audio routes, sensors, the apps behind the dialer's intents, and counts from contacts and the call log.
 * Only counts and capabilities go into the report: no numbers, names or dates of calls.
 */
// MissingPermission: every call that needs a permission sits behind a granted() check of that permission. InlinedApi: constants newer than minSdk only name bits and values in the report; an older phone simply never sets them
@SuppressLint("MissingPermission", "InlinedApi")
class TelephonyProbe(private val context: Context) {

    private val pm = context.packageManager
    private val resolver = context.contentResolver
    private val telecom = context.getSystemService(TelecomManager::class.java)
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)
    private val carrierConfigs = context.getSystemService(CarrierConfigManager::class.java)
    private val roles = context.getSystemService(RoleManager::class.java)

    fun granted(permission: String): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Every section; a section that fails carries its error instead of stopping the others. */
    fun run(): Map<String, JsonElement> = linkedMapOf(
        "permissions" to section { permissions() },
        "device" to section { device() },
        "telecom" to section { telecom() },
        "accounts" to section { accounts() },
        "subscriptions" to section { subscriptions() },
        "audio" to section { audio() },
        "sensors" to section { sensors() },
        "handlers" to section { handlers() },
        "contacts" to section { contacts() },
        "callLog" to section { callLog() },
    )

    private fun section(block: () -> JsonElement): JsonElement = runCatching(block).getOrElse { e -> buildJsonObject { put("error", "${e.javaClass.simpleName}: ${e.message}") } }

    private fun skipped(permission: String) = buildJsonObject { put("skipped", "$permission not granted") }

    private fun permissions() = buildJsonObject { PERMISSIONS.forEach { put(it, granted(it)) } }

    private fun device() = buildJsonObject {
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("device", Build.DEVICE)
        put("release", Build.VERSION.RELEASE)
        put("sdk", Build.VERSION.SDK_INT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) put("sdkMinor", Build.getMinorSdkVersion(Build.VERSION.SDK_INT_FULL))
        put("securityPatch", Build.VERSION.SECURITY_PATCH)
        put("display", Build.DISPLAY)
        putJsonObject("features") { FEATURES.forEach { put(it, pm.hasSystemFeature(it)) } }
        put("activeModems", telephony.activeModemCount)
        put("supportedModems", telephony.supportedModemCount)
    }

    private fun telecom() = buildJsonObject {
        put("defaultDialer", telecom.defaultDialerPackage)
        put("systemDialer", telecom.systemDialerPackage)
        put("defaultSms", Telephony.Sms.getDefaultSmsPackage(context))
        putJsonObject("rolesAvailable") { ROLES.forEach { put(it, roles.isRoleAvailable(it)) } }
        put("canBlockNumbers", BlockedNumberContract.canCurrentUserBlockNumbers(context))
        if (granted(Manifest.permission.READ_PHONE_STATE)) {
            put("simCallManager", telecom.simCallManager?.componentName?.flattenToShortString())
            put("ttySupported", telecom.isTtySupported)
            put("defaultOutgoingTel", telecom.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL)?.let { label(it) })
            put("visualVoicemailPackage", telephony.visualVoicemailPackageName)
        } else {
            put("skipped", "${Manifest.permission.READ_PHONE_STATE} not granted")
        }
    }

    private fun label(handle: PhoneAccountHandle): String = runCatching { telecom.getPhoneAccount(handle)?.label?.toString() }.getOrNull() ?: handle.componentName.shortClassName

    private fun accounts(): JsonElement {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return skipped(Manifest.permission.READ_PHONE_STATE)
        return buildJsonArray {
            telecom.callCapablePhoneAccounts.forEach { handle ->
                // Needs READ_PHONE_NUMBERS; without it the handle alone still goes into the report
                val account = runCatching { telecom.getPhoneAccount(handle) }
                addJsonObject {
                    put("component", handle.componentName.flattenToShortString())
                    account.exceptionOrNull()?.let { put("error", "${it.javaClass.simpleName}: ${it.message}") }
                    val details = account.getOrNull()
                    put("label", details?.label?.toString())
                    put("description", details?.shortDescription?.toString())
                    details?.let { account ->
                        put("enabled", account.isEnabled)
                        putJsonArray("capabilities") { Names.flags(account.capabilities, ACCOUNT_CAPABILITIES).forEach { add(it) } }
                        putJsonArray("schemes") { account.supportedUriSchemes.forEach { add(it) } }
                        put("hasAddress", account.address != null)
                        putJsonArray("extras") { account.extras?.keySet()?.sorted()?.forEach { add(it) } }
                    }
                    put("hasVoicemailNumber", runCatching { !telecom.getVoiceMailNumber(handle).isNullOrEmpty() }.getOrNull())
                }
            }
        }
    }

    private fun subscriptions(): JsonElement {
        if (!granted(Manifest.permission.READ_PHONE_STATE)) return skipped(Manifest.permission.READ_PHONE_STATE)
        return buildJsonObject {
            put("activeCountMax", subscriptionManager.activeSubscriptionInfoCountMax)
            putJsonArray("subscriptions") { subscriptionManager.activeSubscriptionInfoList.orEmpty().forEach { add(section { subscription(it) }) } }
            put("emergencyNumbers", section { emergencyNumbers() })
        }
    }

    /** Emergency numbers per subscription as the modem and the database report them (public numbers, no user data). */
    private fun emergencyNumbers() = buildJsonObject {
        telephony.emergencyNumberList.forEach { (subId, numbers) ->
            putJsonArray(subId.toString()) {
                numbers.forEach { n ->
                    addJsonObject {
                        put("number", n.number)
                        put("countryIso", n.countryIso)
                        put("categories", n.emergencyServiceCategories.joinToString(","))
                        put("sources", n.emergencyNumberSources.joinToString(","))
                        put("routing", n.emergencyCallRouting)
                    }
                }
            }
        }
    }

    private fun subscription(info: SubscriptionInfo): JsonObject {
        val id = info.subscriptionId
        val tm = telephony.createForSubscriptionId(id)
        return buildJsonObject {
            put("id", id)
            put("slot", info.simSlotIndex)
            put("port", info.portIndex)
            put("embedded", info.isEmbedded)
            put("opportunistic", info.isOpportunistic)
            put("type", info.subscriptionType)
            put("carrierName", info.carrierName?.toString())
            put("displayName", info.displayName?.toString())
            put("mcc", info.mccString)
            put("mnc", info.mncString)
            put("countryIso", info.countryIso)
            put("carrierId", info.carrierId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                putJsonArray("serviceCapabilities") { info.serviceCapabilities.sorted().forEach { add(Names.value(it, SERVICE_CAPABILITIES)) } }
            }
            put("simOperator", tm.simOperatorName)
            put("simCarrierIdName", tm.simCarrierIdName?.toString())
            put("networkOperator", tm.networkOperatorName)
            put("networkCountryIso", tm.networkCountryIso)
            put("phoneType", Names.value(tm.phoneType, PHONE_TYPES))
            put("voiceNetwork", Names.value(tm.voiceNetworkType, NETWORK_TYPES))
            put("roaming", tm.isNetworkRoaming)
            put("hasVoicemailNumber", !tm.voiceMailNumber.isNullOrEmpty())
            put("voicemailAlphaTag", tm.voiceMailAlphaTag)
            put("carrierConfig", section { carrierConfig(id) })
        }
    }

    private fun carrierConfig(subId: Int): JsonElement {
        // Every key the platform publishes, read for this subscription: the one-argument getConfigForSubId is deprecated and getDefaultConfig is a system API, so the keys come from the public KEY_ constants of CarrierConfigManager and its nested classes
        val keys = (listOf(CarrierConfigManager::class.java) + CarrierConfigManager::class.java.classes).flatMap { type ->
            type.fields.filter { it.name.startsWith("KEY_") && !it.name.endsWith("_PREFIX") && it.type == String::class.java && Modifier.isStatic(it.modifiers) }.mapNotNull { it.get(null) as? String }
        }.distinct().toTypedArray()
        val bundle = carrierConfigs.getConfigForSubId(subId, *keys)
        val all = dump(bundle)
        return buildJsonObject {
            putJsonObject("summary") { SUMMARY_KEYS.forEach { key -> all[key]?.let { put(key, it) } } }
            put("all", all)
        }
    }

    /** The whole configuration, each value read with the getter its key's suffix names (a key without a known suffix is listed as "?"). */
    private fun dump(bundle: PersistableBundle): JsonObject = buildJsonObject {
        bundle.keySet().sorted().forEach { key ->
            when (Names.configKind(key)) {
                Names.ConfigKind.BOOL -> put(key, bundle.getBoolean(key))
                Names.ConfigKind.INT -> put(key, bundle.getInt(key))
                Names.ConfigKind.LONG -> put(key, bundle.getLong(key))
                Names.ConfigKind.DOUBLE -> put(key, bundle.getDouble(key))
                Names.ConfigKind.STRING -> put(key, bundle.getString(key))
                Names.ConfigKind.STRING_ARRAY -> put(key, bundle.getStringArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.INT_ARRAY -> put(key, bundle.getIntArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.LONG_ARRAY -> put(key, bundle.getLongArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.BOOL_ARRAY -> put(key, bundle.getBooleanArray(key)?.let { a -> JsonArray(a.map { JsonPrimitive(it) }) } ?: JsonNull)
                Names.ConfigKind.BUNDLE -> put(key, bundle.getPersistableBundle(key)?.let { dump(it) } ?: JsonNull)
                Names.ConfigKind.UNKNOWN -> put(key, "?")
            }
        }
    }

    private fun audio() = buildJsonObject {
        val audio = context.getSystemService(AudioManager::class.java)
        putJsonArray("communicationDevices") { audio.availableCommunicationDevices.forEach { add(Names.value(it.type, AUDIO_TYPES)) } }
    }

    private fun sensors() = buildJsonObject {
        val sensors = context.getSystemService(SensorManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        put("proximity", proximity?.let { p ->
            buildJsonObject {
                put("name", p.name)
                put("vendor", p.vendor)
                put("maximumRange", p.maximumRange)
                put("wakeUp", p.isWakeUpSensor)
            }
        } ?: JsonNull)
        put("proximityWakeLock", power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
        put("accelerometer", sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null)
        put("vibratorAmplitudeControl", context.getSystemService(VibratorManager::class.java).defaultVibrator.hasAmplitudeControl())
    }

    private fun handlers() = buildJsonObject {
        val tel = Uri.fromParts(PhoneAccount.SCHEME_TEL, "123", null)
        val intents = linkedMapOf(
            "dial" to Intent(Intent.ACTION_DIAL),
            "dialTel" to Intent(Intent.ACTION_DIAL, tel),
            "callTel" to Intent(Intent.ACTION_CALL, tel),
            "callVoicemail" to Intent(Intent.ACTION_CALL, Uri.fromParts(PhoneAccount.SCHEME_VOICEMAIL, "", null)),
            "viewTel" to Intent(Intent.ACTION_VIEW, tel),
            "viewCallLog" to Intent(Intent.ACTION_VIEW).setType(Calls.CONTENT_TYPE),
            "callSettings" to Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS),
            "phoneAccounts" to Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS),
            "respondViaSmsSettings" to Intent(TelecomManager.ACTION_SHOW_RESPOND_VIA_SMS_SETTINGS),
            "callAccessibilitySettings" to Intent(TelecomManager.ACTION_SHOW_CALL_ACCESSIBILITY_SETTINGS),
            "blockedNumbers" to telecom.createManageBlockedNumbersIntent(),
            "configureVoicemail" to Intent(TelephonyManager.ACTION_CONFIGURE_VOICEMAIL),
            "defaultApps" to Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        )
        putJsonObject("activities") {
            intents.forEach { (name, intent) ->
                putJsonObject(name) {
                    put("action", intent.action)
                    put("default", pm.resolveActivity(intent, ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))?.activityInfo?.let { "${it.packageName}/${it.name}" })
                    putJsonArray("all") { pm.queryIntentActivities(intent, ResolveInfoFlags.of(0)).forEach { add("${it.activityInfo.packageName}/${it.activityInfo.name}") } }
                }
            }
        }
        putJsonObject("services") {
            SERVICES.forEach { action ->
                putJsonArray(action) {
                    pm.queryIntentServices(Intent(action), ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())).forEach { r ->
                        addJsonObject {
                            put("service", "${r.serviceInfo.packageName}/${r.serviceInfo.name}")
                            put("permission", r.serviceInfo.permission)
                            putJsonArray("metaData") { r.serviceInfo.metaData?.keySet()?.sorted()?.forEach { add(it) } }
                        }
                    }
                }
            }
        }
        putJsonObject("receivers") {
            RECEIVERS.forEach { action ->
                putJsonArray(action) { pm.queryBroadcastReceivers(Intent(action), ResolveInfoFlags.of(0)).forEach { add("${it.activityInfo.packageName}/${it.activityInfo.name}") } }
            }
            // Secret codes match on the android_secret_code scheme with the code as the host; 4636 is AOSP's phone information screen
            SECRET_CODE_ACTIONS.forEach { action ->
                putJsonArray("$action (4636)") { pm.queryBroadcastReceivers(Intent(action, "android_secret_code://4636".toUri()), ResolveInfoFlags.of(0)).forEach { add("${it.activityInfo.packageName}/${it.activityInfo.name}") } }
            }
        }
    }

    private fun contacts(): JsonElement {
        if (!granted(Manifest.permission.READ_CONTACTS)) return skipped(Manifest.permission.READ_CONTACTS)
        var contacts = 0
        var starred = 0
        var ringtone = 0
        var toVoicemail = 0
        resolver.query(Contacts.CONTENT_URI, arrayOf(Contacts.STARRED, Contacts.CUSTOM_RINGTONE, Contacts.SEND_TO_VOICEMAIL), "${Contacts.HAS_PHONE_NUMBER} = 1", null, null)?.use { c ->
            while (c.moveToNext()) {
                contacts++
                if (c.getInt(0) == 1) starred++
                if (!c.isNull(1)) ringtone++
                if (c.getInt(2) == 1) toVoicemail++
            }
        }
        var numbers = 0
        var normalized = 0
        var international = 0
        var dialPauses = 0
        resolver.query(Phone.CONTENT_URI, arrayOf(Phone.NUMBER, Phone.NORMALIZED_NUMBER), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                numbers++
                if (!c.isNull(1)) normalized++
                val number = c.getString(0).orEmpty().trim()
                if (number.startsWith("+") || number.startsWith("00")) international++
                if (number.any { it == ',' || it == ';' || it == 'p' || it == 'P' || it == 'w' || it == 'W' }) dialPauses++
            }
        }
        return buildJsonObject {
            put("contactsWithNumber", contacts)
            put("starred", starred)
            put("customRingtone", ringtone)
            put("sendToVoicemail", toVoicemail)
            put("numbers", numbers)
            put("normalizedNumbers", normalized)
            put("internationalNumbers", international)
            put("numbersWithPauses", dialPauses)
        }
    }

    private fun callLog(): JsonElement {
        if (!granted(Manifest.permission.READ_CALL_LOG)) return skipped(Manifest.permission.READ_CALL_LOG)
        val columns = resolver.query(Calls.CONTENT_URI, null, Bundle().apply { putInt(ContentResolver.QUERY_ARG_LIMIT, 1) }, null)?.use { it.columnNames.sorted() }.orEmpty()
        val types = mutableMapOf<String, Int>()
        val features = mutableMapOf<String, Int>()
        val presentations = mutableMapOf<String, Int>()
        val blockReasons = mutableMapOf<String, Int>()
        val missedReasons = mutableMapOf<String, Int>()
        val accounts = mutableMapOf<String, Int>()
        val screeningApps = mutableMapOf<String, Int>()
        var total = 0
        var answered = 0
        var international = 0
        var empty = 0
        var viaNumber = 0
        var oldest = Long.MAX_VALUE
        val projection = arrayOf(Calls.TYPE, Calls.FEATURES, Calls.NUMBER_PRESENTATION, Calls.BLOCK_REASON, Calls.MISSED_REASON, Calls.PHONE_ACCOUNT_COMPONENT_NAME, Calls.DATE, Calls.DURATION, Calls.NUMBER, Calls.VIA_NUMBER, Calls.CALL_SCREENING_APP_NAME)
        resolver.query(Calls.CONTENT_URI, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                total++
                types.merge(Names.value(c.getInt(0), CALL_TYPES), 1, Int::plus)
                val flags = Names.flags(c.getInt(1), CALL_FEATURES)
                if (flags.isEmpty()) features.merge("none", 1, Int::plus) else flags.forEach { features.merge(it, 1, Int::plus) }
                presentations.merge(Names.value(c.getInt(2), PRESENTATIONS), 1, Int::plus)
                blockReasons.merge(Names.value(c.getInt(3), BLOCK_REASONS), 1, Int::plus)
                val missed = c.getLong(4)
                if (missed != 0L) missedReasons.merge(Names.flags(missed.toInt(), MISSED_REASONS).joinToString("+"), 1, Int::plus)
                accounts.merge(c.getString(5)?.substringAfterLast('.') ?: "none", 1, Int::plus)
                oldest = minOf(oldest, c.getLong(6))
                if (c.getLong(7) > 0) answered++
                val number = c.getString(8).orEmpty()
                if (number.isEmpty()) empty++ else if (number.startsWith("+")) international++
                if (!c.getString(9).isNullOrEmpty()) viaNumber++
                c.getString(10)?.let { screeningApps.merge(it, 1, Int::plus) }
            }
        }
        return buildJsonObject {
            put("entries", total)
            put("withDuration", answered)
            put("internationalNumbers", international)
            put("emptyNumbers", empty)
            put("withViaNumber", viaNumber)
            put("oldestYear", if (total == 0) null else Instant.ofEpochMilli(oldest).atZone(ZoneId.systemDefault()).year)
            put("types", histogram(types))
            put("features", histogram(features))
            put("presentations", histogram(presentations))
            put("blockReasons", histogram(blockReasons))
            put("missedReasons", histogram(missedReasons))
            put("accounts", histogram(accounts))
            put("screeningApps", histogram(screeningApps))
            putJsonArray("columns") { columns.forEach { add(it) } }
        }
    }

    private fun histogram(counts: Map<String, Int>) = buildJsonObject { Names.histogram(counts).forEach { (k, v) -> put(k, v) } }

    companion object {
        val PERMISSIONS = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG)

        /** Bits of CallLog.Calls.MISSED_REASON; all public ones fit in an Int. */
        private val MISSED_REASONS = listOf(
            Calls.AUTO_MISSED_EMERGENCY_CALL.toInt() to "autoEmergencyCall",
            Calls.AUTO_MISSED_MAXIMUM_RINGING.toInt() to "autoMaximumRinging",
            Calls.AUTO_MISSED_MAXIMUM_DIALING.toInt() to "autoMaximumDialing",
            Calls.AUTO_MISSED_UNWANTED.toInt() to "autoUnwanted",
            Calls.USER_MISSED_NO_ANSWER.toInt() to "noAnswer",
            Calls.USER_MISSED_SHORT_RING.toInt() to "shortRing",
            Calls.USER_MISSED_DND_MODE.toInt() to "doNotDisturb",
            Calls.USER_MISSED_LOW_RING_VOLUME.toInt() to "lowRingVolume",
            Calls.USER_MISSED_NO_VIBRATE.toInt() to "noVibrate",
            Calls.USER_MISSED_CALL_SCREENING_SERVICE_SILENCED.toInt() to "screeningSilenced",
            Calls.USER_MISSED_CALL_FILTERS_TIMEOUT.toInt() to "filtersTimeout",
        )

        private val FEATURES = listOf(
            PackageManager.FEATURE_TELEPHONY,
            PackageManager.FEATURE_TELEPHONY_CALLING,
            PackageManager.FEATURE_TELEPHONY_SUBSCRIPTION,
            PackageManager.FEATURE_TELEPHONY_MESSAGING,
            PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS,
            PackageManager.FEATURE_TELEPHONY_IMS,
            PackageManager.FEATURE_TELEPHONY_GSM,
            PackageManager.FEATURE_TELEPHONY_EUICC,
            PackageManager.FEATURE_TELEPHONY_EUICC_MEP,
            PackageManager.FEATURE_SENSOR_PROXIMITY,
            PackageManager.FEATURE_BLUETOOTH,
        )

        private val ROLES = listOf(RoleManager.ROLE_DIALER, RoleManager.ROLE_CALL_SCREENING, RoleManager.ROLE_CALL_REDIRECTION, RoleManager.ROLE_SMS)

        private val SERVICES = listOf(InCallService.SERVICE_INTERFACE, CallScreeningService.SERVICE_INTERFACE, CallRedirectionService.SERVICE_INTERFACE, ConnectionService.SERVICE_INTERFACE, VisualVoicemailService.SERVICE_INTERFACE)

        private val RECEIVERS = listOf(TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION, TelephonyManager.ACTION_SHOW_VOICEMAIL_NOTIFICATION)

        /** The current action and the older one (its constant is deprecated, so the string), which system apps still listen to; the report only looks for its receivers. */
        private val SECRET_CODE_ACTIONS = listOf(TelephonyManager.ACTION_SECRET_CODE, "android.provider.Telephony.SECRET_CODE")

        /** Carrier configuration keys that decide parts of the design (the report has the whole configuration). */
        val SUMMARY_KEYS = listOf(
            "carrier_volte_available_bool",
            "carrier_wfc_ims_available_bool",
            "carrier_vt_available_bool",
            "rtt_supported_bool",
            "vvm_type_string",
            "carrier_vvm_package_name_string",
            "carrier_vvm_package_name_string_array",
            "support_conference_call_bool",
            "support_ims_conference_call_bool",
            "support_manage_ims_conference_call_bool",
            "support_video_conference_call_bool",
            "call_forwarding_visibility_bool",
            "call_barring_visibility_bool",
            "additional_call_setting_bool",
            "carrier_supports_ss_over_ut_bool",
            "carrier_cross_sim_ims_available_bool",
            "display_hd_audio_property_bool",
            "carrier_allow_deflect_ims_call_bool",
            "carrier_allow_transfer_ims_call_bool",
            "allow_hold_video_call_bool",
            "hide_enhanced_4g_lte_bool",
            "editable_enhanced_4g_lte_bool",
            "emergency_number_prefix_string_array",
        )

        private val ACCOUNT_CAPABILITIES = listOf(
            PhoneAccount.CAPABILITY_CONNECTION_MANAGER to "connectionManager",
            PhoneAccount.CAPABILITY_CALL_PROVIDER to "callProvider",
            PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION to "simSubscription",
            PhoneAccount.CAPABILITY_VIDEO_CALLING to "videoCalling",
            PhoneAccount.CAPABILITY_PLACE_EMERGENCY_CALLS to "placeEmergencyCalls",
            PhoneAccount.CAPABILITY_CALL_SUBJECT to "callSubject",
            PhoneAccount.CAPABILITY_VIDEO_CALLING_RELIES_ON_PRESENCE to "videoReliesOnPresence",
            PhoneAccount.CAPABILITY_SUPPORTS_VIDEO_CALLING to "supportsVideoCalling",
            // CAPABILITY_SELF_MANAGED is deprecated as a constant, the bit still exists
            0x800 to "selfManaged",
            PhoneAccount.CAPABILITY_RTT to "rtt",
            PhoneAccount.CAPABILITY_ADHOC_CONFERENCE_CALLING to "adhocConference",
            PhoneAccount.CAPABILITY_CALL_COMPOSER to "callComposer",
            PhoneAccount.CAPABILITY_SUPPORTS_VOICE_CALLING_INDICATIONS to "voiceCallingIndications",
            PhoneAccount.CAPABILITY_VOICE_CALLING_AVAILABLE to "voiceCallingAvailable",
            PhoneAccount.CAPABILITY_SUPPORTS_TRANSACTIONAL_OPERATIONS to "transactionalOperations",
            PhoneAccount.CAPABILITY_SUPPORTS_CALL_STREAMING to "callStreaming",
            PhoneAccount.CAPABILITY_CHANGE_RTT_CALL_TO_AUDIO_CALL to "rttToAudio",
            PhoneAccount.CAPABILITY_OPT_OUT_OF_PREMIUM_NETWORK to "optOutOfPremiumNetwork",
        )

        private val SERVICE_CAPABILITIES = listOf(SubscriptionManager.SERVICE_CAPABILITY_VOICE to "voice", SubscriptionManager.SERVICE_CAPABILITY_SMS to "sms", SubscriptionManager.SERVICE_CAPABILITY_DATA to "data")

        private val PHONE_TYPES = listOf(TelephonyManager.PHONE_TYPE_NONE to "none", TelephonyManager.PHONE_TYPE_GSM to "gsm", TelephonyManager.PHONE_TYPE_SIP to "sip")

        /** Network types by name; the phone-state probe uses them too. */
        val NETWORK_TYPES = listOf(
            TelephonyManager.NETWORK_TYPE_UNKNOWN to "unknown",
            TelephonyManager.NETWORK_TYPE_GSM to "gsm",
            TelephonyManager.NETWORK_TYPE_UMTS to "umts",
            TelephonyManager.NETWORK_TYPE_HSPA to "hspa",
            TelephonyManager.NETWORK_TYPE_HSPAP to "hspa+",
            TelephonyManager.NETWORK_TYPE_LTE to "lte",
            TelephonyManager.NETWORK_TYPE_IWLAN to "iwlan",
            TelephonyManager.NETWORK_TYPE_NR to "nr",
        )

        private val AUDIO_TYPES = listOf(
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE to "earpiece",
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to "speaker",
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE to "speakerSafe",
            AudioDeviceInfo.TYPE_WIRED_HEADSET to "wiredHeadset",
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES to "wiredHeadphones",
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "bluetoothSco",
            AudioDeviceInfo.TYPE_BLE_HEADSET to "bleHeadset",
            AudioDeviceInfo.TYPE_BLE_SPEAKER to "bleSpeaker",
            AudioDeviceInfo.TYPE_USB_HEADSET to "usbHeadset",
            AudioDeviceInfo.TYPE_HEARING_AID to "hearingAid",
        )

        private val CALL_TYPES = listOf(
            Calls.INCOMING_TYPE to "incoming",
            Calls.OUTGOING_TYPE to "outgoing",
            Calls.MISSED_TYPE to "missed",
            Calls.VOICEMAIL_TYPE to "voicemail",
            Calls.REJECTED_TYPE to "rejected",
            Calls.BLOCKED_TYPE to "blocked",
            Calls.ANSWERED_EXTERNALLY_TYPE to "answeredExternally",
        )

        private val CALL_FEATURES = listOf(
            Calls.FEATURES_VIDEO to "video",
            Calls.FEATURES_PULLED_EXTERNALLY to "pulledExternally",
            Calls.FEATURES_HD_CALL to "hd",
            Calls.FEATURES_WIFI to "wifi",
            Calls.FEATURES_ASSISTED_DIALING_USED to "assistedDialing",
            Calls.FEATURES_RTT to "rtt",
            Calls.FEATURES_VOLTE to "volte",
            Calls.FEATURES_HD_PLUS_CALL to "hdPlus",
            Calls.FEATURES_VONR to "vonr",
            Calls.FEATURES_GROUP_CALL to "group",
        )

        private val PRESENTATIONS = listOf(
            Calls.PRESENTATION_ALLOWED to "allowed",
            Calls.PRESENTATION_RESTRICTED to "restricted",
            Calls.PRESENTATION_UNKNOWN to "unknown",
            Calls.PRESENTATION_PAYPHONE to "payphone",
            Calls.PRESENTATION_UNAVAILABLE to "unavailable",
        )

        private val BLOCK_REASONS = listOf(
            Calls.BLOCK_REASON_NOT_BLOCKED to "notBlocked",
            Calls.BLOCK_REASON_CALL_SCREENING_SERVICE to "callScreeningService",
            Calls.BLOCK_REASON_DIRECT_TO_VOICEMAIL to "directToVoicemail",
            Calls.BLOCK_REASON_BLOCKED_NUMBER to "blockedNumber",
            Calls.BLOCK_REASON_UNKNOWN_NUMBER to "unknownNumber",
            Calls.BLOCK_REASON_RESTRICTED_NUMBER to "restrictedNumber",
            Calls.BLOCK_REASON_PAY_PHONE to "payPhone",
            Calls.BLOCK_REASON_NOT_IN_CONTACTS to "notInContacts",
        )
    }
}

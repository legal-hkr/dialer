package sh.hnet.dialer.ui.recents

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import sh.hnet.dialer.R
import sh.hnet.dialer.model.BlockReason
import sh.hnet.dialer.model.CallEntry
import sh.hnet.dialer.model.CallKind
import sh.hnet.dialer.model.DayName
import sh.hnet.dialer.model.MissedReason
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.Recents
import sh.hnet.dialer.model.RulePrefixes
import sh.hnet.dialer.model.RuleReason
import sh.hnet.dialer.model.ScreeningNote
import sh.hnet.dialer.ui.calls.simNameOf

/** A day's name (SPEC §6.1): Today, Yesterday, the weekday (capitalized), else the date in the system's way, with the year when not this year. */
@Composable
fun dayText(name: DayName): String {
    val locale = LocalConfiguration.current.locales[0]
    return when (name) {
        DayName.Today -> stringResource(R.string.label_today)
        DayName.Yesterday -> stringResource(R.string.label_yesterday)
        is DayName.Weekday -> name.day.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
        is DayName.Date -> name.day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (name.withYear) "dMMMMyyyy" else "dMMMM"), locale))
    }
}

/** A call's time of day in the system's format (12 or 24 hours, as set). */
@Composable
fun timeText(time: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(time))

/** A call's length (SPEC §25.1): "42 s", "4 min 12 s", "1 h 2 min". */
@Composable
fun durationText(seconds: Long): String = when (val d = Recents.duration(seconds)) {
    is Recents.Duration.Seconds -> stringResource(R.string.label_duration_s, d.s)
    is Recents.Duration.MinutesSeconds -> stringResource(R.string.label_duration_min_s, d.min, d.s)
    is Recents.Duration.HoursMinutes -> stringResource(R.string.label_duration_h_min, d.h, d.min)
}

@DrawableRes
fun CallKind.icon(): Int = when (this) {
    CallKind.INCOMING -> R.drawable.ic_call_received
    CallKind.OUTGOING -> R.drawable.ic_call_made
    CallKind.MISSED -> R.drawable.ic_call_missed
    CallKind.REJECTED -> R.drawable.ic_call_end
    CallKind.BLOCKED -> R.drawable.ic_block
    CallKind.ANSWERED_ELSEWHERE -> R.drawable.ic_phone_forwarded
    CallKind.VOICEMAIL -> R.drawable.ic_voicemail
}

@Composable
fun CallKind.description(): String = stringResource(
    when (this) {
        CallKind.INCOMING -> R.string.content_description_incoming
        CallKind.OUTGOING -> R.string.content_description_outgoing
        CallKind.MISSED -> R.string.content_description_missed
        CallKind.REJECTED -> R.string.content_description_rejected
        CallKind.BLOCKED -> R.string.content_description_blocked
        CallKind.ANSWERED_ELSEWHERE -> R.string.content_description_answered_elsewhere
        CallKind.VOICEMAIL -> R.string.content_description_voicemail
    },
)

/** A direction icon (SPEC §6.2): missed in the error color – a state, the one exception to the theme's quiet roles. */
@Composable
fun KindIcon(kind: CallKind, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(painterResource(kind.icon()), contentDescription = kind.description(), tint = if (kind == CallKind.MISSED) MaterialTheme.colorScheme.error else tint, modifier = modifier)
}

/** A call's headline in the details (SPEC §6.6): its kind, with the length for a connected one. */
@Composable
fun callHeadline(call: CallEntry): String = when (call.kind) {
    CallKind.INCOMING -> stringResource(R.string.label_call_incoming, durationText(call.duration))
    CallKind.OUTGOING -> stringResource(R.string.label_call_outgoing, durationText(call.duration))
    CallKind.MISSED -> stringResource(R.string.label_call_missed)
    CallKind.REJECTED -> stringResource(R.string.label_call_rejected)
    CallKind.BLOCKED -> stringResource(R.string.label_call_blocked)
    CallKind.ANSWERED_ELSEWHERE -> stringResource(R.string.label_call_answered_elsewhere)
    CallKind.VOICEMAIL -> stringResource(R.string.label_call_voicemail, durationText(call.duration))
}

/**
 * A call's second line in the details (SPEC §6.6): the day and time, then what the history says –
 * the SIM (two SIMs), VoLTE, Wi-Fi, HD, RTT, why it was missed or blocked – comma-joined.
 */
@Composable
fun callFacts(call: CallEntry, today: LocalDate, day: LocalDate): String {
    val parts = mutableListOf(dayText(Recents.dayName(day, today)), timeText(call.date))
    // Two SIMs: the call's SIM first among the facts (SPEC §6.6)
    simNameOf(call.account)?.let { parts += it }
    if (call.volte) parts += stringResource(R.string.label_feature_volte)
    if (call.wifi) parts += stringResource(R.string.label_feature_wifi)
    if (call.hd) parts += stringResource(R.string.label_feature_hd)
    if (call.rtt) parts += stringResource(R.string.label_feature_rtt)
    for (reason in call.missedReasons) {
        parts += stringResource(
            when (reason) {
                MissedReason.DO_NOT_DISTURB -> R.string.label_missed_dnd
                MissedReason.RINGER_LOW -> R.string.label_missed_ringer_low
                MissedReason.RANG_BRIEFLY -> R.string.label_missed_rang_briefly
                MissedReason.SILENCED_BY_RULE -> R.string.label_missed_silenced_rule
            },
        )
    }
    call.blockReason?.let {
        parts += stringResource(
            when (it) {
                BlockReason.LIST -> R.string.label_blocked_list
                BlockReason.RULE_PRIVATE -> R.string.label_blocked_rule_hidden
                BlockReason.RULE_NOT_IN_CONTACTS -> R.string.label_blocked_rule_unknown
            },
        )
    }
    // Dialer's own rules (LOGIKA §19.6): which one blocked it; a silenced call already says "silenced by a rule"
    when (val note = call.screening) {
        is ScreeningNote.Rule -> if (call.kind == CallKind.BLOCKED && call.blockReason == null) parts += ruleReasonText(note.reason)
        ScreeningNote.EmergencyPause -> parts += stringResource(R.string.label_blocked_emergency_pause)
        null -> {}
    }
    return parts.joinToString(", ")
}


/** A rule as the reason a call was blocked: "rule: private numbers", "rule: prefix +48 22 800", "rule: country Germany". */
@Composable
private fun ruleReasonText(reason: RuleReason): String = when (reason) {
    RuleReason.Hidden -> stringResource(R.string.label_blocked_rule_hidden)
    RuleReason.Unknown -> stringResource(R.string.label_blocked_rule_unknown)
    is RuleReason.Prefix -> stringResource(R.string.label_blocked_rule_prefix, RulePrefixes.format(reason.prefix))
    is RuleReason.Country -> stringResource(R.string.label_blocked_rule_country, PhoneNumbers.country(reason.region, LocalConfiguration.current.locales[0]).name)
}

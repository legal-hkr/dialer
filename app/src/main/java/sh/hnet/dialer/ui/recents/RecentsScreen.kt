@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.dialer.ui.recents

import android.Manifest
import android.content.ClipData
import android.content.res.Resources
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.dialer.DialerApplication
import sh.hnet.dialer.R
import sh.hnet.dialer.calls.Caller
import sh.hnet.dialer.calls.Callers
import sh.hnet.dialer.data.BookState
import sh.hnet.dialer.data.CallHistory
import sh.hnet.dialer.data.HistoryState
import sh.hnet.dialer.model.CallKind
import sh.hnet.dialer.model.MissedReason
import sh.hnet.dialer.model.PhoneBook
import sh.hnet.dialer.model.PhoneNumbers
import sh.hnet.dialer.model.Presentation
import sh.hnet.dialer.model.RecentDay
import sh.hnet.dialer.model.RecentRow
import sh.hnet.dialer.model.Recents
import sh.hnet.dialer.model.RecentsFilter
import sh.hnet.dialer.model.VoicemailProblem
import sh.hnet.dialer.model.VoicemailSource
import sh.hnet.dialer.model.VoicemailStatuses
import sh.hnet.dialer.ui.HomeSearchBar
import sh.hnet.dialer.ui.blocking.blockWithUndo
import sh.hnet.dialer.ui.blocking.pauseEndText
import sh.hnet.dialer.ui.blocking.rememberEmergencyPause
import sh.hnet.dialer.ui.calls.LocalCalls
import sh.hnet.dialer.ui.calls.showMessage
import sh.hnet.dialer.ui.calls.simNameOf
import sh.hnet.dialer.ui.components.DialogConfirmButton
import sh.hnet.dialer.ui.components.DialogDismissButton
import sh.hnet.dialer.ui.components.EmptyState
import sh.hnet.dialer.ui.components.ProblemCard
import sh.hnet.dialer.ui.components.SwipeToRemove
import sh.hnet.dialer.ui.components.TooltipIconButton
import sh.hnet.dialer.ui.components.groupShapes
import sh.hnet.dialer.ui.components.rememberToday
import sh.hnet.dialer.ui.components.settingsRowColors
import sh.hnet.dialer.ui.incall.CallerAvatar
import sh.hnet.dialer.ui.people.Loading
import sh.hnet.dialer.ui.people.typeLabel
import sh.hnet.dialer.ui.welcome.AccessCards
import sh.hnet.dialer.ui.welcome.rememberAccess

/**
 * The Recents destination (SPEC §6, board 02): under the search bar the filters and the history by
 * day, a row per run of one number's calls; a tap opens the details, the button at the end calls
 * back, a swipe deletes with Undo, a long press starts the selection (Copy, Delete; Block comes with
 * 4b). New missed calls stay highlighted while the list is shown and count as seen once the user
 * leaves it. Without the role, the card asking for it; without the history's permission, its card.
 *
 * @param onSelecting The selection started or ended: the app hides its navigation meanwhile
 */
@Composable
fun RecentsScreen(
    onSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDetails: (String) -> Unit,
    snackbars: SnackbarHostState,
    messageScope: CoroutineScope,
    onSelecting: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val resources = LocalResources.current
    val app = context.applicationContext as DialerApplication
    val history = app.history
    val state by history.state.collectAsStateWithLifecycle()
    val access = rememberAccess()
    // The role or the permission may have come or gone meanwhile (the wizard, the system's settings)
    LaunchedEffect(access.state.role) { history.refreshAccess() }
    LifecycleResumeEffect(Unit) {
        history.refreshAccess()
        onPauseOrDispose { }
    }
    val (zone, today) = rememberToday()
    var selected by rememberSaveable { mutableStateOf(listOf<Long>()) }
    val selecting = selected.isNotEmpty()
    val notify by rememberUpdatedState(onSelecting)
    LaunchedEffect(selecting) { notify(selecting) }
    DisposableEffect(Unit) { onDispose { notify(false) } }
    BackHandler(enabled = selecting) { selected = emptyList() }

    val ready = state as? HistoryState.Ready
    val filter by app.recentsFilter.collectAsStateWithLifecycle()
    // Voicemail gone from the history: its filter goes with its chip
    // Not while a delete waits: Undo may bring the last message back
    val waiting by history.waiting.collectAsStateWithLifecycle()
    // The visual voicemail sources: their state over the Voicemail filter, and the filter itself while one is set up (SPEC §17.1)
    val sources by app.voicemailStatus.state.collectAsStateWithLifecycle()
    val voicemail = ready != null && (Recents.hasVoicemail(ready.calls) || VoicemailStatuses.hasVisualVoicemail(sources))
    LaunchedEffect(ready, filter, waiting, voicemail) {
        if (filter == RecentsFilter.VOICEMAIL && ready != null && waiting == null && !voicemail) app.recentsFilter.value = RecentsFilter.ALL
    }
    // Rows of one number split by SIM only while the names of two SIMs show (simNameOf)
    val sims by app.sims.state.collectAsStateWithLifecycle()
    val bySim = sims.accounts.size > 1
    val days = remember(ready, filter, zone, bySim) { ready?.let { Recents.days(it.calls, filter, zone, bySim) }.orEmpty() }
    val rows = remember(days) { days.flatMap { it.rows } }
    // Rows split or joined anew (a SIM put in or taken out): a selected row may now hold other calls, so the selection starts over
    var splitBefore by rememberSaveable { mutableStateOf(bySim) }
    LaunchedEffect(bySim) {
        if (bySim == splitBefore) return@LaunchedEffect
        splitBefore = bySim
        selected = emptyList()
    }
    // Selected rows that are gone (deleted, filtered away) drop out of the selection
    LaunchedEffect(rows) {
        val keys = rows.map { it.key }.toSet()
        if (selected.any { it !in keys }) selected = selected.filter { it in keys }
    }

    // The new missed calls the list showed on the screen: seen once the user leaves it (SPEC §6.3), not on entering
    // Saved: a recreated activity (dark mode, font size) keeps what was already shown
    var shownUnseen by rememberSaveable { mutableStateOf(listOf<Long>()) }
    fun leave() {
        if (shownUnseen.isEmpty()) return
        history.markSeen(shownUnseen)
        shownUnseen = emptyList()
    }
    // Not when the activity is only recreated (dark mode, font size): the user hasn't left
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) leave() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) leave() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxSize().widthIn(max = 600.dp)) {
            if (selecting) {
                SelectionBar(selected.size, allSelected = selected.size == rows.size, onClose = { selected = emptyList() }, onSelectAll = {
                    selected = if (selected.size == rows.size) emptyList() else rows.map { it.key }
                })
            } else {
                HomeSearchBar(onSearch, onOpenSettings)
            }
            val cards = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            when {
                // No role: the card asking for it, the list area empty (SPEC §6.7); the cards scroll when they don't fit
                !access.state.role -> Column(Modifier.verticalScroll(rememberScrollState())) { AccessCards(access, cards) }
                state == HistoryState.NoAccess -> CallLogAccessCard(cards)
                ready == null -> Loading()
                ready.calls.isEmpty() -> Column(Modifier.fillMaxSize()) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { AccessCards(access, cards) }
                    EmptyState(R.drawable.ic_history, stringResource(R.string.msg_empty_recents), Modifier.weight(1f))
                }
                else -> HistoryList(
                    days = days,
                    today = today,
                    selected = selected,
                    selecting = selecting,
                    top = { AccessCards(access, cards) },
                    filters = { Filters(filter, voicemail = voicemail, enabled = !selecting) { app.recentsFilter.value = it } },
                    below = {
                        if (filter == RecentsFilter.VOICEMAIL) VoicemailProblemCard(sources, cards)
                        // Board 10 point 3: one line over the blocked calls while blocking is paused after an emergency call
                        if (filter == RecentsFilter.BLOCKED) rememberEmergencyPause()?.let { end ->
                            Text(stringResource(R.string.msg_blocking_paused_note, pauseEndText(end)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                        if (days.isEmpty()) {
                            Text(
                                stringResource(emptyFilter(filter)),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                            )
                        }
                    },
                    onShown = { ids -> if (ids.any { it !in shownUnseen }) shownUnseen = (shownUnseen + ids).distinct() },
                    onToggle = { key -> selected = if (key in selected) selected - key else selected + key },
                    onOpen = { row -> onOpenDetails(row.first.numberKey) },
                    onDelete = { row -> deleteWithUndo(history, row.calls.map { it.id }, row.count, resources, snackbars, messageScope, voicemail = row.voicemail) },
                    onPlaybackFailed = { text -> messageScope.showMessage(snackbars, text) },
                )
            }
        }
        if (selecting) {
            val chosen = rows.filter { it.key in selected }
            SelectionToolbar(
                chosen,
                // Everything selected under All is the whole history: asked first, no Undo (SPEC §6.5)
                wholeHistory = filter == RecentsFilter.ALL && chosen.size == rows.size,
                onDone = { selected = emptyList() },
                onDelete = { ids, count -> deleteWithUndo(history, ids, count, resources, snackbars, messageScope, voicemail = chosen.all { it.voicemail } && chosen.size == 1) },
                // The whole history is the calls: voicemails stay, as their source would delete them on the server too (as AOSP's dialer)
                onDeleteAll = { ids -> history.deleteNow(ids.filterNot { id -> rows.any { row -> row.voicemail && row.key == id } }) },
                onBlock = { numbers -> blockWithUndo(app.blocked, numbers, resources, snackbars, messageScope) },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
            )
        }
    }
}

/**
 * Deletes [ids] ([count] calls) with Undo (SPEC §6.4): gone at once, carried out when the snackbar
 * has gone. The snackbar acts only on its own delete, and goes once that delete no longer waits
 * (carried out when the app left, replaced by another): an Undo that can't undo is never offered.
 */
fun deleteWithUndo(history: CallHistory, ids: List<Long>, count: Int, resources: Resources, snackbars: SnackbarHostState, messageScope: CoroutineScope, voicemail: Boolean = false) {
    val deletion = history.delete(ids)
    val message = when {
        voicemail -> resources.getString(R.string.msg_voicemail_deleted)
        count == 1 -> resources.getString(R.string.msg_call_deleted)
        else -> resources.getString(R.string.msg_calls_deleted, count)
    }
    messageScope.launch {
        snackbars.currentSnackbarData?.dismiss()
        if (history.waiting.value !== deletion) return@launch
        val watch = launch {
            history.waiting.first { it !== deletion }
            snackbars.currentSnackbarData?.takeIf { it.visuals.message == message }?.dismiss()
        }
        val result = snackbars.showSnackbar(message, actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short)
        watch.cancel()
        if (result == SnackbarResult.ActionPerformed) history.undo(deletion) else history.commit(deletion)
    }
}

private fun emptyFilter(filter: RecentsFilter): Int = when (filter) {
    RecentsFilter.ALL -> R.string.msg_empty_recents
    RecentsFilter.MISSED -> R.string.msg_empty_missed
    RecentsFilter.RECEIVED -> R.string.msg_empty_received
    RecentsFilter.OUTGOING -> R.string.msg_empty_outgoing
    RecentsFilter.BLOCKED -> R.string.msg_empty_blocked
    RecentsFilter.VOICEMAIL -> R.string.msg_empty_voicemail
}

/** The filters (SPEC §6.1): one at a time, in a row that scrolls sideways; Voicemail only when there is voicemail. */
@Composable
private fun Filters(filter: RecentsFilter, voicemail: Boolean, enabled: Boolean, onSelect: (RecentsFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RecentsFilter.entries.filter { it != RecentsFilter.VOICEMAIL || voicemail }.forEach { item ->
            val on = item == filter
            FilterChip(
                selected = on,
                onClick = { onSelect(item) },
                enabled = enabled,
                label = { Text(stringResource(item.label())) },
                leadingIcon = if (on) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }) else null,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
            )
        }
    }
}

private fun RecentsFilter.label(): Int = when (this) {
    RecentsFilter.ALL -> R.string.label_filter_all
    RecentsFilter.MISSED -> R.string.label_filter_missed
    RecentsFilter.RECEIVED -> R.string.label_filter_received
    RecentsFilter.OUTGOING -> R.string.label_filter_outgoing
    RecentsFilter.BLOCKED -> R.string.label_filter_blocked
    RecentsFilter.VOICEMAIL -> R.string.label_filter_voicemail
}

/** A row's name and its second line's words, worked out off the main thread for every number at once. */
private class RowName(val caller: Caller, val kind: String?)

/** The names worked out last, kept while the app runs (as the contact book keeps its last read). */
private object NameCache {
    @Volatile
    var last: Map<String, RowName> = emptyMap()
}

/**
 * The cards and filters ([top]), then the days and their rows, in one lazy column keyed by the rows'
 * oldest calls, so a change keeps the first visible row in place; the end leaves room for the
 * selection's floating toolbar. Reports the new missed calls that came on the screen ([onShown]).
 */
@Composable
private fun HistoryList(
    days: List<RecentDay>,
    today: LocalDate,
    selected: List<Long>,
    selecting: Boolean,
    top: @Composable () -> Unit,
    filters: @Composable () -> Unit,
    below: @Composable () -> Unit,
    onShown: (Collection<Long>) -> Unit,
    onToggle: (Long) -> Unit,
    onOpen: (RecentRow) -> Unit,
    onDelete: (RecentRow) -> Unit,
    onPlaybackFailed: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as DialerApplication
    val book by app.contactBook.state.collectAsStateWithLifecycle()
    val region = remember { app.contactSource.region() }
    val locale = LocalConfiguration.current.locales[0]
    val resources = LocalResources.current
    // Each number of the whole history named once per read of the history and of the contacts (so another filter has its names at once):
    // contacts through an index, unknown numbers' places from the geocoder.
    // Starts from the names worked out last, so coming back to Recents doesn't show bare numbers for a moment
    val history by app.history.state.collectAsStateWithLifecycle()
    val names by produceState(NameCache.last, history, days, book, resources) {
        value = withContext(Dispatchers.Default) {
            val index = (book as? BookState.Ready)?.let { PhoneBook.ownerIndex(it.contacts) } ?: PhoneBook.NumberIndex()
            val map = HashMap<String, RowName>()
            val all = (history as? HistoryState.Ready)?.calls.orEmpty() + days.flatMap { day -> day.rows.map { it.first } }
            for (first in all) {
                // A newer read of the history or the contacts cancels this one: it stops between rows
                ensureActive()
                map.getOrPut(first.numberKey) {
                    val caller = Callers.of(context, first.number, first.presentation, region) { index[it] }
                    val kind = caller.phone?.let { typeLabel(resources, it.type, it.label) }?.ifEmpty { null }
                        ?: caller.detail
                        ?: if (caller.contact == null && first.presentation == Presentation.ALLOWED) PhoneNumbers.countryName(first.number, region, locale) else null
                    RowName(caller, kind)
                }
            }
            map.also { NameCache.last = it }
        }
    }
    // The voicemail whose player is open (one at a time, SPEC §17.3); another opened or this one closed: the playing stops
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    val playback = app.voicemailPlayback
    val activity = LocalActivity.current
    LaunchedEffect(expanded) { if (playback.state.value?.id != expanded) playback.stop() }
    // While it plays – also with its row scrolled away – the screen stays on (a timeout would lock the phone and pause it, as AOSP's dialer avoids),
    // and at the ear the volume keys set the call volume
    val playing by playback.state.collectAsStateWithLifecycle()
    val view = LocalView.current
    val sounding = playing?.playing == true
    val atEar = sounding && playing?.speaker == false
    DisposableEffect(view, sounding) {
        view.keepScreenOn = sounding
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(activity, atEar) {
        if (atEar) activity?.volumeControlStream = AudioManager.STREAM_VOICE_CALL
        onDispose { activity?.volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE }
    }
    // Its row gone (deleted, another filter) or the selection begun: it stops, as no player is left to pause it with
    LaunchedEffect(days, selecting) {
        val playing = playback.state.value?.id ?: return@LaunchedEffect
        if (selecting || days.none { day -> day.rows.any { it.key == playing } }) {
            playback.stop()
            expanded = null
        }
    }
    // Recents left (not recreated): it stops; the app left: it pauses
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) playback.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) playback.pause() }
    val resourcesForFailure = LocalResources.current
    LaunchedEffect(playback) { playback.failures.collect { onPlaybackFailed(resourcesForFailure.getString(R.string.msg_voicemail_failed)) } }
    val listState = rememberLazyListState()
    // The rows' keys on the screen, as the user scrolls: their new missed calls count as shown
    LaunchedEffect(listState, days) {
        val byKey = days.flatMap { it.rows }.associateBy { it.key }
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long } }.collect { keys ->
            onShown(keys.mapNotNull { byKey[it] }.flatMap { row -> row.calls.filter { it.unseen }.map { it.id } })
        }
    }
    val bottom = if (selecting) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 88.dp else 16.dp
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottom)) {
        item(key = "top", contentType = "top") { Column { top() } }
        // The filters stay in sight while the list scrolls under them
        stickyHeader(key = "filters", contentType = "filters") { Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) { filters() } }
        item(key = "below", contentType = "below") { Column { below() } }
        for (day in days) {
            item(key = "day:${day.day}", contentType = "day") {
                Text(
                    dayText(Recents.dayName(day.day, today)),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 32.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                )
            }
            val size = day.rows.size
            items(day.rows.withIndex().toList(), key = { it.value.key }, contentType = { "row" }) { (index, row) ->
                val first = row.first
                // Until the names are worked out: the number as given (a hidden one's word costs nothing)
                val name = names[first.numberKey] ?: RowName(
                    if (first.presentation == Presentation.ALLOWED && first.number.isNotBlank()) Caller(first.number, null, null, null) else Callers.of(context, first.number, first.presentation, region) { null },
                    null,
                )
                val shapes = groupShapes(index, size)
                SwipeToRemove(
                    shape = shapes.shape,
                    // No item animation: with the list's stretch at its ends the rows lagged behind the day headers
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (index < size - 1) 2.dp else 0.dp),
                    enabled = !selecting,
                    onRemove = { onDelete(row) },
                ) {
                    val open = row.voicemail && expanded == row.key && !selecting
                    val header: @Composable () -> Unit = {
                        HistoryRow(
                            row,
                            name.caller,
                            name.kind,
                            row.key in selected,
                            selecting,
                            shapes,
                            onToggle,
                            // A voicemail opens its player in place; a call, its details
                            onOpen = { opened -> if (opened.voicemail && opened.first.voicemailUri != null) expanded = opened.key.takeIf { expanded != it } else onOpen(opened) },
                            expanded = open,
                            onPlay = {
                                expanded = row.key
                                playback.toggle(row.first)
                            },
                            // A voicemail row's segment is its surface's, which its player shares
                            ownSurface = row.voicemail,
                        )
                    }
                    if (row.voicemail) {
                        // A voicemail's player grows the row's own segment (SPEC §17.3), outside the row's tap: playing isn't stopped by a touch on it
                        Surface(shape = shapes.shape, color = if (row.key in selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                            Column {
                                header()
                                AnimatedVisibility(visible = open) {
                                    VoicemailPlayer(row.first, onDelete = { onDelete(row) }, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
                                }
                            }
                        }
                    } else {
                        header()
                    }
                }
            }
        }
    }
}

/**
 * One row (SPEC §6.2): the avatar (a check while selected), the name or number with the count, the
 * direction icons, the number's type or place and the time; a new missed call in bold with a dot;
 * Call back at the end for a number that was given.
 */
@Composable
private fun HistoryRow(
    row: RecentRow,
    caller: Caller,
    kind: String?,
    selected: Boolean,
    selecting: Boolean,
    shapes: ListItemShapes,
    onToggle: (Long) -> Unit,
    onOpen: (RecentRow) -> Unit,
    expanded: Boolean = false,
    onPlay: () -> Unit = {},
    ownSurface: Boolean = false,
) {
    val calls = LocalCalls.current
    val first = row.first
    val name = if (row.count > 1) stringResource(R.string.label_name_with_count, caller.name, row.count) else caller.name
    // A voicemail's length after its time (board 09: "Komórka, 14:06, 0:41"); a call Dialer's rules silenced says so (SPEC §18.4: "Komórka, 07:58, wyciszone")
    val silenced = first.kind == CallKind.MISSED && MissedReason.SILENCED_BY_RULE in first.missedReasons
    // Two SIMs: the SIM's name after the time (SPEC §6.2); a row's calls are all of one SIM
    val line = listOfNotNull(kind, timeText(first.date), if (row.voicemail) durationText(first.duration) else null, simNameOf(first.account), if (silenced) stringResource(R.string.label_silenced) else null).joinToString(", ")
    SegmentedListItem(
        onClick = { if (selecting) onToggle(row.key) else onOpen(row) },
        onLongClick = { onToggle(row.key) },
        shapes = shapes,
        colors = when {
            // A voicemail's segment is the surface it shares with its player
            ownSurface -> settingsRowColors().copy(containerColor = Color.Transparent, selectedContainerColor = Color.Transparent)
            selected -> ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            else -> settingsRowColors()
        },
        leadingContent = { if (selected) SelectedMark(40.dp) else CallerAvatar(first.presentation, caller, 40.dp) },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.kinds.forEach { KindIcon(it, Modifier.size(16.dp)) }
                Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp))
            }
        },
        trailingContent = if (row.voicemail && first.voicemailUri != null) {
            // A voicemail: Play at the end (board 09); with the player open only its dot stays
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (row.news) Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    if (!expanded) {
                        FilledTonalIconButton(onClick = onPlay, enabled = !selecting) {
                            Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = stringResource(R.string.content_description_play))
                        }
                    }
                }
            }
        } else if (first.presentation == Presentation.ALLOWED && first.number.isNotBlank()) {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (row.news) Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    FilledTonalIconButton(onClick = { calls.call(first.dialed) }, enabled = !selecting) {
                        Icon(painterResource(R.drawable.ic_call), contentDescription = stringResource(R.string.content_description_call))
                    }
                }
            }
        } else if (row.news) {
            { Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape)) }
        } else {
            null
        },
    ) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (row.news) FontWeight.Medium else null)
    }
}

/** A selected row's mark in place of the avatar (as Contacts'). */
@Composable
private fun SelectedMark(size: Dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** The selection's top bar (SPEC §6.5, as Contacts'): Close, "Selected: 3", Select all (again: none). */
@Composable
private fun SelectionBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.title_selected, count), maxLines = 1) },
        navigationIcon = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_close_selection), onClose) },
        actions = {
            TooltipIconButton(
                R.drawable.ic_select_all,
                stringResource(R.string.content_description_select_all),
                onSelectAll,
                colors = if (allSelected) IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary) else IconButtonDefaults.iconButtonColors(),
            )
        },
    )
}

/**
 * The selection's actions (SPEC §6.5) in a floating toolbar: Copy the numbers (one per line; the
 * system confirms a copy), Delete last in the error color – at once with Undo, or, for the whole
 * history ([wholeHistory]), only after asking and without Undo; Block first, with Undo. After every
 * action the selection ends.
 */
@Composable
private fun SelectionToolbar(
    chosen: List<RecentRow>,
    wholeHistory: Boolean,
    onDone: () -> Unit,
    onDelete: (List<Long>, Int) -> Unit,
    onDeleteAll: (List<Long>) -> Unit,
    onBlock: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    // A call that came meanwhile makes the selection less than the whole history: the question no longer fits
    LaunchedEffect(wholeHistory) { if (!wholeHistory) asking = false }
    val ids = chosen.flatMap { row -> row.calls.map { it.id } }
    HorizontalFloatingToolbar(
        expanded = true,
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainer),
        expandedShadowElevation = 3.dp,
        modifier = modifier,
    ) {
        // Block (SPEC §6.5): every distinct number on the system's list, Undo in the snackbar; only with a number to block
        val blockable = chosen.map { it.first }.filter { it.presentation == Presentation.ALLOWED && it.number.isNotBlank() }.map { it.number }.distinct()
        if (blockable.isNotEmpty()) {
            TooltipIconButton(R.drawable.ic_block, stringResource(R.string.content_description_block_numbers), {
                onDone()
                onBlock(blockable)
            })
        }
        TooltipIconButton(R.drawable.ic_content_copy, stringResource(R.string.content_description_copy_numbers), {
            val numbers = chosen.map { it.first }.filter { it.presentation == Presentation.ALLOWED && it.number.isNotBlank() }.map { it.dialed }.distinct()
            onDone()
            if (numbers.isNotEmpty()) scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, numbers.joinToString("\n")))) }
        })
        TooltipIconButton(
            R.drawable.ic_delete,
            stringResource(R.string.button_delete),
            {
                if (wholeHistory) {
                    asking = true
                } else {
                    onDone()
                    onDelete(ids, ids.size)
                }
            },
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
        )
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.title_delete_all_history)) },
            text = { Text(stringResource(R.string.msg_delete_all_history)) },
            confirmButton = {
                DialogConfirmButton(onClick = {
                    asking = false
                    onDone()
                    onDeleteAll(ids)
                }, destructive = true) { Text(stringResource(R.string.button_delete)) }
            },
            dismissButton = { DialogDismissButton(onClick = { asking = false }) { Text(stringResource(R.string.button_cancel)) } },
        )
    }
}

/**
 * The role kept but the history's permission taken (SPEC §6.7): the family's problem card with Allow
 * while the system still shows its dialog, then the app's settings.
 */
@Composable
private fun CallLogAccessCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val history = (context.applicationContext as DialerApplication).history
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { history.refreshAccess() }
    var mayAsk by remember { mutableStateOf(CallLogAccess.mayAsk(context, activity)) }
    LifecycleResumeEffect(Unit) {
        mayAsk = CallLogAccess.mayAsk(context, activity)
        onPauseOrDispose { }
    }
    ProblemCard(
        icon = R.drawable.ic_history,
        title = stringResource(R.string.title_no_call_log_access),
        text = stringResource(R.string.msg_no_call_log_access),
        modifier = modifier,
        action = stringResource(if (mayAsk) R.string.button_allow else R.string.button_open_app_settings),
        onAction = {
            if (mayAsk) {
                CallLogAccess.markRequested(context)
                ask.launch(arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG))
            } else {
                CallLogAccess.openAppSettings(context)
            }
        },
    )
}

/**
 * Over the Voicemail filter (SPEC §17.3): a full mailbox, a visual voicemail that couldn't be turned
 * on (Try again asks its source to sync), or one being turned on.
 */
@Composable
private fun VoicemailProblemCard(sources: List<VoicemailSource>, modifier: Modifier) {
    val app = LocalContext.current.applicationContext as DialerApplication
    val (problem, source) = VoicemailStatuses.problem(sources) ?: return
    when (problem) {
        VoicemailProblem.FULL -> ProblemCard(R.drawable.ic_voicemail, stringResource(R.string.title_voicemail_full), stringResource(R.string.msg_voicemail_full), modifier)
        VoicemailProblem.FAILED -> ProblemCard(
            R.drawable.ic_voicemail,
            stringResource(R.string.title_vvm_failed),
            stringResource(R.string.msg_vvm_failed),
            modifier,
            action = stringResource(R.string.button_try_again),
            onAction = { app.voicemailStatus.retry(source) },
        )
        VoicemailProblem.ACTIVATING -> Row(modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LoadingIndicator(Modifier.size(32.dp))
            Text(stringResource(R.string.label_vvm_activating), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

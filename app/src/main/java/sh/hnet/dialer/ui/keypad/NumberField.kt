package sh.hnet.dialer.ui.keypad

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sh.hnet.dialer.R
import sh.hnet.dialer.model.NumberInput
import sh.hnet.dialer.model.PhoneNumbers

/** How long the cursor shows, and hides, while it blinks. */
private const val BLINK_MS = 500L

/**
 * The number field (SPEC §5.1, §5.2): the formatted number centered in `headline-large`, a step
 * smaller when it doesn't fit, scrolled sideways when even that doesn't; never wrapped. A tap places
 * the cursor; a long press offers the system's Paste. No keyboard ever opens: the keypad is the input.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NumberField(
    input: NumberInput,
    formatted: String,
    onPlaceCursor: (Int) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onPaste: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val toolbar = LocalTextToolbar.current
    // The floating Paste goes with the next change of the number, and with the field
    LaunchedEffect(input) { toolbar.hide() }
    DisposableEffect(toolbar) { onDispose { toolbar.hide() } }
    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val sides = 60.dp
        val room = maxWidth - sides * 2
        val measurer = rememberTextMeasurer()
        val large = MaterialTheme.typography.headlineLarge
        val small = MaterialTheme.typography.headlineSmall
        val fits = with(density) { measurer.measure(formatted, large, maxLines = 1, softWrap = false).size.width <= room.roundToPx() }
        val style = if (fits) large else small
        val scroll = rememberScrollState()
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
        val cursorAt = PhoneNumbers.formattedIndex(formatted, input.cursor)
        // Typing at the end keeps the end in view; a placed cursor keeps itself in view
        LaunchedEffect(formatted, input.cursor, scroll.maxValue) {
            val x = layout?.takeIf { it.layoutInput.text.text == formatted }?.getCursorRect(cursorAt.coerceAtMost(formatted.length))?.left
            val target = if (!input.cursorPlaced || x == null) scroll.maxValue else (x - with(density) { room.toPx() } / 2).toInt().coerceIn(0, scroll.maxValue)
            scroll.scrollTo(target)
        }
        var blinkOn by remember { mutableStateOf(true) }
        LaunchedEffect(input) {
            blinkOn = true
            while (input.cursorPlaced) {
                delay(BLINK_MS)
                blinkOn = !blinkOn
            }
        }
        val cursorColor = MaterialTheme.colorScheme.primary
        Box(
            Modifier
                .padding(horizontal = sides)
                .fillMaxWidth()
                .horizontalScroll(scroll),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                formatted,
                style = style,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                onTextLayout = { layout = it },
                modifier = Modifier
                    .widthIn(min = room)
                    .onGloballyPositioned { coordinates = it }
                    .pointerInput(formatted) {
                        detectTapGestures(
                            onTap = { position -> layout?.let { onPlaceCursor(PhoneNumbers.typedIndex(formatted, it.getOffsetForPosition(position))) } },
                            onLongPress = { position ->
                                // The system's floating toolbar, over the pressed place (it takes root coordinates)
                                val at = coordinates?.localToRoot(Offset(position.x, 0f)) ?: return@detectTapGestures
                                toolbar.showMenu(
                                    rect = Rect(at, Size(1f, size.height.toFloat())),
                                    onPasteRequested = {
                                        onPaste()
                                        toolbar.hide()
                                    },
                                )
                            },
                        )
                    }
                    .drawWithContent {
                        drawContent()
                        val text = layout ?: return@drawWithContent
                        if (input.cursorPlaced && blinkOn && formatted.isNotEmpty()) {
                            val rect = text.getCursorRect(cursorAt.coerceAtMost(formatted.length))
                            drawRect(cursorColor, topLeft = Offset(rect.left - 1.dp.toPx(), rect.top), size = Size(2.dp.toPx(), rect.height))
                        }
                    },
            )
        }
        if (input.text.isNotEmpty()) {
            val delete = stringResource(R.string.content_description_backspace)
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 8.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    // Long press clears everything (SPEC §5.2), so no tooltip here
                    .combinedClickable(role = Role.Button, onLongClick = onClear, onClick = onBackspace)
                    .semantics { contentDescription = delete },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_backspace), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

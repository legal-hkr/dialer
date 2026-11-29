package sh.hnet.dialer.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.LocalDate
import java.time.ZoneId

/** The time zone and today's date, read again on every return to the screen and when they change while it shows (midnight, a new time zone, the clock set). */
@Composable
fun rememberToday(): Pair<ZoneId, LocalDate> {
    val context = LocalContext.current
    var clock by remember { mutableStateOf(now()) }
    LifecycleResumeEffect(Unit) {
        clock = now()
        onPauseOrDispose { }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // A new zone from the broadcast itself: the process's default may not have followed yet
                val zone = intent.getStringExtra(Intent.EXTRA_TIMEZONE)?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
                clock = zone to LocalDate.now(zone)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        // The system's own broadcasts reach a receiver that isn't exported
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return clock
}

private fun now(): Pair<ZoneId, LocalDate> = ZoneId.systemDefault() to LocalDate.now()

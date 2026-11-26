package sh.hnet.dialer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import sh.hnet.dialer.R
import sh.hnet.dialer.ui.components.EmptyState

/** A destination whose stage isn't built yet (Recents, stage 3): the search bar with Settings, what is already the destination's ([top]), and "In development". */
@Composable
fun PlaceholderScreen(onSearch: () -> Unit, onOpenSettings: () -> Unit, top: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxSize()) {
        HomeSearchBar(onSearch, onOpenSettings)
        // Measured first, so it is never squeezed out; scrolls on its own when it doesn't fit (cards at a large font). The empty state takes what is left
        Column(Modifier.verticalScroll(rememberScrollState())) { top() }
        // The app's mark is drawn on the launcher icon's canvas, hence the larger size
        EmptyState(R.drawable.ic_launcher_monochrome, stringResource(R.string.msg_in_development), Modifier.weight(1f), iconSize = 108.dp)
    }
}

package sh.hnet.dialer.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Scrolling for a long group of an Expressive menu (`DropdownMenuPopup` doesn't scroll by itself) (Contacts' `menuScroll`, kept in step: the countries of a country rule), given as that `DropdownMenuGroup`'s `modifier`: the group scrolls its items inside its own shape and is never taller than the menu. Not around the whole menu: there the long group was as tall as all its items, and a group's corners that differ make its clip a path, which Compose hit-tests with a 0.01 px square through Skia's path ops; these drop edges shorter than 16 float steps of the coordinate, the whole square from 8192 px into the group on, so every item below that took no taps (from the 58th country at density 3).
 */
@Composable
fun Modifier.menuScroll(): Modifier = verticalScroll(rememberScrollState())

package sk.awantech.stem.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow

/**
 * Keeps a list that sits at its very top there when items are added above its first item.
 *
 * A keyed list holds its first visible item in place, so a card added above it
 * would otherwise land out of sight. A list scrolled down, or one restored to an
 * earlier position, is left where it is.
 */
@Composable
internal fun KeepAtTop(state: LazyListState) {
    LaunchedEffect(state) {
        var atTop: Boolean? = null
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collect { (index, offset) ->
            // Only an insertion moves the first item down by whole items without a scroll.
            if (atTop == true && index > 0 && offset == 0 && !state.isScrollInProgress) {
                state.scrollToItem(0)
            } else {
                atTop = index == 0 && offset == 0
            }
        }
    }
}

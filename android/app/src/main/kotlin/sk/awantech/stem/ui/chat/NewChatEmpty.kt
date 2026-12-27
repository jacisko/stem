package sk.awantech.stem.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import sk.awantech.stem.ui.components.EmptyState

/** The list key of the new-chat row. */
internal const val NEW_CHAT_ROW_KEY = "newChat"

internal const val NEW_CHAT_EMPTY_TAG = "newChatEmpty"

/**
 * The mark of an empty new chat, drawn over [list]: centred in the room below the new-chat row, or in
 * all of it without one, and left out where it does not fit, as with the keyboard up.
 */
@Composable
internal fun NewChatEmpty(list: LazyListState, modifier: Modifier = Modifier) {
    Layout({ EmptyState(null, Modifier.testTag(NEW_CHAT_EMPTY_TAG)) }, modifier) { measurables, constraints ->
        val mark = measurables.single().measure(Constraints(maxWidth = constraints.maxWidth))
        // Read while laying out, after the list has been, so that both change in the same frame.
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == NEW_CHAT_ROW_KEY }
        // Item offsets start after the list's top padding; this layout starts before it.
        val top = if (row == null) 0 else row.offset + row.size - info.viewportStartOffset
        val room = constraints.maxHeight - top
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (mark.height <= room) mark.place((constraints.maxWidth - mark.width) / 2, top + (room - mark.height) / 2)
        }
    }
}

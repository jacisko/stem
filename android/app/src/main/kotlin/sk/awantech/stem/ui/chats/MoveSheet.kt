package sk.awantech.stem.ui.chats

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.childrenOf
import sk.awantech.stem.core.wire.ChatFolder

/** Every folder, each followed by the folders under it, with how deep it sits. */
private fun folderTree(folders: List<ChatFolder>, parentId: String? = null, depth: Int = 0): List<Pair<ChatFolder, Int>> =
    folders.childrenOf(parentId).flatMap { listOf(it to depth) + folderTree(folders, it.id, depth + 1) }

/**
 * Where a chat goes: the top level (null) or any folder. [currentFolderId] is where it is now,
 * and picking that only closes the sheet. [onNewFolder] is null when no folder can be made.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoveSheet(
    folders: List<ChatFolder>,
    currentFolderId: String?,
    onMove: (String?) -> Unit,
    onNewFolder: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    fun close() {
        closing = true
        scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
    }
    // Rows stay on screen while the sheet slides away, and must not act any more.
    fun tap(action: () -> Unit) {
        if (!closing && sheet.targetValue != SheetValue.Hidden) action()
    }
    fun pick(folderId: String?) = tap {
        if (folderId != currentFolderId) onMove(folderId)
        close()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) }
            Text(
                stringResource(R.string.move_to),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(end = 64.dp),
            )
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            item(key = "top") {
                Destination(
                    stringResource(R.string.top_level),
                    R.drawable.ic_archive,
                    current = currentFolderId == null,
                ) { pick(null) }
            }
            items(folderTree(folders), key = { "folder:${it.first.id}" }) { (folder, depth) ->
                Destination(folder.name, R.drawable.ic_folder, depth, current = folder.id == currentFolderId) {
                    pick(folder.id)
                }
            }
            if (onNewFolder != null) {
                item(key = "new") {
                    Destination(stringResource(R.string.new_folder_more), R.drawable.ic_plus) { tap(onNewFolder) }
                }
            }
        }
    }
}

@Composable
private fun Destination(
    label: String,
    @DrawableRes icon: Int,
    depth: Int = 0,
    current: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp + 18.dp * depth, top = 14.dp, end = 16.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (current) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = stringResource(R.string.current_folder),
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

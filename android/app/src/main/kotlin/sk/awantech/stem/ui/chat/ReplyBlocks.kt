package sk.awantech.stem.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import sk.awantech.stem.core.markdown.MdBlock
import sk.awantech.stem.core.mdx.ReadableReply

/** What a reply's blocks are worked out from. */
internal data class ReplySource(val content: String, val format: String?)

/** The blocks of the replies shown last, so that one scrolled back into view draws at once. */
internal class ParsedReplies(private val size: Int) {
    private val entries = object : LinkedHashMap<ReplySource, List<MdBlock>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<ReplySource, List<MdBlock>>) = size > this@ParsedReplies.size
    }

    operator fun get(source: ReplySource): List<MdBlock>? = entries[source]

    operator fun set(source: ReplySource, blocks: List<MdBlock>) {
        entries[source] = blocks
    }
}

private val shownReplies = ParsedReplies(100)

/**
 * Parses each of [sources] on [on] and hands the blocks to [show] on the
 * collecting thread. A reply that streams in changes faster than it parses:
 * what arrives meanwhile is skipped, all but the newest.
 */
internal suspend fun parseReplies(
    sources: Flow<ReplySource>,
    cache: ParsedReplies,
    on: CoroutineDispatcher = Dispatchers.Default,
    parse: (ReplySource) -> List<MdBlock> = { ReadableReply.blocks(it.content, it.format) },
    show: (List<MdBlock>) -> Unit,
) {
    sources.conflate().collect { source ->
        show(cache[source] ?: withContext(on) { parse(source) }.also { cache[source] = it })
    }
}

/**
 * The blocks of a reply, worked out off the main thread: null until the first
 * are ready. [onParsed] runs when they change, as the reply's height may too.
 */
@Composable
internal fun replyBlocks(content: String, format: String?, onParsed: () -> Unit): List<MdBlock>? {
    val source by rememberUpdatedState(ReplySource(content, format))
    val changed by rememberUpdatedState(onParsed)
    var blocks by remember { mutableStateOf(shownReplies[source]) }
    LaunchedEffect(Unit) {
        parseReplies(snapshotFlow { source }, shownReplies) {
            if (it != blocks) {
                blocks = it
                changed()
            }
        }
    }
    return blocks
}

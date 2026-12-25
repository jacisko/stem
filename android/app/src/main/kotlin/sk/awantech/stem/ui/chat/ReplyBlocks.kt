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
import sk.awantech.stem.core.mdx.ReplyNode
import sk.awantech.stem.core.mdx.ReplyNodes
import kotlin.coroutines.CoroutineContext

/** The nodes of the replies shown last, so that one scrolled back into view draws at once. */
internal class ParsedReplies(private val size: Int) {
    private val entries = object : LinkedHashMap<String, List<ReplyNode>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<ReplyNode>>) = size > this@ParsedReplies.size
    }

    operator fun get(content: String): List<ReplyNode>? = entries[content]

    operator fun set(content: String, nodes: List<ReplyNode>) {
        entries[content] = nodes
    }

    fun clear() = entries.clear()
}

internal val shownReplies = ParsedReplies(100)

/**
 * Parses each of [contents] on [on] and hands the nodes to [show] on [main], where [cache] is
 * read and written too: Compose state and the cache belong to the main thread, whatever thread
 * the caller resumes on. A reply that streams in changes faster than it parses: what arrives
 * meanwhile is skipped, all but the newest.
 */
internal suspend fun parseReplies(
    contents: Flow<String>,
    cache: ParsedReplies,
    on: CoroutineDispatcher = Dispatchers.Default,
    parse: (String) -> List<ReplyNode> = ReplyNodes::of,
    main: CoroutineContext = Dispatchers.Main.immediate,
    show: (List<ReplyNode>) -> Unit,
) = withContext(main) {
    contents.conflate().collect { content ->
        show(cache[content] ?: withContext(on) { parse(content) }.also { cache[content] = it })
    }
}

/** The nodes of each of [contents], parsed on [on] where [cache], used on [main] only, does not have them yet. */
internal suspend fun parsedAll(
    contents: Set<String>,
    cache: ParsedReplies = shownReplies,
    on: CoroutineDispatcher = Dispatchers.Default,
    parse: (String) -> List<ReplyNode> = ReplyNodes::of,
    main: CoroutineContext = Dispatchers.Main.immediate,
): Map<String, List<ReplyNode>> = withContext(main) {
    val known = contents.associateWith { cache[it] }
    val missing = known.filterValues { it == null }.keys
    val parsed = if (missing.isEmpty()) emptyMap() else withContext(on) { missing.associateWith(parse) }
    parsed.forEach { (content, nodes) -> cache[content] = nodes }
    known.mapValues { (content, nodes) -> nodes ?: parsed.getValue(content) }
}

/**
 * The nodes of a reply, worked out off the main thread: null until the first
 * are ready. [onParsed] runs when they change, as the reply's height may too.
 */
@Composable
internal fun replyNodes(content: String, onParsed: () -> Unit): List<ReplyNode>? {
    val source by rememberUpdatedState(content)
    val changed by rememberUpdatedState(onParsed)
    var nodes by remember { mutableStateOf(shownReplies[source]) }
    LaunchedEffect(Unit) {
        parseReplies(snapshotFlow { source }, shownReplies) {
            if (it != nodes) {
                nodes = it
                changed()
            }
        }
    }
    return nodes
}

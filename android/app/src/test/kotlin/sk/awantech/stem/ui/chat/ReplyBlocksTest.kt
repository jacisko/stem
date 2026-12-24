package sk.awantech.stem.ui.chat

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import sk.awantech.stem.core.markdown.MdBlock
import sk.awantech.stem.core.mdx.ReplyNode
import sk.awantech.stem.core.mdx.ReplyNodes
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class ReplyBlocksTest {
    private val worker = Executors.newSingleThreadExecutor()

    private fun paragraph(content: String) = listOf<ReplyNode>(ReplyNode.Markdown(listOf(MdBlock.Paragraph(content))))

    @Test fun parsesOffTheCallingThreadAndShowsOnIt() = runBlocking {
        val caller = Thread.currentThread()
        var parsedOn: Thread? = null
        var shownOn: Thread? = null

        parseReplies(
            flowOf("a"),
            ParsedReplies(4),
            worker.asCoroutineDispatcher(),
            parse = { parsedOn = Thread.currentThread(); paragraph(it) },
        ) { shownOn = Thread.currentThread() }

        assertNotEquals(caller, parsedOn)
        assertEquals(caller, shownOn)
        worker.shutdown()
    }

    @Test fun skipsWhatArrivesWhileParsingButNotTheNewest() = runBlocking {
        val allSent = CountDownLatch(1)
        val parsed = mutableListOf<String>()
        val replies = flow {
            for (text in listOf("a", "ab", "abc", "abcd")) {
                emit(text)
                // Lets the collector take what was just sent.
                kotlinx.coroutines.yield()
            }
            allSent.countDown()
        }

        parseReplies(
            replies,
            ParsedReplies(4),
            worker.asCoroutineDispatcher(),
            parse = { allSent.await(); parsed += it; paragraph(it) },
        ) {}

        assertEquals(listOf("a", "abcd"), parsed)
        worker.shutdown()
    }

    @Test fun aReplySeenBeforeIsNotParsedAgain() = runBlocking {
        val cache = ParsedReplies(4)
        var parses = 0
        repeat(2) {
            parseReplies(flowOf("a"), cache, worker.asCoroutineDispatcher(), { parses++; paragraph(it) }) {}
        }

        assertEquals(1, parses)
        worker.shutdown()
    }

    @Test fun aReplyIsParsedIntoNodesByItsContentAlone() = runBlocking {
        val cache = ParsedReplies(4)
        val content = "<Callout>\nhi\n</Callout>"

        parseReplies(flowOf(content), cache, worker.asCoroutineDispatcher()) {}

        assertEquals(ReplyNodes.of(content), cache[content])
        worker.shutdown()
    }
}

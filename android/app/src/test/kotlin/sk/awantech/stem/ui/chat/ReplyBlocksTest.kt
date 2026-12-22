package sk.awantech.stem.ui.chat

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import sk.awantech.stem.core.markdown.MdBlock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class ReplyBlocksTest {
    private val worker = Executors.newSingleThreadExecutor()

    private fun paragraph(source: ReplySource) = listOf(MdBlock.Paragraph(source.content))

    @Test fun parsesOffTheCallingThreadAndShowsOnIt() = runBlocking {
        val caller = Thread.currentThread()
        var parsedOn: Thread? = null
        var shownOn: Thread? = null

        parseReplies(
            flowOf(ReplySource("a", "md")),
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
                emit(ReplySource(text, "md"))
                // Lets the collector take what was just sent.
                kotlinx.coroutines.yield()
            }
            allSent.countDown()
        }

        parseReplies(
            replies,
            ParsedReplies(4),
            worker.asCoroutineDispatcher(),
            parse = { allSent.await(); parsed += it.content; paragraph(it) },
        ) {}

        assertEquals(listOf("a", "abcd"), parsed)
        worker.shutdown()
    }

    @Test fun aReplySeenBeforeIsNotParsedAgain() = runBlocking {
        val cache = ParsedReplies(4)
        var parses = 0
        repeat(2) {
            parseReplies(flowOf(ReplySource("a", "md")), cache, worker.asCoroutineDispatcher(), { parses++; paragraph(it) }) {}
        }

        assertEquals(1, parses)
        worker.shutdown()
    }
}

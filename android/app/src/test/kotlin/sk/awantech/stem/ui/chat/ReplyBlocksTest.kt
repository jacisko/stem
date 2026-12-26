package sk.awantech.stem.ui.chat

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.markdown.MdBlock
import sk.awantech.stem.core.mdx.ReplyNode
import sk.awantech.stem.core.mdx.ReplyNodes
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class ReplyBlocksTest {
    private val worker = Executors.newSingleThreadExecutor()

    /** Stands in for the main thread, which a JVM test does not have. */
    private val mainExecutor = Executors.newSingleThreadExecutor { Thread(it, "test-main") }
    private val mainThread: Thread = mainExecutor.submit<Thread> { Thread.currentThread() }.get()
    private val mainRuns = AtomicInteger()
    private val main = Executor { mainRuns.incrementAndGet(); mainExecutor.execute(it) }.asCoroutineDispatcher()

    @After fun stopMain() = mainExecutor.shutdown()

    private fun paragraph(content: String) = listOf<ReplyNode>(ReplyNode.Markdown(listOf(MdBlock.Paragraph(content))))

    @Test fun parsesOffMainAndShowsOnMainWhateverThreadCollects() = runBlocking {
        val caller = Thread.currentThread()
        var parsedOn: Thread? = null
        var shownOn: Thread? = null

        parseReplies(
            flowOf("a"),
            ParsedReplies(4),
            worker.asCoroutineDispatcher(),
            parse = { parsedOn = Thread.currentThread(); paragraph(it) },
            main = main,
        ) { shownOn = Thread.currentThread() }

        assertNotEquals(mainThread, parsedOn)
        assertEquals(mainThread, shownOn)
        assertNotEquals(caller, shownOn)
        worker.shutdown()
    }

    @Test fun parsedAllWorksOnMainAndParsesOffIt() = runBlocking {
        val cache = ParsedReplies(4)
        var parsedOn: Thread? = null
        cache["known"] = paragraph("known")
        val before = mainRuns.get()

        val nodes = parsedAll(
            setOf("known", "new"),
            cache,
            worker.asCoroutineDispatcher(),
            parse = { parsedOn = Thread.currentThread(); paragraph(it) },
            main = main,
        )

        assertEquals(mapOf("known" to paragraph("known"), "new" to paragraph("new")), nodes)
        assertEquals(paragraph("new"), cache["new"])
        assertNotEquals(mainThread, parsedOn)
        assertTrue(mainRuns.get() > before)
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
            main = main,
        ) {}

        assertEquals(listOf("a", "abcd"), parsed)
        worker.shutdown()
    }

    @Test fun aReplySeenBeforeIsNotParsedAgain() = runBlocking {
        val cache = ParsedReplies(4)
        var parses = 0
        repeat(2) {
            parseReplies(flowOf("a"), cache, worker.asCoroutineDispatcher(), { parses++; paragraph(it) }, main) {}
        }

        assertEquals(1, parses)
        worker.shutdown()
    }

    @Test fun aReplyIsParsedIntoNodesByItsContentAlone() = runBlocking {
        val cache = ParsedReplies(4)
        val content = "<Callout>\nhi\n</Callout>"

        parseReplies(flowOf(content), cache, worker.asCoroutineDispatcher(), main = main) {}

        assertEquals(ReplyNodes.of(content), cache[content])
        worker.shutdown()
    }
}

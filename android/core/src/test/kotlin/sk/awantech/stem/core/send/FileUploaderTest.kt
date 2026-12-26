package sk.awantech.stem.core.send

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.Upload
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.TurnAttachment

class FileUploaderTest {
    @get:Rule val folder = TemporaryFolder()

    private val server = FakeStemServer()
    private val clock = FakeClock(1_000_000L)
    private val log = MemoryEventLog()
    private val pauses = mutableListOf<Long>()

    /** The uploads of each record the uploader asked to have saved. */
    private val saved = mutableListOf<Map<String, Upload>>()

    /** Runs after each save, so a test can change the clock or the server between files. */
    private var onSave: () -> Unit = {}

    private lateinit var files: MemoryAttachmentFiles
    private lateinit var connection: Connection
    private lateinit var uploader: FileUploader

    @Before fun makeFiles() {
        files = MemoryAttachmentFiles(folder.newFolder())
    }

    @After fun closeServer() = server.close()

    private fun test(live: Boolean = true, block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        connection = Connection(server.creds, scope)
        uploader = FileUploader(StemClient(server.creds), files, connection, log) {
            pauses.add(it)
            clock.advance(it)
        }
        try {
            withTimeout(20_000) {
                if (live) goLive()
                scope.block()
            }
        } finally {
            scope.cancel()
        }
    }

    private suspend fun goLive() {
        connection.start()
        connection.status.first { it == ConnectionStatus.Live }
    }

    private suspend fun prepare(record: SendRecord): Prepared = uploader.prepare(record, clock::nowMs, save = {
        saved.add(it.uploads)
        onSave()
    })

    private fun attached(id: String, name: String = "$id.png", mime: String = "image/png"): AttachedFile {
        files.put(id, "bytes of $id".toByteArray())
        return AttachedFile(id, name, mime, "bytes of $id".length.toLong())
    }

    private fun record(vararg entries: AttachedFile, uploads: Map<String, Upload> = emptyMap()) = SendRecord(
        turnId = "t1",
        input = StartTurnInput("look", turnId = "t1"),
        draftKey = "chat:new",
        draftId = "d1",
        firstAttemptMs = clock.now,
        entries = entries.toList(),
        uploads = uploads,
    )

    private fun attachments(prepared: Prepared): List<TurnAttachment> =
        (prepared as Prepared.Ready).record.input.attachments!!

    private fun events(name: String) = log.entries.filter { it.event == name }

    @Test fun uploadsInOrderAndSetsAttachments() = test {
        val prepared = prepare(record(attached("a"), attached("b", "b.pdf", "application/pdf")))

        val sent = attachments(prepared)
        assertEquals(listOf("a.png", "b.pdf"), sent.map { it.name })
        assertEquals(listOf("image/png", "application/pdf"), sent.map { it.mime })
        assertArrayEquals("bytes of a".toByteArray(), server.uploadedBytes(sent[0].path!!))
        assertArrayEquals("bytes of b".toByteArray(), server.uploadedBytes(sent[1].path!!))
        assertEquals(2, server.uploadCount())
        assertEquals(listOf(setOf("a"), setOf("a", "b")), saved.map { it.keys })
        assertEquals((prepared as Prepared.Ready).record.uploads, saved.last())
        assertEquals(
            listOf(
                mapOf("index" to 0L, "bytes" to 10L, "status" to 200L),
                mapOf("index" to 1L, "bytes" to 10L, "status" to 200L),
            ),
            events("upload.ok").map { it.numbers },
        )
        assertEquals(mapOf("turnId" to "t1"), events("upload.ok").first().ids)
    }

    @Test fun pageModeUploadsPages() = test {
        val pages = (1..3).map { attached("p$it", "scan-page-$it.jpg", "image/jpeg") }
        val pdf = attached("doc", "scan.pdf", "application/pdf").copy(pages = pages)

        val sent = attachments(prepare(record(pdf)))

        assertEquals(3, server.uploadCount())
        assertEquals(pages.map { it.name }, sent.map { it.name })
    }

    @Test fun freshHandleIsNotUploadedAgain() = test {
        val kept = Upload("stem-upload:kept", clock.now - 10 * 60_000)

        val sent = attachments(prepare(record(attached("a"), attached("b"), uploads = mapOf("a" to kept))))

        assertEquals(1, server.uploadCount())
        assertEquals("stem-upload:kept", sent[0].path)
        assertArrayEquals("bytes of b".toByteArray(), server.uploadedBytes(sent[1].path!!))
    }

    @Test fun twoFailuresThenSuccess() = test {
        server.failNextUploads(2)

        val prepared = prepare(record(attached("a")))

        assertTrue(prepared is Prepared.Ready)
        assertEquals(listOf(2_000L, 10_000L), pauses)
        val retry = mapOf("index" to 0L, "bytes" to 10L, "status" to 500L)
        assertEquals(listOf(retry, retry), events("upload.retry").map { it.numbers })
    }

    @Test fun threeFailuresFail() = test {
        server.failNextUploads(3)

        assertEquals(Prepared.Failed, prepare(record(attached("a"), attached("b"))))

        assertEquals(3, server.uploadCount())
        assertEquals(500L, events("upload.failed").single().numbers["status"])
    }

    @Test fun retryCountStartsAgainPerFile() = test {
        server.failNextUploads(2)
        onSave = { if (saved.size == 1) server.failNextUploads(2) }

        assertTrue(prepare(record(attached("a"), attached("b"))) is Prepared.Ready)

        assertEquals(6, server.uploadCount())
        assertEquals(listOf(2_000L, 10_000L, 2_000L, 10_000L), pauses)
    }

    @Test fun retryWaitsForALiveStream() = test(live = false) {
        server.failNextUploads(1)
        val prepared = async { prepare(record(attached("a"))) }
        while (events("upload.retry").isEmpty()) delay(5)
        delay(200)
        assertEquals(emptyList<Long>(), pauses)
        assertEquals(1, server.uploadCount())

        goLive()

        assertTrue(prepared.await() is Prepared.Ready)
        assertEquals(listOf(2_000L), pauses)
    }

    @Test fun noWaitForLiveFailsAtOnceOffline() = test(live = false) {
        server.failNextUploads(1)

        val prepared = uploader.prepare(record(attached("a")), clock::nowMs, save = {}, waitForLive = false)

        assertEquals(Prepared.Failed, prepared)
        assertEquals(1, server.uploadCount())
        assertEquals(emptyList<Long>(), pauses)
        assertTrue(events("upload.retry").isEmpty())
        assertEquals(500L, events("upload.failed").single().numbers["status"])
    }

    @Test fun tooLargeIsRefused() = test {
        server.refuseNextUpload()

        val prepared = prepare(record(attached("a")))

        assertEquals(Prepared.Refused(Problem.Server("This file is larger than 100 MB")), prepared)
        assertEquals(1, server.uploadCount())
        assertEquals(emptyList<Long>(), pauses)
        assertEquals(413L, events("upload.failed").single().numbers["status"])
    }

    @Test fun lostPairingIsRefused() = test {
        server.unauthorized = true

        // The stream of an unpaired device never goes live, so none is waited for.
        assertEquals(Prepared.Refused(Problem.Unauthorized), prepare(record(attached("a"))))
        assertEquals(401L, events("upload.failed").single().numbers["status"])
    }

    @Test fun missingCopy() = test {
        val first = attached("a")
        val gone = attached("b").also { files.delete(it.id) }

        assertEquals(Prepared.Missing(setOf("b")), prepare(record(first, gone)))

        assertEquals(0, server.uploadCount())
    }

    @Test fun handleStaleAfterSlowUploadIsUploadedOnce() = test {
        onSave = { if (saved.size == 1) clock.advance(46 * 60_000) }

        val sent = attachments(prepare(record(attached("a"), attached("b"))))

        assertEquals(3, server.uploadCount())
        assertArrayEquals("bytes of a".toByteArray(), server.uploadedBytes(sent[0].path!!))
        assertEquals(saved.last().getValue("a").handle, sent[0].path)
        assertEquals(clock.now, saved.last().getValue("a").uploadedAtMs)
    }

    @Test fun handleStillStaleAfterTheSecondUploadFails() = test {
        onSave = { if (saved.size == 1 || saved.size == 3) clock.advance(46 * 60_000) }

        assertEquals(Prepared.Failed, prepare(record(attached("a"), attached("b"))))

        // Each file went up twice and no more.
        assertEquals(4, server.uploadCount())
        assertEquals(1, events("upload.failed").size)
    }

    @Test fun clockSetBackIsStale() = test {
        val later = Upload("stem-upload:later", clock.now + 1_000)

        val sent = attachments(prepare(record(attached("a"), uploads = mapOf("a" to later))))

        assertEquals(1, server.uploadCount())
        assertArrayEquals("bytes of a".toByteArray(), server.uploadedBytes(sent[0].path!!))
    }

    @Test fun logsNoNames() = test {
        server.failNextUploads(2)
        prepare(record(attached("a", "secret-letter.png")))
        server.failNextUploads(3)
        prepare(record(attached("b", "secret-scan.png")))

        assertTrue(events("upload.ok").isNotEmpty() && events("upload.failed").isNotEmpty())
        assertFalse(log.entries.joinToString().contains("secret"))
    }
}

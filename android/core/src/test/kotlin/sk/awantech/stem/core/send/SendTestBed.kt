package sk.awantech.stem.core.send

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.fake.RecordedRpc
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StemJson

/** A send manager against the fake server, with a clock and waits the test controls. */
abstract class SendTestBed {
    protected val server = FakeStemServer().apply { handle(Channels.CHATS_LIST) { chatList() } }
    protected val records = MemorySendRecordStore()
    protected val drafts = MemoryDraftStore()
    protected val clock = FakeClock(FIRST)
    protected val log = MemoryEventLog()

    /** Every wait the manager asked for. None really waits: each moves the clock on instead. */
    protected val pauses = mutableListOf<Long>()

    /** Runs after each wait is recorded, so a test can change the server at that moment. */
    protected var onPause: (Long) -> Unit = {}

    /** How often the manager asked for a reconnect. */
    protected var freshSnapshotRequests = 0
    protected var onFreshSnapshotRequest: () -> Unit = {}

    private var ids = 0
    lateinit var connection: Connection
    lateinit var manager: SendManager

    @After fun closeServer() = server.close()

    /** With [live], the stream is connected and has its first snapshot before [block] runs. */
    protected fun test(live: Boolean = true, block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        connection = Connection(server.creds, scope)
        manager = SendManager(
            StemClient(server.creds),
            connection,
            records,
            drafts,
            clock,
            log,
            scope,
            pause = {
                pauses.add(it)
                clock.advance(it)
                onPause(it)
            },
            requestFreshSnapshot = {
                freshSnapshotRequests++
                onFreshSnapshotRequest()
            },
            newTurnId = { "t${++ids}" },
        )
        try {
            withTimeout(20_000) {
                if (live) {
                    connection.start()
                    connection.status.first { it == ConnectionStatus.Live }
                }
                scope.block()
            }
        } finally {
            scope.cancel()
        }
    }

    suspend inline fun <reified T : SendStatus> awaitStatus(turnId: String): T =
        manager.sends.map { list -> list.firstOrNull { it.turnId == turnId } }.filterIsInstance<T>().first()

    protected suspend fun awaitRpc(channel: String, count: Int = 1) {
        while (server.rpcs.count { it.channel == channel } < count) delay(5)
    }

    /** Lets the stream reconnect and the manager act on what it then sees. */
    protected suspend fun settle() {
        val seen = connection.snapshots.value
        connection.snapshots.first { it > seen }
        delay(300)
    }

    protected fun startTurns(): List<StartTurnInput> = server.rpcs
        .filter { it.channel == Channels.BACKEND_START_TURN }
        .map { StemJson.json.decodeFromJsonElement(StartTurnInput.serializer(), it.args.first()) }

    protected fun rpcs(channel: String): List<RecordedRpc> = server.rpcs.filter { it.channel == channel }

    protected companion object {
        const val FIRST = 1_000_000L
        const val NEW = "chat:new"
        const val TEXT = "add dentist friday"
    }
}

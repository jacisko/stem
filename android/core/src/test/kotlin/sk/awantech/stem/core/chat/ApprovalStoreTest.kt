package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.core.wire.StemJson

class ApprovalStoreTest {
    private val fake = FakeStemServer()

    @After fun stop() = fake.close()

    private class Harness(val connection: Connection, val store: ApprovalStore) {
        suspend fun keys(expected: List<String>) {
            store.queue.first { queue -> queue.map { it.key } == expected }
        }
    }

    private fun test(block: suspend Harness.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            withTimeout(20_000) {
                val connection = Connection(fake.creds, scope)
                val harness = Harness(connection, ApprovalStore(StemClient(fake.creds), connection, scope))
                connection.start()
                connection.snapshots.first { it == 1L }
                harness.block()
            }
        } finally {
            scope.cancel()
        }
    }

    private fun json(text: String): JsonElement = StemJson.json.parseToJsonElement(text)

    private fun request(id: String, threadId: String = "a") =
        ExecApprovalRequest(id, threadId, "ls", "/tmp", listOf("ls"))

    private fun emitExec(id: String, threadId: String = "a") = fake.emit(
        Channels.EXEC_APPROVAL_REQUEST,
        StemJson.json.encodeToJsonElement(ExecApprovalRequest.serializer(), request(id, threadId)),
    )

    private fun emitMcp(id: String, threadId: String = "a") = fake.emit(
        Channels.MCP_ADMIN_APPROVAL,
        json("""{"id":$id,"threadId":"$threadId","action":"add"}"""),
    )

    @Test fun snapshotReplacesOnlyExecApprovals() = test {
        emitExec("a1")
        emitMcp("7")
        keys(listOf("exec:a1", "mcp:7"))
        fake.execApprovals = listOf(request("a2"))
        fake.closeStreams()
        keys(listOf("mcp:7", "exec:a2"))
    }

    @Test fun requestAndResolvedPushes() = test {
        emitExec("a1")
        emitExec("a1")
        emitMcp("7")
        fake.emit(
            Channels.INSTRUCTIONS_APPROVAL_REQUEST,
            json("""{"id":"i1","threadId":"b","action":"append","incomingText":"x"}"""),
        )
        fake.emit(
            Channels.SKILLS_APPROVAL_REQUEST,
            json("""{"id":8,"threadId":"c","name":"n","description":"d","body":"b","isPatch":false}"""),
        )
        keys(listOf("exec:a1", "mcp:7", "instructions:i1", "skill:8"))
        assertEquals(listOf("a", "a", "b", "c"), store.queue.value.map { it.threadId })

        fake.emit(Channels.EXEC_APPROVAL_RESOLVED, json("""{"id":"a1"}"""))
        keys(listOf("mcp:7", "instructions:i1", "skill:8"))
        fake.emit(Channels.MCP_ADMIN_APPROVAL_RESOLVED, json("""{"id":7}"""))
        keys(listOf("instructions:i1", "skill:8"))
        fake.emit(Channels.INSTRUCTIONS_APPROVAL_RESOLVED, json("""{"id":"i1"}"""))
        keys(listOf("skill:8"))
        fake.emit(Channels.SKILLS_APPROVAL_RESOLVED, json("""{"id":8}"""))
        keys(emptyList())
    }

    @Test fun unreadablePushIsSkipped() = test {
        fake.emit(Channels.EXEC_APPROVAL_REQUEST, json("""{"id":"bad"}"""))
        emitExec("a1")
        keys(listOf("exec:a1"))
    }

    @Test fun resolveExecSendsDecision() = test {
        fake.handle(Channels.EXEC_RESOLVE_APPROVAL) { JsonPrimitive(true) }
        emitExec("a1")
        keys(listOf("exec:a1"))
        assertNull(store.resolveExec(request("a1"), "allowOnce"))
        val rpc = fake.rpcs.single()
        assertEquals("exec:resolveApproval", rpc.channel)
        assertEquals(json("""["a1","allowOnce"]"""), rpc.args)
        assertEquals(emptyList<Approval>(), store.queue.value)
    }

    @Test fun expiredReturnsMessage() = test {
        fake.handle(Channels.EXEC_RESOLVE_APPROVAL) { JsonPrimitive(false) }
        emitExec("a1")
        emitExec("a2")
        keys(listOf("exec:a1", "exec:a2"))
        assertEquals(
            Problem.ApprovalExpired,
            store.resolveExec(request("a1"), "alwaysAllow"),
        )
        assertNull(store.resolveExec(request("a2"), "deny"))
        assertEquals(emptyList<Approval>(), store.queue.value)
    }

    @Test fun failedResolveKeepsApproval() = test {
        emitExec("a1")
        keys(listOf("exec:a1"))
        // No handler is registered, so the server refuses the call.
        assertEquals(Problem.Server("Rejected local call: exec:resolveApproval"), store.resolveExec(request("a1"), "allowOnce"))
        keys(listOf("exec:a1"))
    }
}

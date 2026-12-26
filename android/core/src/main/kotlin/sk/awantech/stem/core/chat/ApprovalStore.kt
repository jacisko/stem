package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.core.wire.InstructionsProposal
import sk.awantech.stem.core.wire.McpAdminProposal
import sk.awantech.stem.core.wire.SkillProposal
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.idText
import sk.awantech.stem.core.wire.obj

/** Something an agent is waiting on the user for. */
sealed interface Approval {
    /** Unique across the kinds. */
    val key: String
    val threadId: String

    data class Exec(val request: ExecApprovalRequest) : Approval {
        override val key get() = "$EXEC:${request.id}"
        override val threadId get() = request.threadId
    }

    data class Mcp(val proposal: McpAdminProposal) : Approval {
        override val key get() = "$MCP:${proposal.id.idText()}"
        override val threadId get() = proposal.threadId
    }

    data class Instructions(val proposal: InstructionsProposal) : Approval {
        override val key get() = "$INSTRUCTIONS:${proposal.id.idText()}"
        override val threadId get() = proposal.threadId
    }

    data class Skill(val proposal: SkillProposal) : Approval {
        override val key get() = "$SKILL:${proposal.id.idText()}"
        override val threadId get() = proposal.threadId
    }
}

private const val EXEC = "exec"
private const val MCP = "mcp"
private const val INSTRUCTIONS = "instructions"
private const val SKILL = "skill"

/**
 * The approvals waiting for an answer, oldest first.
 *
 * [scope] must be the one [connection] runs on, and the functions here are called on its thread.
 */
class ApprovalStore(
    private val client: StemClient,
    connection: Connection,
    scope: CoroutineScope,
) {
    private val _queue = MutableStateFlow(emptyList<Approval>())
    val queue: StateFlow<List<Approval>> = _queue.asStateFlow()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { connection.events.collect { on(it) } }
    }

    private fun on(event: StreamEvent) {
        when (event) {
            is StreamEvent.Snapshot -> {
                // The snapshot is the whole truth for command approvals; the other
                // kinds aren't in it and stay until their resolved push arrives.
                _queue.update { queue -> queue.filterNot { it is Approval.Exec } }
                event.execApprovals.forEach { add(Approval.Exec(it)) }
            }
            StreamEvent.Resync -> Unit
            is StreamEvent.Push -> push(event.channel, event.payload)
        }
    }

    private fun push(channel: String, payload: JsonElement) {
        when (channel) {
            Channels.EXEC_APPROVAL_REQUEST ->
                decode(payload, ExecApprovalRequest.serializer())?.let { add(Approval.Exec(it)) }
            Channels.MCP_ADMIN_APPROVAL ->
                decode(payload, McpAdminProposal.serializer())?.let { add(Approval.Mcp(it)) }
            Channels.INSTRUCTIONS_APPROVAL_REQUEST ->
                decode(payload, InstructionsProposal.serializer())?.let { add(Approval.Instructions(it)) }
            Channels.SKILLS_APPROVAL_REQUEST ->
                decode(payload, SkillProposal.serializer())?.let { add(Approval.Skill(it)) }
            Channels.EXEC_APPROVAL_RESOLVED -> remove(EXEC, payload)
            Channels.MCP_ADMIN_APPROVAL_RESOLVED -> remove(MCP, payload)
            Channels.INSTRUCTIONS_APPROVAL_RESOLVED -> remove(INSTRUCTIONS, payload)
            Channels.SKILLS_APPROVAL_RESOLVED -> remove(SKILL, payload)
        }
    }

    private fun <T> decode(payload: JsonElement, serializer: KSerializer<T>): T? = try {
        StemJson.json.decodeFromJsonElement(serializer, payload)
    } catch (_: RuntimeException) {
        null
    }

    private fun add(approval: Approval) {
        _queue.update { queue -> if (queue.any { it.key == approval.key }) queue else queue + approval }
    }

    private fun remove(kind: String, payload: JsonElement) {
        val id = payload.obj("id") ?: return
        drop("$kind:${id.idText()}")
    }

    private fun drop(key: String) {
        _queue.update { queue -> queue.filterNot { it.key == key } }
    }

    /**
     * Answers a command approval with `allowOnce`, `alwaysAllow` or `deny`.
     * Returns what to tell the user when it did not go as asked, otherwise null.
     */
    suspend fun resolveExec(r: ExecApprovalRequest, decision: String): Problem? {
        val ran = try {
            client.call(
                Channels.EXEC_RESOLVE_APPROVAL,
                listOf(JsonPrimitive(r.id), JsonPrimitive(decision)),
                Boolean.serializer(),
            )
        } catch (e: StemFailure) {
            return e.problem
        }
        drop(Approval.Exec(r).key)
        return Problem.ApprovalExpired.takeIf { !ran && decision != "deny" }
    }
}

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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.core.wire.InstructionsProposal
import sk.awantech.stem.core.wire.McpAdminProposal
import sk.awantech.stem.core.wire.ServerSettings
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
 * The instructions text an approved proposal writes: `clear` empties it, `replace` takes the
 * incoming text, and anything else appends it to the current text. The rule matches the iOS
 * app's ApprovalStore.swift (lines 107-114) and the server's src/shared/instructions.ts (lines 15-24).
 */
fun instructionsText(action: String, current: String, incoming: String): String = when (action) {
    "clear" -> ""
    "replace" -> incoming
    else -> if (current.isEmpty()) incoming else "$current\n$incoming"
}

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

    /** Answers an MCP server request. Returns what to tell the user when it failed, otherwise null. */
    suspend fun resolveMcp(p: McpAdminProposal, accept: Boolean): Problem? = answered(Approval.Mcp(p).key) {
        client.run(Channels.MCP_ADMIN_DECISION, listOf(p.id, JsonPrimitive(accept)))
    }

    /** Answers a custom instructions change. Returns what to tell the user when it failed, otherwise null. */
    suspend fun resolveInstructions(p: InstructionsProposal, accept: Boolean): Problem? =
        answered(Approval.Instructions(p).key) {
            val surface = p.suggestedSurface ?: "main"
            var text = ""
            if (accept) {
                // The server writes the whole string it is sent, so an append needs the current one.
                val instructions = client.call(Channels.SETTINGS_GET, emptyList(), ServerSettings.serializer())
                    .customInstructions
                val current = if (surface == "quickChat") instructions?.quickChat else instructions?.main
                text = instructionsText(p.action, current.orEmpty(), p.incomingText)
            }
            client.run(
                Channels.INSTRUCTIONS_RESOLVE_APPROVAL,
                listOf(p.id, JsonPrimitive(accept), JsonPrimitive(surface), JsonPrimitive(text)),
            )
        }

    /** Answers a skill proposal. Returns what to tell the user when it failed, otherwise null. */
    suspend fun resolveSkill(p: SkillProposal, accept: Boolean): Problem? = answered(Approval.Skill(p).key) {
        val skill = buildJsonObject {
            put("name", p.name)
            put("description", p.description)
            put("body", p.body)
        }
        client.run(Channels.SKILLS_RESOLVE_APPROVAL, listOf(p.id, JsonPrimitive(accept), skill))
    }

    /** Runs the calls that answer an approval, and drops its card only when they all succeed. */
    private suspend fun answered(key: String, block: suspend () -> Unit): Problem? {
        try {
            block()
        } catch (e: StemFailure) {
            return e.problem
        }
        drop(key)
        return null
    }
}

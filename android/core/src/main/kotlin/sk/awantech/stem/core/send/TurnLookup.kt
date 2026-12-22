package sk.awantech.stem.core.send

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.chat.Inbox
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.Channels

/** Where the server has a turn this phone sent. */
sealed interface Lookup {
    data class Running(val threadId: String) : Lookup

    data class Replied(val threadId: String) : Lookup

    /** In the history, not running, and without an answer. */
    data class ReceivedNoReply(val threadId: String) : Lookup

    data object NotFound : Lookup
}

/**
 * Looks for a turn among the running turns and in chat history.
 *
 * It matches only `runtimeTurnId`, the id the phone sent: a message's `turnId`
 * is the server's own entry id and never equals it.
 */
class TurnLookup(private val client: StemClient) {

    /**
     * [liveTurns] maps threadId to turnId, as the event stream keeps them. Without
     * [readHistory] no request is made. For a new chat ([threadId] null) the chats
     * not in [knownThreadIds] are read, or the five newest when that is null.
     *
     * Throws [sk.awantech.stem.core.net.StemFailure] when the server can't be read.
     */
    suspend fun find(
        turnId: String,
        threadId: String?,
        knownThreadIds: List<String>?,
        liveTurns: Map<String, String>,
        readHistory: Boolean,
    ): Lookup {
        liveTurns.entries.firstOrNull { it.value == turnId }?.let { return Lookup.Running(it.key) }
        if (!readHistory) return Lookup.NotFound
        for (thread in threadId?.let(::listOf) ?: newChats(knownThreadIds)) {
            val history = client.call(Channels.CHATS_HISTORY, listOf(JsonPrimitive(thread)), ChatHistory.serializer())
            val turn = history.messages.filter { it.runtimeTurnId == turnId }
            if (turn.isEmpty()) continue
            val replied = turn.any { it.role == "assistant" && it.content.isNotBlank() }
            return if (replied) Lookup.Replied(thread) else Lookup.ReceivedNoReply(thread)
        }
        return Lookup.NotFound
    }

    /** Newest first. */
    private suspend fun newChats(knownThreadIds: List<String>?): List<String> {
        val chats = client.call(Channels.CHATS_LIST, emptyList<JsonElement>(), ChatListResult.serializer()).chats
            .sortedByDescending { Inbox.toMs(it.updatedAt) }
            .map { it.threadId }
        if (knownThreadIds == null) return chats.take(NEWEST_WITHOUT_LIST)
        val known = knownThreadIds.toSet()
        return chats.filter { it !in known }
    }

    private companion object {
        const val NEWEST_WITHOUT_LIST = 5
    }
}

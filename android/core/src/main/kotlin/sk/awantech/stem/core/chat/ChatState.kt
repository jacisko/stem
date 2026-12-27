package sk.awantech.stem.core.chat

import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.StartTurnResult

/** One open chat: its transcript and the state of the turn running in it. */
data class ChatState(
    /** Null for a new chat until its first send names it. */
    val threadId: String?,
    val messages: List<ChatMessage> = emptyList(),
    val running: Boolean = false,
    val activityLabel: ActivityLabel? = null,
    val activities: List<ActivityItem> = emptyList(),
    val activeTurnId: String? = null,
    /** The turn this phone just started, before startTurn answered. */
    val pendingTurnId: String? = null,
    /** Messages waiting on the server to go out with the next turn. */
    val queue: List<QueuedChatMessage> = emptyList(),
    /** "mdx" or "md"; null for a new chat. */
    val format: String? = null,
    val isPrivate: Boolean = false,
    val loading: Boolean = false,
    val error: Problem? = null,
    /**
     * Turn ID to where a steered message split its reply (UTF-16 offset in
     * the turn's accumulated reply): text after it goes into a new bubble.
     */
    val splitAt: Map<String, Int> = emptyMap(),
    /** Turns started elsewhere whose user message was already fetched from history once. */
    val foreignTurns: Set<String> = emptySet(),
    /** Queued message ID to the turn the queue went out as, to take its bubble back if that start failed. */
    val queueSentTurn: Map<String, String> = emptyMap(),
    /** The newest history load applied; older answers that arrive later are dropped. */
    val appliedHistory: Long = 0,
    /** Turns pulled back off the server: whatever still arrives for them is ignored. */
    val retracted: Set<String> = emptySet(),
)

/** What a running turn is busy with right now. */
sealed interface ActivityLabel {
    data object Thinking : ActivityLabel

    data object Sending : ActivityLabel

    data class Step(val item: ActivityItem) : ActivityLabel
}

/** What the reducer reacts to. */
sealed interface ChatInput {
    data class Event(val e: StreamEvent) : ChatInput

    /** [generation] numbers the load, so a slow answer cannot overwrite a newer one. */
    data class HistoryLoaded(val generation: Long, val history: ChatHistory) : ChatInput

    data class HistoryFailed(val generation: Long, val problem: Problem) : ChatInput

    data class QueueLoaded(val items: List<QueuedChatMessage>) : ChatInput

    /** Queued message [id] was handed to the running turn. */
    data class QueueRowSteering(val id: String) : ChatInput

    data class QueueRowEdited(val id: String, val text: String) : ChatInput

    data class QueueRowRemoved(val id: String) : ChatInput

    /** The queued messages were taken back off the server; steering ones stay with their turn. */
    data object QueueRowsTaken : ChatInput

    /** Something the user asked for in this chat did not work. */
    data class Failed(val problem: Problem) : ChatInput

    /** The user sent [text] as turn [turnId]; its bubble shows before the server answers. */
    data class LocalSend(val turnId: String, val text: String, val files: List<String> = emptyList()) : ChatInput

    data class SendAccepted(val turnId: String, val result: StartTurnResult) : ChatInput

    /** The send of [turnId] did not go through: its bubble goes away. */
    data class SendRemoved(val turnId: String) : ChatInput

    /** The server took turn [runtimeTurnId] out of the chat: its rows go too. */
    data class TurnRetracted(val runtimeTurnId: String) : ChatInput
}

/** Work the reducer asks its owner to do. */
sealed interface ChatEffect {
    data object ReloadHistory : ChatEffect

    data object LoadQueue : ChatEffect

    data class MarkRead(val threadId: String) : ChatEffect
}

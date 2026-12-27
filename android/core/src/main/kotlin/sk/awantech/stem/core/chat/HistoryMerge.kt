package sk.awantech.stem.core.chat

import sk.awantech.stem.core.wire.ChatMessage

/**
 * Saved history wins, except for what it can't know yet: the message this
 * phone just sent, a send that failed, the reply still streaming, and
 * messages that exist only on this phone.
 */
object HistoryMerge {
    fun merge(state: ChatState, history: List<ChatMessage>): List<ChatMessage> {
        val out = history.map { it.copy(hydrated = it.role == "assistant") }.toMutableList()

        fun sameTurn(m: ChatMessage, turn: String) = m.runtimeTurnId == turn || m.turnId == turn

        fun match(m: ChatMessage): Int? {
            out.indexOfFirst { it.id == m.id }.takeIf { it >= 0 }?.let { return it }
            m.runtimeTurnId?.let { rt ->
                out.indexOfFirst { it.role == m.role && sameTurn(it, rt) }.takeIf { it >= 0 }?.let { return it }
            }
            // A message without text, or with files, looks like any other such
            // message, so only its id or turn can match it.
            if (m.optimistic && m.content.isNotBlank() && m.attachments.isNullOrEmpty()) {
                val text = m.content.trim()
                return out.indexOfLast { it.role == "user" && it.content.trim() == text }.takeIf { it >= 0 }
            }
            return null
        }

        // What history lacks goes back where it was, after the message it
        // followed: a reply still streaming stays above a message steered
        // into it, instead of dropping under it.
        var after: Int? = null
        for (m in state.messages) {
            val live = m.role == "assistant" && !m.hydrated && state.running && m.runtimeTurnId == state.activeTurnId
            if (!(m.optimistic || live || m.sendFailed == true || m.localOnly)) {
                out.indexOfFirst { it.id == m.id }.takeIf { it >= 0 }?.let { after = it }
                continue
            }
            val i = match(m)
            if (i != null) {
                if (live && m.content.length >= out[i].content.length) out[i] = m
                after = i
                continue
            }
            var at = after?.let { it + 1 } ?: out.size
            // A reply streaming for a turn started elsewhere came in before its
            // user message did: it still goes under that message once history
            // has it, not above it.
            val rt = m.runtimeTurnId
            if (m.role == "assistant" && rt != null) {
                val u = out.indexOfLast { it.role == "user" && sameTurn(it, rt) }
                if (u >= 0 && u >= at) at = u + 1
            }
            out.add(minOf(at, out.size), m)
            after = at
        }
        return out
    }
}

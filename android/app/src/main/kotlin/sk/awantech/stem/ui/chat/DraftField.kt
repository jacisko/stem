package sk.awantech.stem.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.chat.Draft
import java.io.IOException
import java.util.UUID

internal const val NEW_CHAT_DRAFT = "chat:new"

/**
 * What the composer holds, and its copy in [drafts]. The store is also written
 * by sends, which take a draft when it goes out and give its text back when it
 * does not get through.
 */
internal class DraftField(
    key: String,
    private val drafts: DraftStore,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private var key = key

    var draft by mutableStateOf(drafts.load(key) ?: Draft(newId()))
        private set

    /** False when the change could not be saved; the field keeps it either way. */
    fun edit(text: String): Boolean {
        draft = draft.copy(text = text)
        return save()
    }

    /**
     * Hands the trimmed draft to [onSend] and empties the field if the send took
     * it from the store. False when the phone could not save it, so it did not go.
     */
    fun send(onSend: (Draft) -> Unit): Boolean {
        val typed = draft
        val outgoing = typed.copy(text = typed.text.trim())
        try {
            drafts.save(key, outgoing)
            onSend(outgoing)
        } catch (_: IOException) {
            draft = typed
            save()
            return false
        }
        val left = drafts.load(key)
        if (left?.id == outgoing.id) {
            draft = typed
            save()
        } else {
            draft = left ?: Draft(newId())
        }
        return true
    }

    /**
     * Shows the text a send gave back. A new chat's send returns it to the new
     * chat's key even once the chat has its own, so [ownTurns] names the sends
     * whose text belongs here.
     */
    fun adoptRestored(ownTurns: Set<String>) {
        val stored = drafts.load(key)
        if (stored?.restoredFromTurnId != null && stored.id != draft.id) draft = stored
        if (key == NEW_CHAT_DRAFT) return
        val returned = drafts.load(NEW_CHAT_DRAFT) ?: return
        if (returned.restoredFromTurnId !in ownTurns) return
        val text = listOf(returned.text, draft.text).filter { it.isNotBlank() }.joinToString("\n")
        draft = returned.copy(text = text)
        if (save()) drafts.delete(NEW_CHAT_DRAFT, returned.id)
    }

    /** A new chat got its thread: the draft goes with it, unless that chat already has one. */
    fun moveTo(newKey: String) {
        if (newKey == key) return
        val old = key
        val moved = draft
        key = newKey
        val there = drafts.load(newKey)
        if (there != null) {
            draft = there
        } else if (save()) {
            drafts.delete(old, moved.id)
        }
    }

    private fun save(): Boolean = try {
        drafts.save(key, draft)
        true
    } catch (_: IOException) {
        false
    }
}

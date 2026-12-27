package sk.awantech.stem.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.fits
import sk.awantech.stem.core.attach.mergeInFront
import sk.awantech.stem.core.chat.Draft
import java.io.IOException
import java.util.UUID

internal const val NEW_CHAT_DRAFT = "chat:new"

/**
 * Marks a draft that text came back into without a send record: what Stop took back from the queue
 * ([DraftField.appendAfter]), or a message that could not be queued ([DraftField.sendAsync]). The id
 * of the draft it came from follows.
 */
private const val QUEUE_MARK = "queue:"

/**
 * The screen's field, first stored under [key]. A draft with nothing typed or attached is not stored,
 * so a new chat's persona and privacy are also kept in the saved state, which lasts when the screen
 * is built again.
 */
@Composable
internal fun rememberDraftField(key: String, drafts: DraftStore): DraftField =
    rememberSaveable(drafts, saver = newChatChoices(key, drafts)) { DraftField(key, drafts) }

private fun newChatChoices(key: String, drafts: DraftStore): Saver<DraftField, Any> = listSaver(
    save = { field -> if (field.isNewChat) listOf(field.draft.personaId, field.draft.isPrivate) else emptyList() },
    restore = { (personaId, isPrivate) ->
        DraftField(key, drafts).also { field ->
            if (!field.isNewChat) return@also
            if (field.draft.personaId == null) (personaId as String?)?.let(field::setPersona)
            if (isPrivate == true) field.setPrivate(true)
        }
    },
)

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
    /** Where the draft is stored: the chat it belongs to. */
    var key = key
        private set

    /** Whether this is the draft of a chat that has not started yet. */
    val isNewChat: Boolean get() = key == NEW_CHAT_DRAFT

    var draft by mutableStateOf(drafts.load(key) ?: Draft(newId()))
        private set

    /** How many picked files are still being copied. */
    var importing by mutableIntStateOf(0)

    /** Something to tell about the last attachment change. */
    var note by mutableStateOf<String?>(null)

    /** Counts the changes made from outside the text field; the composer puts the caret at the end on each. */
    var caretToEnd by mutableIntStateOf(0)
        private set

    private var retired = false

    /**
     * Stops all writing of the store, and taking drafts from it, for a chat that has been deleted: a
     * screen still on its way out must not make its draft again, or take the new chat's.
     */
    fun retire() {
        retired = true
    }

    /** False when the change could not be saved; the field keeps it either way. */
    fun edit(text: String): Boolean {
        draft = draft.copy(text = text)
        return save()
    }

    /** The persona a new chat starts with; null for none. False when not saved, as for [edit]. */
    fun setPersona(id: String?): Boolean {
        draft = draft.copy(personaId = id)
        return save()
    }

    /** Whether a new chat is private. False when not saved, as for [edit]. */
    fun setPrivate(on: Boolean): Boolean {
        draft = draft.copy(isPrivate = on)
        return save()
    }

    /**
     * Starts the text with [text] unless it already does, and has the caret put at the end. False when
     * the change could not be saved, as for [edit].
     */
    fun prefix(text: String): Boolean {
        caretToEnd++
        return draft.text.startsWith(text) || edit(text + draft.text)
    }

    /**
     * Puts [text] after what the chat's draft holds, a blank line between, and has the caret put at the
     * end. False when the change could not be saved, as for [edit].
     */
    fun appendAfter(text: String): Boolean {
        caretToEnd++
        // The store, not this field, has the latest text if the chat was left and opened again.
        val latest = drafts.load(key) ?: draft
        val current = latest.text.trim()
        // The new id and the mark make any other field on this chat take it up in [adoptRestored].
        draft = latest.copy(
            id = newId(),
            text = if (current.isEmpty()) text else "$current\n\n$text",
            restoredFromTurnId = QUEUE_MARK + latest.id,
        )
        return save()
    }

    /**
     * Whether the draft is still the one with [id], or one that [QUEUE_MARK] names as coming from it:
     * that draft with what Stop took back from the queue after it, or the text of an enqueue of [id]
     * that failed. A draft that came back from a failed send is another one.
     */
    fun continues(id: String): Boolean = draft.id == id || draft.restoredFromTurnId == QUEUE_MARK + id

    /**
     * The ids for which [continues] holds: the draft's own, and the one [QUEUE_MARK] names, before Stop put
     * queued text back or before an enqueue failed.
     */
    fun ownIds(): List<String> {
        val before = draft.restoredFromTurnId?.takeIf { it.startsWith(QUEUE_MARK) }?.removePrefix(QUEUE_MARK)
        return listOfNotNull(draft.id, before)
    }

    /** Empties the field; [keepMeta] leaves the persona and privacy. False when not saved, as for [edit]. */
    fun clear(keepMeta: Boolean): Boolean {
        val old = draft
        draft = if (keepMeta) Draft(newId(), personaId = old.personaId, isPrivate = old.isPrivate) else Draft(newId())
        return save()
    }

    /** False when the change could not be saved, as for [edit]. */
    fun add(files: List<AttachedFile>): Boolean = setFiles(draft.files + files)

    fun remove(id: String): Boolean = setFiles(draft.files.filterNot { it.id == id })

    /** Sends the PDF [id] as the images in [pages], or as itself again when null. */
    fun setPages(id: String, pages: List<AttachedFile>?): Boolean =
        setFiles(draft.files.map { if (it.id == id) it.copy(pages = pages) else it })

    /**
     * Hands the trimmed draft to [onSend] and empties the field if the send took
     * it from the store; the persona and privacy stay. False when it did not go:
     * there is nothing to send, there are too many attachments, or the phone
     * could not save it.
     */
    fun send(onSend: (Draft) -> Unit): Boolean {
        val typed = draft
        if (retired || typed.isEmpty || !fits(typed.files)) return false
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
            draft = left ?: freshAfter(typed)
        }
        return true
    }

    /**
     * As [send], for a send that leaves no record in the store: the field empties
     * at once, and when [onSend] answers false the text and files go back in front
     * of what the chat's draft holds by then. False when it did not go.
     */
    suspend fun sendAsync(onSend: suspend (Draft) -> Boolean): Boolean {
        val typed = draft
        if (retired || typed.isEmpty || !fits(typed.files)) return false
        val sentKey = key
        draft = freshAfter(typed)
        save()
        if (onSend(typed.copy(text = typed.text.trim()))) return true
        // The store, not this field, has the latest text if the chat was left and opened again.
        // It still has the taken draft itself if emptying it could not be saved.
        val since = drafts.load(sentKey)?.takeIf { it.id != typed.id } ?: freshAfter(typed)
        val merged = mergeInFront(typed.text, typed.files, since)
        // The new id and the mark make any other field on this chat take it up in [adoptRestored].
        val restored = since.copy(
            id = newId(),
            text = merged.text,
            files = merged.files,
            restoredFromTurnId = QUEUE_MARK + typed.id,
        )
        if (key == sentKey) draft = restored
        try {
            if (!retired) drafts.save(sentKey, restored)
        } catch (_: IOException) {
            // The field still shows it.
        }
        return false
    }

    /** The empty draft that follows [sent]; the persona and privacy stay. */
    private fun freshAfter(sent: Draft) = Draft(newId(), personaId = sent.personaId, isPrivate = sent.isPrivate)

    /**
     * Shows the text and files a send gave back. A new chat's send returns it to the new
     * chat's key even once the chat has its own, so [ownTurns] names the sends
     * whose content belongs here.
     */
    fun adoptRestored(ownTurns: Set<String>) {
        if (retired) return
        val stored = drafts.load(key)
        if (stored?.restoredFromTurnId != null && stored.id != draft.id) draft = stored
        if (key == NEW_CHAT_DRAFT) return
        val returned = drafts.load(NEW_CHAT_DRAFT) ?: return
        if (returned.restoredFromTurnId !in ownTurns) return
        // Blank text is left out so that it does not add empty lines.
        val merged = mergeInFront(
            returned.text.ifBlank { "" },
            returned.files,
            draft.copy(text = draft.text.ifBlank { "" }),
        )
        draft = returned.copy(text = merged.text, files = merged.files)
        if (save()) drafts.delete(NEW_CHAT_DRAFT, returned.id)
    }

    /** A new chat got its thread: the draft goes with it, unless that chat already has one. */
    fun moveTo(newKey: String) {
        if (retired || newKey == key) return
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

    private fun setFiles(files: List<AttachedFile>): Boolean {
        draft = draft.copy(files = files)
        return save()
    }

    private fun save(): Boolean = try {
        if (!retired) drafts.save(key, draft)
        true
    } catch (_: IOException) {
        false
    }
}

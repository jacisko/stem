package sk.awantech.stem.core.chat

import kotlinx.serialization.Serializable
import sk.awantech.stem.core.attach.AttachedFile

/** An unsent message. */
@Serializable
data class Draft(
    /** Tells this draft from a later one saved under the same key. */
    val id: String,
    val text: String = "",
    /** Set when a send did not go through and its text came back; `queue:<draft id>` when queued text was put back. */
    val restoredFromTurnId: String? = null,
    val files: List<AttachedFile> = emptyList(),
    /** The persona a new chat is to start with. */
    val personaId: String? = null,
    /** Whether a new chat is to be private. */
    val isPrivate: Boolean = false,
) {
    /** Nothing typed and nothing attached. */
    val isEmpty: Boolean get() = text.isBlank() && files.isEmpty()
}

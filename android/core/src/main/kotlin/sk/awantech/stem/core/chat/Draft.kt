package sk.awantech.stem.core.chat

import kotlinx.serialization.Serializable
import sk.awantech.stem.core.attach.AttachedFile

/** An unsent message. */
@Serializable
data class Draft(
    /** Tells this draft from a later one saved under the same key. */
    val id: String,
    val text: String = "",
    /** Set when the text came back from a send that did not go through. */
    val restoredFromTurnId: String? = null,
    val files: List<AttachedFile> = emptyList(),
) {
    /** Nothing typed and nothing attached. */
    val isEmpty: Boolean get() = text.isBlank() && files.isEmpty()
}

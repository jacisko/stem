package sk.awantech.stem.core.chat

import kotlinx.serialization.Serializable

/** An unsent message. */
@Serializable
data class Draft(
    /** Tells this draft from a later one saved under the same key. */
    val id: String,
    val text: String = "",
    /** Set when the text came back from a send that did not go through. */
    val restoredFromTurnId: String? = null,
)

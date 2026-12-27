package sk.awantech.stem.core.compose

import sk.awantech.stem.core.net.Problem

/** How saving a note to memory ended. */
sealed interface NoteResult {
    data object Saved : NoteResult

    /** The server kept nothing; [reason] is its word for why. */
    data class NotSaved(val reason: String?) : NoteResult

    /** An attached file is neither a picture nor a PDF sent as page images; nothing was sent. */
    data object NotPictures : NoteResult

    /** The note is larger than one request may be; nothing was sent. */
    data object TooLarge : NoteResult

    data class Failed(val problem: Problem) : NoteResult
}

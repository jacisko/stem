package sk.awantech.stem.core.net

/** Why something did not work, as a kind: the app puts it into words. */
sealed interface Problem {
    /** The server's own words. */
    data class Server(val message: String) : Problem

    /** No connection; [detail] is what the network layer reported. */
    data class Unreachable(val detail: String) : Problem

    /** An HTTP [status] that carried nothing readable about [what] was asked. */
    data class Status(val what: String, val status: Int) : Problem

    data class BadAnswer(val what: String) : Problem

    data object Unauthorized : Problem

    data object NotUrl : Problem

    data object NotHttps : Problem

    data object ApprovalExpired : Problem

    data object PairingNotSaved : Problem

    /** The running turn did not take a queued message; it stays queued. */
    data object SteerRefused : Problem

    /** A queued message went out before the edit reached it. */
    data object QueuedAlreadySent : Problem

    /** Queued messages came back as text only, without their attachments. */
    data object QueuedFilesNotReturned : Problem

    /** This phone could not store what an action needed to keep. */
    data object NotSavedOnPhone : Problem

    /** The server's list did not hold the folder it was asked to create. */
    data object FolderNotFound : Problem

    /** A picture over the size the app decodes. */
    data object ImageTooLarge : Problem

    /** What came as a picture is not one, or is broken. */
    data object NotAnImage : Problem
}

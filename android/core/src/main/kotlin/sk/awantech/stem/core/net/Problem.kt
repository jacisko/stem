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
}

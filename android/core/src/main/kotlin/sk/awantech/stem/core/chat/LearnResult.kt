package sk.awantech.stem.core.chat

import sk.awantech.stem.core.net.Problem

/** How asking the server to save a skill ended. */
sealed interface LearnResult {
    /** The server's own words, whether or not it saved anything. */
    data class Message(val text: String) : LearnResult

    data class Failed(val problem: Problem) : LearnResult
}

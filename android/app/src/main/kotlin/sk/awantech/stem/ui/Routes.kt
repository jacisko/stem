package sk.awantech.stem.ui

import java.net.URI
import java.net.URISyntaxException

/** A screen on the back stack. */
sealed interface Route {
    data object Chats : Route
    data class Folder(val id: String) : Route
    data class Chat(val threadId: String) : Route

    /** A draft filed into the folder once it becomes a chat; null is the top level. */
    data class NewChat(val folderId: String?) : Route
    data object Settings : Route
    data object DictationLanguages : Route

    /** One line per route, for keeping the open screens across launches. */
    fun saved(): String = when (this) {
        Chats -> "chats"
        is Folder -> "folder:$id"
        is Chat -> "thread:$threadId"
        is NewChat -> "new:${folderId.orEmpty()}"
        Settings -> "settings"
        DictationLanguages -> "dictationLanguages"
    }

    companion object {
        private val CHAT_ID = Regex("^[0-9A-Za-z-]{4,64}$")

        fun fromSaved(s: String): Route? {
            when (s) {
                "chats" -> return Chats
                "settings" -> return Settings
                "dictationLanguages" -> return DictationLanguages
            }
            if (':' !in s) return null
            val id = s.substringAfter(':')
            return when (s.substringBefore(':')) {
                "thread" -> id.takeIf { it.isNotEmpty() }?.let(::Chat)
                "folder" -> id.takeIf { it.isNotEmpty() }?.let(::Folder)
                "new" -> NewChat(id.ifEmpty { null })
                else -> null
            }
        }

        /** `stem://chat/<threadId>`, the link a reply gives for an earlier chat; null for anything else. */
        fun fromLink(uri: String): Route? {
            val link = try {
                URI(uri)
            } catch (_: URISyntaxException) {
                return null
            }
            if (!link.scheme.equals("stem", ignoreCase = true) || !link.host.equals("chat", ignoreCase = true)) return null
            val id = link.path.orEmpty().split('/').firstOrNull { it.isNotEmpty() } ?: return null
            return if (CHAT_ID.matches(id)) Chat(id) else null
        }
    }
}

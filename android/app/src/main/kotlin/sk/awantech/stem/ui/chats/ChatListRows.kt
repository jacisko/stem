package sk.awantech.stem.ui.chats

import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatSummary
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

// What the chat list shows, apart from how it looks.

/**
 * The chats of one level: those filed right in [folderId]. Search and the
 * archive list everything below it, flat; search matches the title or the
 * preview. [subtree] is that folder and the folders under it, and is not used
 * at the top level.
 */
internal fun chatRows(
    chats: List<ChatSummary>,
    folderId: String?,
    subtree: Set<String>,
    query: String,
    showArchived: Boolean,
    /** What a chat without a title is called on screen, and so what search finds it by. */
    untitled: String,
    isArchived: (ChatSummary) -> Boolean,
): List<ChatSummary> {
    val flat = query.isNotEmpty() || showArchived
    return chats.filter { chat ->
        val here = when {
            !flat -> chat.folderId == folderId
            folderId == null -> true
            else -> chat.folderId in subtree
        }
        here && isArchived(chat) == showArchived && matches(chat.displayTitle ?: untitled, chat.preview, query)
    }
}

private fun matches(title: String, preview: String?, query: String): Boolean =
    title.contains(query, ignoreCase = true) || preview.orEmpty().contains(query, ignoreCase = true)

/** Sends no chat shows: those that wait for the user, and new chats that are still on their way. */
internal fun notSentYet(sends: List<SendStatus>): List<SendStatus> = sends.filter {
    when (it) {
        is SendStatus.AskUser -> true
        is SendStatus.Sending, is SendStatus.Checking -> it.threadId == null
        is SendStatus.Accepted, is SendStatus.Refused -> false
    }
}

private const val WEEKDAY_WITHIN_MS = 6 * 86_400_000L

/** The time of day for today, then "yesterday", the weekday, and the date. */
internal fun relativeTime(ms: Double, nowMs: Long, zone: ZoneId, locale: Locale, yesterday: String): String {
    val time = Instant.ofEpochMilli(ms.toLong()).atZone(zone)
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val format = when {
        time.toLocalDate() == today -> DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        time.toLocalDate() == today.minusDays(1) -> return yesterday
        abs(nowMs - ms.toLong()) < WEEKDAY_WITHIN_MS -> DateTimeFormatter.ofPattern("EEE")
        else -> DateTimeFormatter.ofPattern("d MMM")
    }
    return format.withLocale(locale).format(time)
}

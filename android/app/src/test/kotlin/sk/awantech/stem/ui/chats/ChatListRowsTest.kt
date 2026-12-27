package sk.awantech.stem.ui.chats

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.StartTurnResult
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

class ChatListRowsTest {
    private fun chat(
        id: String,
        title: String,
        folderId: String? = null,
        subject: String? = null,
        preview: String? = null,
    ) = ChatSummary(id, title, subject = subject, preview = preview, folderId = folderId, createdAt = 0.0, updatedAt = 0.0)

    private val chats = listOf(
        chat("top", "Groceries", preview = "Milk and BREAD"),
        chat("filed", "Garden plan", folderId = "home"),
        chat("deep", "Seeds", folderId = "garden"),
        chat("old", "Old garden notes"),
        chat("named", "first message", subject = "Tax return"),
    )

    private fun rows(
        folderId: String? = null,
        subtree: Set<String> = emptySet(),
        query: String = "",
        showArchived: Boolean = false,
    ) = chatRows(chats, folderId, subtree, query, showArchived, "New chat") { it.threadId == "old" }.map { it.threadId }

    @Test fun aLevelListsTheChatsFiledRightThere() {
        assertEquals(listOf("top", "named"), rows())
        assertEquals(listOf("filed"), rows("home", setOf("home", "garden")))
    }

    @Test fun searchLooksThroughEverythingBelowByTitle() {
        assertEquals(listOf("filed"), rows(query = "GARDEN"))
        assertEquals(listOf("deep"), rows("home", setOf("home", "garden"), query = "seed"))
        assertEquals(listOf("named"), rows(query = "tax"))
        assertEquals(emptyList<String>(), rows(query = "first message"))
    }

    @Test fun searchAlsoMatchesThePreview() {
        assertEquals(listOf("top"), rows(query = "bread"))
    }

    @Test fun theArchiveListsOnlyArchivedChats() {
        assertEquals(listOf("old"), rows(showArchived = true))
        assertEquals(listOf("old"), rows(query = "garden", showArchived = true))
    }

    @Test fun notSentYetHoldsWhatNoChatShows() {
        val sends = listOf(
            SendStatus.Sending("new-sending", "a", null),
            SendStatus.Sending("chat-sending", "b", "thread-1"),
            SendStatus.Checking("new-checking", "c", null),
            SendStatus.Checking("chat-checking", "d", "thread-1"),
            SendStatus.AskUser("chat-asking", "e", "thread-1", AskReason.TooOld),
            SendStatus.AskUser("new-asking", "f", null, AskReason.Stopped),
            SendStatus.Accepted("accepted", "g", null, StartTurnResult()),
            SendStatus.Refused("refused", "h", null, Problem.Server("no")),
        )
        assertEquals(
            listOf("new-sending", "new-checking", "chat-asking", "new-asking"),
            notSentYet(sends).map { it.turnId },
        )
    }

    @Test fun aChatWithoutATitleIsFoundByWhatItIsCalledOnScreen() {
        val untitled = listOf(chat("blank", ""))
        assertEquals(untitled, chatRows(untitled, null, emptySet(), "new", false, "New chat") { false })
    }

    private fun at(day: Int, hour: Int) =
        LocalDateTime.of(2026, 12, day, hour, 5).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun time(ms: Long) = relativeTime(ms.toDouble(), at(22, 12), ZoneOffset.UTC, Locale.UK, "Yesterday")

    @Test fun aRowTimeGetsShorterTheCloserItIs() {
        assertEquals("09:05", time(at(22, 9)))
        assertEquals("Yesterday", time(at(21, 23)))
        assertEquals("Sat", time(at(19, 9)))
        assertEquals("10 Dec", time(at(10, 9)))
    }
}

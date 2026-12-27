package sk.awantech.stem.ui.chats

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.wire.ChatSummary

@RunWith(AndroidJUnit4::class)
class ChatRowSwipeTest {
    @get:Rule val rule = createComposeRule()

    private val chat = ChatSummary("t1", "Tax return", createdAt = 0.0, updatedAt = 0.0)

    private var toggledRead = 0
    private var toggledArchived = 0

    /**
     * The row redraws as soon as an action lands, as it does when the server's
     * new list arrives. Like the chat list, each action captures the row's
     * current values, so a redraw hands the row new action instances.
     */
    private fun show() {
        var unread by mutableStateOf(true)
        var archived by mutableStateOf(false)
        rule.setContent {
            val wasUnread = unread
            val wasArchived = archived
            ChatRow(
                chat = chat,
                unread = wasUnread,
                archived = wasArchived,
                running = false,
                folderName = null,
                onOpen = {},
                onToggleRead = {
                    toggledRead++
                    unread = !wasUnread
                },
                onToggleArchived = {
                    toggledArchived++
                    archived = !wasArchived
                },
                onDelete = {},
            )
        }
    }

    @Test fun oneSwipeMarksReadOnceWhileTheRowSlidesBack() {
        show()
        rule.onNodeWithText("Tax return").performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertEquals(1, toggledRead)
        assertEquals(0, toggledArchived)
    }

    /**
     * The chat list and the archive are one list, keyed by chat. An archived row
     * leaves before it has slid back, and must not act again when the archive
     * view brings the same chat back.
     */
    @Test fun anArchivedRowDoesNotActAgainWhenTheArchiveShowsIt() {
        var archived by mutableStateOf(false)
        var showArchived by mutableStateOf(false)
        rule.setContent {
            LazyColumn {
                if (archived == showArchived) {
                    item(key = "chat:${chat.threadId}") {
                        val wasArchived = archived
                        ChatRow(
                            chat = chat,
                            unread = false,
                            archived = wasArchived,
                            running = false,
                            folderName = null,
                            onOpen = {},
                            onToggleRead = { toggledRead++ },
                            onToggleArchived = {
                                toggledArchived++
                                archived = !wasArchived
                            },
                            onDelete = {},
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("Tax return").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        showArchived = true
        rule.waitForIdle()
        assertEquals(1, toggledArchived)
        rule.onNodeWithText("Tax return").assertExists()
    }

    @Test fun oneSwipeArchivesOnceWhileTheRowSlidesBack() {
        show()
        rule.onNodeWithText("Tax return").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(1, toggledArchived)
        assertEquals(0, toggledRead)
    }
}

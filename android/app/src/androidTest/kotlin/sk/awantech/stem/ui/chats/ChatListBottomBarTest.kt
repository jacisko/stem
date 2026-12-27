package sk.awantech.stem.ui.chats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatListBottomBarTest {
    @get:Rule val rule = createComposeRule()

    private var lastQuery: String? = null
    private var newChats = 0

    private fun show(
        atTopLevel: Boolean,
        query: String = "",
        placeholder: String = "Search chats",
        folderActions: BarFolderActions? = null,
    ) {
        rule.setContent {
            ChatListBottomBar(
                query = query,
                onQueryChange = { lastQuery = it },
                placeholder = placeholder,
                atTopLevel = atTopLevel,
                showArchived = false,
                onShowArchived = {},
                onMarkAllRead = {},
                onNewChat = { newChats++ },
                onSettings = {},
                folderActions = folderActions,
            )
        }
    }

    @Test fun topLevelMenuHasArchive() {
        show(atTopLevel = true)
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Show archive").assertExists()
        rule.onNodeWithText("Mark all read").assertExists()
        rule.onNodeWithText("Settings").assertExists()
    }

    @Test fun folderMenuHasNoArchive() {
        show(atTopLevel = false)
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Show archive").assertDoesNotExist()
    }

    @Test fun newChatCallsItsAction() {
        show(atTopLevel = true)
        rule.onNodeWithContentDescription("New chat").performClick()
        assertEquals(1, newChats)
    }

    @Test fun typingReportsTheText() {
        show(atTopLevel = true)
        rule.onNode(hasSetTextAction()).performTextInput("tax")
        assertEquals("tax", lastQuery)
    }

    @Test fun clearIsAbsentWithoutText() {
        show(atTopLevel = true, query = "")
        rule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
    }

    @Test fun clearEmptiesTheField() {
        show(atTopLevel = true, query = "tax")
        rule.onNodeWithContentDescription("Clear search").performClick()
        assertEquals("", lastQuery)
    }

    @Test fun placeholderIsOneLine() {
        show(atTopLevel = false, placeholder = "Search " + "Very long folder name ".repeat(6))
        val height = rule.onNodeWithText("Search Very long", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertTrue("placeholder wraps: $height", height <= 32.dp)
    }

    @Test fun bottomBarFolderItems() {
        var atTopLevel by mutableStateOf(true)
        var actions by mutableStateOf<BarFolderActions?>(BarFolderActions(onNewFolder = {}, onRename = null, onDelete = null))
        rule.setContent {
            ChatListBottomBar(
                query = "",
                onQueryChange = {},
                placeholder = "Search chats",
                atTopLevel = atTopLevel,
                showArchived = false,
                onShowArchived = {},
                onMarkAllRead = {},
                onNewChat = {},
                onSettings = {},
                folderActions = actions,
            )
        }
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("New folder").assertExists()
        rule.onNodeWithText("New folder inside").assertDoesNotExist()
        rule.onNodeWithText("Rename folder").assertDoesNotExist()
        rule.onNodeWithText("Delete folder").assertDoesNotExist()

        atTopLevel = false
        actions = BarFolderActions(onNewFolder = {}, onRename = {}, onDelete = {})
        rule.onNodeWithText("New folder inside").assertExists()
        rule.onNodeWithText("Rename folder").assertExists()
        rule.onNodeWithText("Delete folder").assertExists()
        rule.onNodeWithText("New folder").assertDoesNotExist()

        actions = null
        rule.onNodeWithText("Mark all read").assertExists()
        rule.onNodeWithText("New folder inside").assertDoesNotExist()
        rule.onNodeWithText("Rename folder").assertDoesNotExist()
        rule.onNodeWithText("Delete folder").assertDoesNotExist()
    }
}

package sk.awantech.stem.ui.chats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatSummary

@RunWith(AndroidJUnit4::class)
class FolderMenusTest {
    @get:Rule val rule = createComposeRule()

    private val trips = ChatFolder("f1", "Trips", order = 0.0)
    private val chosen = mutableListOf<String>()

    private val allActions = FolderActions(
        onRename = { chosen += "rename" },
        onNewInside = { chosen += "inside" },
        onDelete = { chosen += "delete" },
    )

    private fun showFolder(actions: FolderActions?) {
        rule.setContent { FolderRow(trips, unread = 0, onOpen = {}, actions = actions) }
    }

    private fun longPress(text: String) {
        rule.onNodeWithText(text).performTouchInput { longClick() }
    }

    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top

    private fun customActions(text: String) =
        rule.onNodeWithText(text).fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }

    @Test fun folderRowLongPressShowsIosItems() {
        showFolder(allActions)
        val labels = listOf("Rename", "New folder inside", "Delete")
        val actions = customActions("Trips")
        assertEquals(labels, actions.map { it.label })
        rule.runOnIdle { assertTrue(actions.all { it.action() }) }
        assertEquals(listOf("rename", "inside", "delete"), chosen)

        chosen.clear()
        for (label in labels) {
            longPress("Trips")
            rule.onNodeWithText(label).performClick()
            rule.onNodeWithText(label).assertDoesNotExist()
        }
        assertEquals(listOf("rename", "inside", "delete"), chosen)
    }

    @Test fun folderRowShowsOnlyTheActionsItHas() {
        showFolder(FolderActions(onRename = {}, onNewInside = null, onDelete = null))
        assertEquals(listOf("Rename"), customActions("Trips").map { it.label })
        longPress("Trips")
        rule.onNodeWithText("Rename").assertExists()
        rule.onNodeWithText("New folder inside").assertDoesNotExist()
        rule.onNodeWithText("Delete").assertDoesNotExist()
    }

    @Test fun folderRowWithoutActionsHasNoMenu() {
        showFolder(null)
        assertTrue(customActions("Trips").isEmpty())
        longPress("Trips")
        rule.onNodeWithText("Rename").assertDoesNotExist()
        rule.onNodeWithText("New folder inside").assertDoesNotExist()
        rule.onNodeWithText("Delete").assertDoesNotExist()
    }

    private fun showChat(onMove: (() -> Unit)?) {
        rule.setContent {
            ChatRow(
                chat = ChatSummary("t1", "Tax return", createdAt = 0.0, updatedAt = 0.0),
                unread = true,
                archived = false,
                running = false,
                folderName = null,
                onOpen = {},
                onToggleRead = {},
                onToggleArchived = {},
                onDelete = {},
                onMove = onMove,
            )
        }
    }

    @Test fun chatMenuShowsMoveFirst() {
        var moves = 0
        showChat { moves++ }
        longPress("Tax return")
        val move = top("Move to folder…")
        for (other in listOf("Mark read", "Delete")) assertTrue(move < top(other))
        rule.onNodeWithText("Move to folder…").performClick()
        assertEquals(1, moves)
    }

    @Test fun chatMenuWithoutMoveHasNoMoveItem() {
        showChat(null)
        longPress("Tax return")
        rule.onNodeWithText("Mark read").assertExists()
        rule.onNodeWithText("Move to folder…").assertDoesNotExist()
    }

    @Test fun nameDialogConfirmOffForBlank() {
        val confirmed = mutableListOf<String>()
        rule.setContent {
            FolderNameDialog(FolderNameKind.New, parentName = null, initial = "", onDismiss = {}) { confirmed += it }
        }
        rule.onNodeWithText("Name").assertExists()
        rule.onNodeWithText("Cancel").assertExists()
        rule.onNodeWithText("Create").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput("  ")
        rule.onNodeWithText("Create").assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextReplacement("Trips")
        rule.onNodeWithText("Create").assertIsEnabled().performClick()
        assertEquals(listOf("Trips"), confirmed)
    }

    @Test fun nameDialogTitles() {
        var kind by mutableStateOf(FolderNameKind.New)
        rule.setContent {
            FolderNameDialog(kind, parentName = "Trips", initial = "Trips", onDismiss = {}, onConfirm = {})
        }
        fun check(of: FolderNameKind, title: String, button: String) {
            kind = of
            rule.onNodeWithText(title).assertExists()
            rule.onNodeWithText(button).assertExists()
        }
        check(FolderNameKind.New, "New folder", "Create")
        check(FolderNameKind.NewInside, "New folder in Trips", "Create")
        check(FolderNameKind.Rename, "Rename folder", "Rename")
        rule.onNode(hasSetTextAction()).assertTextContains("Trips")
        check(FolderNameKind.CreateAndMove, "New folder", "Create and move")
    }

    @Test fun deleteDialogShowsFullText() {
        var deleted = 0
        rule.setContent { DeleteFolderDialog("Trips", onDismiss = {}, onConfirm = { deleted++ }) }
        rule.onNodeWithText("Delete “Trips”?").assertExists()
        rule.onNodeWithText("Its chats and folders move up a level. No chat is deleted.").assertExists()
        rule.onNodeWithText("Cancel").assertExists()
        rule.onNodeWithText("Delete folder").performClick()
        assertEquals(1, deleted)
    }

    private val tree = listOf(
        ChatFolder("c", "C", order = 1.0),
        ChatFolder("b", "B", parentId = "a", order = 0.0),
        ChatFolder("a", "A", order = 0.0),
    )
    private val moves = mutableListOf<String?>()
    private var dismissed = 0

    private fun showSheet(current: String?, onNewFolder: (() -> Unit)? = {}) {
        rule.setContent {
            MoveSheet(tree, current, onMove = { moves += it }, onNewFolder = onNewFolder, onDismiss = { dismissed++ })
        }
    }

    @Test fun moveSheetListsTreeAndMarksCurrent() {
        showSheet(current = "a")
        rule.onNodeWithText("Move to").assertExists()
        val tops = listOf("Top level", "A", "B", "C", "New folder…").map { top(it) }
        assertEquals(tops.sorted(), tops)
        val left = { name: String -> rule.onNodeWithText(name, useUnmergedTree = true).getUnclippedBoundsInRoot().left }
        assertTrue(left("B") > left("A"))
        assertEquals(left("A"), left("C"))
        val mark = rule.onNodeWithContentDescription("Current folder", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val row = rule.onNodeWithText("A").getUnclippedBoundsInRoot()
        assertTrue(mark.top >= row.top && mark.bottom <= row.bottom)

        rule.onNodeWithText("A").performClick()
        rule.waitForIdle()
        assertEquals(1, dismissed)
        assertTrue(moves.isEmpty())
    }

    @Test fun moveSheetMovesToAnotherRow() {
        showSheet(current = "a")
        rule.onNodeWithText("Top level").performClick()
        rule.waitForIdle()
        assertEquals(listOf<String?>(null), moves)
        assertEquals(1, dismissed)
    }

    @Test fun moveSheetTakesOnlyTheFirstTap() {
        var newFolders = 0
        showSheet(current = "a", onNewFolder = { newFolders++ })
        val taps = listOf("C", "Top level", "New folder…").map {
            rule.onNodeWithText(it).fetchSemanticsNode().config[SemanticsActions.OnClick]
        }
        rule.runOnIdle { assertTrue(taps.all { it.action?.invoke() == true }) }
        rule.waitForIdle()
        assertEquals(listOf<String?>("c"), moves)
        assertEquals(0, newFolders)
        assertEquals(1, dismissed)
    }

    @Test fun moveSheetWithoutCreateHasNoNewFolderRow() {
        showSheet(current = null, onNewFolder = null)
        rule.onNodeWithText("Top level").assertExists()
        rule.onNodeWithText("New folder…").assertDoesNotExist()
    }
}

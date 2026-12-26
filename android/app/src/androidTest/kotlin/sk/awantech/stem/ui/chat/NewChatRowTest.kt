package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.wire.Persona

@RunWith(AndroidJUnit4::class)
class NewChatRowTest {
    @get:Rule val rule = createComposeRule()

    private val personas = listOf(Persona("a", "Assistant", clients = true), Persona("r", "Researcher", clients = true))
    private val picked = mutableListOf<String?>()

    private var chatPersonas by mutableStateOf(personas)
    private var personaId by mutableStateOf<String?>(null)

    private fun show() {
        rule.setContent {
            NewChatRow(chatPersonas, personaId) {
                picked += it
                personaId = it
            }
        }
    }

    @Test fun chipsOnlyWithChatPersonas() {
        chatPersonas = emptyList()
        show()
        rule.onNodeWithText("Talk to").assertDoesNotExist()
        rule.onNodeWithText("Stem").assertDoesNotExist()
        rule.runOnIdle { chatPersonas = personas }
        rule.onNodeWithText("Talk to").assertExists()
        rule.onNodeWithText("Assistant").assertExists()
        rule.onNodeWithText("Researcher").assertExists()
    }

    // The row is given nothing about the message queue, so an older server without one shows the chips too.
    @Test fun chipsShownWithoutQueueChannel() {
        show()
        rule.onNodeWithText("Stem").assertExists()
        rule.onNodeWithText("Assistant").assertExists()
    }

    @Test fun stemChipFirstAndSelectedByDefault() {
        show()
        val stem = rule.onNodeWithText("Stem").getBoundsInRoot()
        val first = rule.onNodeWithText("Assistant").getBoundsInRoot()
        assertTrue(stem.right <= first.left)
        rule.onNodeWithText("Stem").assertIsSelected()
        rule.onNodeWithText("Assistant").assertIsNotSelected()
        rule.onNodeWithText("Researcher").assertIsNotSelected()
    }

    @Test fun tappingChipMarksIt() {
        show()
        rule.onNodeWithText("Researcher").performClick()
        rule.onNodeWithText("Researcher").assertIsSelected()
        rule.onNodeWithText("Stem").assertIsNotSelected()
        rule.onNodeWithText("Assistant").assertIsNotSelected()
        rule.onNodeWithText("Stem").performClick()
        rule.onNodeWithText("Stem").assertIsSelected()
        rule.onNodeWithText("Researcher").assertIsNotSelected()
        rule.runOnIdle { assertEquals(listOf("r", null), picked) }
    }

    @Test fun unknownIdMarksNone() {
        personaId = "gone"
        show()
        rule.onNodeWithText("Stem").assertIsNotSelected()
        rule.onNodeWithText("Assistant").assertIsNotSelected()
        rule.onNodeWithText("Researcher").assertIsNotSelected()
        rule.runOnIdle { assertEquals(emptyList<String?>(), picked) }
    }

    private var height by mutableStateOf(600.dp)
    private var fontScale by mutableStateOf(1f)

    /** The row in a list with the empty chat's mark over it, in a window [height] tall. */
    private fun showOverList() {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                Box(Modifier.width(360.dp).height(height)) {
                    val list = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(10.dp)) {
                        item(key = NEW_CHAT_ROW_KEY) { NewChatRow(personas, null) {} }
                    }
                    NewChatEmpty(list, Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun assertEmptyBelowRow() {
        val row = rule.onNodeWithText("Assistant").getBoundsInRoot()
        val empty = rule.onNodeWithTag(NEW_CHAT_EMPTY_TAG).assertIsDisplayed().getBoundsInRoot()
        assertTrue("empty state at ${empty.top} over the chips ending at ${row.bottom}", empty.top >= row.bottom)
    }

    private fun resize(to: Dp) = rule.runOnIdle { height = to }

    @Test fun emptyStateStaysBelowRow() {
        showOverList()
        assertEmptyBelowRow()
        // Just enough for the row and the mark, which centred in the whole window would cover the chips.
        resize(260.dp)
        assertEmptyBelowRow()
    }

    @Test fun emptyStateLeftOutWithoutRoom() {
        height = 160.dp
        showOverList()
        rule.onNodeWithTag(NEW_CHAT_EMPTY_TAG).assertIsNotDisplayed()
        resize(600.dp)
        assertEmptyBelowRow()
    }

    @Test fun emptyStateStaysBelowRowWithLargeFont() {
        fontScale = 2f
        height = 320.dp
        showOverList()
        assertEmptyBelowRow()
    }
}

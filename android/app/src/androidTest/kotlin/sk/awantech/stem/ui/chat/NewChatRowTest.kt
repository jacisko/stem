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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.wire.Persona
import sk.awantech.stem.storage.FileDraftStore

@RunWith(AndroidJUnit4::class)
class NewChatRowTest {
    @get:Rule val rule = createComposeRule()

    private val personas = listOf(Persona("a", "Assistant", clients = true), Persona("r", "Researcher", clients = true))
    private val picked = mutableListOf<String?>()

    private var chatPersonas by mutableStateOf(personas)
    private var personaId by mutableStateOf<String?>(null)

    private fun show() {
        rule.setContent {
            NewChatRow(
                chatPersonas,
                personaId,
                onPersona = {
                    picked += it
                    personaId = it
                },
                isPrivate = false,
                onPrivate = {},
            )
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
                        item(key = NEW_CHAT_ROW_KEY) { NewChatRow(personas, null, {}, isPrivate = false, onPrivate = {}) }
                    }
                    NewChatEmpty(list, Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun assertEmptyBelowRow() {
        val row = rule.onNodeWithText("Private chat").getBoundsInRoot()
        val empty = rule.onNodeWithTag(NEW_CHAT_EMPTY_TAG).assertIsDisplayed().getBoundsInRoot()
        assertTrue("empty state at ${empty.top} over the row ending at ${row.bottom}", empty.top >= row.bottom)
    }

    private fun resize(to: Dp) = rule.runOnIdle { height = to }

    @Test fun emptyStateStaysBelowRow() {
        showOverList()
        assertEmptyBelowRow()
        // Just enough for the row and the mark, which centred in the whole window would cover the row.
        resize(320.dp)
        assertEmptyBelowRow()
    }

    @Test fun emptyStateLeftOutWithoutRoom() {
        showOverList()
        // Some room under the row, but less than the mark is tall. The row's card ends 14 dp under the switch.
        fun rowBottom() = rule.onNodeWithText("Private chat").getBoundsInRoot().bottom + 14.dp
        resize(rowBottom() + 30.dp)
        val room = height - rowBottom()
        assertTrue("no room under the row: $room", room > 0.dp)
        rule.onNodeWithTag(NEW_CHAT_EMPTY_TAG).assertIsNotDisplayed()
        resize(600.dp)
        assertEmptyBelowRow()
    }

    @Test fun emptyStateStaysBelowRowWithLargeFont() {
        fontScale = 2f
        height = 520.dp
        showOverList()
        assertEmptyBelowRow()
    }

    /** The store the app uses, which keeps no draft that has nothing typed or attached. */
    private fun emptyFileDrafts(): FileDraftStore {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "newChatRowDrafts")
        dir.deleteRecursively()
        return FileDraftStore(dir)
    }

    @Test fun switchWritesPrivate() {
        val drafts = emptyFileDrafts()
        val field = DraftField(NEW_CHAT_DRAFT, drafts)
        // An empty draft is not kept, so there would be nothing to read back.
        field.edit("x")
        rule.setContent {
            // Without personas, so that the switch stands alone.
            NewChatRow(emptyList(), null, {}, field.draft.isPrivate, { field.setPrivate(it) })
        }
        rule.onNodeWithText("Nothing from it goes into memory, and memory isn't used.", useUnmergedTree = true)
            .assertExists()
        val switch = rule.onNodeWithText("Private chat")
        switch.assertIsOff().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        switch.performClick().assertIsOn()
        rule.runOnIdle { assertEquals(true, drafts.load(NEW_CHAT_DRAFT)?.isPrivate) }
        switch.performClick().assertIsOff()
        rule.runOnIdle { assertEquals(false, drafts.load(NEW_CHAT_DRAFT)?.isPrivate) }
    }

    @Test fun choicesWithNothingTypedSurviveRecreation() {
        val store = emptyFileDrafts()
        lateinit var field: DraftField
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            field = rememberDraftField(NEW_CHAT_DRAFT, store)
            NewChatRow(
                personas,
                field.draft.personaId,
                onPersona = { field.setPersona(it) },
                isPrivate = field.draft.isPrivate,
                onPrivate = { field.setPrivate(it) },
            )
        }
        rule.onNodeWithText("Researcher").performClick()
        rule.onNodeWithText("Private chat").performClick()

        restoration.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Private chat").assertIsOn()
        rule.onNodeWithText("Researcher").assertIsSelected()
        var sent: Draft? = null
        rule.runOnIdle {
            field.edit("hello")
            field.send { sent = it }
            assertEquals(true, sent?.isPrivate)
            assertEquals("r", sent?.personaId)
        }
    }

    @Test fun newChatChoicesStayOutOfAnotherChat() {
        val store = emptyFileDrafts()
        var key = NEW_CHAT_DRAFT
        lateinit var field: DraftField
        val restoration = StateRestorationTester(rule)
        restoration.setContent { field = rememberDraftField(key, store) }
        rule.runOnIdle {
            field.setPersona("r")
            field.setPrivate(true)
            key = "chat:other"
        }

        restoration.emulateSavedInstanceStateRestore()

        rule.runOnIdle {
            assertEquals("chat:other", field.key)
            assertEquals(null, field.draft.personaId)
            assertEquals(false, field.draft.isPrivate)
        }
    }

    @Test fun recreationLeavesAChatsDraftAsItWas() {
        val store = emptyFileDrafts()
        val stored = Draft("d1", "hi")
        store.save("chat:t", stored)
        lateinit var field: DraftField
        val restoration = StateRestorationTester(rule)
        restoration.setContent { field = rememberDraftField("chat:t", store) }

        restoration.emulateSavedInstanceStateRestore()

        rule.runOnIdle {
            assertEquals(stored, field.draft)
            assertEquals(stored, store.load("chat:t"))
        }
    }

    @Test fun recreationAfterNewChatGotItsThread() {
        val store = emptyFileDrafts()
        var key = NEW_CHAT_DRAFT
        lateinit var field: DraftField
        val restoration = StateRestorationTester(rule)
        restoration.setContent { field = rememberDraftField(key, store) }
        rule.runOnIdle {
            field.setPrivate(true)
            field.edit("hi")
            key = "chat:t"
            field.moveTo(key)
        }
        val stored = store.load("chat:t")

        restoration.emulateSavedInstanceStateRestore()

        rule.runOnIdle {
            assertEquals("chat:t", field.key)
            assertEquals(stored, field.draft)
            assertEquals(stored, store.load("chat:t"))
        }
    }

    @Test fun privateHeaderShowsEyeOffWithLabel() {
        var isPrivate by mutableStateOf(false)
        rule.setContent { ChatHeaderTitle("A chat", isPrivate) }
        rule.onNodeWithText("A chat").assertExists()
        rule.onNodeWithContentDescription("Private chat").assertDoesNotExist()
        rule.runOnIdle { isPrivate = true }
        rule.onNodeWithContentDescription("Private chat").assertIsDisplayed()
    }
}

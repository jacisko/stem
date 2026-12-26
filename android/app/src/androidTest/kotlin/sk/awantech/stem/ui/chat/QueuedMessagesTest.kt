package sk.awantech.stem.ui.chat

import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.wire.QueuedChatMessage

@RunWith(AndroidJUnit4::class)
class QueuedMessagesTest {
    @get:Rule val rule = createComposeRule()

    private val steered = mutableListOf<String>()
    private val edited = mutableListOf<QueuedChatMessage>()
    private val removed = mutableListOf<String>()
    private var sends = 0

    private fun queued(
        id: String = "q1",
        text: String = "later",
        state: String = "queued",
        canSteer: Boolean = true,
        files: List<QueuedChatMessage.Attachment>? = null,
    ) = QueuedChatMessage(id, "t1", text, files, createdAt = 0.0, state = state, canSteer = canSteer)

    private fun show(vararg queue: QueuedChatMessage, busy: Boolean = true) {
        rule.setContent {
            QueuedMessages(
                queue = queue.toList(),
                busy = busy,
                onSteer = { steered += it },
                onEdit = { edited += it },
                onRemove = { removed += it },
                onSendNow = { sends++ },
            )
        }
    }

    private fun longPress(text: String) {
        rule.onNodeWithText(text).performTouchInput { longClick(percentOffset(0.2f, 0.5f)) }
    }

    @Test fun queuedRowShowsEditAndRemove() {
        val row = queued()
        show(row)
        rule.onNodeWithContentDescription("Edit").performClick()
        rule.onNodeWithContentDescription("Remove").assertExists()
        rule.runOnIdle { assertEquals(listOf(row), edited) }
    }

    @Test fun steerNowOnlyWhenCanSteerAndBusy() {
        show(queued())
        rule.onNodeWithContentDescription("Steer now").performClick()
        rule.runOnIdle { assertEquals(listOf("q1"), steered) }
    }

    @Test fun steerNowAbsentWhenRowCannotSteer() {
        show(queued(canSteer = false))
        rule.onNodeWithContentDescription("Steer now").assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit").assertExists()
    }

    @Test fun steerNowAbsentWhenIdle() {
        show(queued(), busy = false)
        rule.onNodeWithContentDescription("Steer now").assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit").assertExists()
    }

    @Test fun steeringRowShowsNoButtons() {
        show(queued(state = "steering"))
        rule.onNodeWithContentDescription("Steer now").assertDoesNotExist()
        rule.onNodeWithContentDescription("Edit").assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove").assertDoesNotExist()
        longPress("later")
        rule.onNodeWithText("Copy").assertExists()
        rule.onNodeWithText("Edit").assertDoesNotExist()
        rule.onNodeWithText("Remove").assertDoesNotExist()
    }

    @Test fun sendNowWhenIdleWithQueuedRow() {
        show(queued(), busy = false)
        rule.onNodeWithText("Send now").performClick()
        rule.runOnIdle { assertEquals(1, sends) }
    }

    @Test fun sendNowAbsentWhenEveryRowSteering() {
        show(queued(state = "steering"), busy = false)
        rule.onNodeWithText("Send now").assertDoesNotExist()
    }

    @Test fun sendNowAbsentWhileBusy() {
        show(queued())
        rule.onNodeWithText("Send now").assertDoesNotExist()
    }

    @Test fun longPressMenuShowsSteerEditRemoveCopy() {
        show(queued())
        longPress("later")
        rule.onNodeWithText("Edit").assertExists()
        rule.onNodeWithText("Remove").assertExists()
        rule.onNodeWithText("Copy").assertExists()
        rule.onNodeWithText("Steer now").performClick()
        rule.onNodeWithText("Copy").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("q1"), steered) }
    }

    @Test fun copyPutsTextOnClipboard() {
        show(queued(text = "keep **this**"))
        longPress("keep **this**")
        rule.onNodeWithText("Copy").performClick()
        val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(ClipboardManager::class.java)
        rule.runOnIdle {
            assertEquals("keep **this**", clipboard.primaryClip?.getItemAt(0)?.text.toString())
        }
    }

    @Test fun removeCallsBackWithId() {
        show(queued(id = "q1", text = "first"), queued(id = "q2", text = "second", state = "steering"))
        rule.onNodeWithContentDescription("Remove").performClick()
        rule.runOnIdle { assertEquals(listOf("q1"), removed) }
    }

    @Test fun saveDisabledForBlankTextWithoutFiles() {
        rule.setContent { QueuedEditSheet(queued(), onSave = {}, onDismiss = {}) }
        rule.onNodeWithText("Save").assertIsEnabled()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("  \n ")
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test fun saveEnabledForBlankTextWithFile() {
        val row = queued(text = "", files = listOf(QueuedChatMessage.Attachment(kind = "image", name = "p0.jpg")))
        rule.setContent { QueuedEditSheet(row, onSave = {}, onDismiss = {}) }
        rule.onNodeWithText("Save").assertIsEnabled()
    }

    @Test fun saveGivesTheTextAndCloses() {
        val saved = mutableListOf<String>()
        var dismissed = 0
        rule.setContent { QueuedEditSheet(queued(), onSave = { saved += it }, onDismiss = { dismissed++ }) }
        rule.onNode(hasSetTextAction()).performTextInput(" still")
        rule.onNodeWithText("Save").performClick()
        rule.runOnIdle {
            assertEquals(listOf("later still"), saved)
            assertEquals(1, dismissed)
        }
    }
}

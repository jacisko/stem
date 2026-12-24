package sk.awantech.stem.ui.chat

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.wire.ChatMessage

@RunWith(AndroidJUnit4::class)
class MessageListTest {
    @get:Rule val rule = createComposeRule()

    private data class Shown(val messages: List<ChatMessage>)

    private fun message(n: Int) = ChatMessage("m$n", if (n % 2 == 0) "user" else "assistant", "Message $n", turnId = "t${n / 2}")

    /** The messages come from a flow, as the chat screen's come from its controller. */
    private fun showFrom(flow: MutableStateFlow<Shown>) {
        rule.setContent {
            val state by flow.collectAsStateWithLifecycle()
            LazyColumn { messageRows(state.messages) { Text(it.content) } }
        }
    }

    @Test fun firstMessageOfNewChat() {
        val flow = MutableStateFlow(Shown(emptyList()))
        showFrom(flow)
        rule.runOnIdle { flow.value = Shown(listOf(message(0))) }
        rule.onNodeWithText("Message 0").assertIsDisplayed()
    }

    @Test fun nextMessageOfChat() {
        val flow = MutableStateFlow(Shown((0..2).map(::message)))
        showFrom(flow)
        rule.onNodeWithText("Message 2").assertIsDisplayed()
        rule.runOnIdle { flow.value = Shown((0..3).map(::message)) }
        rule.onNodeWithText("Message 3").assertIsDisplayed()
    }
}

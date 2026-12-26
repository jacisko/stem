package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.InstructionsProposal
import sk.awantech.stem.core.wire.McpAdminProposal
import sk.awantech.stem.core.wire.SkillProposal
import sk.awantech.stem.core.wire.StemJson

@RunWith(AndroidJUnit4::class)
class ApprovalBodiesTest {
    @get:Rule val rule = createComposeRule()

    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private fun string(id: Int, vararg args: Any) = resources.getString(id, *args)

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val answers = mutableListOf<Boolean>()
    private val notified = mutableListOf<String>()

    private val lines = (1..10).joinToString("\n") { "l$it" }

    private val quiz = """
        <Quiz topic="Rivers">
        <Question prompt="Longest river?" answer="Nile">
        <Choice>Nile</Choice>
        <Choice>Amazon</Choice>
        </Question>
        <Question prompt="Widest river?" answer="Amazon">
        <Choice>Nile</Choice>
        <Choice>Amazon</Choice>
        </Question>
        </Quiz>
    """.trimIndent()

    @After fun cancelScope() = scope.cancel()

    private fun show(approval: Approval, answer: suspend (Boolean) -> Problem? = { answers += it; null }) {
        rule.setContent {
            // The card lays the body out in a column.
            Column {
                ProposalBody(approval, answer, launch = { block -> scope.launch { block() } }, notify = { notified += it })
            }
        }
    }

    private fun mcp(name: String?, input: JsonElement? = null) =
        Approval.Mcp(McpAdminProposal(JsonPrimitive(1), "t", "add", name = name, input = input))

    private fun instructions(action: String, text: String, id: Int = 1) =
        Approval.Instructions(InstructionsProposal(JsonPrimitive(id), "t", action, text))

    private fun skill(body: String) = Approval.Skill(SkillProposal(JsonPrimitive(1), "t", "n", "d", body, false))

    private fun tap(text: String) = rule.onNodeWithText(text).performClick()

    private fun allow() = string(R.string.approval_allow)
    private fun deny() = string(R.string.approval_deny)

    @Test fun mcpShowsNameAndAnswers() {
        show(mcp("files"))
        rule.onNodeWithText("files").assertIsDisplayed()
        tap(allow())
        rule.runOnIdle { assertEquals(listOf(true), answers) }
        tap(deny())
        rule.runOnIdle { assertEquals(listOf(true, false), answers) }
    }

    @Test fun mcpNameFallsBackToInput() {
        show(mcp(null, StemJson.json.parseToJsonElement("""{"name":"files"}""")))
        rule.onNodeWithText("files").assertIsDisplayed()
    }

    @Test fun mcpWithNoNameStillAnswers() {
        show(mcp(null))
        rule.onNodeWithText(allow()).assertIsDisplayed()
        rule.onNodeWithText(deny()).assertIsDisplayed()
        tap(allow())
        rule.runOnIdle { assertEquals(listOf(true), answers) }
    }

    @Test fun instructionsClearShowsNoText() {
        show(instructions("clear", "secret"))
        rule.onNodeWithText("secret").assertDoesNotExist()
        rule.onNodeWithText(allow()).assertIsDisplayed()
        rule.onNodeWithText(deny()).assertIsDisplayed()
    }

    @Test fun instructionsTextExpandsOnTap() {
        show(instructions("append", lines))
        fun height() = rule.onNodeWithText(lines).getBoundsInRoot().height
        val collapsed = height()
        tap(lines)
        assertTrue(height() > collapsed)
        tap(lines)
        assertEquals(collapsed, height())
    }

    @Test fun skillBodyShowsOnTap() {
        show(skill("body text"))
        rule.onNodeWithText("body text").assertDoesNotExist()
        tap(string(R.string.approval_show_skill))
        rule.onNodeWithText("body text").assertIsDisplayed()
        rule.onNodeWithText(string(R.string.approval_hide_skill)).assertIsDisplayed()
        tap(string(R.string.approval_hide_skill))
        rule.onNodeWithText("body text").assertDoesNotExist()
    }

    @Test fun skillButtonsAreSaveAndDiscard() {
        show(skill("body text"))
        tap(string(R.string.save))
        rule.runOnIdle { assertEquals(listOf(true), answers) }
        tap(string(R.string.discard))
        rule.runOnIdle { assertEquals(listOf(true, false), answers) }
        rule.onNodeWithText(allow()).assertDoesNotExist()
    }

    @Test fun skillQuizHasNoSend() {
        show(skill(quiz))
        tap(string(R.string.approval_show_skill))
        rule.onAllNodesWithText("Nile")[0].performClick()
        rule.onAllNodesWithText("Nile")[1].performClick()
        tap(string(R.string.quiz_check))
        rule.onNodeWithText(string(R.string.quiz_score, 1, 2)).assertIsDisplayed()
        rule.onNodeWithText(string(R.string.quiz_send)).assertDoesNotExist()
    }

    @Test fun buttonsOffWhileWorking() {
        val result = CompletableDeferred<Problem?>()
        show(instructions("append", lines)) { answers += it; result.await() }
        tap(allow())
        rule.onNodeWithText(allow()).assertIsNotEnabled()
        rule.onNodeWithText(deny()).assertIsNotEnabled()
        tap(allow())
        rule.runOnIdle { assertEquals(listOf(true), answers) }
        val collapsed = rule.onNodeWithText(lines).getBoundsInRoot().height
        tap(lines)
        assertTrue(rule.onNodeWithText(lines).getBoundsInRoot().height > collapsed)
        rule.runOnIdle { result.complete(null) }
        rule.onNodeWithText(allow()).assertIsEnabled()
    }

    @Test fun keyedCardsKeepStateWhenOneCloses() {
        val a = instructions("append", "first")
        val b = instructions("append", "second", id = 2)
        val result = CompletableDeferred<Problem?>()
        val waiting: suspend (Boolean) -> Problem? = { answers += it; result.await() }
        val immediate: suspend (Boolean) -> Problem? = { answers += it; null }
        val cards = mutableStateListOf(a, b)
        rule.setContent {
            Column {
                cards.forEach { card ->
                    key(card.key) {
                        ProposalBody(
                            card,
                            answer = if (card == b) waiting else immediate,
                            launch = { block -> scope.launch { block() } },
                            notify = { notified += it },
                        )
                    }
                }
            }
        }
        rule.onAllNodesWithText(allow())[1].performClick()
        rule.runOnIdle { cards.remove(a) }
        rule.onNodeWithText(allow()).assertIsNotEnabled()
        rule.runOnIdle { result.complete(Problem.Server("nope")) }
        rule.onNodeWithText("nope").assertIsDisplayed()
    }

    @Test fun errorShowsTogglesAndToasts() {
        val second = CompletableDeferred<Problem?>()
        var calls = 0
        show(mcp("files")) { if (++calls == 1) Problem.Server("nope") else second.await() }
        tap(allow())
        rule.onNodeWithText("nope").assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf("nope"), notified) }
        tap(allow())
        rule.onNodeWithText("nope").assertDoesNotExist()
    }
}

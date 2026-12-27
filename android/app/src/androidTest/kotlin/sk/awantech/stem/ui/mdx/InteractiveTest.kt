package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import sk.awantech.stem.R
import sk.awantech.stem.core.Clock
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.MdxSubmission
import sk.awantech.stem.core.mdx.ReplyNodes
import sk.awantech.stem.core.mdx.activeForm
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.storage.FileFormDrafts
import sk.awantech.stem.ui.chat.Composer
import sk.awantech.stem.ui.chat.ComposerAttachTest
import sk.awantech.stem.ui.chat.DraftField
import sk.awantech.stem.ui.chat.MessageRow
import sk.awantech.stem.ui.chat.barForms
import sk.awantech.stem.ui.chat.SendNotice
import sk.awantech.stem.ui.chat.formsInChat
import sk.awantech.stem.ui.chat.messageRows
import java.io.File

@RunWith(AndroidJUnit4::class)
class InteractiveTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private fun string(id: Int, vararg args: Any) = resources.getString(id, *args)

    private val sent = mutableListOf<String>()
    private val send: (String) -> String? = { sent += it; "turn-${sent.size}" }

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

    private val quizResult = "I took the Rivers quiz and scored 1/2.\n" +
        "I got these wrong:\n" +
        "- \"Widest river?\" — I answered \"Nile\" (correct: \"Amazon\").\n" +
        "Please explain the ones I missed."

    private fun form(prompt: String) = """
        <Form prompt="$prompt">
        <Field name="when" label="When?">
        <Option>May</Option>
        <Option>June</Option>
        </Field>
        <Field name="who" label="Who comes?" />
        </Form>
    """.trimIndent()

    private val scopes = mutableListOf<CoroutineScope>()

    private fun scope() = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()).also { scopes += it }

    @After fun cancelScopes() = scopes.forEach { it.cancel() }

    private fun context(busy: Boolean = false, isLatest: Boolean = true, drafts: LiveFormDrafts? = null, key: String = "turn-a") =
        ReplyContext("t1", isLatest = isLatest, busy = busy, onSend = send, formDrafts = drafts, messageKey = key)

    /** [scroll] brings each button into view first, for a quiz inside a scrolling list. */
    private fun answerQuiz(scroll: Boolean = false) {
        fun SemanticsNodeInteraction.tap() = (if (scroll) performScrollTo() else this).performClick()
        rule.onAllNodesWithText("Nile")[0].tap()
        rule.onAllNodesWithText("Nile")[1].tap()
        rule.onNodeWithText(string(R.string.quiz_check)).tap()
    }

    /**
     * The chat screen's layout: the replies scroll, the notices scroll in a capped strip, and
     * what is [below] them (answer bar, composer) stays on screen.
     */
    @Composable
    private fun ChatLayout(replies: @Composable () -> Unit, notices: @Composable () -> Unit = {}, below: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { replies() }
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) { notices() }
            below()
        }
    }

    @Test fun checkAnswersThenSendResultsSendsOnce() {
        rule.setContent { ReplyView(ReplyNodes.of(quiz), context()) }
        // Not before every question has a pick.
        rule.onNodeWithText(string(R.string.quiz_check)).assertIsNotEnabled()
        answerQuiz()
        rule.onNodeWithText(string(R.string.quiz_score, 1, 2)).assertIsDisplayed()

        rule.onNodeWithText(string(R.string.quiz_send)).performClick()
        rule.onNodeWithText(string(R.string.quiz_sent)).assertIsNotEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf(quizResult), sent) }
    }

    @Test fun quizDisabledWhileBusy() {
        var busy by mutableStateOf(true)
        rule.setContent { ReplyView(ReplyNodes.of(quiz), context(busy = busy)) }
        answerQuiz()
        rule.onNodeWithText(string(R.string.quiz_send)).assertIsNotEnabled().performClick()
        rule.runOnIdle {
            assertEquals(emptyList<String>(), sent)
            busy = false
        }
        rule.onNodeWithText(string(R.string.quiz_send)).assertIsEnabled()
    }

    @Test fun quizHasNoSendWhenNothingCanBeSent() {
        rule.setContent { ReplyView(ReplyNodes.of(quiz), context().copy(canSend = false)) }
        answerQuiz()
        rule.onNodeWithText(string(R.string.quiz_score, 1, 2)).assertIsDisplayed()
        rule.onNodeWithText(string(R.string.quiz_send)).assertDoesNotExist()
    }

    @Test fun quizNotSentTwiceAfterReload() {
        // The live turn, then the same turn as the history reload gives it.
        val live = listOf(
            ChatMessage("local-a", "user", "Quiz me", turnId = "a", runtimeTurnId = "a"),
            ChatMessage("assistant-a", "assistant", quiz, turnId = "a", runtimeTurnId = "a"),
        )
        val reloaded = listOf(
            ChatMessage("e1", "user", "Quiz me", turnId = "e1", runtimeTurnId = "a"),
            ChatMessage("e2", "assistant", quiz, turnId = "e1", runtimeTurnId = "a"),
        )
        var messages by mutableStateOf(live)
        rule.setContent {
            LazyColumn { messageRows(messages) { m -> MessageRow(m, context()) {} } }
        }
        rule.waitUntil { rule.onAllNodes(hasText("Longest river?")).fetchSemanticsNodes().isNotEmpty() }
        answerQuiz()
        rule.onNodeWithText(string(R.string.quiz_send)).performClick()

        rule.runOnIdle { messages = reloaded }

        rule.onNodeWithText(string(R.string.quiz_sent)).assertIsNotEnabled().performClick()
        rule.onNodeWithText(string(R.string.quiz_send)).assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(quizResult), sent) }
    }

    @Test fun repliesOnlyOnNewest() {
        val older = ReplyNodes.of("<Replies>\n<Reply>Older pick</Reply>\n</Replies>")
        val newest = ReplyNodes.of("<Replies>\n<Reply>Tell me more</Reply>\n<Reply>Thanks</Reply>\n</Replies>")
        rule.setContent {
            Column {
                ReplyView(older, context(isLatest = false))
                ReplyView(newest, context(isLatest = true))
            }
        }
        rule.onNodeWithText("Older pick").assertDoesNotExist()
        rule.onNodeWithText("Thanks").assertIsDisplayed()
        rule.onNodeWithText("Tell me more").performClick()
        rule.runOnIdle { assertEquals(listOf("Tell me more"), sent) }
    }

    @Test fun answerBarSendsNewestUnsentForm() {
        val messages = listOf(
            ChatMessage("m1", "assistant", form("First trip"), turnId = "a"),
            ChatMessage("m2", "user", "Another", turnId = "b"),
            ChatMessage("m3", "assistant", form("Second trip"), turnId = "b"),
        )
        val forms = formsInChat("t1", messages) { ReplyNodes.of(it.content) }
        val store = FileFormDrafts(File(folder.newFolder("forms"), "form-drafts.json"))
        rule.setContent {
            val drafts = remember { LiveFormDrafts(store, scope()) }
            ChatLayout(
                replies = {
                    messages.filter { it.role == "assistant" }.forEach {
                        ReplyView(ReplyNodes.of(it.content), context(drafts = drafts, key = it.turnId!!))
                    }
                },
                below = {
                    val active = activeForm(forms.map { it.form }) { drafts.load(it) }
                    MdxAnswerBar(active, drafts, busy = false, onSend = send, onReveal = {})
                },
            )
        }
        // The newer form's "May"; the bar counts its answers.
        rule.onAllNodesWithText("May")[1].performScrollTo().performClick()
        rule.onNodeWithText(string(R.string.form_answered, 1, 2)).assertIsDisplayed()
        rule.onNodeWithText(resources.getQuantityString(R.plurals.form_send_some, 1, 1)).performClick()

        rule.onNodeWithText(string(R.string.form_sent)).performScrollTo().assertIsDisplayed()
        // The older form is the one left to answer.
        rule.onNodeWithText(string(R.string.form_answered, 0, 2)).assertIsDisplayed()
        rule.onNodeWithText(string(R.string.form_send_all)).assertIsNotEnabled()
        rule.runOnIdle {
            assertEquals(listOf("Second trip\n- When?: May\n- Who comes?: (skipped)"), sent)
            assertTrue(store.load(forms[1].form.draftKey)!!.sent)
        }
    }

    @Test fun formsInAClosedCollapsibleOrAnotherTabJoinTheBarOnceShown() {
        val content = "<Collapsible title=\"More\">\n${form("Folded")}\n</Collapsible>\n\n" +
            "<Tabs>\n<Tab label=\"One\">\nNothing to answer.\n</Tab>\n<Tab label=\"Two\">\n${form("Tabbed")}\n</Tab>\n</Tabs>"
        val messages = listOf(ChatMessage("m1", "assistant", content, turnId = "a"))
        val forms = formsInChat("t1", messages) { ReplyNodes.of(it.content) }
        val store = FileFormDrafts(File(folder.newFolder("forms"), "form-drafts.json"))
        var shown by mutableStateOf(emptySet<String>())
        val onFormShown: (String) -> Unit = { key -> shown = shown + key }
        rule.setContent {
            val drafts = remember { LiveFormDrafts(store, scope()) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ReplyView(ReplyNodes.of(content), context(drafts = drafts, key = "a").copy(onFormShown = onFormShown))
                MdxAnswerBar(activeForm(barForms(forms, shown).map { it.form }) { drafts.load(it) }, drafts, false, send) {}
            }
        }
        // Neither form can be seen, so the bar has nothing to answer.
        rule.onNodeWithText(string(R.string.form_send_all)).assertDoesNotExist()

        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Folded").assertIsDisplayed()
        rule.onNodeWithText(string(R.string.form_send_all)).assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf(forms[0].form.draftKey), shown.toList()) }

        // The newest form joins once its tab is open, and stays after the section closes again.
        rule.onNodeWithText("Two").performClick()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Folded").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(forms.map { it.form.draftKey }.toSet(), shown)
            assertEquals(forms[1].form, activeForm(barForms(forms, shown).map { it.form }) { store.load(it) })
        }
    }

    @Test fun askPrefixesComposerWithoutSending() {
        val drafts = ComposerAttachTest.MemoryDrafts()
        drafts.save("chat:t1", Draft("d1", "is it far?"))
        val field = DraftField("chat:t1", drafts)
        var composerSent: Draft? = null
        val store = FileFormDrafts(File(folder.newFolder("forms"), "form-drafts.json"))
        rule.setContent {
            var focus by remember { mutableIntStateOf(0) }
            val live = remember { LiveFormDrafts(store, scope()) }
            Column {
                val ask: (String) -> Unit = {
                    field.prefix(MdxSubmission.askPrefix(it))
                    focus++
                }
                ReplyView(ReplyNodes.of(form("Trip")), context(drafts = live).copy(onAsk = ask))
                Composer(
                    field = field,
                    busy = false,
                    onSend = { composerSent = it },
                    onStop = {},
                    onAttach = {},
                    confirmSend = { _, proceed -> proceed() },
                    focusRequests = focus,
                )
            }
        }
        rule.onAllNodesWithText(string(R.string.form_ask))[1].performClick()
        rule.onAllNodesWithText(string(R.string.form_ask))[1].performClick()

        val expected = "About “Who comes?”: is it far?"
        rule.onNode(hasSetTextAction() and hasText(expected))
            .assertIsFocused()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(expected.length)))
        rule.runOnIdle {
            assertEquals(null, composerSent)
            assertEquals(emptyList<String>(), sent)
        }
    }

    @Test fun sentFormStaysSentAfterRestart() {
        val file = File(folder.newFolder("forms"), "form-drafts.json")
        val forms = formsInChat("t1", listOf(ChatMessage("m1", "assistant", form("Trip"), turnId = "a"))) {
            ReplyNodes.of(it.content)
        }
        FileFormDrafts(file).save(forms.single().form.draftKey, FormDraft(mapOf("when" to listOf("June")), sent = true))

        // A store read from the file afresh, as after the app was ended.
        val store = FileFormDrafts(file)
        rule.setContent {
            val drafts = remember { LiveFormDrafts(store, scope()) }
            Column {
                ReplyView(ReplyNodes.of(form("Trip")), context(drafts = drafts, key = "a"))
                MdxAnswerBar(activeForm(forms.map { it.form }) { drafts.load(it) }, drafts, false, send) {}
            }
        }
        rule.onNodeWithText(string(R.string.form_sent)).assertIsDisplayed()
        rule.onNodeWithText(string(R.string.form_ask)).assertDoesNotExist()
        rule.onNodeWithText("June").assertIsNotEnabled()
        rule.onNodeWithText(string(R.string.form_answered, 1, 2), substring = true).assertDoesNotExist()
    }

    @Test fun answerBarSendsOnceOnDoubleTap() {
        val messages = listOf(ChatMessage("m1", "assistant", form("Trip"), turnId = "a"))
        val forms = formsInChat("t1", messages) { ReplyNodes.of(it.content) }
        val store = FileFormDrafts(File(folder.newFolder("forms"), "form-drafts.json"))
        store.save(forms.single().form.draftKey, FormDraft(mapOf("when" to listOf("May"))))
        rule.setContent {
            val drafts = remember { LiveFormDrafts(store, scope()) }
            MdxAnswerBar(activeForm(forms.map { it.form }) { drafts.load(it) }, drafts, false, send) {}
        }
        // Both taps land before the bar can redraw without the form.
        rule.onNodeWithText(resources.getQuantityString(R.plurals.form_send_some, 1, 1)).performTouchInput {
            click()
            click()
        }
        rule.runOnIdle { assertEquals(listOf("Trip\n- When?: May\n- Who comes?: (skipped)"), sent) }
    }

    @Test fun refusedNoticeHasNoEdit() {
        val creds = Credentials("http://127.0.0.1:1", "device", "token")
        val noRecords = object : SendRecordStore {
            override fun all() = emptyList<SendRecord>()
            override fun save(r: SendRecord) = Unit
            override fun delete(turnId: String) = Unit
            override fun clearAll() = Unit
        }
        val clock = object : Clock {
            override fun nowMs() = 0L
            override fun elapsedMs() = 0L
        }
        val log = object : EventLog {
            override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) = Unit
        }
        val scope = scope()
        val composerDrafts = ComposerAttachTest.MemoryDrafts()
        composerDrafts.save("chat:t1", Draft("d1", "my own words"))
        val field = DraftField("chat:t1", composerDrafts)
        val sends = SendManager(StemClient(creds), Connection(creds, scope), noRecords, composerDrafts, clock, log, scope)
        var notices by mutableStateOf(emptyList<SendStatus>())
        // The quiz's send is started, then the server refuses it.
        val refusing: (String) -> String? = { text ->
            sent += text
            notices = listOf(SendStatus.Refused("c1", text, "t1", Problem.Server("Busy"), restoreOnRefuse = false))
            "c1"
        }
        // A component send waiting for the user, and a typed one.
        val waiting = SendStatus.AskUser("c3", "Yes", "t1", AskReason.Interrupted, restoreOnRefuse = false)
        val typed = SendStatus.AskUser("c2", "Typed", "t1", AskReason.Interrupted)
        rule.setContent {
            ChatLayout(
                replies = { ReplyView(ReplyNodes.of(quiz), context().copy(onSend = refusing)) },
                notices = { (notices + waiting + typed).forEach { SendNotice(it, sends) { _, proceed -> proceed() } } },
                below = {
                    Composer(field, busy = false, onSend = {}, onStop = {}, onAttach = {}, confirmSend = { _, proceed -> proceed() })
                },
            )
        }
        answerQuiz(scroll = true)
        rule.onNodeWithText(string(R.string.quiz_send)).performScrollTo().performClick()

        rule.onNodeWithText("Busy").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(string(R.string.quiz_sent)).assertIsNotEnabled()
        rule.onNode(hasSetTextAction() and hasText("my own words")).assertIsDisplayed()
        // Only the typed send's notice can put its text back into the field.
        rule.onAllNodesWithText(string(R.string.edit)).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        rule.onAllNodesWithText(string(R.string.send_again)).fetchSemanticsNodes().let { assertEquals(2, it.size) }
        rule.runOnIdle {
            assertEquals(listOf(quizResult), sent)
            assertEquals("my own words", field.draft.text)
        }
    }
}

package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.chat.LearnResult
import sk.awantech.stem.core.compose.DraftCalls
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.core.compose.NoteSaves
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.restore
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.storage.FileAttachmentStore

@RunWith(AndroidJUnit4::class)
class ComposerNoteTest {
    @get:Rule val rule = createComposeRule()

    @get:Rule val folder = TemporaryFolder()

    private val store = ComposerAttachTest.MemoryDrafts()
    private val notes = mutableListOf<Pair<String, List<AttachedFile>>>()
    private var answer = CompletableDeferred<NoteResult>(NoteResult.Saved)
    private val saves = NoteSaves(CoroutineScope(Dispatchers.Main.immediate), store) { text, files ->
        notes += text to files
        if (files.isEmpty()) answer.await() else NoteResult.NotPictures
    }

    private val learnt = mutableListOf<String?>()
    private val learnAnswer = CompletableDeferred<LearnResult>()
    private val learns =
        DraftCalls<LearnResult>(CoroutineScope(Dispatchers.Main.immediate), store, spends = { true })
    private val learn: suspend (String?) -> LearnResult = {
        learnt += it
        learnAnswer.await()
    }

    private fun field(text: String = "", files: List<AttachedFile> = emptyList()): DraftField {
        store.save(KEY, Draft("d1", text, files = files))
        return DraftField(KEY, store)
    }

    private fun composer(field: DraftField, busy: Boolean): @Composable () -> Unit = {
        Composer(
            field = field,
            busy = busy,
            onSend = {},
            onStop = {},
            onAttach = {},
            confirmSend = { _, proceed -> proceed() },
            hasThread = true,
            notes = saves,
            learns = learns,
            onLearn = learn,
        )
    }

    private fun show(field: DraftField, busy: Boolean = false) = rule.setContent(composer(field, busy))

    /** Stands in for the session's scope. */
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    @After fun cancelScope() = scope.cancel()

    private val enqueued = mutableListOf<Draft>()
    private var sent: Draft? = null

    /**
     * A reply runs and the server can queue, so Send queues behind it. The composer fills the window as
     * in the chat screen: a window that wraps it and shrinks while the keyboard is up reports a visible
     * area that does not match the view's position, and shown buttons fail `assertIsDisplayed`.
     */
    private fun showQueueing(field: DraftField, onStop: () -> Unit = {}) = rule.setContent {
        Box(Modifier.fillMaxSize()) {
            Composer(
                field = field,
                busy = true,
                onSend = { sent = it },
                onStop = onStop,
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                canQueue = true,
                hasThread = true,
                launch = { work -> scope.launch { work() } },
                enqueue = { draft, _ ->
                    enqueued += draft
                    true
                },
                notes = saves,
                learns = learns,
                onLearn = learn,
            )
        }
    }

    private fun spinner() = rule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))

    private fun input() = rule.onNode(hasSetTextAction())

    /** The chip's close control; only the chip carries this description. */
    private fun chip() = rule.onNodeWithContentDescription("Back to message")

    private fun noteModeFromMenu() {
        rule.onNodeWithContentDescription("Attach").performClick()
        rule.onNodeWithText("Note to memory").performClick()
    }

    @Test fun doubleSlashShowsNoteChipAndText() {
        val field = field()
        show(field)
        input().performTextInput("//x")
        chip().assertIsDisplayed().assertTextContains("Note to memory")
        input().assertTextContains("x")
        rule.runOnIdle { assertEquals("x", field.draft.text) }
    }

    @Test fun saveNoteShownWhileBusyAndStopHidden() {
        show(field(text = "buy milk"), busy = true)
        rule.onNodeWithContentDescription("Stop").assertExists()
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Save note").assertIsDisplayed()
        rule.onNodeWithContentDescription("Stop").assertDoesNotExist()
    }

    @Test fun noteModeSurvivesRotation() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent(composer(field(), busy = false))
        input().performTextInput("//x")
        restoration.emulateSavedInstanceStateRestore()
        chip().assertIsDisplayed()
        rule.onNodeWithContentDescription("Save note").assertExists()
    }

    @Test fun noteModeStaysWhenTheNewChatGetsItsThread() {
        val field = DraftField(NEW_CHAT_DRAFT, store)
        var hasThread by mutableStateOf(false)
        rule.setContent {
            Composer(
                field = field,
                busy = false,
                onSend = {},
                onStop = {},
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                hasThread = hasThread,
                notes = saves,
            )
        }
        input().performTextInput("//x")
        rule.runOnIdle {
            field.moveTo(KEY)
            hasThread = true
        }
        input().performTextInput("y")
        chip().assertIsDisplayed()
        rule.onNodeWithContentDescription("Save note").assertExists()
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
    }

    @Test fun rebuiltComposerPicksUpASaveUnderWay() {
        answer = CompletableDeferred()
        val field = field(text = "buy milk")
        val restoration = StateRestorationTester(rule)
        restoration.setContent(composer(field, busy = false))
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Save note").performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("Save note").assertDoesNotExist()
        rule.runOnIdle { answer.complete(NoteResult.Saved) }
        rule.onNodeWithText("Saved to memory").assertIsDisplayed()
        chip().assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, notes.size)
            assertEquals("", field.draft.text)
        }
    }

    @Test fun noteSuggestionTurnsNoteModeOnWithEmptyText() {
        val field = field()
        show(field)
        input().performTextInput("/no")
        rule.onNodeWithText("Save a note to memory").performClick()
        chip().assertIsDisplayed()
        rule.runOnIdle { assertEquals("", field.draft.text) }
    }

    @Test fun learnSuggestionSetsLearnText() {
        val field = field()
        show(field)
        input().performTextInput("/le")
        rule.onNodeWithText("Save a skill from the last turn").performClick()
        chip().assertDoesNotExist()
        rule.runOnIdle { assertEquals("/learn ", field.draft.text) }
    }

    @Test fun fileInNoteModeRefusedWithNotesTakePictures() {
        val file = AttachedFile("doc", "doc.pdf", "application/pdf", 100)
        val field = field(text = "look", files = listOf(file))
        show(field)
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Save note").performClick()
        rule.onNodeWithText("Notes take pictures only, not files").assertIsDisplayed()
        chip().assertExists()
        rule.runOnIdle {
            assertEquals("look", field.draft.text)
            assertEquals(listOf(file), field.draft.files)
        }
    }

    @Test fun savedNoteClearsDraftAndEndsNoteMode() {
        val field = field(text = "  buy milk ")
        show(field)
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Save note").performClick()
        rule.onNodeWithText("Saved to memory").assertIsDisplayed()
        chip().assertDoesNotExist()
        rule.onNodeWithContentDescription("Send").assertExists()
        rule.runOnIdle {
            assertEquals(listOf("buy milk" to emptyList<AttachedFile>()), notes)
            assertEquals("", field.draft.text)
            assertEquals("", store.load(KEY)?.text)
        }
    }

    @Test fun notSavedKeepsDraftAndNoteMode() {
        answer = CompletableDeferred(NoteResult.NotSaved("secret"))
        val field = field(text = "my password")
        show(field)
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Save note").performClick()
        rule.onNodeWithText("That looks like a secret, so it wasn't saved").assertIsDisplayed()
        chip().assertExists()
        rule.runOnIdle { assertEquals("my password", field.draft.text) }
    }

    @Test fun notePlaceholderShown() {
        show(field())
        noteModeFromMenu()
        rule.onNode(hasSetTextAction() and hasText("Note to memory")).assertExists()
    }

    /** A server that cannot queue still takes notes. */
    @Test fun noteAndLearnShownWithoutQueueChannel() {
        show(field(), busy = true)
        rule.onNodeWithContentDescription("Attach").performClick()
        rule.onNodeWithText("Note to memory").assertIsDisplayed()
        rule.onNodeWithText("Photos").performClick()
        input().performTextInput("/")
        rule.onNodeWithText("Save a note to memory").assertIsDisplayed()
        rule.onNodeWithText("Save a skill from the last turn").assertIsDisplayed()
    }

    @Test fun learnFlashesThenShowsAnswerAndClears() {
        store.save(KEY, Draft("d1", "/learn deploys", personaId = "p1", isPrivate = true))
        val field = DraftField(KEY, store)
        show(field)
        rule.onNodeWithContentDescription("Send").performClick()
        rule.onNodeWithText("Learning…").assertIsDisplayed()
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
        rule.runOnIdle { learnAnswer.complete(LearnResult.Message("Saved **deploys**")) }
        rule.onNodeWithText("Saved **deploys**").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf<String?>("deploys"), learnt)
            assertEquals("", field.draft.text)
            assertEquals("p1", field.draft.personaId)
            assertEquals(true, field.draft.isPrivate)
        }
    }

    @Test fun learnEndingAfterTheComposerLeftClearsTheStoredDraft() {
        val field = field(text = "/learn")
        var shown by mutableStateOf(true)
        rule.setContent { if (shown) composer(field, busy = false)() }
        rule.onNodeWithContentDescription("Send").performClick()
        rule.runOnIdle { shown = false }
        rule.runOnIdle { learnAnswer.complete(LearnResult.Message("Saved")) }
        rule.runOnIdle {
            assertEquals(listOf<String?>(null), learnt)
            assertEquals(null, store.load(KEY))
        }
    }

    @Test fun learnMenuEntryOnlyWithThread() {
        var hasThread by mutableStateOf(false)
        val field = field()
        rule.setContent {
            Composer(
                field = field,
                busy = false,
                onSend = {},
                onStop = {},
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                hasThread = hasThread,
                learns = learns,
                onLearn = learn,
            )
        }
        rule.onNodeWithContentDescription("Attach").performClick()
        rule.onNodeWithText("Photos").assertIsDisplayed()
        rule.onNodeWithText("Learn a skill from the last turn").assertDoesNotExist()
        rule.runOnIdle { hasThread = true }
        rule.onNodeWithText("Learn a skill from the last turn").performClick()
        rule.runOnIdle { assertEquals("/learn ", field.draft.text) }
    }

    @Test fun learnInNewChatSendsAsMessage() {
        val field = field(text = "/learn deploys")
        val sent = mutableListOf<String>()
        rule.setContent {
            Composer(
                field = field,
                busy = false,
                onSend = { sent += it.text },
                onStop = {},
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                learns = learns,
                onLearn = learn,
            )
        }
        rule.onNodeWithContentDescription("Send").performClick()
        rule.runOnIdle {
            assertEquals(listOf("/learn deploys"), sent)
            assertEquals(emptyList<String?>(), learnt)
        }
    }

    @Test fun learnWhileQueueingCallsLearn() {
        val field = field(text = "/learn deploys")
        showQueueing(field)
        rule.onNodeWithContentDescription("Queue message").performClick()
        rule.onNodeWithText("Learning…").assertIsDisplayed()
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        spinner().assertIsDisplayed()
        rule.runOnIdle { learnAnswer.complete(LearnResult.Message("Saved deploys")) }
        rule.onNodeWithText("Saved deploys").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf<String?>("deploys"), learnt)
            assertEquals(emptyList<Draft>(), enqueued)
            assertEquals(null, sent)
            assertEquals("", field.draft.text)
        }
    }

    @Test fun noteWhileQueueingSavesNote() {
        val field = field(text = "buy milk")
        showQueueing(field)
        rule.onNodeWithContentDescription("Queue message").assertIsDisplayed()
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Stop").assertDoesNotExist()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        rule.onNodeWithContentDescription("Save note").performClick()
        rule.onNodeWithText("Saved to memory").assertIsDisplayed()
        chip().assertDoesNotExist()
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf("buy milk" to emptyList<AttachedFile>()), notes)
            assertEquals(emptyList<Draft>(), enqueued)
            assertEquals(null, sent)
            assertEquals("", field.draft.text)
        }
    }

    @Test fun queueButtonDisabledWhileNoteSaves() {
        answer = CompletableDeferred()
        val field = field(text = "buy milk")
        showQueueing(field)
        noteModeFromMenu()
        rule.onNodeWithContentDescription("Save note").performClick()
        // Back to a message while the save runs: the queue button shows the save's progress.
        chip().performClick()
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        spinner().assertIsDisplayed()
        rule.runOnIdle { answer.complete(NoteResult.NotSaved("secret")) }
        rule.onNodeWithContentDescription("Queue message").assertIsEnabled()
        spinner().assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, notes.size)
            assertEquals(emptyList<Draft>(), enqueued)
            assertEquals("buy milk", field.draft.text)
        }
    }

    @Test fun stopWhileLearnRunsKeepsResult() {
        val field = field(text = "/learn deploys")
        // Stop takes a queued message back into the draft, which gives it a new id.
        showQueueing(field, onStop = { field.appendAfter("queued") })
        rule.onNodeWithContentDescription("Queue message").performClick()
        rule.onNodeWithContentDescription("Stop").performClick()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        spinner().assertIsDisplayed()
        rule.runOnIdle { learnAnswer.complete(LearnResult.Message("Saved deploys")) }
        rule.onNodeWithText("Saved deploys").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf<String?>("deploys"), learnt)
            assertEquals(emptyList<Draft>(), enqueued)
            assertEquals("", field.draft.text)
        }
    }

    @Test fun restoredSendSurvivesALearnEndingAfterIt() {
        val copies = FileAttachmentStore(folder.newFolder("copies"))
        copies.target("f1", "jpg").writeText("cat")
        copies.target("s1", "jpg").writeText("sent")
        val learnsWithCopies =
            DraftCalls<LearnResult>(CoroutineScope(Dispatchers.Main.immediate), store, copies, spends = { true })
        val reload = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val field = field(text = "/learn deploys", files = listOf(CAT))
        rule.setContent {
            Composer(
                field = field,
                busy = false,
                onSend = {},
                onStop = {},
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                reloadOn = reload,
                hasThread = true,
                learns = learnsWithCopies,
                onLearn = learn,
            )
        }
        rule.onNodeWithContentDescription("Send").performClick()
        // A send that failed meanwhile gives its message back in front of the draft, as the send manager does.
        rule.runOnIdle {
            store.restore(
                SendRecord(
                    turnId = "turn-9",
                    input = StartTurnInput("returned", "t1", "turn-9"),
                    draftKey = KEY,
                    draftId = "s",
                    firstAttemptMs = 0,
                    entries = listOf(SENT),
                ),
            )
            reload.tryEmit(Unit)
        }
        rule.runOnIdle { assertEquals("returned\n/learn deploys", field.draft.text) }
        rule.runOnIdle { learnAnswer.complete(LearnResult.Message("Saved deploys")) }
        rule.onNodeWithText("Saved deploys").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals("returned\n/learn deploys", field.draft.text)
            assertEquals(listOf(SENT, CAT), field.draft.files)
            assertEquals("returned\n/learn deploys", store.load(KEY)?.text)
            assertEquals(listOf(SENT, CAT), store.load(KEY)?.files)
            assertEquals(setOf("s1", "f1"), copies.ids().keys)
        }
    }

    @Test fun learnResultShownAfterStopAndARebuiltComposer() {
        val field = field(text = "/learn deploys")
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            Box(Modifier.fillMaxSize()) {
                Composer(
                    field = field,
                    busy = true,
                    onSend = {},
                    onStop = { field.appendAfter("queued") },
                    onAttach = {},
                    confirmSend = { _, proceed -> proceed() },
                    canQueue = true,
                    hasThread = true,
                    launch = { work -> scope.launch { work() } },
                    learns = learns,
                    onLearn = learn,
                )
            }
        }
        rule.onNodeWithContentDescription("Queue message").performClick()
        rule.onNodeWithContentDescription("Stop").performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        rule.runOnIdle { learnAnswer.complete(LearnResult.Message("Saved deploys")) }
        rule.onNodeWithText("Saved deploys").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf<String?>("deploys"), learnt)
            assertEquals("", field.draft.text)
        }
    }

    private companion object {
        const val KEY = "chat:t1"
        val CAT = AttachedFile("f1", "cat.jpg", "image/jpeg", 3)
        val SENT = AttachedFile("s1", "sent.jpg", "image/jpeg", 4)
    }
}

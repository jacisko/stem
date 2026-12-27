package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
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
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.R
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.ui.components.RoundIconButton

@RunWith(AndroidJUnit4::class)
class ComposerQueueTest {
    @get:Rule val rule = createComposeRule()

    private val store = ComposerAttachTest.MemoryDrafts()

    /** Stands in for the session's scope. */
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val launch: (suspend () -> Unit) -> Unit = { work -> scope.launch { work() } }

    private val enqueued = mutableListOf<Draft>()
    private val steers = mutableListOf<Boolean>()
    private var enqueueAnswer = true
    private var returned = 0
    private var sent: Draft? = null
    private val attached = mutableListOf<AttachKind>()

    @After fun cancelScope() = scope.cancel()

    private fun field(text: String = "", files: List<AttachedFile> = emptyList()): DraftField {
        store.save(KEY, Draft("d1", text, files = files))
        return DraftField(KEY, store)
    }

    private fun show(
        field: DraftField,
        busy: Boolean = true,
        canQueue: Boolean = true,
        onStop: () -> Unit = {},
        canRetract: Boolean = false,
        retracting: Boolean = false,
        onStopAndEdit: () -> Unit = {},
    ) {
        rule.setContent {
            Composer(
                field = field,
                busy = busy,
                onSend = { sent = it },
                onStop = onStop,
                onAttach = { attached += it },
                confirmSend = { _, proceed -> proceed() },
                canQueue = canQueue,
                hasThread = true,
                launch = launch,
                enqueue = { draft, steer ->
                    enqueued += draft
                    steers += steer
                    enqueueAnswer
                },
                onDraftReturned = { returned++ },
                canRetract = canRetract,
                retracting = retracting,
                onStopAndEdit = onStopAndEdit,
            )
        }
    }

    @Test fun stopAndQueueShowTogetherWhileBusyWithText() {
        val field = field(text = "  later  ")
        show(field)
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertIsDisplayed().assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf("later"), enqueued.map { it.text })
            assertEquals(listOf(false), steers)
            assertEquals(null, sent)
            assertEquals("", field.draft.text)
            assertEquals(0, returned)
        }
    }

    @Test fun failedEnqueueGivesTheTextBackAndSignals() {
        enqueueAnswer = false
        val field = field(text = "later")
        show(field)
        rule.onNodeWithContentDescription("Queue message").performClick()
        rule.runOnIdle {
            assertEquals("later", field.draft.text)
            assertEquals(1, returned)
        }
    }

    @Test fun queueButtonEnabledWithFiles() {
        val field = field(text = "later", files = listOf(PHOTO))
        show(field)
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf("later"), enqueued.map { it.text })
            assertEquals(listOf(listOf(PHOTO)), enqueued.map { it.files })
            assertEquals(listOf(false), steers)
            assertEquals(emptyList<AttachedFile>(), field.draft.files)
        }
    }

    @Test fun plusEnabledWhileBusy() {
        show(field(text = "later"))
        rule.onNodeWithContentDescription("Attach").assertIsEnabled().performClick()
        rule.onNodeWithText("Photos").performClick()
        rule.runOnIdle { assertEquals(listOf(AttachKind.Photos), attached) }
    }

    @Test fun busyWithoutQueueShowsStopOnly() {
        show(field(text = "later"), canQueue = false)
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
    }

    @Test fun busyWithNothingTypedShowsStopOnly() {
        show(field())
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
    }

    @Test fun queueButtonDisabledWhileImporting() {
        val field = field(text = "later")
        field.importing = 1
        show(field)
        rule.onNodeWithContentDescription("Queue message").assertIsNotEnabled()
    }

    @Test fun secondStopWhileStoppingIgnored() {
        val field = field(text = "mine")
        val answer = CompletableDeferred<String?>()
        var stops = 0
        var appends = 0
        val stopper = StopOnce(launch, stop = { stops++; answer.await() }) {
            appends++
            field.appendAfter(it)
        }
        show(field, onStop = stopper::tap)
        rule.onNodeWithContentDescription("Stop").performClick()
        rule.onNodeWithContentDescription("Stop").performClick()
        rule.runOnIdle {
            assertEquals(1, stops)
            answer.complete("taken")
        }
        rule.runOnIdle {
            assertEquals(1, appends)
            assertEquals("mine\n\ntaken", field.draft.text)
        }
        // Once it is done, Stop works again.
        rule.onNodeWithContentDescription("Stop").performClick()
        rule.runOnIdle { assertEquals(2, stops) }
    }

    @Test fun reloadSignalShowsTextReturnedToAnotherField() {
        val reload = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val shown = field()
        val earlier = DraftField(KEY, store)
        rule.setContent {
            Composer(
                field = shown,
                busy = true,
                onSend = {},
                onStop = {},
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                reloadOn = reload,
            )
        }
        rule.runOnIdle {
            earlier.appendAfter("taken")
            reload.tryEmit(Unit)
        }
        rule.onNodeWithText("taken").assertIsDisplayed()
    }

    private fun holdStop() = rule.onNodeWithContentDescription("Stop").performTouchInput { longClick() }

    private fun stopActions() = rule.onNodeWithContentDescription("Stop")
        .fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }

    @Test fun holdingStopShowsStopAndEdit() {
        var stops = 0
        var edits = 0
        show(field(), onStop = { stops++ }, canRetract = true, onStopAndEdit = { edits++ })
        holdStop()
        rule.onNodeWithText("Stop and edit message").assertIsDisplayed().performClick()
        rule.onNodeWithText("Stop and edit message").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, edits)
            assertEquals(0, stops)
        }
    }

    @Test fun stopAndEditHiddenWithoutCanRetract() {
        show(field(), canRetract = false)
        holdStop()
        rule.onNodeWithText("Stop and edit message").assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<String>(), stopActions().map { it.label }) }
    }

    @Test fun stopAndEditIsATalkBackAction() {
        var edits = 0
        show(field(), canRetract = true, onStopAndEdit = { edits++ })
        rule.runOnIdle {
            val action = stopActions().single()
            assertEquals("Stop and edit message", action.label)
            action.action()
        }
        rule.runOnIdle { assertEquals(1, edits) }
    }

    @Test fun retractingTurnsButtonsOff() {
        val field = field(text = "later", files = listOf(PHOTO))
        show(field, retracting = true)
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed().assertIsNotEnabled()
        // Neither way of sending is offered while the message is being pulled back.
        rule.onNodeWithContentDescription("Send").assertDoesNotExist()
        rule.onNodeWithContentDescription("Queue message").assertDoesNotExist()
        rule.onNodeWithContentDescription("Attach").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Remove p0.jpg").assertIsNotEnabled()
        // A read-only field may offer no way to set its text at all.
        val typing = rule.onNodeWithText("later").fetchSemanticsNode().config.getOrNull(SemanticsActions.SetText)
        rule.runOnUiThread { typing?.action?.invoke(AnnotatedString("typed")) }
        rule.runOnIdle { assertEquals("later", field.draft.text) }
    }

    private fun holdQueueButton() =
        rule.onNodeWithContentDescription("Queue message").performTouchInput { longClick() }

    private fun customActions() = rule.onNodeWithContentDescription("Queue message")
        .fetchSemanticsNode().config.getOrElse(SemanticsActions.CustomActions) { emptyList() }

    @Test fun longPressShowsBothItems() {
        show(field(text = "later"))
        holdQueueButton()
        rule.onNodeWithText("Send when the reply ends").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithText("Steer now").assertIsDisplayed().assertIsEnabled()
        rule.runOnIdle { assertEquals(emptyList<Draft>(), enqueued) }
    }

    @Test fun sendWhenTheReplyEndsQueuesWithoutSteering() {
        val field = field(text = "later")
        show(field)
        holdQueueButton()
        rule.onNodeWithText("Send when the reply ends").performClick()
        rule.onNodeWithText("Send when the reply ends").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf("later"), enqueued.map { it.text })
            assertEquals(listOf(false), steers)
            assertEquals("", field.draft.text)
        }
    }

    @Test fun steerNowQueuesWithSteer() {
        val field = field(text = "  now  ")
        show(field)
        holdQueueButton()
        rule.onNodeWithText("Steer now").performClick()
        rule.onNodeWithText("Steer now").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf("now"), enqueued.map { it.text })
            assertEquals(listOf(true), steers)
            assertEquals(null, sent)
            assertEquals("", field.draft.text)
        }
    }

    @Test fun steerNowDisabledWithFile() {
        show(field(text = "later", files = listOf(PHOTO)))
        holdQueueButton()
        rule.onNodeWithText("Send when the reply ends").assertIsEnabled()
        rule.onNodeWithText("Steer now").assertIsNotEnabled()
        rule.runOnIdle { assertEquals(emptyList<String>(), customActions().map { it.label }) }
    }

    @Test fun steerCustomActionExists() {
        show(field(text = "now"))
        rule.runOnIdle {
            val action = customActions().single()
            assertEquals("Steer now", action.label)
            action.action()
        }
        rule.runOnIdle {
            assertEquals(listOf("now"), enqueued.map { it.text })
            assertEquals(listOf(true), steers)
        }
    }

    @Test fun roundIconButtonKeeps48dpWithLongClick() {
        var taps = 0
        var holds = 0
        rule.setContent {
            Box(Modifier.testTag("slot")) {
                RoundIconButton(
                    R.drawable.ic_arrow_up,
                    "Held",
                    onClick = { taps++ },
                    onLongClick = { holds++ },
                    onLongClickLabel = "Hold",
                )
            }
        }
        rule.onNodeWithTag("slot").assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        rule.onNodeWithContentDescription("Held")
            .assertTouchWidthIsEqualTo(48.dp)
            .assertTouchHeightIsEqualTo(48.dp)
            .performClick()
            .performTouchInput { longClick() }
        rule.runOnIdle {
            assertEquals(1, taps)
            assertEquals(1, holds)
        }
    }

    private companion object {
        const val KEY = "chat:t1"
        val PHOTO = AttachedFile("p0", "p0.jpg", "image/jpeg", 10)
    }
}

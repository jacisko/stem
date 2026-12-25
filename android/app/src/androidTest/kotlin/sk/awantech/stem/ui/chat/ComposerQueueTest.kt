package sk.awantech.stem.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft

@RunWith(AndroidJUnit4::class)
class ComposerQueueTest {
    @get:Rule val rule = createComposeRule()

    private val store = ComposerAttachTest.MemoryDrafts()

    /** Stands in for the session's scope. */
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val launch: (suspend () -> Unit) -> Unit = { work -> scope.launch { work() } }

    private val enqueued = mutableListOf<Draft>()
    private var enqueueAnswer = true
    private var returned = 0
    private var sent: Draft? = null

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
    ) {
        rule.setContent {
            Composer(
                field = field,
                busy = busy,
                onSend = { sent = it },
                onStop = onStop,
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
                canQueue = canQueue,
                hasThread = true,
                launch = launch,
                enqueue = { enqueued += it; enqueueAnswer },
                onDraftReturned = { returned++ },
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

    @Test fun queueButtonDisabledWithFiles() {
        show(field(text = "later", files = listOf(AttachedFile("p0", "p0.jpg", "image/jpeg", 10))))
        rule.onNodeWithContentDescription("Stop").assertIsDisplayed()
        rule.onNodeWithContentDescription("Queue message").assertIsNotEnabled()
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

    private companion object {
        const val KEY = "chat:t1"
    }
}

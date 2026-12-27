package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.R
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.ReplyNodes
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.ui.chat.MessageRow
import sk.awantech.stem.ui.chat.messageRows

@RunWith(AndroidJUnit4::class)
class ReplyViewTest {
    @get:Rule val rule = createComposeRule()

    private val quiz = "<Quiz topic=\"Rivers\">\n<Question prompt=\"Longest river?\">\n" +
        "<Choice>Nile</Choice>\n</Question>\n</Quiz>"
    private val context = ReplyContext(threadId = "t", isLatest = true, busy = false)

    private val resources get() = InstrumentationRegistry.getInstrumentation().targetContext.resources

    private val scopes = mutableListOf<CoroutineScope>()

    @After fun cancelScopes() = scopes.forEach { it.cancel() }

    @Test fun unknownTagDrawsItsContent() {
        rule.setContent { ReplyView(ReplyNodes.of("<Unknown>\n$quiz\n</Unknown>"), context) }
        rule.onNodeWithText("Rivers").assertIsDisplayed()
        rule.onNodeWithText("Longest river?").assertIsDisplayed()
        rule.onNodeWithText("Nile").assertIsDisplayed()
        rule.onNodeWithText("<Quiz", substring = true).assertDoesNotExist()
    }

    @Test fun factChangeShowsReadableText() {
        val fact = "<FactChange kind=\"retire\" text=\"The user works as a cloud engineer.\" reason=\"From a course intro.\" />"
        rule.setContent { ReplyView(ReplyNodes.of(fact), context) }
        rule.onNodeWithText("The user works as a cloud engineer.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Retired", substring = true).assertIsDisplayed()
        rule.onNodeWithText("<FactChange", substring = true).assertDoesNotExist()
    }

    @Test fun calloutStepsTabsCollapsibleDraw() {
        val reply = """
            <Callout type="warn">
            This **erases everything** on the drive.
            </Callout>

            <Steps>
            <Step>**Install.** Run it.</Step>
            <Step>**Pair.** Scan the code.</Step>
            </Steps>

            <Tabs>
            <Tab label="macOS">
            Drag Stem to Applications.
            </Tab>
            <Tab label="Linux">
            Install the deb.
            </Tab>
            </Tabs>

            <Collapsible title="Why it works">
            The cache keys on the content hash.
            </Collapsible>
        """.trimIndent()
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { ReplyView(ReplyNodes.of(reply), context) } }

        rule.onNodeWithText("This erases everything on the drive.").assertIsDisplayed()
        rule.onNodeWithText("<Callout", substring = true).assertDoesNotExist()
        rule.onNodeWithText("1").assertIsDisplayed()
        rule.onNodeWithText("2").assertIsDisplayed()
        rule.onNodeWithText("Install. Run it.").assertIsDisplayed()

        rule.onNodeWithText("macOS").assertIsSelected()
        rule.onNodeWithText("Drag Stem to Applications.").assertIsDisplayed()
        rule.onNodeWithText("Install the deb.").assertDoesNotExist()
        rule.onNodeWithText("Linux").performClick()
        rule.onNodeWithText("Install the deb.").assertIsDisplayed()
        rule.onNodeWithText("Drag Stem to Applications.").assertDoesNotExist()

        rule.onNodeWithText("The cache keys on the content hash.").assertDoesNotExist()
        rule.onNodeWithText("Why it works").performClick()
        rule.onNodeWithText("The cache keys on the content hash.").assertIsDisplayed()
    }

    @Test fun formInsideProseIsAnswerable() {
        val form = "<Form prompt=\"Trip\">\n<Field name=\"who\" label=\"Who comes?\" />\n</Form>"
        val reply = "<Callout>\n$form\n</Callout>\n\n<Collapsible title=\"More\">\n" +
            form.replace("Trip", "Later").replace("Who comes?", "Where to?") + "\n</Collapsible>"
        val store = MemoryDrafts()
        rule.setContent {
            val drafts = remember { LiveFormDrafts(store, CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()).also { scopes += it }) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ReplyView(ReplyNodes.of(reply), context.copy(formDrafts = drafts, messageKey = "turn-a"))
            }
        }
        rule.onNode(hasSetTextAction()).performTextInput("Ann")
        rule.onNodeWithText("Ann").assertIsDisplayed()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Where to?").assertIsDisplayed()
    }

    @Test fun tableStatsCompareDraw() {
        val reply = """
            <DataTable caption="Largest countries">
            ```json
            [{"Country":"Russia","Area":17098246},{"Country":"Canada","Area":9984670}]
            ```
            </DataTable>

            <Stats>
            ```json
            [{"label":"Revenue","value":8200,"previous":8900,"unit":"$"},{"label":"Tickets","value":42,"previous":42,"good":"neither"}]
            ```
            </Stats>

            <Compare recommend="SQLite">
            ```json
            [{"name":"SQLite","summary":"A file, zero ops","pros":["Nothing to run"],"cons":["One writer"]},{"name":"Postgres","summary":"A real server"}]
            ```
            </Compare>
        """.trimIndent()
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { ReplyView(ReplyNodes.of(reply), context) } }

        rule.onNodeWithText("Largest countries").assertIsDisplayed()
        rule.onNodeWithText("Country").assertIsDisplayed()
        rule.onNodeWithText("17098246").assertIsDisplayed()
        rule.onNodeWithText("Canada").assertIsDisplayed()

        rule.onNodeWithText("Revenue").assertIsDisplayed()
        rule.onNodeWithText("$8,200").assertIsDisplayed()
        rule.onNodeWithText("▼ −7.9%").assertIsDisplayed()
        rule.onNodeWithText("■ 0%").assertIsDisplayed()

        rule.onNodeWithText("SQLite").assertIsDisplayed()
        rule.onNodeWithText(resources.getString(R.string.compare_recommended)).assertIsDisplayed()
        rule.onNodeWithText("A file, zero ops").assertIsDisplayed()
        rule.onNodeWithText("Nothing to run").assertIsDisplayed()
        rule.onNodeWithText("One writer").assertIsDisplayed()
        rule.onNodeWithText("Postgres").assertIsDisplayed()
    }

    @Test fun chartAndTableToggle() {
        val chart = "<Chart type=\"bar\" title=\"Visitors by country\">\n```json\n" +
            "{\"columns\":[\"Country\",\"2025\",\"2026\"],\"rows\":[[\"SK\",120,180],[\"CZ\",90,140],[\"AT\",40,52]]}\n```\n</Chart>"
        rule.setContent { ReplyView(ReplyNodes.of(chart), context) }

        rule.onNodeWithText("Visitors by country").assertIsDisplayed()
        // Two series have a legend.
        rule.onNodeWithText("2025").assertIsDisplayed()
        rule.onNodeWithText("2026").assertIsDisplayed()

        // A finger on the middle column lists every series there; the selection follows the finger
        // and clears when it lifts.
        rule.onNodeWithTag(CHART_TAG).performTouchInput { down(center) }
        rule.onNodeWithTag(CHART_TOOLTIP_TAG).assertIsDisplayed()
        rule.onNodeWithText("90").assertIsDisplayed()
        rule.onNodeWithText("140").assertIsDisplayed()
        rule.onNodeWithTag(CHART_TAG).performTouchInput { moveTo(Offset(width * 0.9f, centerY)) }
        rule.onNodeWithText("40").assertIsDisplayed()
        rule.onNodeWithText("52").assertIsDisplayed()
        rule.onNodeWithText("90").assertDoesNotExist()
        rule.onNodeWithTag(CHART_TAG).performTouchInput { up() }
        rule.onNodeWithTag(CHART_TOOLTIP_TAG).assertDoesNotExist()

        // A tap does not leave a selection behind.
        rule.onNodeWithTag(CHART_TAG).performTouchInput { click(center) }
        rule.onNodeWithTag(CHART_TOOLTIP_TAG).assertDoesNotExist()

        rule.onNodeWithText(resources.getString(R.string.chart_show_table)).performClick()
        rule.onNodeWithText("Country").assertIsDisplayed()
        rule.onNodeWithText("SK").assertIsDisplayed()
        rule.onNodeWithText("180").assertIsDisplayed()
        rule.onNodeWithTag(CHART_TAG).assertDoesNotExist()

        rule.onNodeWithText(resources.getString(R.string.chart_show_chart)).performClick()
        rule.onNodeWithTag(CHART_TAG).assertIsDisplayed()
        rule.onNodeWithText("SK").assertDoesNotExist()
    }

    @Test fun everyChartKindDrawsAwkwardData() {
        // Nine series (one past the limit), 30 categories, gaps and negative values, in the chat list.
        val rows = (1..30).joinToString(",") { r ->
            "{\"day\":\"D$r\"," + (1..9).joinToString(",") { c -> "\"s$c\":" + if ((r + c) % 7 == 0) "null" else "${(r * c) % 13 - 4}" } + "}"
        }
        val kinds = listOf("line", "area", "bar", "stacked", "scatter", "donut")
        val messages = kinds.map { kind ->
            ChatMessage("m-$kind", "assistant", "<Chart type=\"$kind\" title=\"Kind $kind\">\n```json\n[$rows]\n```\n</Chart>")
        }
        lateinit var list: LazyListState
        rule.setContent {
            list = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), state = list) { messageRows(messages) { message -> MessageRow(message, context) {} } }
        }
        kinds.forEachIndexed { i, kind ->
            rule.runOnIdle { runBlocking { list.scrollToItem(i) } }
            rule.waitUntil { rule.onAllNodes(hasText("Kind $kind")).fetchSemanticsNodes().isNotEmpty() }
            if (kind == "donut") {
                rule.onNodeWithText(resources.getString(R.string.chart_total)).assertIsDisplayed()
            } else {
                rule.onAllNodes(hasTestTag(CHART_TAG)).onFirst().assertIsDisplayed()
            }
        }
        // The cap: eight series in the legend, the ninth left out.
        rule.runOnIdle { runBlocking { list.scrollToItem(0) } }
        rule.waitUntil { rule.onAllNodes(hasText("Kind line")).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasText("s8")).onFirst().assertExists()
        rule.onNodeWithText("s9").assertDoesNotExist()
    }

    @Test fun repeatedLabelsShareOneCategory() {
        val chart = "<Chart type=\"bar\">\n```json\n" +
            "[{\"m\":\"Jan\",\"v\":4},{\"m\":\"Feb\",\"v\":7},{\"m\":\"Jan\",\"v\":3}]\n```\n</Chart>"
        rule.setContent { ReplyView(ReplyNodes.of(chart), context) }
        // Two categories, so the right end is Feb; with each row at its own place it would be the second Jan.
        rule.onNodeWithTag(CHART_TAG).performTouchInput { down(Offset(width * 0.9f, centerY)) }
        rule.onNodeWithTag(CHART_TOOLTIP_TAG).assertIsDisplayed()
        rule.onNodeWithText("Feb").assertIsDisplayed()
        rule.onNodeWithText("7").assertIsDisplayed()
        rule.onNodeWithText("Jan").assertDoesNotExist()
        rule.onNodeWithText("3").assertDoesNotExist()
        rule.onNodeWithTag(CHART_TAG).performTouchInput { up() }
    }

    @Test fun verticalDragOnChartScrollsTheChat() {
        val chart = "<Chart type=\"line\">\n```json\n[{\"m\":\"Jan\",\"v\":1},{\"m\":\"Feb\",\"v\":3}]\n```\n</Chart>"
        val messages = listOf(ChatMessage("m", "assistant", chart)) +
            (1..20).map { ChatMessage("f$it", "assistant", "Filler $it\n\nMore words to make the list long.") }
        lateinit var list: LazyListState
        rule.setContent {
            list = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), state = list) { messageRows(messages) { message -> MessageRow(message, context) {} } }
        }
        rule.waitUntil { rule.onAllNodes(hasTestTag(CHART_TAG)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(CHART_TAG).performTouchInput { swipeUp(startY = bottom * 0.9f, endY = top) }
        rule.runOnIdle { assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) }
        rule.onNodeWithTag(CHART_TOOLTIP_TAG).assertDoesNotExist()
    }

    @Test fun longPressOnChartDoesNotSelect() {
        val felt = mutableListOf<HapticFeedbackType>()
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }
        val chart = "<Chart type=\"line\">\n```json\n[{\"m\":\"Jan\",\"v\":1},{\"m\":\"Feb\",\"v\":3}]\n```\n</Chart>"
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                MessageRow(ChatMessage("m", "assistant", "Plain words\n\n$chart"), context) {}
            }
        }
        rule.waitUntil { rule.onAllNodes(hasTestTag(CHART_TAG)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(CHART_TAG).performTouchInput { longClick() }
        rule.runOnIdle { assertEquals(emptyList<HapticFeedbackType>(), felt) }
    }

    @Test fun streamingChartShowsCompleteRows() {
        val start = "<Chart type=\"line\" title=\"Bills\">\n```json\n[{\"month\":\"Jan\",\"power\":92},"
        var text by mutableStateOf("<Chart type=\"line\" title=\"Bills\">\n```json\n[{\"month\":")
        rule.setContent { ReplyView(ReplyNodes.of(text), context) }
        rule.onNodeWithText(resources.getString(R.string.chart_loading)).assertIsDisplayed()

        rule.runOnIdle { text = start + "{\"month\":\"Feb\",\"power\":88},{\"month\":\"Mar\",\"pow" }
        rule.onNodeWithText("Bills").assertIsDisplayed()
        rule.onNodeWithTag(CHART_TAG).assertIsDisplayed()
        rule.onNodeWithText(resources.getString(R.string.chart_show_table)).performClick()
        rule.onNodeWithText("Jan").assertIsDisplayed()
        rule.onNodeWithText("Feb").assertIsDisplayed()
        rule.onNodeWithText("Mar").assertDoesNotExist()

        // Closed without a readable row: said so, not drawn as loading.
        rule.runOnIdle { text = "<Chart type=\"line\">\n```json\nnot json\n```\n</Chart>" }
        rule.onNodeWithText(resources.getString(R.string.chart_unreadable)).assertIsDisplayed()
    }

    @Test fun tabStateSurvivesScrollAndRotation() {
        val tabs = "<Tabs>\n<Tab label=\"macOS\">\nDrag it.\n</Tab>\n<Tab label=\"Linux\">\nInstall the deb.\n</Tab>\n</Tabs>"
        val messages = listOf(ChatMessage("m0", "assistant", tabs)) +
            (1..30).map { ChatMessage("m$it", "assistant", "Filler $it") }
        lateinit var list: LazyListState
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            list = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), state = list) { messageRows(messages) { message -> MessageRow(message, context) {} } }
        }
        rule.waitUntil { rule.onAllNodes(hasText("Linux")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Linux").performClick()
        rule.onNodeWithText("Install the deb.").assertIsDisplayed()

        // Far enough that the row leaves the list's composition.
        rule.runOnIdle { runBlocking { list.scrollToItem(30) } }
        rule.onNodeWithText("Linux").assertDoesNotExist()
        rule.runOnIdle { runBlocking { list.scrollToItem(0) } }
        rule.waitUntil { rule.onAllNodes(hasText("Install the deb.")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Drag it.").assertDoesNotExist()

        // A rotation, or Android ending the app, restores the screen from its saved state.
        restoration.emulateSavedInstanceStateRestore()
        rule.waitUntil { rule.onAllNodes(hasText("Install the deb.")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Linux").assertIsSelected()
        rule.onNodeWithText("Drag it.").assertDoesNotExist()
    }

    @Test fun longPressOnComponentDoesNotSelect() {
        val felt = mutableListOf<HapticFeedbackType>()
        val haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                MessageRow(ChatMessage("m", "assistant", "Plain words\n\n$quiz"), context) {}
            }
        }
        rule.waitUntil { rule.onAllNodes(hasText("Longest river?")).fetchSemanticsNodes().isNotEmpty() }

        rule.onNodeWithText("Longest river?").performTouchInput { longClick() }
        rule.runOnIdle { assertEquals(emptyList<HapticFeedbackType>(), felt) }

        // Selecting is felt, so the same press on the reply's prose proves the one above could have been.
        rule.onNodeWithText("Plain words").performTouchInput { longClick() }
        rule.runOnIdle { assertEquals(true, felt.isNotEmpty()) }
    }

    @Test fun rowKeysStayUniqueAcrossReload() {
        val activity = listOf("i1", "i2").map { ActivityItem(id = it, kind = "tool", type = "webSearch", status = "done") }
        // Live messages name the turn by the sender's id; history moves it to runtimeTurnId.
        fun turn(askedId: String, replyId: String, turnId: String) = listOf(
            ChatMessage(askedId, "user", "Question", turnId = turnId, runtimeTurnId = "a"),
            ChatMessage(replyId, "assistant", "Answer", turnId = turnId, runtimeTurnId = "a", activity = activity),
        )
        var messages by mutableStateOf(turn("local-a", "assistant-a", "a"))
        rule.setContent {
            LazyColumn { messageRows(messages) { message -> MessageRow(message, context) {} } }
        }
        rule.onNode(hasStateDescription(resources.getString(R.string.collapsed))).performClick()

        rule.runOnIdle { messages = turn("e1", "assistant-a", "e1") }

        // The opened steps stay open only if the row outlived the change.
        rule.onNode(hasStateDescription(resources.getString(R.string.expanded))).assertIsDisplayed()
        rule.onNodeWithText("Question").assertIsDisplayed()
        rule.onNodeWithText("Answer").assertIsDisplayed()
    }
}

private class MemoryDrafts : FormDraftStore {
    private val drafts = mutableMapOf<String, FormDraft>()
    override var generation = 0
        private set

    override fun load(key: String) = drafts[key]

    override fun save(key: String, draft: FormDraft) {
        if (key.isNotEmpty()) drafts[key] = draft
    }

    override fun clear() {
        drafts.clear()
        generation++
    }
}

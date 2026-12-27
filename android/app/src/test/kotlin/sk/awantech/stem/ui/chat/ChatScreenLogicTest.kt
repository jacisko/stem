package sk.awantech.stem.ui.chat

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.R
import sk.awantech.stem.attach.RefuseReason
import sk.awantech.stem.core.chat.ActivityLabel
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.ReplyNodes
import sk.awantech.stem.core.mdx.activeForm
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.core.wire.InstructionsProposal
import sk.awantech.stem.core.wire.McpAdminProposal
import sk.awantech.stem.core.wire.SkillProposal
import sk.awantech.stem.core.wire.StartTurnResult

class ChatScreenLogicTest {
    private fun sending(turn: String, thread: String?, replaces: String? = null) =
        SendStatus.Sending(turn, "text", thread, replaces)

    private fun accepted(turn: String, thread: String?) =
        SendStatus.Accepted(turn, "text", thread, StartTurnResult(thread, turn))

    private fun message(id: String, role: String, turn: String?, runtime: String? = null) =
        ChatMessage(id, role, "text", turnId = turn, runtimeTurnId = runtime)

    @Test fun rowKeysStayUniqueAcrossReload() {
        val local = listOf(message("local-a", "user", "a"), message("assistant-a", "assistant", "a"))
        val history = listOf(message("m1", "user", "a"), message("m2", "assistant", "a"))
        assertEquals(rowKeys(local), rowKeys(history))
        assertEquals(2, rowKeys(history).toSet().size)
    }

    @Test fun rowKeysHoldWhenHistoryNamesTheTurnByAnotherId() {
        // The server's history puts its own entry id in turnId and keeps the sender's in runtimeTurnId.
        val live = listOf(message("local-a", "user", "a", "a"), message("assistant-a", "assistant", "a", "a"))
        val history = listOf(message("e1", "user", "e1", "a"), message("assistant-a", "assistant", "e1", "a"))
        assertEquals(rowKeys(live), rowKeys(history))
    }

    @Test fun messagesThatShareATurnOrHaveNoneGetKeysOfTheirOwn() {
        val messages = listOf(
            message("m1", "assistant", "a"),
            message("m2", "assistant", "a"),
            message("m3", "system", null),
            message("m4", "system", null),
        )
        assertEquals(4, rowKeys(messages).toSet().size)
        assertEquals(listOf("m3", "m4"), rowKeys(messages).drop(2))
    }

    @Test fun theLatestReplyIsTheLastOneOfASettledChat() {
        val asked = message("m1", "user", "a")
        val replied = message("m2", "assistant", "a")
        val notice = message("m3", "system", "a")
        assertEquals("m2", latestReplyId(listOf(asked, replied, notice), busy = false))
        assertNull(latestReplyId(listOf(asked, replied), busy = true))
        assertNull(latestReplyId(listOf(replied, asked), busy = false))
        assertNull(latestReplyId(emptyList(), busy = false))
    }

    @Test fun noticesAreThoseOfThisChat() {
        val sends = listOf(sending("a", "t1"), sending("b", "t2"), sending("c", null), accepted("d", "t1"))
        assertEquals(listOf("a"), noticesFor(sends, "t1", emptyList()).map { it.turnId })
    }

    @Test fun aNewChatShowsTheSendsThatHaveNoChatAndItsOwn() {
        val sends = listOf(
            sending("a", "t1"),
            sending("c", null),
            SendStatus.AskUser("b", "text", "t2", AskReason.Interrupted),
            sending("e", "t3", replaces = "f"),
        )
        assertEquals(listOf("c", "b", "e"), noticesFor(sends, null, listOf("b", "f")).map { it.turnId })
    }

    @Test fun aNewChatLearnsItsThreadFromItsAcceptedSend() {
        val sends = listOf(accepted("x", "t9"), accepted("a", "t1"))
        assertEquals("t1", acceptedThread(sends, listOf("a")))
        assertNull(acceptedThread(sends, listOf("b")))
        assertNull(acceptedThread(listOf(sending("a", "t1")), listOf("a")))
    }

    @Test fun followsOnlyNearTheEnd() {
        assertTrue(nearEnd(lastIndex = 9, lastBottom = 1080, total = 10, viewportEnd = 1000, slack = 80))
        assertFalse(nearEnd(lastIndex = 9, lastBottom = 1081, total = 10, viewportEnd = 1000, slack = 80))
        assertTrue(nearEnd(lastIndex = 8, lastBottom = 1000, total = 10, viewportEnd = 1000, slack = 80))
        assertFalse(nearEnd(lastIndex = 5, lastBottom = 990, total = 10, viewportEnd = 1000, slack = 80))
        assertTrue(nearEnd(lastIndex = -1, lastBottom = 0, total = 0, viewportEnd = 1000, slack = 80))
    }

    @Test fun theSendingRowIsNotShownTwice() {
        assertTrue(showActivity(busy = true, label = ActivityLabel.Thinking, notices = listOf(sending("a", "t1"))))
        assertFalse(showActivity(busy = true, label = ActivityLabel.Sending, notices = listOf(sending("a", "t1"))))
        assertTrue(showActivity(busy = true, label = ActivityLabel.Sending, notices = emptyList()))
        assertFalse(showActivity(busy = false, label = null, notices = emptyList()))
        assertFalse(showActivity(busy = true, label = null, notices = listOf(sending("a", "t1"))))
    }

    @Test fun queueHeaderFollowsTheIosWording() {
        assertEquals(R.string.queue_steering, queueHeader(waiting = 0, busy = true))
        assertEquals(R.string.queue_held, queueHeader(waiting = 2, busy = false))
        assertEquals(R.string.queue_one, queueHeader(waiting = 1, busy = true))
        assertNull(queueHeader(waiting = 3, busy = true))
    }

    private val approvalId = JsonPrimitive(1)
    private fun exec(device: String?) =
        Approval.Exec(ExecApprovalRequest("1", "t1", "ls", "/tmp", emptyList(), deviceLabel = device))
    private fun mcp(action: String) = Approval.Mcp(McpAdminProposal(approvalId, "t", action))
    private fun instructions(action: String) = Approval.Instructions(InstructionsProposal(approvalId, "t", action, "x"))
    private fun skill(patch: Boolean) = Approval.Skill(SkillProposal(approvalId, "t", "n", "d", "b", patch))

    @Test fun approvalTitles() {
        assertEquals(R.string.approval_run to null, approvalTitle(exec(null)))
        assertEquals(R.string.approval_run_on to "Mac", approvalTitle(exec("Mac")))
        assertEquals(R.string.approval_mcp_add to null, approvalTitle(mcp("add")))
        assertEquals(R.string.approval_mcp_remove to null, approvalTitle(mcp("remove")))
        assertEquals(R.string.approval_mcp_remove to null, approvalTitle(mcp("edit")))
        assertEquals(R.string.approval_instructions_clear to null, approvalTitle(instructions("clear")))
        assertEquals(R.string.approval_instructions_replace to null, approvalTitle(instructions("replace")))
        assertEquals(R.string.approval_instructions_add to null, approvalTitle(instructions("append")))
        assertEquals(R.string.approval_skill_update to "n", approvalTitle(skill(true)))
        assertEquals(R.string.approval_skill_save to "n", approvalTitle(skill(false)))
    }

    @Test fun answersHereOnlyForAnswerableKinds() {
        assertFalse(answersHere(mcp("edit")))
        assertTrue(answersHere(mcp("add")))
        assertTrue(answersHere(mcp("remove")))
        assertTrue(answersHere(exec(null)))
        assertTrue(answersHere(instructions("append")))
        assertTrue(answersHere(skill(false)))
    }

    @Test fun meteredAsksOnlyAboveTwentyMegabytes() {
        val limit = 20L * 1024 * 1024
        assertFalse(asksMetered(limit, metered = true))
        assertTrue(asksMetered(limit + 1, metered = true))
        assertFalse(asksMetered(limit + 1, metered = false))
    }

    @Test fun sizeRoundsUpToWholeMegabytes() {
        val mb = 1024L * 1024
        assertEquals(21, wholeMegabytes(20 * mb + 1))
        assertEquals(45, wholeMegabytes(45 * mb))
    }

    @Test fun everyRefusalHasItsWords() {
        assertEquals(R.string.attach_not_supported, refusalWords(RefuseReason.NotSupported))
        assertEquals(R.string.attach_too_large, refusalWords(RefuseReason.TooLarge))
        assertEquals(R.string.attach_unreadable, refusalWords(RefuseReason.Unreadable))
    }

    @Test fun formsInChatKeepChatAndReplyOrder() {
        fun form(prompt: String) = "<Form prompt=\"$prompt\">\n<Field name=\"f\" label=\"F\" />\n</Form>"
        val messages = listOf(
            ChatMessage("m1", "assistant", form("A") + "\n\n<Callout>\n" + form("B") + "\n</Callout>", turnId = "t-a"),
            ChatMessage("m2", "user", form("Typed by the user")),
            ChatMessage("m3", "assistant", form("C")),
        )
        val forms = formsInChat("th", messages) { ReplyNodes.of(it.content) }
        assertEquals(listOf("A", "B", "C"), forms.map { it.form.spec.prompt })
        assertEquals(listOf(0, 0, 2), forms.map { it.row })
        // A reply is known by its turn id, or by its id without one.
        assertEquals("chat:th:t-a|A|f", forms[0].form.draftKey)
        assertEquals("chat:th:m3|C|f", forms[2].form.draftKey)
    }

    @Test fun sentFormStaysSentWhenReloadChangesTurnId() {
        val form = "<Form prompt=\"Trip\">\n<Field name=\"f\" label=\"F\" />\n</Form>"
        val live = listOf(ChatMessage("assistant-a", "assistant", form, turnId = "a", runtimeTurnId = "a"))
        val reloaded = listOf(ChatMessage("e2", "assistant", form, turnId = "e1", runtimeTurnId = "a"))
        val sentKey = formsInChat("th", live) { ReplyNodes.of(it.content) }.single().form.draftKey
        val drafts = mapOf(sentKey to FormDraft(mapOf("f" to listOf("x")), sent = true))

        val after = formsInChat("th", reloaded) { ReplyNodes.of(it.content) }
        assertEquals(sentKey, after.single().form.draftKey)
        assertNull(activeForm(after.map { it.form }) { drafts[it] })
    }

    @Test fun formsInAClosedCollapsibleOrALaterTabWaitUntilShown() {
        fun form(prompt: String) = "<Form prompt=\"$prompt\">\n<Field name=\"f\" label=\"F\" />\n</Form>"
        val content = form("Open") +
            "\n\n<Collapsible title=\"More\">\n<Callout>\n" + form("Folded") + "\n</Callout>\n</Collapsible>" +
            "\n\n<Tabs>\n<Tab label=\"One\">\n" + form("First tab") + "\n</Tab>\n" +
            "<Tab label=\"Two\">\n" + form("Second tab") + "\n</Tab>\n</Tabs>"
        val forms = formsInChat("th", listOf(ChatMessage("m1", "assistant", content, turnId = "t"))) {
            ReplyNodes.of(it.content)
        }
        assertEquals(listOf("Open", "Folded", "First tab", "Second tab"), forms.map { it.form.spec.prompt })
        assertEquals(listOf(false, true, false, true), forms.map { it.folded })

        assertEquals(listOf("Open", "First tab"), barForms(forms, emptySet()).map { it.form.spec.prompt })
        // Once drawn, a form stays with the bar, also after its section is closed again.
        assertEquals(
            listOf("Open", "First tab", "Second tab"),
            barForms(forms, setOf(forms[3].form.draftKey)).map { it.form.spec.prompt },
        )
    }

    private fun summary(title: String) =
        ChatSummary("t1", title, preview = "", createdAt = 1.0, updatedAt = 1.0)

    @Test fun titleNewChat() {
        assertEquals(R.string.new_chat_title to null, chatTitle(row = null, threadId = null, draftPrivate = false))
    }

    @Test fun titleNewPrivateChat() {
        assertEquals(R.string.new_private_chat_title to null, chatTitle(row = null, threadId = null, draftPrivate = true))
    }

    @Test fun titleExistingChat() {
        assertEquals("Trip", chatTitle(summary("Trip"), "t1", draftPrivate = false).second)
        // A listed chat without a title is a new one; a chat not listed yet has only the general word.
        assertEquals(R.string.new_chat_title to null, chatTitle(summary(""), "t1", draftPrivate = false))
        assertEquals(R.string.chat_title to null, chatTitle(null, "t1", draftPrivate = true))
    }

    @Test fun barAnswersTheFormShownLastInTheNewestReply() {
        fun form(prompt: String) = "<Form prompt=\"$prompt\">\n<Field name=\"f\" label=\"F\" />\n</Form>"
        val folded = "<Collapsible title=\"More\">\n" + form("Folded") + "\n</Collapsible>" +
            "\n\n<Tabs>\n<Tab label=\"One\">\nNothing.\n</Tab>\n<Tab label=\"Two\">\n" + form("Tabbed") + "\n</Tab>\n</Tabs>"
        val messages = listOf(
            ChatMessage("m1", "assistant", form("Old"), turnId = "a"),
            ChatMessage("m2", "assistant", folded, turnId = "b"),
        )
        val forms = formsInChat("th", messages) { ReplyNodes.of(it.content) }
        val (old, collapsible, tabbed) = forms.map { it.form.draftKey }
        fun active(vararg shown: String) =
            activeForm(barForms(forms, linkedSetOf(*shown)).map { it.form }) { null }?.spec?.prompt

        assertEquals("Folded", active(tabbed, collapsible))
        assertEquals("Tabbed", active(collapsible, tabbed))
        // A newer reply's form wins over one of an older reply that was shown after it.
        assertEquals("Folded", active(collapsible, old))
    }
}

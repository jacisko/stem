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
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendStatus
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

    private fun exec(device: String?) =
        Approval.Exec(ExecApprovalRequest("1", "t1", "ls", "/tmp", emptyList(), deviceLabel = device))

    @Test fun approvalTitles() {
        val id = JsonPrimitive(1)
        fun mcp(action: String) = Approval.Mcp(McpAdminProposal(id, "t", action))
        fun instructions(action: String) = Approval.Instructions(InstructionsProposal(id, "t", action, "x"))
        fun skill(patch: Boolean) = Approval.Skill(SkillProposal(id, "t", "n", "d", "b", patch))

        assertEquals(R.string.approval_run to null, approvalTitle(exec(null)))
        assertEquals(R.string.approval_run_on to "Mac", approvalTitle(exec("Mac")))
        assertEquals(R.string.approval_mcp_add to null, approvalTitle(mcp("add")))
        assertEquals(R.string.approval_mcp_remove to null, approvalTitle(mcp("remove")))
        assertEquals(R.string.approval_instructions_clear to null, approvalTitle(instructions("clear")))
        assertEquals(R.string.approval_instructions_replace to null, approvalTitle(instructions("replace")))
        assertEquals(R.string.approval_instructions_add to null, approvalTitle(instructions("append")))
        assertEquals(R.string.approval_skill_update to "n", approvalTitle(skill(true)))
        assertEquals(R.string.approval_skill_save to "n", approvalTitle(skill(false)))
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
}

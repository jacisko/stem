package sk.awantech.stem.ui.chat

import androidx.annotation.StringRes
import sk.awantech.stem.R
import sk.awantech.stem.attach.RefuseReason
import sk.awantech.stem.core.attach.AttachmentLimits
import sk.awantech.stem.core.chat.ActivityLabel
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.send.SendStatus

// What the chat screen and its parts work out, apart from drawing it.

private fun SendStatus.startedBy(turns: Collection<String>): Boolean = turnId in turns || replaces in turns

/**
 * The open sends to show under a chat: those of its thread, and those this
 * screen [started]. A new chat (null) also shows every send that has no thread
 * yet, since no other screen can reach them.
 */
internal fun noticesFor(sends: List<SendStatus>, threadId: String?, started: List<String>): List<SendStatus> =
    sends.filter { it !is SendStatus.Accepted && (it.threadId == threadId || it.startedBy(started)) }

/** The chat a send of this screen made, once the server has taken it. */
internal fun acceptedThread(sends: List<SendStatus>, started: List<String>): String? =
    sends.firstNotNullOfOrNull { send -> send.takeIf { it is SendStatus.Accepted && it.startedBy(started) }?.threadId }

/** Whether the list is close enough to its end to keep following what arrives there. */
internal fun nearEnd(lastIndex: Int, lastBottom: Int, total: Int, viewportEnd: Int, slack: Int): Boolean =
    total == 0 || (lastIndex >= total - 2 && lastBottom - viewportEnd <= slack)

/** The live row under the chat, left out while a send notice already says the same. */
internal fun showActivity(busy: Boolean, label: ActivityLabel?, notices: List<SendStatus>): Boolean = busy &&
    !(label == ActivityLabel.Sending && notices.any { it is SendStatus.Sending }) &&
    // A chat opened again while its send is on its way has nothing to add to the notice.
    !(label == null && notices.any { it is SendStatus.Sending || it is SendStatus.Checking })

/** The line over the queued messages; null when it has to name their number. */
@StringRes
internal fun queueHeader(waiting: Int, busy: Boolean): Int? = when {
    waiting == 0 -> R.string.queue_steering
    !busy -> R.string.queue_held
    waiting == 1 -> R.string.queue_one
    else -> null
}

/** The card's title and the name that goes into it, if it takes one. */
internal fun approvalTitle(approval: Approval): Pair<Int, String?> = when (approval) {
    is Approval.Exec -> approval.request.deviceLabel
        ?.let { R.string.approval_run_on to it }
        ?: (R.string.approval_run to null)
    is Approval.Mcp ->
        (if (approval.proposal.action == "add") R.string.approval_mcp_add else R.string.approval_mcp_remove) to null
    is Approval.Instructions -> when (approval.proposal.action) {
        "clear" -> R.string.approval_instructions_clear
        "replace" -> R.string.approval_instructions_replace
        else -> R.string.approval_instructions_add
    } to null
    is Approval.Skill ->
        (if (approval.proposal.isPatch) R.string.approval_skill_update else R.string.approval_skill_save) to
            approval.proposal.name
}

/** Whether a send of [bytes] still to upload asks first; automatic retries never ask. */
internal fun asksMetered(bytes: Long, metered: Boolean): Boolean = metered && bytes > AttachmentLimits.METERED_ASK_BYTES

/** Rounded up, so that a size just over the limit never reads as the limit itself. */
internal fun wholeMegabytes(bytes: Long): Int = ((bytes + MEGABYTE - 1) / MEGABYTE).toInt()

private const val MEGABYTE = 1024L * 1024

@StringRes
internal fun refusalWords(reason: RefuseReason): Int = when (reason) {
    RefuseReason.NotSupported -> R.string.attach_not_supported
    RefuseReason.TooLarge -> R.string.attach_too_large
    RefuseReason.Unreadable -> R.string.attach_unreadable
}

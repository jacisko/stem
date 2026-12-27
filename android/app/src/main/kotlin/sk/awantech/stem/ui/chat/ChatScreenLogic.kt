package sk.awantech.stem.ui.chat

import androidx.annotation.StringRes
import sk.awantech.stem.R
import sk.awantech.stem.attach.RefuseReason
import sk.awantech.stem.core.attach.AttachmentLimits
import sk.awantech.stem.core.chat.ActivityLabel
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.core.mdx.FormInMessage
import sk.awantech.stem.core.mdx.ReplyNode
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatSummary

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

/**
 * One list key for each message, unique in the list, so a row keeps its saved state when the history
 * reload replaces a local message with the server's. That reload may give the turn another [ChatMessage.turnId];
 * the sender's id then stays in [ChatMessage.runtimeTurnId]. Several messages share a turn, so the
 * role and the order within the turn tell them apart.
 */
internal fun rowKeys(messages: List<ChatMessage>): List<String> {
    val seen = mutableMapOf<String, Int>()
    return messages.map { message ->
        val turn = stableTurnId(message) ?: return@map message.id
        val row = "${message.role}:$turn"
        val nth = seen.getOrDefault(row, 0)
        seen[row] = nth + 1
        "$row:$nth"
    }
}

/**
 * The message's turn as it stays across the history reload: the server may give the turn another
 * [ChatMessage.turnId] then, while [ChatMessage.runtimeTurnId] keeps the sender's id.
 */
private fun stableTurnId(message: ChatMessage): String? = message.runtimeTurnId ?: message.turnId

/**
 * What a reply's state is kept under, so that a sent form stays sent when the history reload
 * replaces the message: its stable turn id, or its id without a turn.
 */
internal fun stableMessageId(message: ChatMessage): String = stableTurnId(message) ?: message.id

/** The reply that ends a settled chat, the one place suggested replies show; null while one runs. */
internal fun latestReplyId(messages: List<ChatMessage>, busy: Boolean): String? =
    if (busy) null else messages.lastOrNull { it.role != "system" }?.takeIf { it.role != "user" }?.id

/**
 * A form of the chat and the index of its message. A [folded] form sits in a Collapsible, which
 * starts closed, or in a Tab other than the first, so the reply does not show it until opened.
 */
internal data class ChatForm(val row: Int, val form: FormInMessage, val folded: Boolean)

/**
 * The forms of the replies in [messages], in chat order and, within a reply, in the order they are
 * written. [nodesOf] gives a reply's parsed nodes. A form's message is known by [stableMessageId].
 */
internal fun formsInChat(
    threadId: String,
    messages: List<ChatMessage>,
    nodesOf: (ChatMessage) -> List<ReplyNode>,
): List<ChatForm> = messages.withIndex().flatMap { (row, message) ->
    if (message.role == "user" || message.role == "system") return@flatMap emptyList()
    val key = stableMessageId(message)
    forms(nodesOf(message), folded = false).map { (spec, folded) -> ChatForm(row, FormInMessage(threadId, key, spec), folded) }
}

private fun forms(nodes: List<ReplyNode>, folded: Boolean): List<Pair<ComponentSpec.Form, Boolean>> = nodes.flatMap { node ->
    when (val spec = (node as? ReplyNode.Component)?.spec) {
        is ComponentSpec.Form -> listOf(spec to folded)
        is ComponentSpec.Callout -> forms(spec.children, folded)
        is ComponentSpec.Steps -> forms(spec.children, folded)
        is ComponentSpec.Tabs -> spec.tabs.withIndex().flatMap { (i, tab) -> forms(tab.children, folded || i > 0) }
        is ComponentSpec.Collapsible -> forms(spec.children, folded = true)
        is ComponentSpec.Children -> forms(spec.children, folded)
        else -> emptyList()
    }
}

/**
 * The forms the answer bar can answer: each one a reply shows as it draws, and each folded one
 * that has been drawn since, by [FormInMessage.draftKey] in [shown]. A form joins the bar once the
 * user could see it, and stays when its section is closed again.
 *
 * [shown] iterates in the order the forms were first drawn. The result is in the order
 * [sk.awantech.stem.core.mdx.activeForm] needs: replies in chat order and, within a reply, the form
 * first drawn last at the end, ahead of which those not drawn yet keep their written order.
 */
internal fun barForms(forms: List<ChatForm>, shown: Set<String>): List<ChatForm> =
    forms.filter { !it.folded || it.form.draftKey in shown }
        .sortedWith(compareBy({ it.row }, { shown.indexOf(it.form.draftKey) }))

/** Whether the list is close enough to its end to keep following what arrives there. */
internal fun nearEnd(lastIndex: Int, lastBottom: Int, total: Int, viewportEnd: Int, slack: Int): Boolean =
    total == 0 || (lastIndex >= total - 2 && lastBottom - viewportEnd <= slack)

/** The live row under the chat, left out while a send notice already says the same. */
internal fun showActivity(busy: Boolean, label: ActivityLabel?, notices: List<SendStatus>): Boolean = busy &&
    !(label == ActivityLabel.Sending && notices.any { it is SendStatus.Sending }) &&
    // A chat opened again while its send is on its way has nothing to add to the notice.
    !(label == null && notices.any { it is SendStatus.Sending || it is SendStatus.Checking })

/**
 * The chat's header: the title it is listed under, which goes first, and the words to use without
 * one. A listed chat without a title is a new one.
 */
internal fun chatTitle(row: ChatSummary?, threadId: String?, draftPrivate: Boolean): Pair<Int, String?> {
    val words = when {
        threadId == null && draftPrivate -> R.string.new_private_chat_title
        row != null || threadId == null -> R.string.new_chat_title
        else -> R.string.chat_title
    }
    return words to row?.displayTitle
}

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

/** Whether this device can answer the card; an MCP server edit can only be answered on another device. */
internal fun answersHere(approval: Approval): Boolean =
    approval !is Approval.Mcp || approval.proposal.action == "add" || approval.proposal.action == "remove"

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

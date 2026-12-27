package sk.awantech.stem.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.ActivityLabel
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.TurnNotice

/** A string resource and what goes into it: how the kinds `core` reports read on screen. */
internal data class Words(@StringRes val res: Int, val args: List<Any> = emptyList()) {
    fun text(resources: Resources): String =
        if (args.isEmpty()) resources.getString(res) else resources.getString(res, *args.toTypedArray())
}

@Composable
internal fun Words.text(): String = text(LocalResources.current)

/** Text that is not the app's own, such as the server's words, as it is. */
private fun verbatim(text: String) = Words(R.string.verbatim, listOf(text))

internal fun problemWords(problem: Problem): Words = when (problem) {
    is Problem.Server -> verbatim(problem.message)
    is Problem.Unreachable -> Words(R.string.error_unreachable, listOf(problem.detail))
    is Problem.Status -> Words(R.string.error_status, listOf(problem.what, problem.status))
    is Problem.BadAnswer -> Words(R.string.error_bad_answer, listOf(problem.what))
    Problem.Unauthorized -> Words(R.string.error_unauthorized)
    Problem.NotUrl -> Words(R.string.error_not_url)
    Problem.NotHttps -> Words(R.string.error_not_https)
    Problem.ApprovalExpired -> Words(R.string.error_approval_expired)
    Problem.PairingNotSaved -> Words(R.string.pair_save_failed)
    Problem.SteerRefused -> Words(R.string.error_steer_refused)
    Problem.QueuedAlreadySent -> Words(R.string.error_queued_already_sent)
    Problem.QueuedFilesNotReturned -> Words(R.string.error_queued_files_not_returned)
    Problem.NotSavedOnPhone -> Words(R.string.action_not_saved)
    Problem.FolderNotFound -> Words(R.string.error_folder_not_found)
    Problem.ImageTooLarge -> Words(R.string.error_image_too_large)
    Problem.NotAnImage -> Words(R.string.error_not_an_image)
}

/** While pairing, a server that does not answer is most likely Tailscale being off. */
internal fun pairingWords(problem: Problem): Words =
    if (problem is Problem.Unreachable) Words(R.string.pair_unreachable) else problemWords(problem)

internal fun noticeWords(notice: TurnNotice): Words = when (notice) {
    TurnNotice.Interrupted -> Words(R.string.reply_interrupted)
    is TurnNotice.Failed -> notice.error
        ?.let { Words(R.string.reply_failed_because, listOf(it)) }
        ?: Words(R.string.reply_failed)
}

internal fun labelWords(label: ActivityLabel): Words = when (label) {
    ActivityLabel.Thinking -> Words(R.string.activity_thinking)
    ActivityLabel.Sending -> Words(R.string.send_sending)
    is ActivityLabel.Step -> activityWords(label.item)
}

/** The one-line text for a step the assistant took during a reply. */
internal fun activityWords(item: ActivityItem): Words {
    val detail = item.detail
    return when (item.type) {
        "webSearch" -> detail?.let { Words(R.string.activity_searching, listOf(it)) }
            ?: Words(R.string.activity_searching_web)
        "commandExecution" -> detail?.let { Words(R.string.activity_running, listOf(it)) }
            ?: Words(R.string.activity_running_command)
        "fileChange" -> Words(R.string.activity_editing_files)
        "codingAgent" -> detail?.let(::verbatim) ?: Words(R.string.activity_coding_agent)
        "compaction" -> Words(R.string.activity_condensed)
        else -> {
            val name = (item.name ?: item.type).replace('_', ' ')
            verbatim(if (detail.isNullOrEmpty()) name else "$name · $detail")
        }
    }
}

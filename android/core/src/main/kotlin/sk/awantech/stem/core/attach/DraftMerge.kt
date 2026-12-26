package sk.awantech.stem.core.attach

import sk.awantech.stem.core.chat.Draft

/** What a field holds once returned content is put back into it. */
data class Merged(val text: String, val files: List<AttachedFile>)

/**
 * Puts [text] and [files] in front of what [current] holds. Nothing is cut: a
 * result over the attachment limits is for the sender to refuse.
 */
fun mergeInFront(text: String, files: List<AttachedFile>, current: Draft?): Merged {
    val joined = listOf(text, current?.text.orEmpty()).filter { it.isNotEmpty() }.joinToString("\n")
    return Merged(joined, (files + current?.files.orEmpty()).distinctBy { it.id })
}

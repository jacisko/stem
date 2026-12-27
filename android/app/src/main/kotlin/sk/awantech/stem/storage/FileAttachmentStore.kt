package sk.awantech.stem.storage

import sk.awantech.stem.core.AttachmentFiles
import java.io.File
import java.util.UUID

/** The copies in [dir], each a file named by its id and an extension. */
class FileAttachmentStore(private val dir: File) : AttachmentFiles {
    fun newId(): String = UUID.randomUUID().toString()

    /** Where the copy of [id] is to be written. */
    fun target(id: String, ext: String): File = File(dir, "$id.$ext")

    override fun file(id: String): File? = named(id).firstOrNull { !it.isLeftover() }

    override fun ids(): Map<String, Long> =
        files().filterNot { it.isLeftover() }.associate { it.nameWithoutExtension to it.lastModified() }

    override fun delete(id: String) = named(id).forEach { it.delete() }

    override fun clearAll() = files().forEach { it.delete() }

    private fun files(): List<File> = dir.listFiles().orEmpty().toList()

    private fun named(id: String) = files().filter { it.name.startsWith("$id.") }

    /** What an interrupted write left. */
    private fun File.isLeftover() = name.endsWith(".tmp")
}

package sk.awantech.stem.core.attach

/** The file types that can be attached. */
enum class FileKind { Jpeg, Png, Gif, WebP, Heif, Avif, Pdf }

private const val HEAD_BYTES = 32

private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "heim", "heis", "hevx", "mif1", "msf1")
private val AVIF_BRANDS = setOf("avif", "avis")

/**
 * The kind of a file from its first bytes, or null for one that cannot be
 * attached. The type another app claims for a file is not trusted.
 */
fun sniff(head: ByteArray): FileKind? {
    // One byte per character, so that offsets in the text are offsets in the file.
    val text = String(head, 0, minOf(head.size, HEAD_BYTES), Charsets.ISO_8859_1)
    return when {
        text.startsWith("\u00FF\u00D8\u00FF") -> FileKind.Jpeg
        text.startsWith("\u0089PNG") -> FileKind.Png
        text.startsWith("GIF8") -> FileKind.Gif
        text.startsWith("RIFF") && text.startsWith("WEBP", 8) -> FileKind.WebP
        text.startsWith("%PDF-") -> FileKind.Pdf
        text.startsWith("ftyp", 4) && text.length >= 12 -> when (text.substring(8, 12)) {
            in HEIF_BRANDS -> FileKind.Heif
            in AVIF_BRANDS -> FileKind.Avif
            else -> null
        }
        else -> null
    }
}

/** Whether an image of this kind is re-encoded as a smaller JPEG before it is sent. */
val FileKind.shrinks: Boolean
    get() = when (this) {
        FileKind.Jpeg, FileKind.WebP, FileKind.Heif, FileKind.Avif -> true
        FileKind.Png, FileKind.Gif, FileKind.Pdf -> false
    }

/** The type of the file as it is sent. */
val FileKind.sentMime: String
    get() = when {
        shrinks -> "image/jpeg"
        this == FileKind.Png -> "image/png"
        this == FileKind.Gif -> "image/gif"
        else -> "application/pdf"
    }

package sk.awantech.stem.attach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.AttachmentLimits
import sk.awantech.stem.core.attach.FileKind
import sk.awantech.stem.core.attach.sentMime
import sk.awantech.stem.core.attach.shrinks
import sk.awantech.stem.core.attach.sniff
import sk.awantech.stem.storage.AtomicFiles
import sk.awantech.stem.storage.FileAttachmentStore
import sk.awantech.stem.storage.TooLargeException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

sealed interface Imported {
    data class Added(val file: AttachedFile) : Imported
    data class Refused(val reason: RefuseReason) : Imported
}

enum class RefuseReason { NotSupported, TooLarge, Unreadable }

/** Bytes that are enough for [sniff]. */
private const val HEAD_BYTES = 32

/** Copies picked files into [store], with photos made smaller, and renders the pages of PDFs. */
class Importer(private val context: Context, private val store: FileAttachmentStore) {

    /** Where the camera saves a photo, kept until [importPhoto] has copied it. */
    val cameraShot = File(context.filesDir, "camera/pending.jpg")

    /** Copies what [uri] offers. The read permission is only needed until this returns. */
    suspend fun import(uri: Uri): Imported = withContext(Dispatchers.IO) {
        // Another app must not get Stem to attach a file that only Stem can read.
        if (uri.scheme != "content" || isOwn(uri)) return@withContext Imported.Refused(RefuseReason.NotSupported)
        copy(
            name = { displayName(uri) },
            open = { context.contentResolver.openInputStream(uri) ?: throw IOException("No content") },
            image = { ImageDecoder.createSource(context.contentResolver, uri) },
        )
    }

    /** Like [import], for a photo in a file of Stem's own, which the caller removes. */
    suspend fun importPhoto(file: File, name: String): Imported = withContext(Dispatchers.IO) {
        copy(name = { name }, open = { file.inputStream() }, image = { ImageDecoder.createSource(file) })
    }

    /** The copy of [file] on this phone, or null if it is gone. */
    fun copyOf(file: AttachedFile): File? = store.file(file.id)

    /** Throws [IOException] for a PDF that cannot be opened. */
    suspend fun pageCount(pdf: AttachedFile): Int = withContext(Dispatchers.IO) {
        render(pdf) { it.pageCount }
    }

    /**
     * The first [limit] pages of [pdf], each copied as a JPEG.
     * Throws [IOException] for a PDF that cannot be opened.
     */
    suspend fun pages(pdf: AttachedFile, limit: Int): List<AttachedFile> = withContext(Dispatchers.IO) {
        val base = if (pdf.name.endsWith(".pdf", ignoreCase = true)) pdf.name.dropLast(4) else pdf.name
        render(pdf) { renderer ->
            List(limit.coerceIn(0, renderer.pageCount)) { index ->
                renderer.openPage(index).use { page ->
                    val (width, height) = longEdge(page.width, page.height)
                    val bitmap = whiteBitmap(width, height)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    saveJpeg(bitmap, "$base p${index + 1}.jpg")
                }
            }
        }
    }

    private fun copy(
        name: () -> String?,
        open: () -> InputStream,
        image: () -> ImageDecoder.Source,
    ): Imported = try {
        val kind = open().use { sniff(it.readNBytes(HEAD_BYTES)) }
        when {
            kind == null -> Imported.Refused(RefuseReason.NotSupported)
            kind.shrinks -> Imported.Added(shrink(image(), jpegName(name())))
            else -> Imported.Added(open().use { keep(it, kind, name()) })
        }
    } catch (_: TooLargeException) {
        Imported.Refused(RefuseReason.TooLarge)
    } catch (_: Exception) {
        // The content comes from another app, whose provider can fail in any way.
        Imported.Refused(RefuseReason.Unreadable)
    }

    /** Re-encodes an image, upright, on white and without what was recorded about it. */
    private fun shrink(source: ImageDecoder.Source, name: String): AttachedFile {
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (width, height) = info.size.width to info.size.height
            if (maxOf(width, height) > AttachmentLimits.LONG_EDGE_PX) {
                val (targetWidth, targetHeight) = longEdge(width, height)
                decoder.setTargetSize(targetWidth, targetHeight)
            }
            // A hardware bitmap cannot be drawn onto another one.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val flat = whiteBitmap(decoded.width, decoded.height)
        Canvas(flat).drawBitmap(decoded, 0f, 0f, null)
        decoded.recycle()
        return saveJpeg(flat, name)
    }

    /** The size with the same shape whose longer side is the limit. */
    private fun longEdge(width: Int, height: Int): Pair<Int, Int> {
        val scale = AttachmentLimits.LONG_EDGE_PX.toFloat() / maxOf(width, height)
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    private fun whiteBitmap(width: Int, height: Int): Bitmap =
        createBitmap(width, height).apply { eraseColor(Color.WHITE) }

    /** Recycles [bitmap]. */
    private fun saveJpeg(bitmap: Bitmap, name: String): AttachedFile {
        val jpeg = ByteArrayOutputStream()
        val encoded = bitmap.compress(Bitmap.CompressFormat.JPEG, AttachmentLimits.JPEG_QUALITY, jpeg)
        bitmap.recycle()
        if (!encoded) throw IOException("The image could not be encoded")
        return keep(ByteArrayInputStream(jpeg.toByteArray()), FileKind.Jpeg, name)
    }

    private fun keep(source: InputStream, kind: FileKind, name: String?): AttachedFile {
        val id = store.newId()
        val ext = extension(kind)
        val bytes = AtomicFiles.write(store.target(id, ext), source, AttachmentLimits.MAX_FILE_BYTES.toLong())
        val fallback = if (kind == FileKind.Pdf) "document.pdf" else "photo.$ext"
        return AttachedFile(id, name?.takeIf { it.isNotBlank() } ?: fallback, kind.sentMime, bytes)
    }

    private fun extension(kind: FileKind): String = when (kind) {
        FileKind.Png -> "png"
        FileKind.Gif -> "gif"
        FileKind.Pdf -> "pdf"
        FileKind.Jpeg, FileKind.WebP, FileKind.Heif, FileKind.Avif -> "jpg"
    }

    /** The name of a re-encoded image. */
    private fun jpegName(name: String?): String {
        val base = name?.substringBeforeLast('.')
        return if (base.isNullOrBlank()) "photo.jpg" else "$base.jpg"
    }

    private fun <T> render(pdf: AttachedFile, use: (PdfRenderer) -> T): T {
        val file = store.file(pdf.id) ?: throw IOException("No copy of the file")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val renderer = try {
                PdfRenderer(descriptor)
            } catch (e: SecurityException) {
                // What a password-protected document throws.
                throw IOException("The PDF cannot be opened", e)
            }
            renderer.use(use)
        }
    }

    private fun displayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) {
        // A file without a name is still a file.
        null
    }

    /** An address may name a user before the authority, as in 0@authority. */
    private fun isOwn(uri: Uri): Boolean =
        uri.authority.orEmpty().substringAfterLast('@').startsWith(context.packageName)
}

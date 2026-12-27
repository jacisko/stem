package sk.awantech.stem.ui.chat

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The folder in the cache where pictures handed to other apps are copied. */
internal const val SHARED_PICTURES = "pictures"

private val Stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

/** Named by the time alone: a prompt or an address has no place in a file name. */
private fun pictureName(mime: String): String {
    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"
    return "Stem-${LocalDateTime.now().format(Stamp)}.$extension"
}

/** Adds the picture to the phone's photos under Pictures/Stem; false if it could not. */
suspend fun saveToPictures(context: Context, bytes: ByteArray, mime: String): Boolean = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, pictureName(mime))
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Stem")
        // Hidden from other apps until it is all written.
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    // The media store reports a refused type or a full disk with various exceptions.
    val uri = try {
        resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
    } catch (_: Exception) {
        null
    } ?: return@withContext false
    try {
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IOException()
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } catch (_: Exception) {
        // Removing the unfinished row can fail for the same reason the writing did.
        try {
            resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // Left as a pending row, which the system removes in time.
        }
        false
    }
}

/** Offers the picture to other apps, from a copy in the folder shared with them. */
suspend fun sharePicture(context: Context, bytes: ByteArray, mime: String) {
    val file = withContext(Dispatchers.IO) {
        // Only the latest copy is kept, so two shares never write over one another's name.
        val folder = File(context.cacheDir, SHARED_PICTURES).apply {
            deleteRecursively()
            mkdirs()
        }
        File(folder, pictureName(mime)).apply { writeBytes(bytes) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.logs", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The chooser passes the read permission on only for what the clip data names.
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

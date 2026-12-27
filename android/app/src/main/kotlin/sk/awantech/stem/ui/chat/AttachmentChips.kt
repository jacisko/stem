package sk.awantech.stem.ui.chat

import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.awantech.stem.R
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.fits
import sk.awantech.stem.ui.components.RoundIconButton
import java.io.File
import kotlin.math.roundToInt

private const val PDF_MIME = "application/pdf"
private val PREVIEW_SIZE = 48.dp

/**
 * The attachments of [field]'s draft, each with its ×, then what there is to
 * tell about them. A PDF chip's menu asks for [onPages] or [onPdf]; [preview]
 * gives the copy an image chip shows, or null for an icon. Without [enabled] the attachments
 * cannot be changed.
 */
@Composable
internal fun AttachmentChips(
    field: DraftField,
    onPages: (AttachedFile) -> Unit,
    onPdf: (AttachedFile) -> Unit,
    preview: (AttachedFile) -> File? = { null },
    enabled: Boolean = true,
) {
    val files = field.draft.files
    val note = field.note
    if (files.isEmpty() && field.importing == 0 && note == null) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (files.isNotEmpty() || field.importing > 0) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                files.forEach { file ->
                    key(file.id) {
                        Chip(file, enabled, onRemove = { field.remove(file.id) }, onPages, onPdf, preview)
                    }
                }
                if (field.importing > 0) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
        // A draft given back by a send keeps everything, so it can hold more than fits.
        if (!fits(files)) {
            Text(
                stringResource(R.string.too_many_attachments),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        note?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Chip(
    file: AttachedFile,
    enabled: Boolean,
    onRemove: () -> Unit,
    onPages: (AttachedFile) -> Unit,
    onPdf: (AttachedFile) -> Unit,
    preview: (AttachedFile) -> File?,
) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (file.mime == PDF_MIME) PdfLabel(file, enabled, onPages, onPdf) else Preview(file, preview)
            RoundIconButton(R.drawable.ic_x, stringResource(R.string.remove_attachment, file.name), onClick = onRemove, enabled = enabled)
        }
    }
}

/** The PDF's name, and a menu to send it as page images or as itself. */
@Composable
private fun PdfLabel(file: AttachedFile, enabled: Boolean, onPages: (AttachedFile) -> Unit, onPdf: (AttachedFile) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val pages = file.pages
    Box {
        Row(
            Modifier.clickable(enabled = enabled) { menu = true }.padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_file), null, Modifier.size(20.dp))
            // Only the name gives way, so that a long one cannot hide how the PDF is sent.
            Text(
                file.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            if (pages != null) {
                Text(
                    pluralStringResource(R.plurals.pdf_as_pages, pages.size, pages.size),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
            }
            // The chip opens a menu, which nothing else on it shows.
            Icon(
                painterResource(R.drawable.ic_chevron_down),
                stringResource(R.string.pdf_options),
                Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(if (pages == null) R.string.send_pages_as_images else R.string.send_as_pdf)) },
                onClick = {
                    menu = false
                    if (pages == null) onPages(file) else onPdf(file)
                },
            )
        }
    }
}

/** A small picture of the image, decoded at the size it is shown. */
@Composable
private fun Preview(file: AttachedFile, preview: (AttachedFile) -> File?) {
    val px = with(LocalDensity.current) { PREVIEW_SIZE.roundToPx() }
    val bitmap by produceState<ImageBitmap?>(null, file.id, px) {
        value = withContext(Dispatchers.IO) { preview(file)?.let { decodePreview(it, px) } }
    }
    Box(
        Modifier.size(PREVIEW_SIZE).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val shown = bitmap
        if (shown != null) {
            Image(shown, file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(painterResource(R.drawable.ic_image), file.name, Modifier.size(20.dp))
        }
    }
}

/** Null for a copy that is gone or cannot be decoded; the chip then shows an icon. */
private fun decodePreview(file: File, px: Int): ImageBitmap? = try {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        // The shorter side fills the square; the rest is cropped.
        val scale = px.toFloat() / minOf(info.size.width, info.size.height)
        if (scale < 1f) {
            decoder.setTargetSize(
                (info.size.width * scale).roundToInt().coerceAtLeast(1),
                (info.size.height * scale).roundToInt().coerceAtLeast(1),
            )
        }
    }.asImageBitmap()
} catch (_: Exception) {
    null
}

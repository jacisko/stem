package sk.awantech.stem.ui.chat

import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.awantech.stem.R
import sk.awantech.stem.core.image.ImageLoader
import sk.awantech.stem.core.image.ImageResult
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.GeneratedImageRef
import sk.awantech.stem.ui.markdown.ImageLink
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.text
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

private val MaxPictureWidth = 320.dp
private val UnknownHeight = 200.dp

/** A picture of a reply: one the model made, or a web one the reply links to. */
internal sealed interface ImageSource {
    data class Generated(val ref: GeneratedImageRef) : ImageSource

    data class Remote(val threadId: String, val url: String, val alt: String) : ImageSource
}

private sealed interface Picture {
    data object Loading : Picture

    class Shown(val bitmap: ImageBitmap, val bytes: ByteArray, val mime: String) : Picture

    data object Gone : Picture

    data class Failed(val problem: Problem) : Picture
}

/**
 * The picture of [source], as wide as there is room up to [MaxPictureWidth], or narrower
 * where that would make it higher than [maxHeight]. A long press offers to save or share it, and to open a web one through [onOpen].
 */
@Composable
internal fun ReplyImage(source: ImageSource, loader: ImageLoader, maxHeight: Dp?, onOpen: ((String) -> Unit)?) {
    val description = when (source) {
        is ImageSource.Generated -> source.ref.prompt.orEmpty()
        is ImageSource.Remote -> source.alt
    }.ifEmpty { stringResource(R.string.image_label) }
    // A long press opens the menu rather than selecting the text around the picture.
    DisableSelection {
        BoxWithConstraints(Modifier.widthIn(max = MaxPictureWidth).fillMaxWidth()) {
            val widthPx = constraints.maxWidth
            val heightPx = maxHeight?.let { with(LocalDensity.current) { it.roundToPx() } }
            var attempt by remember { mutableIntStateOf(0) }
            var picture by remember(source) { mutableStateOf<Picture>(Picture.Loading) }
            LaunchedEffect(source, loader, widthPx, heightPx, attempt) {
                val result = when (source) {
                    is ImageSource.Generated -> loader.generated(source.ref)
                    is ImageSource.Remote -> loader.remote(source.threadId, source.url)
                }
                picture = when (result) {
                    is ImageResult.Bytes -> decode(result, widthPx, heightPx)
                    ImageResult.Gone -> Picture.Gone
                    is ImageResult.Failed -> Picture.Failed(result.problem)
                }
            }
            when (val shown = picture) {
                Picture.Loading -> LoadingBox(source, description)
                is Picture.Shown -> {
                    val url = (source as? ImageSource.Remote)?.url
                    ShownPicture(shown, description, maxHeight, url, onOpen)
                }
                Picture.Gone -> when (source) {
                    is ImageSource.Generated -> GonePicture(source.ref.prompt)
                    is ImageSource.Remote -> ImageLink(source.alt, source.url)
                }
                is Picture.Failed -> FailedBox(shown.problem) {
                    picture = Picture.Loading
                    attempt++
                }
            }
        }
    }
}

/** Scaled down to fit [widthPx] and [heightPx], never up. */
private suspend fun decode(result: ImageResult.Bytes, widthPx: Int, heightPx: Int?): Picture =
    withContext(Dispatchers.Default) {
        try {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(result.bytes))
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val size = info.size
                var scale = widthPx.toFloat() / size.width
                if (heightPx != null) scale = minOf(scale, heightPx.toFloat() / size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (size.width * scale).roundToInt().coerceAtLeast(1),
                        (size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            Picture.Shown(bitmap.asImageBitmap(), result.bytes, result.mime)
        } catch (_: Exception) {
            Picture.Failed(Problem.NotAnImage)
        }
    }

@Composable
private fun LoadingBox(source: ImageSource, description: String) {
    val ref = (source as? ImageSource.Generated)?.ref
    val width = ref?.width?.takeIf { it > 0 }
    val height = ref?.height?.takeIf { it > 0 }
    val proportions = if (width != null && height != null) {
        Modifier.aspectRatio((width / height).toFloat())
    } else {
        Modifier.height(UnknownHeight)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .then(proportions)
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun FailedBox(problem: Problem, retry: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            problemWords(problem).text(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
private fun GonePicture(prompt: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.image_not_available), style = MaterialTheme.typography.bodyMedium)
        if (!prompt.isNullOrEmpty()) {
            Text(
                prompt,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ShownPicture(
    picture: Picture.Shown,
    description: String,
    maxHeight: Dp?,
    url: String?,
    onOpen: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val saved = stringResource(R.string.picture_saved)
    val notSaved = stringResource(R.string.picture_not_saved)
    val actions = buildList<Pair<String, () -> Unit>> {
        add(
            stringResource(R.string.save_to_photos) to {
                scope.launch { toast(if (saveToPictures(context, picture.bytes, picture.mime)) saved else notSaved) }
            },
        )
        add(
            stringResource(R.string.share_picture) to {
                scope.launch {
                    try {
                        sharePicture(context, picture.bytes, picture.mime)
                    } catch (_: IOException) {
                        toast(notSaved)
                    }
                }
            },
        )
        if (url != null && onOpen != null) add(stringResource(R.string.open_in_browser) to { onOpen(url) })
    }
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Box {
        Image(
            picture.bitmap,
            description,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                // A small picture is stretched to the width in drawing only.
                .heightIn(max = maxHeight ?: Dp.Unspecified)
                .aspectRatio(picture.bitmap.width.toFloat() / picture.bitmap.height)
                .clip(MaterialTheme.shapes.medium)
                .semantics {
                    customActions = actions.map { (label, run) -> CustomAccessibilityAction(label) { run(); true } }
                }
                // Not clickable: a tap does nothing, so a screen reader must not offer one.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            menu = true
                        },
                    )
                },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            actions.forEach { (label, run) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        menu = false
                        run()
                    },
                )
            }
        }
    }
}

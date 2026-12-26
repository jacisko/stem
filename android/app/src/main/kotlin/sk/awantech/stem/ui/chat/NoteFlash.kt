package sk.awantech.stem.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import sk.awantech.stem.R
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.text

/** What to tell about a note. The server's reason is only matched, never shown. */
@Composable
fun noteFlash(r: NoteResult): String = when (r) {
    NoteResult.Saved -> stringResource(R.string.note_saved)
    is NoteResult.NotSaved -> stringResource(
        when (r.reason) {
            "empty" -> R.string.note_empty
            "disabled" -> R.string.note_disabled
            "secret" -> R.string.note_secret
            "image" -> R.string.note_image
            else -> R.string.note_not_saved
        },
    )
    NoteResult.NotPictures -> stringResource(R.string.note_pictures_only)
    NoteResult.TooLarge -> stringResource(R.string.note_too_large)
    is NoteResult.Failed -> problemWords(r.problem).text()
}

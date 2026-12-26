package sk.awantech.stem.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.R
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.TurnNotice
import java.io.File

class WordsTest {
    @Test fun aServerThatCannotBeReachedWhilePairingPointsToTailscale() {
        assertEquals(Words(R.string.pair_unreachable), pairingWords(Problem.Unreachable("timeout")))
        val strings = File("src/main/res/values/strings.xml").readText()
        assertTrue(Regex("""name="pair_unreachable">[^<]*Tailscale""").containsMatchIn(strings))
    }

    @Test fun otherPairingProblemsKeepTheirOwnWords() {
        assertEquals(
            Words(R.string.verbatim, listOf("that code has expired")),
            pairingWords(Problem.Server("that code has expired")),
        )
        assertEquals(Words(R.string.error_not_https), pairingWords(Problem.NotHttps))
    }

    @Test fun aLostConnectionElsewhereSaysWhatHappened() {
        assertEquals(Words(R.string.error_unreachable, listOf("timeout")), problemWords(Problem.Unreachable("timeout")))
    }

    @Test fun aRefusedSteerSaysTheMessageStaysQueued() {
        assertEquals(Words(R.string.error_steer_refused), problemWords(Problem.SteerRefused))
        assertString(
            "error_steer_refused",
            "Couldn\\'t steer it into this reply, so it stays queued and goes out when the reply ends.",
        )
    }

    @Test fun anEditThatCameTooLateSaysTheMessageWentOut() {
        assertEquals(Words(R.string.error_queued_already_sent), problemWords(Problem.QueuedAlreadySent))
        assertString("error_queued_already_sent", "That message already went out, so it wasn\\'t changed.")
    }

    @Test fun takenBackAttachmentsAskToBeAttachedAgain() {
        assertEquals(Words(R.string.error_queued_files_not_returned), problemWords(Problem.QueuedFilesNotReturned))
        assertString(
            "error_queued_files_not_returned",
            "Queued attachments can\\'t come back into the composer; attach them again.",
        )
    }

    @Test fun anActionThatCouldNotBeSavedAsksToTryAgain() {
        assertEquals(Words(R.string.action_not_saved), problemWords(Problem.NotSavedOnPhone))
        assertString("action_not_saved", "Couldn\\'t save on this phone. Try again.")
    }

    @Test fun aNewFolderThatDidNotShowUpAsksToTryAgain() {
        assertEquals(Words(R.string.error_folder_not_found), problemWords(Problem.FolderNotFound))
        assertString("error_folder_not_found", "The new folder didn\\'t show up. Try again.")
    }

    @Test fun aPictureThatCannotBeShownSaysWhy() {
        assertEquals(Words(R.string.error_image_too_large), problemWords(Problem.ImageTooLarge))
        assertString("error_image_too_large", "This picture is too large to show.")
        assertEquals(Words(R.string.error_not_an_image), problemWords(Problem.NotAnImage))
        assertString("error_not_an_image", "This isn\\'t a picture the app can show.")
    }

    private fun assertString(name: String, text: String) {
        val strings = File("src/main/res/values/strings.xml").readText()
        assertTrue(name, strings.contains("""<string name="$name">$text</string>"""))
    }

    @Test fun aTurnThatFailedNamesTheErrorWhenThereIsOne() {
        assertEquals(Words(R.string.reply_failed_because, listOf("boom")), noticeWords(TurnNotice.Failed("boom")))
        assertEquals(Words(R.string.reply_failed), noticeWords(TurnNotice.Failed(null)))
        assertEquals(Words(R.string.reply_interrupted), noticeWords(TurnNotice.Interrupted))
    }

    @Test fun stepsReadAsSentences() {
        fun step(type: String, detail: String? = null, name: String? = null) =
            activityWords(ActivityItem(id = "i", kind = "tool", type = type, name = name, detail = detail, status = "completed"))

        assertEquals(Words(R.string.activity_searching_web), step("webSearch"))
        assertEquals(Words(R.string.activity_searching, listOf("weather")), step("webSearch", "weather"))
        assertEquals(Words(R.string.activity_running_command), step("commandExecution"))
        assertEquals(Words(R.string.activity_running, listOf("ls")), step("commandExecution", "ls"))
        assertEquals(Words(R.string.verbatim, listOf("read file · a.txt")), step("dynamicToolCall", "a.txt", "read_file"))
    }
}

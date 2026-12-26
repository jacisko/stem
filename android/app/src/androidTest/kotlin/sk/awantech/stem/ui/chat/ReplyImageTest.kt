package sk.awantech.stem.ui.chat

import android.content.ContentUris
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.image.ImageLoader
import sk.awantech.stem.core.mdx.ReplyNodes
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.wire.GeneratedImageRef
import sk.awantech.stem.core.wire.ImageData
import sk.awantech.stem.ui.mdx.ReplyContext
import sk.awantech.stem.ui.mdx.ReplyView
import java.io.ByteArrayOutputStream
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class ReplyImageTest {
    @get:Rule val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val targetContext get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val url = "https://example.com/cat.png"
    private val remote = ImageSource.Remote("t", url, "A cat")
    private val chip = "A cat · example.com"

    @After fun cancelScope() = scope.cancel()

    private fun ref(width: Double? = 160.0, height: Double? = 80.0) =
        GeneratedImageRef("i1", "t", "image/png", width, height, "a red fox")

    private fun png(width: Int = 160, height: Int = 80): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun dataUrl(bytes: ByteArray = png()) = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)

    private fun loader(
        generated: suspend () -> String? = { dataUrl() },
        remote: suspend () -> String? = { dataUrl() },
    ) = ImageLoader(
        scope,
        fetchGenerated = { _, _ -> generated()?.let { ImageData(it, "image/png") } },
        fetchRemote = { _, _ -> remote() },
    )

    private val pictureDrawn = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)

    private fun waitForPicture(description: String) = rule.waitUntil(5_000) {
        rule.onAllNodes(hasContentDescription(description) and pictureDrawn).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForText(text: String) = rule.waitUntil(5_000) {
        rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun loadingBoxHasPictureProportions() {
        val loader = loader(generated = { awaitCancellation() })
        rule.setContent { ReplyImage(ImageSource.Generated(ref()), loader, null, null) }

        val box = rule.onNodeWithContentDescription("a red fox").getUnclippedBoundsInRoot()
        assertEquals(2f, box.width / box.height, 0.02f)
    }

    @Test fun unknownSizeUsesDefaultBox() {
        val loader = loader(generated = { awaitCancellation() })
        rule.setContent { ReplyImage(ImageSource.Generated(ref(null, null)), loader, null, null) }

        rule.onNodeWithContentDescription("a red fox").assertHeightIsEqualTo(200.dp)
    }

    @Test fun failedShowsRetryThatAsksAgain() {
        var fetches = 0
        val loader = loader(generated = {
            if (++fetches == 1) throw StemFailure.Refused("no") else dataUrl()
        })
        rule.setContent { ReplyImage(ImageSource.Generated(ref()), loader, null, null) }

        waitForText("Retry")
        rule.onNodeWithText("Retry").performClick()
        waitForPicture("a red fox")
        assertEquals(2, fetches)
    }

    @Test fun goneGeneratedShowsTextAndPrompt() {
        val loader = loader(generated = { null })
        rule.setContent { ReplyImage(ImageSource.Generated(ref()), loader, null, null) }

        waitForText("Image not available")
        rule.onNodeWithText("a red fox").assertExists()
    }

    @Test fun goneRemoteShowsLinkChip() {
        var asked = false
        val loader = loader(remote = { asked = true; null })
        rule.setContent { ReplyImage(remote, loader, 480.dp, {}) }

        rule.waitUntil(5_000) { asked }
        waitForText(chip)
        rule.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test fun menuItemsAndActions() {
        var opened: String? = null
        var source by mutableStateOf<ImageSource>(ImageSource.Generated(ref()))
        val loader = loader()
        rule.setContent { ReplyImage(source, loader, null, if (source is ImageSource.Remote) ({ opened = it }) else null) }

        waitForPicture("a red fox")
        assertEquals(listOf("Save to Photos", "Share"), actions("a red fox"))
        rule.onNodeWithContentDescription("a red fox").performTouchInput { longClick() }
        rule.onNodeWithText("Save to Photos").assertExists()
        rule.onNodeWithText("Share").assertExists()
        rule.onNodeWithText("Open in Browser").assertDoesNotExist()

        source = remote
        waitForPicture("A cat")
        assertEquals(listOf("Save to Photos", "Share", "Open in Browser"), actions("A cat"))
        rule.onNodeWithContentDescription("A cat").performTouchInput { longClick() }
        rule.onNodeWithText("Open in Browser").performClick()
        assertEquals(url, opened)
    }

    private fun actions(description: String): List<String> =
        rule.onNodeWithContentDescription(description).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].map { it.label }

    @Test fun longPressDoesNotSelectText() {
        val loader = loader()
        rule.setContent {
            SelectionContainer {
                Column {
                    Text("Words around the picture")
                    ReplyImage(ImageSource.Generated(ref()), loader, null, null)
                }
            }
        }

        waitForPicture("a red fox")
        rule.onNodeWithContentDescription("a red fox").performTouchInput { longClick() }
        rule.onNodeWithText("Save to Photos").assertExists()
        // Selection handles are popups of their own; only the menu may be one.
        rule.onAllNodes(isPopup()).assertCountEquals(1)
    }

    @Test fun streamingReplyShowsChipSettledShowsPicture() {
        var fetches = 0
        val loader = loader(remote = { fetches++; dataUrl() })
        var busy by mutableStateOf(true)
        val nodes = ReplyNodes.of("![A cat]($url)")
        rule.setContent {
            ReplyView(nodes, ReplyContext("t", isLatest = true, busy = busy, images = loader, canShowRemote = true))
        }

        rule.onNodeWithText(chip).assertExists()
        assertEquals(0, fetches)

        busy = false
        waitForPicture("A cat")
        rule.onNodeWithText(chip).assertDoesNotExist()
        assertEquals(1, fetches)
    }

    @Test fun largePngDecodesToShownWidth() {
        val large = dataUrl(png(1536, 1024))
        val loader = loader(generated = { large })
        rule.setContent { ReplyImage(ImageSource.Generated(ref(1536.0, 1024.0)), loader, null, null) }

        waitForPicture("a red fox")
        val shown = rule.onNodeWithContentDescription("a red fox").getUnclippedBoundsInRoot()
        assertTrue("drawn ${shown.width} wide", shown.width <= 320.5.dp)
        assertEquals(1.5f, shown.width / shown.height, 0.02f)
    }

    @Test fun smallPictureFillsShownWidth() {
        val small = dataUrl(png(96, 64))
        val loader = loader(generated = { small })
        rule.setContent {
            Column(Modifier.width(320.dp)) {
                ReplyImage(ImageSource.Generated(ref(96.0, 64.0)), loader, null, null)
            }
        }

        waitForPicture("a red fox")
        val shown = rule.onNodeWithContentDescription("a red fox").getUnclippedBoundsInRoot()
        assertEquals(320f, shown.width.value, 0.5f)
        assertEquals(213.3f, shown.height.value, 0.5f)
    }

    @Test fun saveWritesTimestampedFile() {
        val before = savedPictures().keys
        assertTrue(runBlocking { saveToPictures(targetContext, png(), "image/png") })

        val added = savedPictures().filterKeys { it !in before }
        try {
            assertEquals(1, added.size)
            val name = added.values.single()
            assertTrue(name, Regex("""Stem-\d{8}-\d{6}\.png""").matches(name))
        } finally {
            added.keys.forEach {
                targetContext.contentResolver.delete(
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it), null, null,
                )
            }
        }
    }

    /** Id to file name of what is under Pictures/Stem. */
    private fun savedPictures(): Map<Long, String> {
        val found = mutableMapOf<Long, String>()
        targetContext.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME),
            "${MediaStore.Images.Media.RELATIVE_PATH} = ?",
            arrayOf("Pictures/Stem/"),
            null,
        )!!.use { while (it.moveToNext()) found[it.getLong(0)] = it.getString(1) }
        return found
    }
}

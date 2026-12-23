package sk.awantech.stem.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.attach.Importer
import sk.awantech.stem.storage.FileAttachmentStore
import java.io.File

@RunWith(AndroidJUnit4::class)
class CameraImportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "camera-import-test")
    private val pending = File(context.filesDir, "camera/pending.jpg")
    private val store = FileAttachmentStore(File(root, "attachments"))
    private val importer = Importer(context, store)
    private val drafts = ComposerAttachTest.MemoryDrafts()
    private val field = DraftField("chat:camera-test", drafts)

    @Before
    @After
    fun clean() {
        root.deleteRecursively()
        pending.delete()
    }

    @Test
    fun savedShotIsImportedAndDeleted() = runBlocking {
        writeRotatedPhoto(pending)

        take(saved = true)

        val added = field.draft.files.single()
        assertEquals("photo.jpg", added.name)
        assertEquals("image/jpeg", added.mime)
        val copy = store.file(added.id)!!
        val image = BitmapFactory.decodeFile(copy.path)
        assertEquals(300, image.width)
        assertEquals(400, image.height)
        assertNull(ExifInterface(copy.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(field.note)
        assertFalse(pending.exists())
    }

    @Test
    fun emptyShotAddsNothing() = runBlocking {
        pending.parentFile!!.mkdirs()
        pending.writeBytes(ByteArray(0))

        take(saved = true)

        assertNothingAdded()
    }

    @Test
    fun cancelledShotAddsNothing() = runBlocking {
        writeRotatedPhoto(pending)

        take(saved = false)

        assertNothingAdded()
    }

    @Test
    fun importCutShortKeepsTheShotForTheNextTry() = runBlocking {
        writeRotatedPhoto(pending)

        // Runs up to the copy, which waits on another thread, and is then cancelled, as a turn does.
        val import = launch(start = CoroutineStart.UNDISPATCHED) { take(saved = true) }
        import.cancelAndJoin()

        assertTrue(pending.exists())
        assertEquals(emptyList<Any>(), field.draft.files)
        assertEquals(0, field.importing)

        take(saved = true)

        assertEquals("photo.jpg", field.draft.files.single().name)
        assertFalse(pending.exists())
    }

    private suspend fun take(saved: Boolean) =
        takeCameraResult(saved, pending, importer, field, context.resources)

    private fun assertNothingAdded() {
        assertEquals(emptyList<Any>(), field.draft.files)
        assertNull(field.note)
        assertFalse(pending.exists())
    }

    /** 400x300 as stored, marked to be shown turned a quarter clockwise, with a place. */
    private fun writeRotatedPhoto(file: File) {
        file.parentFile!!.mkdirs()
        val image = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.RED)
        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "48/1,8/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            saveAttributes()
        }
        assertNotNull(ExifInterface(file.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    }
}

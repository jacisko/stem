package sk.awantech.stem.attach

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.storage.FileAttachmentStore
import java.io.File

@RunWith(AndroidJUnit4::class)
class ImporterTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "importer-test")
    private val store = FileAttachmentStore(File(root, "attachments"))
    private val importer = Importer(context, store)

    @Before
    @After
    fun clean() {
        root.deleteRecursively()
    }

    @Test
    fun photoIsShrunkUprightWithoutGps() = runBlocking {
        val added = import(serve("rotated-gps.jpg", ::writeRotatedPhoto))

        assertEquals("rotated-gps.jpg", added.name)
        assertEquals("image/jpeg", added.mime)
        val copy = copy(added)
        assertEquals(copy.length(), added.bytes)
        val image = BitmapFactory.decodeFile(copy.path)
        assertEquals(1500, image.width)
        assertEquals(2000, image.height)
        // The stored pixels have red on the left, which a quarter turn clockwise puts on top.
        assertTrue(Color.red(image.getPixel(750, 100)) > 200)
        assertTrue(Color.blue(image.getPixel(750, 1900)) > 200)
        assertNull(ExifInterface(copy.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    }

    @Test
    fun pngCopiedUnchanged() = runBlocking {
        val uri = serve("screenshot.png") { file ->
            val image = Bitmap.createBitmap(1344, 2992, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.GREEN)
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        val added = import(uri)

        assertEquals("screenshot.png", added.name)
        assertEquals("image/png", added.mime)
        val original = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        assertArrayEquals(original, copy(added).readBytes())
    }

    @Test
    fun textRefused() = runBlocking {
        val uri = serve("not-an-image.txt") { it.writeText("Only words, no picture.") }

        assertEquals(Imported.Refused(RefuseReason.NotSupported), importer.import(uri))
        assertTrue(store.ids().isEmpty())
    }

    @Test
    fun fileAndOwnAddressesRefused() = runBlocking {
        val own = "${context.packageName}.logs/logs/any.png"
        listOf("file:///sdcard/any.png", "content://$own", "content://0@$own").forEach {
            assertEquals(it, Imported.Refused(RefuseReason.NotSupported), importer.import(Uri.parse(it)))
        }
    }

    @Test
    fun pdfPageCount() = runBlocking {
        val added = import(serve("three-pages.pdf", ::writePdf))

        assertEquals("application/pdf", added.mime)
        assertEquals(3, importer.pageCount(added))
    }

    @Test
    fun pagesRespectLimit() = runBlocking {
        val pdf = import(serve("three-pages.pdf", ::writePdf))

        val pages = importer.pages(pdf, limit = 2)

        assertEquals(listOf("three-pages p1.jpg", "three-pages p2.jpg"), pages.map { it.name })
        pages.forEach {
            assertEquals("image/jpeg", it.mime)
            val image = BitmapFactory.decodeFile(copy(it).path)
            assertEquals(2000, maxOf(image.width, image.height))
            // A page without a background of its own comes out white, not black.
            assertTrue(Color.red(image.getPixel(image.width - 1, image.height - 1)) > 240)
        }
    }

    private suspend fun import(uri: Uri): AttachedFile {
        val imported = importer.import(uri)
        assertTrue("$imported", imported is Imported.Added)
        return (imported as Imported.Added).file
    }

    private fun copy(file: AttachedFile): File = store.file(file.id).also { assertNotNull(it) }!!

    /** Makes a file and hands it to the provider of the test package, as another app would offer it. */
    private fun serve(name: String, write: (File) -> Unit): Uri {
        val made = File(root, "fixtures/$name").apply { parentFile!!.mkdirs() }
        write(made)
        val uri = Uri.parse("content://sk.awantech.stem.test.images/$name")
        context.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
            made.inputStream().use { it.copyTo(out) }
        }
        return uri
    }

    /** 4000x3000 as stored, marked to be shown turned a quarter clockwise, with a place. */
    private fun writeRotatedPhoto(file: File) {
        val image = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        Canvas(image).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 2000f, 3000f, Paint().apply { color = Color.RED })
        }
        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "48/1,8/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "17/1,6/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            saveAttributes()
        }
        assertNotNull(ExifInterface(file.path).getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    }

    private fun writePdf(file: File) {
        val document = PdfDocument()
        repeat(3) { index ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
            page.canvas.drawText("Page ${index + 1}", 40f, 40f, Paint())
            document.finishPage(page)
        }
        file.outputStream().use { document.writeTo(it) }
        document.close()
    }
}

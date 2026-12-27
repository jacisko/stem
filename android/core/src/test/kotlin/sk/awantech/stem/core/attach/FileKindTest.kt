package sk.awantech.stem.core.attach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileKindTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun text(value: String) = value.toByteArray(Charsets.ISO_8859_1)

    private fun ftyp(brand: String) = bytes(0, 0, 0, 0x18) + text("ftyp$brand")

    @Test fun jpegIsSniffed() = assertEquals(FileKind.Jpeg, sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0)))

    @Test fun pngIsSniffed() =
        assertEquals(FileKind.Png, sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))

    @Test fun gifIsSniffed() = assertEquals(FileKind.Gif, sniff(text("GIF89a")))

    @Test fun webpIsSniffed() =
        assertEquals(FileKind.WebP, sniff(text("RIFF") + bytes(0x24, 0, 0, 0) + text("WEBP")))

    @Test fun heicIsSniffed() = assertEquals(FileKind.Heif, sniff(ftyp("heic")))

    @Test fun hevcBrandIsHeif() = assertEquals(FileKind.Heif, sniff(ftyp("hevc")))

    @Test fun avifIsSniffed() = assertEquals(FileKind.Avif, sniff(ftyp("avif")))

    @Test fun pdfIsSniffed() = assertEquals(FileKind.Pdf, sniff(text("%PDF-1.7")))

    @Test fun textIsRefused() = assertNull(sniff(text("hello")))

    @Test fun zipIsRefused() = assertNull(sniff(text("PK\u0003\u0004")))

    @Test fun shrinkingKinds() = assertEquals(
        listOf(FileKind.Jpeg, FileKind.WebP, FileKind.Heif, FileKind.Avif),
        FileKind.entries.filter { it.shrinks },
    )

    @Test fun sentMimeOfShrunkIsJpeg() {
        assertEquals("image/jpeg", FileKind.Heif.sentMime)
        assertEquals("image/png", FileKind.Png.sentMime)
        assertEquals("application/pdf", FileKind.Pdf.sentMime)
    }
}

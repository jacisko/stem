package sk.awantech.stem.core.attach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentLimitsTest {
    private fun photo(i: Int) = AttachedFile("p$i", "p$i.jpg", "image/jpeg", 1000)

    private fun pdf(pages: Int) =
        AttachedFile("d", "d.pdf", "application/pdf", 5000, List(pages) { photo(100 + it) })

    @Test fun roomWithNineAttachments() =
        assertEquals(Room(1, 11), room(List(9) { photo(it) }))

    @Test fun roomCountsPages() = assertEquals(Room(8, 1), room(listOf(pdf(18), photo(0))))

    @Test fun roomIsNeverNegative() = assertEquals(Room(0, 8), room(List(12) { photo(it) }))

    @Test fun fitsAtLimits() {
        assertTrue(fits(List(10) { photo(it) }))
        assertFalse(fits(List(11) { photo(it) }))
        assertTrue(fits(listOf(pdf(20))))
        assertFalse(fits(listOf(pdf(20), photo(0))))
    }

    @Test fun freshJustBefore45Minutes() {
        assertTrue(isFresh(Upload("h", 0), 45 * 60_000 - 1))
        assertFalse(isFresh(Upload("h", 0), 45 * 60_000))
    }

    @Test fun futureUploadIsStale() = assertFalse(isFresh(Upload("h", 10_000), 9_999))

    @Test fun bytesToUploadSkipsFresh() {
        val entries = listOf(photo(0), photo(1))
        val uploads = mapOf("p0" to Upload("h", 0))
        assertEquals(1000L, bytesToUpload(entries, uploads, 1000))
        assertEquals(2000L, bytesToUpload(entries, uploads, 46 * 60_000))
    }

    @Test fun bytesOfDraftIsPlainSum() =
        assertEquals(3000L, bytesToUpload(listOf(pdf(3)), emptyMap(), 0))

    @Test fun pagesAreUploadedInsteadOfThePdf() {
        val entries = listOf(pdf(2), photo(0))
        assertEquals(listOf("p100.jpg", "p101.jpg", "p0.jpg"), entries.names())
        assertEquals(listOf("d.pdf"), listOf(pdf(0).copy(pages = null)).names())
    }
}

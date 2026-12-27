package sk.awantech.stem.ui.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.R

class LicencesTest {
    private val raw = File(System.getProperty("stem.resDir")!!, "raw")

    @Test
    fun dialogListsEveryBundledLibrary() {
        assertTrue(R.raw.lucide_license in LICENCES)
        assertTrue(R.raw.vico_license in LICENCES)
        assertTrue(R.raw.pele_license in LICENCES)
        assertTrue(R.raw.dompurify_license in LICENCES)
    }

    @Test
    fun diagramEntriesNameTheirLicences() {
        val pele = unwrapLines(File(raw, "pele_license.txt").readText())
        assertTrue(pele, "MIT License" in pele)
        assertTrue(pele, "kepano" in pele)
        val dompurify = unwrapLines(File(raw, "dompurify_license.txt").readText())
        assertTrue(dompurify, "DOMPurify" in dompurify)
        assertTrue(dompurify, "Apache License" in dompurify)
        assertTrue(dompurify, "Mozilla Public License" in dompurify)
    }

    @Test
    fun vicoEntryNamesItsLicence() {
        val text = unwrapLines(File(raw, "vico_license.txt").readText())
        assertTrue(text, text.startsWith("Apache License 2.0\n\n"))
        assertTrue(text, "Vico" in text)
        assertTrue(text, "Patryk Goworowski and Patrick Michalik" in text)
        assertTrue(text, "https://www.apache.org/licenses/LICENSE-2.0" in text)
    }
}

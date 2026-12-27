package sk.awantech.stem.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class UnwrapLinesTest {
    @Test fun joinsWrappedLinesAndKeepsParagraphs() {
        assertEquals(
            "Permission to use, copy for any purpose.\n\nTHE SOFTWARE IS PROVIDED.",
            unwrapLines("Permission to use, copy\nfor any purpose.\r\n\r\nTHE SOFTWARE\nIS PROVIDED.\n"),
        )
    }
}

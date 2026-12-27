package sk.awantech.stem.ui.mdx

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagramHeightTest {
    @Test
    fun ordinaryHeightRoundsUp() {
        assertEquals(314, diagramHeightDp(313.2))
    }

    @Test
    fun hugeHeightIsCappedBelowWhatComposeCanLayOut() {
        assertEquals(MAX_HEIGHT_DP, diagramHeightDp(1e9))
        assertEquals(MAX_HEIGHT_DP, diagramHeightDp(MAX_HEIGHT_DP + 0.5))
        // 262 143 px is the Constraints limit; the densest phones are about 4.0x.
        assertEquals(true, MAX_HEIGHT_DP * 4 < 262_143)
    }
}

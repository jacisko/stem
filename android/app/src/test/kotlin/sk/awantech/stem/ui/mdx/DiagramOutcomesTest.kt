package sk.awantech.stem.ui.mdx

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class DiagramOutcomesTest {
    @Before @After fun empty() = DiagramOutcomes.clear()

    private fun key(n: Int) = DiagramOutcomes.Key("graph TD\nA-->B$n", 300, dark = false)

    @Test fun keepsOnlyTheNewestOutcomes() {
        DiagramOutcomes[key(0)] = DiagramOutcome.Drawn(100)
        DiagramOutcomes[key(1)] = DiagramOutcome.Drawn(100)
        repeat(300) { DiagramOutcomes[key(it + 2)] = DiagramOutcome.Failed }

        assertEquals(200, DiagramOutcomes.snapshot().size)
        assertNull(DiagramOutcomes[key(0)])
        assertEquals(DiagramOutcome.Failed, DiagramOutcomes[key(301)])
    }

    @Test fun anOutcomeReadAgainIsKeptOverOlderOnes() {
        repeat(200) { DiagramOutcomes[key(it)] = DiagramOutcome.Drawn(it) }
        // The diagram shown again is the one a chat opened again needs.
        DiagramOutcomes[key(0)]
        DiagramOutcomes[key(200)] = DiagramOutcome.Failed

        assertEquals(DiagramOutcome.Drawn(0), DiagramOutcomes[key(0)])
        assertNull(DiagramOutcomes[key(1)])
    }
}

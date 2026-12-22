package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Test

class MdxCopyTest {
    @Test
    fun testEveryFixtureCopiesLikeTheDesktop() {
        val fixtures = Fixtures.load()
        assertEquals(15, fixtures.size)
        for ((name, fixture) in fixtures) {
            assertEquals(name, fixture.copyMd, MdxCopy.markdown(fixture.mdx) + "\n")
        }
    }

    @Test
    fun testCodeKeepsItsTags() {
        assertEquals("Use `<Callout>` like this.", MdxCopy.markdown("Use `<Callout>` like this."))
    }
}

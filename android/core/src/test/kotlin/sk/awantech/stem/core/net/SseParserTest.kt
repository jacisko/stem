package sk.awantech.stem.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SseParserTest {
    @Test fun dataFrameAndCrlf() {
        val p = SseParser()
        assertNull(p.feed("id: ab.1\r"))
        assertNull(p.feed("data:{\"channel\":\"x\"}"))
        assertEquals(SseBlock(event = null, id = "ab.1", data = "{\"channel\":\"x\"}"), p.feed(""))
    }

    @Test fun multiDataAndComments() {
        val p = SseParser()
        assertNull(p.feed(": keepalive"))
        assertEquals(SseBlock(event = null, id = null, data = null), p.feed(""))
        p.feed("event: resync")
        p.feed("data: a")
        p.feed("data: b")
        assertEquals(SseBlock(event = "resync", id = null, data = "a\nb"), p.feed(""))
    }
}

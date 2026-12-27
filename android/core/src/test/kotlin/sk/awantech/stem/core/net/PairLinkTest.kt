package sk.awantech.stem.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairLinkTest {
    @Test fun parse() {
        val link = PairLink.parse("stem://pair?url=https%3A%2F%2Fstem.example.ts.net%2F&code=ABCD-EFGH")
        assertEquals("https://stem.example.ts.net" to "ABCD-EFGH", link)
    }

    @Test fun parseRefusesOtherLinks() {
        assertNull(PairLink.parse("https://pair?url=a&code=b"))
        assertNull(PairLink.parse("stem://other?url=a&code=b"))
        assertNull(PairLink.parse("stem://pair?url=a"))
        assertNull(PairLink.parse("not a link %"))
    }

    @Test fun normalizeCode() {
        assertEquals("ABCDEFGH", PairLink.normalizeCode("abcd-efgh "))
    }

    @Test fun releaseRefusesPlainHttp() {
        assertEquals(Problem.NotHttps, PairLink.validate("http://127.0.0.1:18099", allowLoopbackHttp = false))
    }

    @Test fun debugAllowsLoopbackOnly() {
        assertNull(PairLink.validate("http://127.0.0.1:18099", allowLoopbackHttp = true))
        assertNull(PairLink.validate("http://localhost:18099", allowLoopbackHttp = true))
        assertEquals(Problem.NotHttps, PairLink.validate("http://10.0.2.2:18099", allowLoopbackHttp = true))
    }

    @Test fun httpsIsAllowedAndNonUrlsAreNot() {
        assertNull(PairLink.validate("https://stem.example.ts.net", allowLoopbackHttp = false))
        assertEquals(Problem.NotUrl, PairLink.validate("", allowLoopbackHttp = false))
        assertEquals(Problem.NotUrl, PairLink.validate("https://", allowLoopbackHttp = false))
    }

    @Test fun normalizeUrlAddsHttpsAndDropsSlash() {
        assertEquals("https://stem.example.ts.net", PairLink.normalizeUrl(" stem.example.ts.net/ "))
    }
}

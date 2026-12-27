package sk.awantech.stem.core.wire

import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TypesTest {
    @Test fun decodesHistoryWithUnknownFields() {
        val h = StemJson.json.decodeFromString<ChatHistory>("""{"threadId":"t1","title":"T","extra":1,
          "messages":[{"id":"m1","role":"user","content":"hi","turnId":"entry-1","runtimeTurnId":"a1b2","future":true}]}""")
        assertEquals("a1b2", h.messages[0].runtimeTurnId)
        assertEquals("entry-1", h.messages[0].turnId)
        assertFalse(h.messages[0].optimistic)
    }

    @Test fun historyReadsComplete() {
        fun read(extra: String) =
            StemJson.json.decodeFromString<ChatHistory>("""{"threadId":"a","title":"t","messages":[]$extra}""")
        assertEquals(false, read(""","complete":false""").complete)
        assertNull(read("").complete)
    }

    @Test fun startTurnInputLeavesOutNulls() {
        val s = StemJson.json.encodeToString(StartTurnInput(input = "x", turnId = "t", format = "md"))
        assertEquals("""{"input":"x","turnId":"t","format":"md"}""", s)
    }

    @Test fun proposalIdMayBeANumber() {
        val p = StemJson.json.decodeFromString<McpAdminProposal>("""{"id":7,"threadId":"t","action":"add"}""")
        assertEquals("7", p.id.idText())
    }

    @Test fun displayTitleFallsBack() {
        assertNull(ChatSummary(threadId = "t", title = "", createdAt = 0.0, updatedAt = 0.0).displayTitle)
    }

    @Test fun modelListDecodesWithMissingFields() {
        val m = StemJson.json.decodeFromString<List<ModelSummary>>("""[{"id":"m"}]""").single()
        assertEquals("m", m.displayName)
        assertFalse(m.isDefault)
        assertEquals(emptyList<String>(), m.supportedEfforts)
        assertEquals(emptyList<ModelServiceTier>(), m.serviceTiers)
        assertEquals(emptyList<String>(), m.input)
    }

    @Test fun modelListDecodesIosShape() {
        val m = StemJson.json.decodeFromString<ModelSummary>("""{"id":"gpt","displayName":"GPT","description":"d",
          "provider":"openai","providerName":"OpenAI","supportedEfforts":["low","high"],"defaultEffort":"low",
          "serviceTiers":[{"id":"priority","name":"Fast"}],"isDefault":true,"contextWindow":272000,
          "input":["text","image"]}""")
        assertEquals(
            ModelSummary(
                id = "gpt", displayName = "GPT", description = "d", provider = "openai", providerName = "OpenAI",
                supportedEfforts = listOf("low", "high"), defaultEffort = "low",
                serviceTiers = listOf(ModelServiceTier("priority", "Fast")), isDefault = true,
                contextWindow = 272000, input = listOf("text", "image"),
            ),
            m,
        )
    }

    @Test fun hasFastNeedsPriorityTier() {
        fun model(tier: String) = StemJson.json.decodeFromString<ModelSummary>("""{"id":"m","serviceTiers":[{"id":"$tier"}]}""")
        assertTrue(model("priority").hasFast)
        assertFalse(model("flex").hasFast)
    }

    @Test fun helpersReadOnlyValuesOfTheirType() {
        val o = StemJson.json.parseToJsonElement("""{"s":"a","n":3,"f":1.5,"q":"3","o":{"k":"v"},"z":null}""")
        assertEquals("a", o.str("s"))
        assertNull(o.str("n"))
        assertNull(o.str("z"))
        assertEquals(3, o.int("n"))
        assertNull(o.int("f"))
        assertNull(o.int("q"))
        assertEquals("v", o.obj("o").str("k"))
        assertNull(o.obj("z"))
        assertNull(o.obj("missing").str("k"))
    }
}

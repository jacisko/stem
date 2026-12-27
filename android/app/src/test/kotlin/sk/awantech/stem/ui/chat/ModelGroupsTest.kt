package sk.awantech.stem.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.core.wire.ModelSummary

class ModelGroupsTest {
    private val models = listOf(
        ModelSummary("opus", displayName = "Opus", providerName = "Anthropic"),
        ModelSummary("gpt", displayName = "GPT", providerName = "OpenAI"),
        ModelSummary("sonnet-x", displayName = "Sonnet", providerName = "Anthropic"),
    )

    private fun groups(query: String) =
        modelGroups(models, query).map { (provider, list) -> provider to list.map { it.id } }

    @Test fun groupsByProviderInTheOrderListed() {
        assertEquals(listOf("Anthropic" to listOf("opus", "sonnet-x"), "OpenAI" to listOf("gpt")), groups(""))
    }

    @Test fun searchesNameIdAndProviderIgnoringCase() {
        assertEquals(listOf("Anthropic" to listOf("sonnet-x")), groups("SONNET"))
        assertEquals(listOf("Anthropic" to listOf("sonnet-x")), groups("-x"))
        assertEquals(listOf("OpenAI" to listOf("gpt")), groups("openai"))
        assertEquals(emptyList<Pair<String, List<String>>>(), groups("nothing"))
    }
}

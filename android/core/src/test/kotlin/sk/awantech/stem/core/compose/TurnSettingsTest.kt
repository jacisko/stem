package sk.awantech.stem.core.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sk.awantech.stem.core.wire.ModelServiceTier
import sk.awantech.stem.core.wire.ModelSummary

class TurnSettingsTest {
    private val a = ModelSummary("a", supportedEfforts = listOf("low", "medium"))
    private val b = ModelSummary("b", isDefault = true)
    private val c = ModelSummary("c", serviceTiers = listOf(ModelServiceTier("priority")))
    private val all = listOf(a, b, c)

    @Test fun savedModelUsedWhenListed() {
        assertEquals("c", currentModel(ComposerChoices(model = "c"), all)?.id)
    }

    @Test fun savedModelMissingUsesDefault() {
        assertEquals("b", currentModel(ComposerChoices(model = "gone"), all)?.id)
        assertEquals("b", turnSettings(ComposerChoices(model = "gone"), all, newChat = false).model)
    }

    @Test fun noDefaultUsesFirst() {
        assertEquals("a", currentModel(ComposerChoices(), listOf(a, c))?.id)
        assertNull(currentModel(ComposerChoices(), emptyList()))
    }

    @Test fun flaggedDefaultUsedWhenNothingSaved() {
        assertEquals("b", currentModel(ComposerChoices(), all)?.id)
        assertEquals("b", currentModel(ComposerChoices(model = "gone"), all)?.id)
    }

    @Test fun unofferedEffortIsNull() {
        assertNull(turnSettings(ComposerChoices(model = "a", effort = "max"), all, newChat = false).effort)
    }

    @Test fun offeredEffortKept() {
        assertEquals("low", turnSettings(ComposerChoices(model = "a", effort = "low"), all, newChat = false).effort)
    }

    @Test fun effortKeptWhileNoModelsAreKnown() {
        assertEquals(
            TurnSettings(model = null, effort = "low", serviceTier = null),
            turnSettings(ComposerChoices("a", "low", fast = true), emptyList(), newChat = false),
        )
    }

    @Test fun fastOnlyWithFastModel() {
        assertNull(turnSettings(ComposerChoices(model = "a", fast = true), all, newChat = false).serviceTier)
        assertEquals("priority", turnSettings(ComposerChoices(model = "c", fast = true), all, newChat = false).serviceTier)
        assertNull(turnSettings(ComposerChoices(model = "c", fast = false), all, newChat = false).serviceTier)
    }

    @Test fun newChatCarriesFormat() {
        assertEquals("mdx", turnSettings(ComposerChoices(), all, newChat = true).format)
        assertEquals("md", turnSettings(ComposerChoices(newChatFormat = "md"), all, newChat = true).format)
        assertNull(turnSettings(ComposerChoices(newChatFormat = "md"), all, newChat = false).format)
    }
}

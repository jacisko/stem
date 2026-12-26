package sk.awantech.stem.core.compose

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryComposerPrefs
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ModelServiceTier
import sk.awantech.stem.core.wire.ModelSummary
import sk.awantech.stem.core.wire.ServerSettings
import sk.awantech.stem.core.wire.StemJson
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ComposerSettingsTest {
    private val server = FakeStemServer()
    private val prefs = MemoryComposerPrefs()
    private val serverSettings = MutableStateFlow<ServerSettings?>(settings(web = true, model = "a"))
    private val uncaught = mutableListOf<Throwable>()

    private val a = ModelSummary(
        "a",
        supportedEfforts = listOf("low", "max"),
        defaultEffort = "low",
        serviceTiers = listOf(ModelServiceTier("priority")),
    )
    private val b = ModelSummary("b", supportedEfforts = listOf("low", "high"), defaultEffort = "high")

    @After fun closeServer() = server.close()

    private fun settings(web: Boolean, model: String?) =
        ServerSettings(ServerSettings.WebSearch(web), ServerSettings.Defaults(model))

    private fun json(s: ServerSettings): JsonElement =
        StemJson.json.encodeToJsonElement(ServerSettings.serializer(), s)

    private fun test(block: suspend (() -> ComposerSettings) -> Unit) = runBlocking {
        server.handle(Channels.BACKEND_LIST_MODELS) {
            StemJson.json.encodeToJsonElement(ListSerializer(ModelSummary.serializer()), listOf(a, b))
        }
        val scope = CoroutineScope(
            coroutineContext + SupervisorJob(coroutineContext.job) +
                CoroutineExceptionHandler { _, e -> uncaught.add(e) },
        )
        try {
            withTimeout(20_000) { block { ComposerSettings(StemClient(server.creds), prefs, serverSettings, scope) } }
        } finally {
            scope.cancel()
        }
        assertEquals(emptyList<Throwable>(), uncaught)
    }

    private suspend fun args(channel: String): String {
        while (server.rpcs.none { it.channel == channel }) delay(10)
        return server.rpcs.single { it.channel == channel }.args.toString()
    }

    @Test fun refreshLoadsModels() = test { make ->
        val composer = make()
        composer.refreshModels()
        assertEquals(listOf(a, b), composer.models.value)
    }

    @Test fun adoptsServerDefaultWhenNothingSaved() = test { make ->
        val composer = make()
        composer.refreshModels()
        assertEquals("a", composer.choices.value.model)
        assertEquals("a", prefs.load()?.model)
        // A later change of the server's default leaves the phone's model alone.
        serverSettings.value = settings(web = true, model = "b")
        composer.refreshModels()
        assertEquals("a", composer.turn(newChat = false).model)
    }

    @Test fun adoptsServerDefaultWhenSavedModelUnlisted() = test { make ->
        prefs.save(ComposerChoices(model = "gone", effort = "low", fast = true))
        val composer = make()
        composer.refreshModels()
        assertEquals(ComposerChoices(model = "a", effort = "low", fast = true), prefs.load())
    }

    @Test fun keepsSavedModelThatIsListed() = test { make ->
        prefs.save(ComposerChoices(model = "b"))
        val composer = make()
        composer.refreshModels()
        assertEquals("b", composer.choices.value.model)
    }

    @Test fun savedModelKeptUntilSettingsAreKnown() = test { make ->
        prefs.save(ComposerChoices(model = "gone"))
        serverSettings.value = null
        val composer = make()
        composer.refreshModels()
        assertEquals("gone", composer.choices.value.model)
    }

    @Test fun pickModelClampsEffortAndClearsFast() = test { make ->
        prefs.save(ComposerChoices(model = "a", effort = "max", fast = true))
        val composer = make()
        composer.refreshModels()
        composer.pickModel("b")
        assertEquals(ComposerChoices(model = "b", effort = "high", fast = false), composer.choices.value)
        assertEquals(composer.choices.value, prefs.load())
    }

    @Test fun pickModelWritesServerDefault() = test { make ->
        val composer = make()
        composer.refreshModels()
        composer.pickModel("b")
        assertEquals("""[{"model":"b"}]""", args(Channels.SETTINGS_UPDATE_DEFAULTS))
    }

    @Test fun effortAndFastAreSaved() = test { make ->
        val composer = make()
        composer.setEffort("max")
        composer.setFast(true)
        assertEquals(ComposerChoices(effort = "max", fast = true), prefs.load())
    }

    @Test fun newChatFormatIsSaved() = test { make ->
        val composer = make()
        composer.setNewChatFormat("md")
        assertEquals("md", composer.choices.value.newChatFormat)
        assertEquals("md", prefs.load()?.newChatFormat)
        assertEquals("md", composer.turn(newChat = true).format)
    }

    @Test fun webSearchShownAtOnceThenServerValue() = test { make ->
        val answer = CountDownLatch(1)
        server.handle(Channels.SETTINGS_UPDATE_WEB_SEARCH) {
            answer.await(10, TimeUnit.SECONDS)
            json(settings(web = true, model = "a"))
        }
        val composer = make()
        assertEquals(true, composer.webSearch.value)
        composer.setWebSearch(false)
        assertFalse(composer.webSearch.value)
        assertEquals("""[{"main":false}]""", args(Channels.SETTINGS_UPDATE_WEB_SEARCH))
        answer.countDown()
        composer.webSearch.first { it }
    }

    @Test fun failedWebSearchKeepsServerValue() = test { make ->
        val composer = make()
        composer.setWebSearch(false)
        composer.webSearch.first { it }
    }

    @Test fun refreshTakesTheServersWebSwitchAgain() = test { make ->
        server.handle(Channels.SETTINGS_UPDATE_WEB_SEARCH) { json(settings(web = false, model = "a")) }
        val composer = make()
        // The server's answer, not the tap, is what turns it off, so this waits for the answer.
        composer.setWebSearch(true)
        composer.webSearch.first { !it }
        // Turned back on elsewhere: the settings read again equal the ones held before.
        composer.refreshModels()
        assertEquals(true, composer.webSearch.value)
    }

    @Test fun turnUsesCurrentChoices() = test { make ->
        val composer = make()
        composer.refreshModels()
        composer.setEffort("max")
        composer.setFast(true)
        assertEquals(TurnSettings("a", "max", "priority", "mdx"), composer.turn(newChat = true))
    }
}

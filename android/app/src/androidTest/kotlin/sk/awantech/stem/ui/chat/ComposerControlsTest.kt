package sk.awantech.stem.ui.chat

import android.app.Activity
import android.app.Application
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.ComposerPrefsStore
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.compose.ComposerSettings
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.ModelServiceTier
import sk.awantech.stem.core.wire.ModelSummary
import sk.awantech.stem.core.wire.ServerSettings
import sk.awantech.stem.core.wire.StemJson
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class ComposerControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val plain = ModelSummary(
        "a",
        displayName = "Model A",
        description = "Small and quick",
        providerName = "Alpha",
        supportedEfforts = listOf("low", "high"),
        defaultEffort = "low",
    )
    private val quick = ModelSummary(
        "b",
        displayName = "Model B",
        providerName = "Beta",
        supportedEfforts = listOf("low", "xhigh"),
        defaultEffort = "xhigh",
        serviceTiers = listOf(ModelServiceTier("priority")),
    )

    /** What the server lists; a test may add models so that the sheet opens half-way. */
    private var listed = listOf(plain, quick)

    private val requests = CopyOnWriteArrayList<String>()
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    /** Answers every call from memory, so that no server is needed. */
    private val server = Interceptor { chain ->
        val sent = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
        requests += sent
        val result = when {
            Channels.BACKEND_LIST_MODELS in sent ->
                StemJson.json.encodeToString(ListSerializer(ModelSummary.serializer()), listed)
            Channels.SETTINGS_UPDATE_WEB_SEARCH in sent -> """{"webSearch":{"main":${"\"main\":true" in sent}}}"""
            else -> "null"
        }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("""{"ok":true,"result":$result}""".toResponseBody("application/json".toMediaType()))
            .build()
    }

    @After fun stop() = scope.cancel()

    /** The screen stays turned after a test's activity is gone, and the next test would start sideways. */
    @After fun standUpright() {
        if (rule.activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return
        turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
    }

    private fun turn(requested: Int, expected: Int) {
        rule.activityRule.scenario.onActivity { it.requestedOrientation = requested }
        rule.waitUntil(10_000) { rule.activity.resources.configuration.orientation == expected }
    }

    private fun turnSideways() = turn(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)

    private fun settings(defaultModel: String): ComposerSettings {
        val composer = ComposerSettings(
            StemClient(
                Credentials("https://stem.invalid", "device", "token"),
                http = OkHttpClient.Builder().addInterceptor(server).build(),
            ),
            MemoryPrefs(),
            MutableStateFlow(ServerSettings(ServerSettings.WebSearch(false), ServerSettings.Defaults(defaultModel))),
            scope,
        )
        runBlocking(Dispatchers.Main) { composer.refreshModels() }
        return composer
    }

    private fun show(composer: ComposerSettings, busy: Boolean = false) {
        rule.setContent { ComposerControls(composer, busy) }
    }

    @Test fun chipShowsModelAndEffort() {
        show(settings("b"))
        rule.onNodeWithText("Model B").assertIsDisplayed()
        rule.onNodeWithText("X-High").assertIsDisplayed()
    }

    @Test fun sheetGroupsByProviderAndPicks() {
        val composer = settings("a")
        show(composer)
        rule.onNodeWithText("Fast").assertDoesNotExist()
        rule.onNodeWithText("Model A").performClick()
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertExists()
        rule.onNodeWithText("Small and quick").assertExists()
        // The chip carries the current model's name too, and only the sheet's row can be selected.
        val rowA = hasText("Model A") and isSelectable()
        val rowB = hasText("Model B") and isSelectable()
        rule.onNode(rowA).assertIsSelected()
        rule.onNode(rowB).assertIsNotSelected().performClick()
        rule.onNode(rowB).assertIsSelected()
        rule.onNode(rowA).assertIsNotSelected()
        rule.waitUntil { requests.any { Channels.SETTINGS_UPDATE_DEFAULTS in it } }
        rule.runOnIdle { assertEquals("b", composer.choices.value.model) }
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Model B").assertIsDisplayed()
        rule.onNodeWithText("X-High").assertIsDisplayed()
        rule.onNodeWithText("Model A").assertDoesNotExist()
        rule.onNodeWithText("Fast").assertIsDisplayed()
    }

    @Test fun sheetShowsModelsWhenHeldSideways() {
        turnSideways()
        show(settings("a"))
        rule.onNodeWithText("Model A").performClick()
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNode(hasText("Model A") and isSelectable()).assertIsDisplayed()
    }

    @Test fun halfOpenSheetSurvivesTurningSideways() {
        // Enough models that the sheet stops half-way in a tall window.
        listed = listOf(plain, quick) + (1..6).map { ModelSummary("m$it", displayName = "Extra $it", providerName = "Beta") }
        val composer = settings("a")
        // One content for both activities, so that the rebuilt one finds the state under the same keys.
        val content: @Composable () -> Unit = { ComposerControls(composer, false) }
        // Turning the phone rebuilds the activity from its saved state; the new one shows the same controls.
        val rebuild = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, saved: Bundle?) {
                if (saved != null) (activity as ComponentActivity).setContent(content = content)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        val app = rule.activity.application
        app.registerActivityLifecycleCallbacks(rebuild)
        try {
            rule.activityRule.scenario.onActivity { it.setContent(content = content) }
            rule.onNodeWithText("Model A").performClick()
            rule.onNodeWithText("Alpha").assertIsDisplayed()
            // Half-open: the end of the list is below the screen.
            rule.onNodeWithText("Extra 6").assertIsNotDisplayed()

            turnSideways()
            rule.waitUntil(10_000) { rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Alpha").assertIsDisplayed()

            // And back: the sheet, open in full when sideways, opens again when held upright.
            turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            rule.waitUntil(10_000) { rule.onAllNodesWithText("Alpha").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Alpha").assertIsDisplayed()
        } finally {
            app.unregisterActivityLifecycleCallbacks(rebuild)
        }
    }

    @Test fun searchAndFirstResultStayAboveKeyboard() {
        // As many models as a real server lists, so that the sheet opens half-way.
        listed = listOf(plain, quick) + (1..20).map { ModelSummary("m$it", displayName = "Extra $it", providerName = "Beta") }
        val composer = settings("a")
        // As the app's own window: drawn edge to edge, resized for the keyboard, the controls at the bottom.
        rule.activityRule.scenario.onActivity {
            it.enableEdgeToEdge()
            it.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        rule.setContent {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Spacer(Modifier.weight(1f))
                ComposerControls(composer, false)
            }
        }
        rule.onNodeWithText("Model A").performClick()
        val search = hasSetTextAction()
        val firstRow = hasText("Model A") and isSelectable()
        rule.onNode(search).performClick()
        rule.waitUntil(5_000) { keyboardTop() != null }
        assertAboveKeyboard(search, firstRow)
        // Typing filters the list; the result is still there to tap.
        rule.onNode(search).performTextInput("model")
        assertAboveKeyboard(search, firstRow)
    }

    /** Where the keyboard starts on the screen, or null while none is shown. */
    private fun keyboardTop(): Int? {
        var top: Int? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            top = WindowInspector.getGlobalWindowViews().mapNotNull { view ->
                val ime = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
                if (ime == 0) return@mapNotNull null
                val at = IntArray(2).also(view::getLocationOnScreen)
                at[1] + view.height - ime
            }.minOrNull()
        }
        return top
    }

    /** Each node is on screen and ends above the keyboard, once the keyboard has finished moving in. */
    private fun assertAboveKeyboard(vararg nodes: SemanticsMatcher) {
        fun bottom(node: SemanticsMatcher) = rule.onNode(node).fetchSemanticsNode().let { it.positionOnScreen.y + it.size.height }
        val above = runCatching {
            rule.waitUntil(3_000) {
                val top = keyboardTop() ?: return@waitUntil false
                nodes.all { bottom(it) <= top }
            }
        }.isSuccess
        nodes.forEach { rule.onNode(it).assertIsDisplayed() }
        assertTrue(
            "below the keyboard (top ${keyboardTop()}): " + nodes.map { bottom(it) },
            above,
        )
    }

    @Test fun sheetPicksEffortAndSearches() {
        val composer = settings("a")
        show(composer)
        rule.onNodeWithText("Model A").performClick()
        rule.onNodeWithText("High").performClick()
        rule.runOnIdle { assertEquals("high", composer.choices.value.effort) }
        rule.onNode(hasSetTextAction()).performTextInput("bet")
        rule.onNodeWithText("Model B").assertExists()
        rule.onNodeWithText("Alpha").assertDoesNotExist()
        rule.onNodeWithText("Done").performClick()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test fun fastHiddenWithoutFast() {
        val composer = settings("a")
        show(composer)
        rule.onNodeWithText("Fast").assertDoesNotExist()
        rule.runOnIdle { composer.pickModel("b") }
        rule.onNodeWithText("Fast").assertIsNotSelected().performClick()
        rule.onNodeWithText("Fast").assertIsSelected()
        rule.runOnIdle { assertEquals(true, composer.choices.value.fast) }
    }

    @Test fun chipAndFastDisabledWhileBusy() {
        show(settings("b"), busy = true)
        rule.onNodeWithText("Model B").assertIsNotEnabled()
        rule.onNodeWithText("Fast").assertIsNotEnabled()
        rule.onNodeWithText("Web").assertIsEnabled()
    }

    @Test fun webSwitchToggles() {
        val composer = settings("a")
        show(composer)
        rule.onNodeWithText("Web").assertIsNotSelected().performClick()
        rule.onNodeWithText("Web").assertIsSelected()
        rule.waitUntil { requests.any { Channels.SETTINGS_UPDATE_WEB_SEARCH in it } }
        rule.onNodeWithText("Web").performClick()
        rule.onNodeWithText("Web").assertIsNotSelected()
        rule.runOnIdle { assertEquals(false, composer.webSearch.value) }
    }

    @Test fun mdxSwitchSetsFormat() {
        val composer = settings("a")
        var chatFormat by mutableStateOf<String?>(null)
        var busy by mutableStateOf(false)
        val set = mutableListOf<String>()
        rule.setContent {
            ComposerControls(composer, busy, chatFormat) {
                set += it
                chatFormat = it
            }
        }
        // With no chat yet, the switch sets the format of new chats.
        rule.onNodeWithText("MDX").assertIsSelected().performClick()
        rule.onNodeWithText("MDX").assertIsNotSelected()
        rule.runOnIdle {
            assertEquals("md", composer.choices.value.newChatFormat)
            assertEquals(emptyList<String>(), set)
        }
        // An existing chat shows and switches its own.
        rule.runOnIdle { chatFormat = "md" }
        rule.onNodeWithText("MDX").assertIsNotSelected().performClick()
        rule.onNodeWithText("MDX").assertIsSelected()
        rule.runOnIdle {
            assertEquals(listOf("mdx"), set)
            assertEquals("md", composer.choices.value.newChatFormat)
            busy = true
        }
        rule.onNodeWithText("MDX").assertIsNotEnabled()
    }

    private class MemoryPrefs : ComposerPrefsStore {
        private var saved: ComposerChoices? = null

        override fun load(): ComposerChoices? = saved

        override fun save(c: ComposerChoices) {
            saved = c
        }

        override fun clear() {
            saved = null
        }
    }
}

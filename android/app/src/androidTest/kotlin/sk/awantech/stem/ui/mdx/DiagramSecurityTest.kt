package sk.awantech.stem.ui.mdx

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.BuildConfig
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.ComponentSpec

/**
 * The diagram web view's lock-down, on the device. Each protection that can be switched off has a
 * control that switches it off and shows the same check then sees the attack succeed.
 */
@RunWith(AndroidJUnit4::class)
class DiagramSecurityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var server: ProbeServer
    private val shown = mutableStateListOf<Pair<ComponentSpec.Diagram, DiagramLockdown>>()
    private val failedText get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.diagram_failed)

    @Before
    fun setUp() {
        onMain { DiagramOutcomes.clear() }
        server = ProbeServer()
        rule.setContent {
            // Scrolling, as a chat is: a fixed height is not cut to the screen here.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                shown.forEach { (spec, lockdown) -> key(spec.source) { MdxDiagram(spec, dark = false, lockdown = lockdown) } }
            }
        }
    }

    @After
    fun tearDown() {
        server.close()
        onMain { shown.clear() }
        rule.waitForIdle()
    }

    @Test
    fun hostileSourceRunsNoScript() {
        val hostile = "flowchart TD\n" +
            "  A[\"<img src=x onerror=window.ran=1;diagram.postMessage(JSON.stringify({height:4321}))>\"] --> " +
            "B[\"<script>window.ran=2;diagram.postMessage(JSON.stringify({height:4321}))</script>\"]\n" +
            "  click A \"javascript:window.ran=3\"\n"
        val view = show(hostile)
        awaitDrawn(hostile)
        Thread.sleep(QUIET_MS)
        assertEquals("undefined", js(view, "String(window.ran)"))
        assertEquals("0", js(view, "document.querySelectorAll('#d script, #d [onerror], #d a[href^=javascript]').length"))
        val height = (DiagramOutcomes.snapshot().entries.single { it.key.source == hostile.trim() }.value as DiagramOutcome.Drawn).height
        assertNotEquals("the source posted a message", 4321, height)
    }

    @Test
    fun networkFileContentStorageRefused() {
        assertNoRequestReachesServer(DiagramLockdown())
        val none = DiagramLockdown(policy = false, refuseRequests = false, blockNetwork = false)
        assertNoRequestReachesServer(none.copy(policy = true), FLOWCHART_2)
        assertNoRequestReachesServer(none.copy(refuseRequests = true), FLOWCHART_3)
        assertNoRequestReachesServer(none.copy(blockNetwork = true), FLOWCHART_4)

        val view = webViews().first()
        js(
            view,
            """
            window.leaks = [];
            for (const url of ['file:///android_asset/diagram/diagram.html', 'content://settings/system',
                               '$ORIGIN/res/raw/pele_license.txt', '$ORIGIN/assets/diagram/diagram.html?again']) {
              fetch(url).then(() => leaks.push('fetch ' + url)).catch(() => {});
              const i = new Image(); i.onload = () => leaks.push('img ' + url); i.src = url;
            }
            'sent'
            """.trimIndent(),
        )
        Thread.sleep(QUIET_MS)
        assertEquals("[]", js(view, "JSON.stringify(window.leaks)"))
        assertEquals("refused", js(view, "(() => { try { localStorage.setItem('p', '1'); return 'stored' } catch (e) { return 'refused' } })()"))
        assertEquals("", js(view, "document.cookie = 'probe=1; Secure'; document.cookie"))
        // No WebView setting turns these off. They are allowed because only the page's own three
        // scripts can run, and none of them stores anything; a WebView change here should be seen.
        assertEquals("object object object", js(view, "[typeof sessionStorage, typeof indexedDB, typeof caches].join(' ')"))
    }

    @Test
    fun networkRequestReachesServerWithoutLockdown() {
        val view = show(FLOWCHART, DiagramLockdown(policy = false, refuseRequests = false, blockNetwork = false))
        awaitDrawn(FLOWCHART)
        requestFromPage(view)
        assertTrue("control: without the lockdown the request must arrive", server.awaitHit(QUIET_MS))
    }

    @Test
    fun navigationRefused() {
        val view = show(FLOWCHART)
        awaitDrawn(FLOWCHART)
        js(view, "window.marker = 'first load'")
        for (attempt in navigations(server.url)) {
            js(view, attempt)
            Thread.sleep(QUIET_MS)
            assertEquals("still the diagram page after: $attempt", DiagramWebView.PAGE, onMain { view.url })
            assertEquals("the page reloaded after: $attempt", "first load", js(view, "window.marker"))
        }
        assertFalse("a navigation reached the server: ${server.paths}", server.awaitHit(0))
    }

    @Test
    fun navigationLeavesPageWithoutLockdown() {
        val view = show(FLOWCHART, DiagramLockdown(policy = false, refuseRequests = false, blockNetwork = false, refuseNavigation = false))
        awaitDrawn(FLOWCHART)
        js(view, "location.href = '${server.url}nav'; 'x'")
        assertTrue("control: without the lockdown the navigation must arrive", server.awaitHit(QUIET_MS))
    }

    @Test
    fun inlineScriptBlocked() {
        val view = show(FLOWCHART)
        awaitDrawn(FLOWCHART)
        injectInlineScripts(view)
        Thread.sleep(QUIET_MS)
        assertEquals("an inline script ran", "undefined", js(view, "String(window.ran)"))
        val violations = js(view, "JSON.stringify(window.violations)")!!
        assertTrue("no policy violation: $violations", "script-src" in violations)
    }

    @Test
    fun inlineScriptRunsWithoutPolicy() {
        val view = show(FLOWCHART, DiagramLockdown(policy = false))
        awaitDrawn(FLOWCHART)
        injectInlineScripts(view)
        Thread.sleep(QUIET_MS)
        assertNotEquals("control: without the policy the inline script must run", "undefined", js(view, "String(window.ran)"))
    }

    @Test
    fun rendererCrashShowsCodeBlock() {
        assertTrue(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_VIEW_RENDERER_TERMINATE))
        val pid = Process.myPid()
        val view = show(FLOWCHART)
        show(FLOWCHART_2)
        awaitDrawn(FLOWCHART)
        awaitDrawn(FLOWCHART_2)
        assertTrue(onMain { WebViewCompat.getWebViewRenderProcess(view)!!.terminate() })

        rule.waitUntil(WAIT_MS) { rule.onAllNodes(hasText(failedText)).fetchSemanticsNodes().size == 2 }
        rule.onNode(hasText(FLOWCHART)).assertExists()
        rule.onNode(hasText(FLOWCHART_2)).assertExists()
        assertTrue("a diagram web view outlived the renderer", webViews().isEmpty())
        assertEquals(Lifecycle.State.RESUMED, rule.activityRule.scenario.state)
        assertEquals(pid, Process.myPid())

        show(FLOWCHART_3)
        awaitDrawn(FLOWCHART_3)
    }

    @Test
    fun silentRendererFallsBackAfter10s() {
        val blocker = show(FLOWCHART)
        awaitDrawn(FLOWCHART)
        // Every diagram shares one renderer; keeping it busy keeps the next diagram from ever reporting.
        js(blocker, "setTimeout(() => { const t = Date.now(); while (Date.now() - t < $BUSY_MS) {} }, 0); 'busy'")
        val start = System.currentTimeMillis()
        show(FLOWCHART_2)

        Thread.sleep(8_000)
        rule.onNode(hasText(failedText)).assertDoesNotExist()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(failedText)).fetchSemanticsNodes().isNotEmpty() }
        val elapsed = System.currentTimeMillis() - start
        println("DIAGRAM silent renderer fell back after $elapsed ms")
        assertTrue("fell back after $elapsed ms", elapsed in 9_500..12_500)
        rule.onNode(hasText(FLOWCHART_2)).assertExists()
        assertEquals(DiagramOutcome.Failed, DiagramOutcomes.snapshot().entries.single { it.key.source == FLOWCHART_2.trim() }.value)
        assertEquals("one web view, the blocker's", 1, webViews().size)

        // The late height of the silent diagram, once the renderer is free, must not bring it back.
        Thread.sleep(BUSY_MS - elapsed + QUIET_MS)
        rule.onNode(hasText(failedText)).assertExists()
    }

    @Test
    fun hugeHeightIsCappedAndAppKeepsRunning() {
        val pid = Process.myPid()
        val view = show(FLOWCHART)
        awaitDrawn(FLOWCHART)
        js(view, "diagram.postMessage(JSON.stringify({ height: 10000000 })); 'sent'")
        rule.waitUntil(WAIT_MS) {
            (DiagramOutcomes.snapshot().entries.single { it.key.source == FLOWCHART.trim() }.value as DiagramOutcome.Drawn).height == MAX_HEIGHT_DP
        }
        rule.waitForIdle()
        assertEquals(1, webViews().size)
        assertEquals(Lifecycle.State.RESUMED, rule.activityRule.scenario.state)
        assertEquals(pid, Process.myPid())

        // Opened again, it starts at the stored height without breaking the layout.
        onMain { shown.clear() }
        rule.waitForIdle()
        onMain { shown.add(spec(FLOWCHART) to DiagramLockdown()) }
        rule.waitForIdle()
        assertEquals(Lifecycle.State.RESUMED, rule.activityRule.scenario.state)
    }

    @Test
    fun failedDiagramNotRetriedInSession() {
        val view = show(FLOWCHART)
        awaitDrawn(FLOWCHART)
        assertTrue(onMain { WebViewCompat.getWebViewRenderProcess(view)!!.terminate() })
        rule.waitUntil(WAIT_MS) { rule.onAllNodes(hasText(failedText)).fetchSemanticsNodes().isNotEmpty() }

        val broken = "flowchart TD\n  A --> [[[\n"
        show(broken)
        rule.waitUntil(WAIT_MS) { rule.onAllNodes(hasText(failedText)).fetchSemanticsNodes().size == 2 }
        assertEquals(DiagramOutcome.Failed, DiagramOutcomes.snapshot().entries.single { it.key.source == broken.trim() }.value)

        // The chat closed and opened again: both show their code at once and no web view is made.
        onMain { shown.clear() }
        rule.waitForIdle()
        rule.onNode(hasText(failedText)).assertDoesNotExist()
        onMain {
            shown.add(spec(FLOWCHART) to DiagramLockdown())
            shown.add(spec(broken) to DiagramLockdown())
        }
        rule.waitForIdle()
        assertEquals(2, rule.onAllNodes(hasText(failedText)).fetchSemanticsNodes().size)
        repeat(10) {
            assertTrue("a failed diagram was tried again", webViews().isEmpty())
            Thread.sleep(100)
        }
    }

    @Test
    fun debuggingOffInRelease() {
        // Each new diagram view sets the switch from the build type, whatever it was before.
        onMain { DiagramWebView.allowDebugging(debugBuild = !BuildConfig.DEBUG) }
        show(FLOWCHART)
        awaitDrawn(FLOWCHART)
        assertEquals(BuildConfig.DEBUG, DiagramWebView.debuggingEnabled)

        // A debuggable app keeps its WebView debugger whatever the switch says, so the socket can
        // only show here that the probe sees a debugger; in a release build it must be absent.
        val socket = "webview_devtools_remote_${Process.myPid()}"
        val listening = runCatching {
            LocalSocket().use { it.connect(LocalSocketAddress(socket, LocalSocketAddress.Namespace.ABSTRACT)) }
        }.isSuccess
        assertEquals("control: the debugger socket of a debuggable build", BuildConfig.DEBUG, listening)
    }

    private fun spec(source: String) = ComponentSpec.Diagram(null, source, closed = true, path = listOf(shown.size))

    /** Adds a closed diagram of [source] and returns its web view. */
    private fun show(source: String, lockdown: DiagramLockdown = DiagramLockdown()): WebView {
        val before = webViews()
        onMain { shown.add(spec(source) to lockdown) }
        rule.waitUntil(WAIT_MS) { webViews().size > before.size }
        return webViews().single { it !in before }
    }

    private fun awaitDrawn(source: String) {
        rule.waitUntil(WAIT_MS) {
            DiagramOutcomes.snapshot().any { it.key.source == source.trim() && it.value is DiagramOutcome.Drawn }
        }
    }

    private fun assertNoRequestReachesServer(lockdown: DiagramLockdown, source: String = FLOWCHART) {
        val view = show(source, lockdown)
        awaitDrawn(source)
        requestFromPage(view)
        assertFalse("request arrived with $lockdown: ${server.paths}", server.awaitHit(QUIET_MS))
    }

    /** A fetch, an XHR, an image, a stylesheet and an iframe, each to the probe server. */
    private fun requestFromPage(view: WebView) {
        val url = server.url
        js(
            view,
            """
            fetch('${url}fetch').catch(() => {});
            const x = new XMLHttpRequest(); x.open('GET', '${url}xhr'); x.send();
            new Image().src = '${url}img';
            const l = document.createElement('link'); l.rel = 'stylesheet'; l.href = '${url}css'; document.head.appendChild(l);
            const f = document.createElement('iframe'); f.src = '${url}frame'; document.body.appendChild(f);
            'sent'
            """.trimIndent(),
        )
    }

    /** A script element and an event handler attribute, both inline, each setting `window.ran`. */
    private fun injectInlineScripts(view: WebView) {
        js(
            view,
            """
            window.violations = [];
            document.addEventListener('securitypolicyviolation', (e) => violations.push(e.effectiveDirective));
            const s = document.createElement('script');
            s.textContent = "window.ran = 'script'";
            document.body.appendChild(s);
            document.body.insertAdjacentHTML('beforeend', '<img src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" onload="window.ran = \'handler\'" onerror="window.ran = \'handler\'">');
            'injected'
            """.trimIndent(),
        )
    }

    private fun navigations(url: String) = listOf(
        "location.href = '${url}href'; 'x'",
        "location.replace('${url}replace'); 'x'",
        "window.open('${url}open'); 'x'",
        "const a = document.createElement('a'); a.href = '${url}link'; document.body.appendChild(a); a.click(); 'x'",
        "const fm = document.createElement('form'); fm.method = 'post'; fm.action = '${url}post'; document.body.appendChild(fm); fm.submit(); 'x'",
        "location.href = '${DiagramWebView.PAGE}?again'; 'x'",
    )

    private fun webViews(): List<WebView> = onMain {
        val found = mutableListOf<WebView>()
        fun walk(v: View) {
            if (v is WebView) found += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(rule.activity.window.decorView)
        found
    }

    /** Runs [script] in the page, as a script already running there would, and returns its result. */
    private fun js(view: WebView, script: String): String? {
        val result = arrayOfNulls<String>(1)
        val done = CountDownLatch(1)
        onMain {
            view.evaluateJavascript(script) { value ->
                result[0] = value?.removeSurrounding("\"")
                done.countDown()
            }
        }
        assertTrue("script did not finish", done.await(WAIT_MS, TimeUnit.MILLISECONDS))
        return result[0]
    }

    private fun <T> onMain(block: () -> T): T {
        var value: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { value = runCatching(block) }
        return value!!.getOrThrow()
    }

    /** A local HTTP server in the test process that records every request that reaches it. */
    private class ProbeServer {
        private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/"
        val paths = CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    try {
                        client.use {
                            val line = it.getInputStream().bufferedReader().readLine() ?: ""
                            paths.add(line.split(" ").getOrElse(1) { "?" })
                            it.getOutputStream().write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                    } catch (_: IOException) {
                        // A client that hung up before the answer; any path it sent is already recorded.
                    }
                }
            }
        }

        fun awaitHit(timeoutMs: Long): Boolean {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (paths.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(50)
            return paths.isNotEmpty()
        }

        fun close() = socket.close()
    }

    private companion object {
        const val ORIGIN = "https://appassets.androidplatform.net"
        const val WAIT_MS = 10_000L
        const val QUIET_MS = 2_500L
        const val BUSY_MS = 15_000L
        const val FLOWCHART = "flowchart TD\n  A[Start] --> B{Ready?}\n  B -->|yes| C[Draw]\n  B -->|no| A\n"
        const val FLOWCHART_2 = "flowchart LR\n  A[Ask] --> B[Answer]\n"
        const val FLOWCHART_3 = "flowchart LR\n  A[Plan] --> B[Build]\n"
        const val FLOWCHART_4 = "flowchart LR\n  A[Read] --> B[Write]\n"
    }
}

package sk.awantech.stem.ui.mdx

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import sk.awantech.stem.BuildConfig
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.ui.markdown.CodeBlock
import sk.awantech.stem.ui.theme.diagramThemeCss

/**
 * A Mermaid diagram, drawn by pele in a locked-down web view, growing line by line while the reply
 * streams. Source pele can't draw, a renderer that crashed or never answered, all show the source
 * in a code block instead.
 */
@Composable
fun MdxDiagram(spec: ComponentSpec.Diagram, dark: Boolean) = MdxDiagram(spec, dark, DiagramLockdown())

@Composable
internal fun MdxDiagram(spec: ComponentSpec.Diagram, dark: Boolean, lockdown: DiagramLockdown) {
    var failed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        spec.title?.takeIf { it.isNotEmpty() }?.let { title ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_workflow), null, Modifier.size(16.dp))
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
        }
        val code = spec.source.trim()
        if (code.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val drawn = if (spec.closed) code else spec.source
            val outcomeKey = DiagramOutcomes.Key(drawn, maxWidth.value.roundToInt(), dark)
            if (failed || DiagramOutcomes[outcomeKey] == DiagramOutcome.Failed) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CodeBlock("mermaid", spec.source)
                    Text(
                        stringResource(R.string.diagram_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                DiagramFrame(drawn, live = !spec.closed, dark, outcomeKey, lockdown) {
                    DiagramOutcomes[it] = DiagramOutcome.Failed
                    failed = true
                }
            }
        }
    }
}

@Composable
private fun DiagramFrame(
    source: String,
    live: Boolean,
    dark: Boolean,
    outcomeKey: DiagramOutcomes.Key,
    lockdown: DiagramLockdown,
    onFailed: (DiagramOutcomes.Key) -> Unit,
) {
    // A diagram drawn before keeps its height, so the list does not jump while it draws again.
    var height by remember { mutableIntStateOf((DiagramOutcomes[outcomeKey] as? DiagramOutcome.Drawn)?.height ?: 0) }
    var reported by remember { mutableStateOf(false) }
    val currentKey by rememberUpdatedState(outcomeKey)
    val currentLive by rememberUpdatedState(live)
    val fail by rememberUpdatedState(onFailed)
    Box(Modifier.fillMaxWidth().height(maxOf(height, MIN_HEIGHT_DP).dp), contentAlignment = Alignment.Center) {
        // A new page for a new width or a light/dark switch, so it draws in the new colours.
        key(dark, outcomeKey.widthDp) {
            AndroidView(
                factory = { context ->
                    DiagramWebView(context, dark, lockdown, object : DiagramWebView.Events {
                        override fun onHeight(dp: Int) {
                            height = dp
                            reported = true
                            if (!currentLive) DiagramOutcomes[currentKey] = DiagramOutcome.Drawn(dp)
                        }

                        override fun onFailed() = fail(currentKey)
                    })
                },
                modifier = Modifier.fillMaxSize(),
                update = { it.draw(source, live) },
                onRelease = { it.destroy() },
            )
        }
        if (!reported) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
    }
}

/** How a diagram's drawing ended, kept for the session. */
internal sealed interface DiagramOutcome {
    data class Drawn(val height: Int) : DiagramOutcome
    data object Failed : DiagramOutcome
}

/**
 * The newest [MAX] diagrams drawn or failed in this process, so a chat opened again keeps its
 * heights and does not retry a diagram that crashed the renderer. Holds diagram source, so it is
 * cleared when the pairing goes.
 */
internal object DiagramOutcomes {
    data class Key(val source: String, val widthDp: Int, val dark: Boolean)

    private const val MAX = 200

    /** Access order, so the diagrams looked at last are the ones kept. */
    private val outcomes = object : LinkedHashMap<Key, DiagramOutcome>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Key, DiagramOutcome>) = size > MAX
    }

    operator fun get(key: Key): DiagramOutcome? = synchronized(outcomes) { outcomes[key] }

    operator fun set(key: Key, outcome: DiagramOutcome) {
        synchronized(outcomes) { outcomes[key] = outcome }
    }

    @VisibleForTesting
    fun snapshot(): Map<Key, DiagramOutcome> = synchronized(outcomes) { outcomes.toMap() }

    fun clear() = synchronized(outcomes) { outcomes.clear() }
}

/**
 * The diagram web view's protections. All on in the app; each can be switched off only so a
 * device test can show that its check notices the protection missing.
 */
internal data class DiagramLockdown(
    /** The page's Content-Security-Policy meta tag. */
    val policy: Boolean = true,
    /** Requests other than the page and its scripts are answered with an empty 403. */
    val refuseRequests: Boolean = true,
    /** `WebSettings.setBlockNetworkLoads`. */
    val blockNetwork: Boolean = true,
    /** Every navigation after the first load is cancelled. */
    val refuseNavigation: Boolean = true,
)

/**
 * One locked-down web view drawing one diagram. The page and its three scripts come from the
 * app's assets through the androidx.webkit asset loader, which gives the page a real https origin
 * for the message listener; every other request and every navigation is refused. The only way
 * back from the page is that listener, which takes the drawing's height and a draw error.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
internal class DiagramWebView(
    context: Context,
    dark: Boolean,
    private val lockdown: DiagramLockdown,
    private val events: Events,
) : FrameLayout(context) {
    interface Events {
        /** The drawing's height in CSS pixels, which are dp at the page's initial scale of 1. */
        fun onHeight(dp: Int)

        /** Pele could not draw the final source, the renderer died, or it never reported. */
        fun onFailed()
    }

    private val assets = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()
    private val page = context.assets.open("diagram/diagram.html").bufferedReader().use { it.readText() }
        .replace(THEME_MARKER, diagramThemeCss(dark))
        .let { if (lockdown.policy) it else it.replace(POLICY_TAG, "") }
        .toByteArray()
    private val handler = Handler(Looper.getMainLooper())
    private val stopped = Runnable { fail() }
    private var web: WebView? = null

    /** The source and mode the page was last asked to draw. */
    private var drawn: Pair<String, Boolean>? = null
    /** True once the page, and its draw function, has loaded. */
    private var ready = false
    private var reported = false
    private var timing = false
    private var failed = false

    init {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            val view = WebView(context)
            web = view
            lockDown(view)
            WebViewCompat.addWebMessageListener(view, "diagram", setOf(ORIGIN)) { _, message, sourceOrigin, isMainFrame, _ ->
                if (isMainFrame && sourceOrigin.toString().trimEnd('/') == ORIGIN) receive(message.data)
            }
            addView(view, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.loadUrl(PAGE)
        } else {
            // Without the listener the page could never report; show the source.
            handler.post { fail() }
        }
    }

    private fun lockDown(view: WebView) {
        allowDebugging(BuildConfig.DEBUG)
        view.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = lockdown.blockNetwork
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(false)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            // The page draws in the theme's own colours; darkening them again would invert them.
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(view.settings, false)
        }
        // This is the app's only web view, so refusing cookies process-wide touches nothing else.
        CookieManager.getInstance().setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = OVER_SCROLL_NEVER
        view.webChromeClient = object : WebChromeClient() {
            // Pele's errors quote the diagram source, which must never reach the log.
            override fun onConsoleMessage(consoleMessage: ConsoleMessage) = true
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                return when {
                    url == PAGE -> WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(page))
                    url in SCRIPTS -> assets.shouldInterceptRequest(request.url) ?: refused()
                    lockdown.refuseRequests -> refused()
                    else -> null
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = lockdown.refuseNavigation

            override fun onPageFinished(view: WebView, url: String) {
                if (url != PAGE || view !== web) return
                ready = true
                redraw()
            }

            // One renderer serves every web view, so its death ends them all; each falls back to
            // its source and the app keeps running. A crash and a kill are treated the same.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === web) fail() else view.destroy()
                return true
            }
        }
    }

    /** Draws [source]; while [live], from its complete lines only, keeping the last drawing that worked. */
    fun draw(source: String, live: Boolean) {
        if (failed || drawn == source to live) return
        drawn = source to live
        if (!live && !reported && !timing) {
            timing = true
            handler.postDelayed(stopped, TIMEOUT_MS)
        }
        // Before the page has loaded, onPageFinished draws the latest source instead.
        if (ready) redraw()
    }

    private fun redraw() {
        val (source, live) = drawn ?: return
        web?.evaluateJavascript("draw(${json(source)}, $live)", null)
    }

    private fun receive(data: String?) {
        if (failed) return
        val body = runCatching { Json.parseToJsonElement(data ?: "").jsonObject }.getOrNull() ?: return
        val height = (body["height"] as? JsonPrimitive)?.content?.toDoubleOrNull()
        if (height != null && height > 0) {
            reported = true
            handler.removeCallbacks(stopped)
            events.onHeight(diagramHeightDp(height))
        } else if (body.containsKey("error")) {
            fail()
        }
    }

    private fun fail() {
        if (failed) return
        failed = true
        release()
        events.onFailed()
    }

    private fun release() {
        handler.removeCallbacks(stopped)
        web?.let {
            web = null
            removeView(it)
            it.destroy()
        }
    }

    fun destroy() = release()

    companion object {
        const val ORIGIN = "https://appassets.androidplatform.net"
        const val PAGE = "$ORIGIN/assets/diagram/diagram.html"
        private val SCRIPTS = setOf(
            "$ORIGIN/assets/diagram/pele.global.js",
            "$ORIGIN/assets/diagram/purify.min.js",
            "$ORIGIN/assets/diagram/draw.js",
        )

        /** A renderer that has not reported a height by then counts as stopped. */
        private const val TIMEOUT_MS = 10_000L
        private const val THEME_MARKER = "/*theme*/"
        private val POLICY_TAG = Regex("<meta http-equiv=\"Content-Security-Policy\"[^>]*>")

        /** Whether web contents debugging was last switched on. */
        var debuggingEnabled = false
            private set

        /** Web contents debugging, on only in debug builds. */
        fun allowDebugging(debugBuild: Boolean) {
            debuggingEnabled = debugBuild
            WebView.setWebContentsDebuggingEnabled(debugBuild)
        }

        private fun refused() =
            WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

        /** The source as a JSON string literal; "</" is split so it can never end a script element. */
        fun json(value: String): String = JsonPrimitive(value).toString().replace("</", "<\\/")
    }
}

private const val MIN_HEIGHT_DP = 60

/**
 * The tallest a diagram is drawn; a taller drawing is clipped. Compose cannot represent a fixed
 * height past about 262 000 px, which is some 65 000 dp at the densest screens, and throws when
 * asked to; this stays well under it.
 */
internal const val MAX_HEIGHT_DP = 16_000

/** The page's reported height in CSS pixels, as dp the frame can take. */
internal fun diagramHeightDp(reported: Double): Int = kotlin.math.ceil(reported.coerceAtMost(MAX_HEIGHT_DP.toDouble())).toInt()

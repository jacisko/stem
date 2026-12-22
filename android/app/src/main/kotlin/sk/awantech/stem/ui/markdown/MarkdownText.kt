package sk.awantech.stem.ui.markdown

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import sk.awantech.stem.core.markdown.InlineRun
import sk.awantech.stem.core.markdown.InlineText
import sk.awantech.stem.core.markdown.linkAllowed
import sk.awantech.stem.ui.Route

/** Where a tap on a link in a reply goes. */
internal sealed interface LinkTarget {
    /** A screen of this app. */
    data class InApp(val route: Route) : LinkTarget

    /** Whatever app the phone has for it. */
    data object External : LinkTarget

    data object Refused : LinkTarget
}

/** Reply text is untrusted: only [linkAllowed] links go anywhere. */
internal fun linkTarget(url: String): LinkTarget {
    if (!linkAllowed(url)) return LinkTarget.Refused
    if (!url.startsWith("stem:", ignoreCase = true)) return LinkTarget.External
    return Route.fromLink(url)?.let(LinkTarget::InApp) ?: LinkTarget.Refused
}

/** The handler for links in replies; [open] shows a screen of this app. */
@Composable
internal fun rememberReplyUriHandler(open: (Route) -> Unit): UriHandler {
    val platform = LocalUriHandler.current
    val show by rememberUpdatedState(open)
    return remember(platform) {
        object : UriHandler {
            override fun openUri(uri: String) {
                when (val target = linkTarget(uri)) {
                    is LinkTarget.InApp -> show(target.route)
                    LinkTarget.External -> try {
                        platform.openUri(uri)
                    } catch (_: IllegalArgumentException) {
                        // No app on the phone takes this kind of link.
                    }
                    LinkTarget.Refused -> Unit
                }
            }
        }
    }
}

/** One run of inline Markdown as styled text with its links. */
internal fun annotate(
    text: String,
    linkColour: Color,
    codeBackground: Color = Color.Unspecified,
): AnnotatedString = buildAnnotatedString {
    val linkStyles = TextLinkStyles(SpanStyle(color = linkColour, textDecoration = TextDecoration.Underline))
    for (run in InlineText.parse(text)) {
        val link = run.link
        if (link == null) {
            appendStyled(run, codeBackground)
        } else {
            withLink(LinkAnnotation.Url(link, linkStyles)) {
                appendStyled(run, codeBackground)
            }
        }
    }
}

private fun AnnotatedString.Builder.appendStyled(run: InlineRun, codeBackground: Color) {
    if (!run.bold && !run.italic && !run.code && !run.strike) {
        append(run.text)
        return
    }
    val style = SpanStyle(
        fontWeight = FontWeight.Bold.takeIf { run.bold },
        fontStyle = FontStyle.Italic.takeIf { run.italic },
        fontFamily = FontFamily.Monospace.takeIf { run.code },
        background = if (run.code) codeBackground else Color.Unspecified,
        textDecoration = TextDecoration.LineThrough.takeIf { run.strike },
    )
    withStyle(style) { append(run.text) }
}

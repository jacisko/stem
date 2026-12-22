package sk.awantech.stem.core.net

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

object PairLink {
    /** Must match the server, which hashes the normalized code. */
    fun normalizeCode(input: String): String =
        input.uppercase().filter { it in '2'..'9' || it in 'A'..'Z' }

    fun normalizeUrl(input: String): String {
        var url = input.trim().trimEnd('/')
        if (url.isNotEmpty() && "://" !in url) url = "https://$url"
        return url
    }

    /** `stem://pair?url=<origin>&code=<ABCD-EFGH>`, as the server address and the code. */
    fun parse(uri: String): Pair<String, String>? {
        val link = try {
            URI(uri)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!link.scheme.equals("stem", ignoreCase = true) || !link.host.equals("pair", ignoreCase = true)) return null
        val items = link.rawQuery?.split('&').orEmpty().map { it.substringBefore('=') to it.substringAfter('=', "") }
        fun value(name: String): String? {
            val raw = items.firstOrNull { decode(it.first) == name }?.second ?: return null
            // A form-encoded "+" means a space, whether it arrived bare or escaped.
            return decode(raw).replace('+', ' ').takeIf { it.isNotEmpty() }
        }
        val server = value("url") ?: value("serverUrl") ?: return null
        val code = value("code") ?: return null
        return normalizeUrl(server) to code
    }

    private fun decode(text: String): String = URLDecoder.decode(text, "UTF-8")

    /**
     * Why [serverUrl] cannot be used, or null when it can. The token only travels
     * over https; [allowLoopbackHttp] also lets a debug build reach a server on
     * the development PC.
     */
    fun validate(serverUrl: String, allowLoopbackHttp: Boolean): Problem? {
        val url = serverUrl.toHttpUrlOrNull() ?: return Problem.NotUrl
        if (url.isHttps || (allowLoopbackHttp && url.host in setOf("localhost", "127.0.0.1"))) return null
        return Problem.NotHttps
    }
}

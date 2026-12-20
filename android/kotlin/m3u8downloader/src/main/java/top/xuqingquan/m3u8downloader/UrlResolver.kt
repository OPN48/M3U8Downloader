package top.xuqingquan.m3u8downloader

import java.net.URI

/**
 * RFC 3986 / RFC 8216 URL resolution without Android Uri.
 * Keeps query strings and host:port.
 */
object UrlResolver {

    @JvmStatic
    fun resolve(baseUrl: String, reference: String): String {
        val ref = reference.trim()
        if (ref.isEmpty()) {
            throw PlaylistException("Empty URI reference")
        }
        if (hasScheme(ref)) {
            return ref
        }
        if (ref.startsWith("//")) {
            val scheme = schemeOf(baseUrl) ?: "https"
            return "$scheme:$ref"
        }
        if (baseUrl.isBlank()) {
            return ref
        }
        return try {
            URI(baseUrl).resolve(ref).toString()
        } catch (e: Exception) {
            throw PlaylistException("Cannot resolve URI '$ref' against '$baseUrl': ${e.message}")
        }
    }

    @JvmStatic
    fun isM3u8Url(url: String): Boolean {
        val withoutFragment = url.substringBefore('#')
        val path = withoutFragment.substringBefore('?')
        return path.contains(".m3u8", ignoreCase = true)
    }

    internal fun hasScheme(uri: String): Boolean {
        val colon = uri.indexOf(':')
        if (colon <= 0) {
            return false
        }
        val scheme = uri.substring(0, colon)
        if (!scheme[0].isLetter()) {
            return false
        }
        return scheme.all { it.isLetterOrDigit() || it == '+' || it == '.' || it == '-' }
    }

    internal fun schemeOf(url: String): String? {
        if (url.isBlank()) {
            return null
        }
        return try {
            URI(url).scheme
        } catch (e: Exception) {
            val colon = url.indexOf(':')
            if (colon > 0) url.substring(0, colon) else null
        }
    }
}

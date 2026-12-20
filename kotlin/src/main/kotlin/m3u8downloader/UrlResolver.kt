package m3u8downloader

import java.net.URI

object UrlResolver {
    fun resolve(baseUrl: String, reference: String): String {
        val ref = reference.trim()
        if (ref.isEmpty()) {
            throw PlaylistException("Empty URI reference")
        }
        if (hasScheme(ref)) {
            return ref
        }
        val base = URI(baseUrl)
        if (ref.startsWith("//")) {
            val scheme = base.scheme ?: "https"
            return "$scheme:$ref"
        }
        return base.resolve(ref).toString()
    }

    fun hasScheme(uri: String): Boolean {
        val colon = uri.indexOf(':')
        if (colon <= 0) return false
        val scheme = uri.substring(0, colon)
        if (!scheme[0].isLetter()) return false
        return scheme.all { it.isLetterOrDigit() || it == '+' || it == '.' || it == '-' }
    }
}

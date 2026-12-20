package top.xuqingquan.m3u8downloader

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Small HTTP helper for playlists and AES keys, with retries.
 */
internal object PlaylistFetcher {

    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 30000
    private const val MAX_REDIRECTS = 8
    private const val DEFAULT_RETRIES = 3

    fun fetchText(url: String, retries: Int = DEFAULT_RETRIES): String {
        return String(fetchBytes(url, retries), Charsets.UTF_8)
    }

    fun fetchBytes(url: String, retries: Int = DEFAULT_RETRIES): ByteArray {
        var lastError: Exception? = null
        var attempt = 0
        while (attempt < retries) {
            try {
                return fetchBytesOnce(url)
            } catch (e: Exception) {
                lastError = e
                attempt++
                if (attempt < retries) {
                    try {
                        Thread.sleep(300L * attempt)
                    } catch (ignored: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }
        throw DownloadException("Failed to fetch $url after $retries attempts", lastError)
    }

    private fun fetchBytesOnce(url: String): ByteArray {
        var current = url
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "M3U8Downloader")
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw DownloadException("Redirect without Location from $current")
                    current = UrlResolver.resolve(current, location)
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw DownloadException("HTTP $code fetching $current")
                }
                val input = connection.inputStream
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
                return output.toByteArray()
            } finally {
                connection.disconnect()
            }
        }
        throw DownloadException("Too many redirects fetching $url")
    }
}

package m3u8downloader

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

class HttpFetcher(
    private val headers: Map<String, String> = emptyMap(),
    timeoutSeconds: Long = 30,
    private val retries: Int = 3,
) {
    private val timeout: Duration = Duration.ofSeconds(timeoutSeconds.coerceAtLeast(1))
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(timeout)
        .build()

    fun getBytes(url: String, range: ByteRange? = null): ByteArray {
        if (url.startsWith("file:", ignoreCase = true)) {
            return readFileUrl(url, range)
        }
        var lastError: Exception? = null
        val attempts = retries.coerceAtLeast(0) + 1
        repeat(attempts) { attempt ->
            try {
                return request(url, range)
            } catch (e: Exception) {
                lastError = e
                if (attempt < attempts - 1) {
                    Thread.sleep(250L * (attempt + 1))
                }
            }
        }
        throw DownloadException("GET failed after $attempts attempt(s): $url (${lastError?.message})", lastError)
    }

    fun getText(url: String): String = getBytes(url).toString(Charsets.UTF_8)

    private fun request(url: String, range: ByteRange?): ByteArray {
        val builder = HttpRequest.newBuilder(URI.create(url))
            .timeout(timeout)
            .GET()
            .header("User-Agent", headers["User-Agent"] ?: "M3U8Downloader-Kotlin/1.0")
            .header("Accept", "*/*")
        headers.forEach { (name, value) ->
            if (!name.equals("User-Agent", ignoreCase = true)) {
                builder.header(name, value)
            }
        }
        if (range != null) {
            builder.header("Range", range.rangeHeader())
        }
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
        val code = response.statusCode()
        if (range != null) {
            if (code != 206 && code != 200) {
                throw DownloadException("HTTP $code for $url")
            }
        } else if (code !in 200..299) {
            throw DownloadException("HTTP $code for $url")
        }
        val body = response.body() ?: ByteArray(0)
        if (range != null && code == 200 && body.size.toLong() > range.length) {
            val start = range.offset.toInt()
            val end = (range.offset + range.length).toInt().coerceAtMost(body.size)
            if (start in 0 until body.size) {
                return body.copyOfRange(start, end)
            }
        }
        if (range != null && code == 206 && body.size.toLong() != range.length) {
            // Some servers return the requested slice; accept it if non-empty.
            if (body.isEmpty()) {
                throw DownloadException("Empty Range response for $url")
            }
        }
        return body
    }

    private fun readFileUrl(url: String, range: ByteRange?): ByteArray {
        val path = Path.of(URI.create(url))
        val bytes = Files.readAllBytes(path)
        if (range == null) return bytes
        val start = range.offset.toInt()
        val end = (range.offset + range.length).toInt().coerceAtMost(bytes.size)
        if (start < 0 || start >= bytes.size) {
            throw DownloadException("Range outside file: $url")
        }
        return bytes.copyOfRange(start, end)
    }
}

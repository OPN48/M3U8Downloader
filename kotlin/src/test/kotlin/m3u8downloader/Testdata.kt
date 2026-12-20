package m3u8downloader

import java.io.File

object Testdata {
    fun dir(): File {
        var current = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            val candidate = File(current, "testdata")
            if (candidate.isDirectory && File(candidate, "media_simple.m3u8").isFile) {
                return candidate
            }
            current = current.parentFile ?: return@repeat
        }
        error("Shared testdata/ directory not found from ${System.getProperty("user.dir")}")
    }

    fun read(name: String): String = File(dir(), name).readText()

    fun playlistUrl(name: String): String = "https://example.com/hls/vod/$name"
}

package m3u8downloader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CliTest {
    @Test
    fun parsesRequiredFlags() {
        val options = Cli.parse(
            arrayOf(
                "-u", "https://example.com/index.m3u8",
                "-d", "out",
                "-n", "movie",
                "-w", "8",
                "-H", "Referer: https://example.com/",
                "-H", "User-Agent: TestAgent",
                "--timeout", "12",
                "--retries", "4",
            ),
        )
        assertEquals("https://example.com/index.m3u8", options.url)
        assertEquals("out", options.outputDir.path)
        assertEquals("movie", options.outputName)
        assertEquals(8, options.workers)
        assertEquals("https://example.com/", options.headers["Referer"])
        assertEquals("TestAgent", options.headers["User-Agent"])
        assertEquals(12L, options.timeoutSeconds)
        assertEquals(4, options.retries)
    }

    @Test
    fun defaultsMatchSpec() {
        val options = Cli.parse(arrayOf("-u", "https://example.com/a.m3u8"))
        assertEquals(5, options.workers)
        assertEquals(30L, options.timeoutSeconds)
        assertEquals(3, options.retries)
        assertEquals("downloads", options.outputDir.path)
        assertEquals("output", options.outputName)
    }

    @Test
    fun helpFlag() {
        val options = Cli.parse(arrayOf("-h"))
        assertTrue(options.help)
        val text = Cli.helpText()
        assertTrue(text.contains("-u"))
        assertTrue(text.contains("-d"))
        assertTrue(text.contains("-n"))
        assertTrue(text.contains("-w"))
        assertTrue(text.contains("-H"))
        assertTrue(text.contains("--timeout"))
        assertTrue(text.contains("--retries"))
        assertTrue(text.contains("-h"))
    }
}

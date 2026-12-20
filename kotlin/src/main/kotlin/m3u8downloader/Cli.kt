package m3u8downloader

import java.io.File

data class CliOptions(
    val url: String? = null,
    val outputDir: File = File("downloads"),
    val outputName: String = "output",
    val workers: Int = 5,
    val headers: Map<String, String> = emptyMap(),
    val timeoutSeconds: Long = 30,
    val retries: Int = 3,
    val help: Boolean = false,
)

object Cli {
    fun parse(args: Array<String>): CliOptions {
        var url: String? = null
        var outputDir = File("downloads")
        var outputName = "output"
        var workers = 5
        val headers = linkedMapOf<String, String>()
        var timeoutSeconds = 30L
        var retries = 3
        var help = false

        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg == "-h" || arg == "--help" -> help = true
                arg == "-u" || arg == "--url" -> url = requireValue(args, ++i, arg)
                arg.startsWith("--url=") -> url = arg.substringAfter('=')
                arg == "-d" || arg == "--dir" -> outputDir = File(requireValue(args, ++i, arg))
                arg.startsWith("--dir=") -> outputDir = File(arg.substringAfter('='))
                arg == "-n" || arg == "--name" -> outputName = requireValue(args, ++i, arg)
                arg.startsWith("--name=") -> outputName = arg.substringAfter('=')
                arg == "-w" || arg == "--workers" || arg == "--threads" -> {
                    workers = requireValue(args, ++i, arg).toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid worker count")
                }
                arg.startsWith("--workers=") -> {
                    workers = arg.substringAfter('=').toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid worker count")
                }
                arg == "-H" || arg == "--header" -> {
                    parseHeader(requireValue(args, ++i, arg), headers)
                }
                arg.startsWith("-H") && arg.length > 2 && arg[2] != '-' -> {
                    parseHeader(arg.substring(2), headers)
                }
                arg.startsWith("--header=") -> parseHeader(arg.substringAfter('='), headers)
                arg == "--timeout" -> {
                    timeoutSeconds = requireValue(args, ++i, arg).toLongOrNull()
                        ?: throw IllegalArgumentException("Invalid timeout")
                }
                arg.startsWith("--timeout=") -> {
                    timeoutSeconds = arg.substringAfter('=').toLongOrNull()
                        ?: throw IllegalArgumentException("Invalid timeout")
                }
                arg == "--retries" -> {
                    retries = requireValue(args, ++i, arg).toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid retries")
                }
                arg.startsWith("--retries=") -> {
                    retries = arg.substringAfter('=').toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid retries")
                }
                arg.startsWith("-") -> throw IllegalArgumentException("Unknown option: $arg")
                url == null && (arg.contains("://") || arg.endsWith(".m3u8")) -> url = arg
                else -> throw IllegalArgumentException("Unexpected argument: $arg")
            }
            i++
        }

        if (workers < 1) throw IllegalArgumentException("Worker count must be >= 1")
        if (timeoutSeconds < 1) throw IllegalArgumentException("Timeout must be >= 1")
        if (retries < 0) throw IllegalArgumentException("Retries must be >= 0")
        if (outputName.isBlank()) throw IllegalArgumentException("Output name must not be empty")

        return CliOptions(
            url = url,
            outputDir = outputDir,
            outputName = outputName,
            workers = workers,
            headers = headers,
            timeoutSeconds = timeoutSeconds,
            retries = retries,
            help = help,
        )
    }

    fun helpText(): String = """
        |M3U8Downloader Kotlin CLI — HLS/M3U8 VOD downloader
        |
        |Usage:
        |  m3u8downloader -u <url> [options]
        |  ./gradlew -p kotlin run --args='-u <url> [options]'
        |
        |Options:
        |  -u, --url <url>         Playlist URL (required unless -h)
        |  -d, --dir <dir>         Output directory (default: downloads)
        |  -n, --name <name>       Output basename (default: output)
        |  -w, --workers <n>       Parallel download threads (default: 5)
        |  -H, --header <h>        Extra HTTP header, repeatable: "Name: Value"
        |      --timeout <sec>     HTTP timeout in seconds (default: 30)
        |      --retries <n>       Retry count after the first attempt (default: 3)
        |  -h, --help              Show this help
        |
        |Behavior:
        |  Master playlists: pick the variant with the highest BANDWIDTH.
        |  AES-128: RFC 8216 IV (explicit IV or media sequence) and PKCS7 unpadding.
        |  SAMPLE-AES is rejected. Missing EXT-X-ENDLIST downloads the current snapshot.
        |  Completed segment files are skipped. ffmpeg remuxes TS to MP4 when available.
        |
        |License: MITNC-1.0 (see ../LICENSE)
    """.trimMargin()

    private fun requireValue(args: Array<String>, index: Int, flag: String): String {
        if (index >= args.size) {
            throw IllegalArgumentException("Missing value for $flag")
        }
        return args[index]
    }

    private fun parseHeader(raw: String, headers: MutableMap<String, String>) {
        val colon = raw.indexOf(':')
        if (colon <= 0) {
            throw IllegalArgumentException("Header must be in 'Name: Value' form: $raw")
        }
        val name = raw.substring(0, colon).trim()
        val value = raw.substring(colon + 1).trim()
        if (name.isEmpty()) {
            throw IllegalArgumentException("Header name must not be empty")
        }
        headers[name] = value
    }
}

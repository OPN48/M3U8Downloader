package m3u8downloader

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val options = try {
        Cli.parse(args)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        System.err.println()
        System.err.println(Cli.helpText())
        exitProcess(2)
    }

    if (options.help || args.isEmpty()) {
        println(Cli.helpText())
        exitProcess(if (options.help || args.isEmpty()) 0 else 2)
    }

    val url = options.url
    if (url.isNullOrBlank()) {
        System.err.println("Missing playlist URL. Pass -u <url>.")
        System.err.println()
        System.err.println(Cli.helpText())
        exitProcess(2)
    }

    try {
        val result = Downloader(
            DownloadConfig(
                url = url,
                outputDir = options.outputDir,
                outputName = options.outputName,
                workers = options.workers,
                headers = options.headers,
                timeoutSeconds = options.timeoutSeconds,
                retries = options.retries,
            ),
        ).run()
        val finalFile = result.remuxedFile ?: result.mergedFile
        println("Done: ${finalFile.absolutePath}")
    } catch (e: Exception) {
        System.err.println("Error: ${e.message}")
        exitProcess(1)
    }
}

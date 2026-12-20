package m3u8downloader

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

object Merger {
    fun concatenate(inputs: List<File>, output: File) {
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { out ->
            for (file in inputs) {
                if (!file.isFile) {
                    throw DownloadException("Missing segment for merge: ${file.absolutePath}")
                }
                file.inputStream().use { input -> input.copyTo(out) }
            }
        }
    }

    fun ffmpegAvailable(): Boolean {
        return try {
            val process = ProcessBuilder("ffmpeg", "-version")
                .redirectErrorStream(true)
                .start()
            process.inputStream.bufferedReader().readText()
            process.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }

    fun remuxWithFfmpeg(input: File, output: File): Boolean {
        if (!ffmpegAvailable()) return false
        output.parentFile?.mkdirs()
        if (runFfmpeg(input, output, bitstreamFilter = false)) return true
        return runFfmpeg(input, output, bitstreamFilter = true)
    }

    private fun runFfmpeg(input: File, output: File, bitstreamFilter: Boolean): Boolean {
        val command = mutableListOf(
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-i", input.absolutePath,
            "-c", "copy",
        )
        if (bitstreamFilter) {
            command += listOf("-bsf:a", "aac_adtstoasc")
        }
        command += output.absolutePath
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val log = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        if (code != 0 || !output.isFile || output.length() == 0L) {
            if (output.exists()) output.delete()
            if (bitstreamFilter && log.isNotBlank()) {
                System.err.println("ffmpeg remux failed: $log")
            }
            return false
        }
        return true
    }

    fun uniqueSegmentName(index: Int, uri: String, prefix: String = "seg"): String {
        val path = uri.substringBefore('?').substringAfterLast('/')
        val ext = path.substringAfterLast('.', missingDelimiterValue = "")
            .lowercase()
            .filter { it.isLetterOrDigit() }
            .ifEmpty { "bin" }
        val safeBase = path.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifEmpty { prefix }
            .take(40)
        return "%05d_%s.%s".format(index, safeBase, ext)
    }

    fun writeAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".part")
        Files.write(tmp.toPath(), bytes)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}

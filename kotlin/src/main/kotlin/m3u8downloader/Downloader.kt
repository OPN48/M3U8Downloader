package m3u8downloader

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class DownloadConfig(
    val url: String,
    val outputDir: File,
    val outputName: String,
    val workers: Int = 5,
    val headers: Map<String, String> = emptyMap(),
    val timeoutSeconds: Long = 30,
    val retries: Int = 3,
)

data class DownloadResult(
    val mediaPlaylist: MediaPlaylist,
    val mergedFile: File,
    val remuxedFile: File?,
    val segmentFiles: List<File>,
)

class Downloader(
    private val config: DownloadConfig,
    private val fetcher: HttpFetcher = HttpFetcher(config.headers, config.timeoutSeconds, config.retries),
) {
    private val keyCache = ConcurrentHashMap<String, ByteArray>()

    fun run(): DownloadResult {
        config.outputDir.mkdirs()
        val media = resolveMediaPlaylist(config.url)
        if (!media.endList) {
            System.err.println(
                "Warning: playlist has no EXT-X-ENDLIST; downloading the current snapshot only.",
            )
        }

        val jobs = mutableListOf<SegmentJob>()
        val writtenMaps = linkedSetOf<String>()
        media.map?.let { map ->
            val file = File(config.outputDir, Merger.uniqueSegmentName(0, map.uri, "map"))
            jobs += SegmentJob(file, map.resolvedUri, map.byteRange, map.key, map.iv, isMap = true)
            writtenMaps += map.resolvedUri + "|" + (map.byteRange?.toString() ?: "")
        }

        media.segments.forEach { segment ->
            val map = segment.map
            if (map != null) {
                val mapKey = map.resolvedUri + "|" + (map.byteRange?.toString() ?: "")
                if (writtenMaps.add(mapKey) && jobs.none { it.isMap && it.url == map.resolvedUri }) {
                    val file = File(
                        config.outputDir,
                        Merger.uniqueSegmentName(segment.index, map.uri, "map"),
                    )
                    jobs += SegmentJob(file, map.resolvedUri, map.byteRange, map.key, map.iv, isMap = true)
                }
            }
            val index = if (media.map != null) segment.index + 1 else segment.index
            val file = File(config.outputDir, Merger.uniqueSegmentName(index, segment.uri))
            jobs += SegmentJob(file, segment.resolvedUri, segment.byteRange, segment.key, segment.iv, isMap = false)
        }

        downloadAll(jobs)

        val mergeInputs = mutableListOf<File>()
        val seenMaps = linkedSetOf<String>()
        media.segments.forEachIndexed { i, segment ->
            val map = segment.map ?: media.map
            if (map != null) {
                val mapKey = map.resolvedUri + "|" + (map.byteRange?.toString() ?: "")
                if (seenMaps.add(mapKey)) {
                    val mapJob = jobs.first { it.isMap && it.url == map.resolvedUri }
                    mergeInputs += mapJob.file
                }
            }
            val index = if (media.map != null) i + 1 else i
            mergeInputs += File(config.outputDir, Merger.uniqueSegmentName(index, segment.uri))
        }

        val merged = if (media.isFmp4) {
            File(config.outputDir, config.outputName + ".mp4")
        } else {
            File(config.outputDir, config.outputName + ".ts")
        }
        Merger.concatenate(mergeInputs, merged)
        println("Merged ${mergeInputs.size} part(s) -> ${merged.absolutePath}")

        var remuxed: File? = null
        if (!media.isFmp4) {
            val mp4 = File(config.outputDir, config.outputName + ".mp4")
            when {
                !Merger.ffmpegAvailable() -> {
                    println("ffmpeg not found; kept ${merged.name}. Install ffmpeg to remux to MP4.")
                }
                Merger.remuxWithFfmpeg(merged, mp4) -> {
                    remuxed = mp4
                    println("ffmpeg remux -> ${mp4.absolutePath}")
                }
                else -> {
                    println("ffmpeg remux failed; kept ${merged.name}.")
                }
            }
        } else if (Merger.ffmpegAvailable()) {
            val mp4 = File(config.outputDir, config.outputName + ".remux.mp4")
            if (Merger.remuxWithFfmpeg(merged, mp4)) {
                remuxed = mp4
                println("ffmpeg remux -> ${mp4.absolutePath}")
            }
        }

        return DownloadResult(media, merged, remuxed, mergeInputs)
    }

    internal fun resolveMediaPlaylist(startUrl: String): MediaPlaylist {
        var current = startUrl
        repeat(8) {
            val body = fetcher.getText(current)
            when (val playlist = PlaylistParser.parse(body, current)) {
                is MediaPlaylist -> return playlist
                is MasterPlaylist -> {
                    val chosen = playlist.selectHighestBandwidth()
                    println(
                        "Master playlist: selected BANDWIDTH=${chosen.bandwidth} -> ${chosen.resolvedUri}",
                    )
                    current = chosen.resolvedUri
                }
            }
        }
        throw DownloadException("Exceeded master playlist redirect depth")
    }

    private fun downloadAll(jobs: List<SegmentJob>) {
        val workers = config.workers.coerceAtLeast(1)
        val pool = Executors.newFixedThreadPool(workers)
        val done = AtomicInteger(0)
        val total = jobs.size
        val errors = mutableListOf<Throwable>()
        try {
            val futures = jobs.map { job ->
                pool.submit {
                    try {
                        downloadOne(job)
                        val n = done.incrementAndGet()
                        println("[$n/$total] ${job.file.name}")
                    } catch (t: Throwable) {
                        synchronized(errors) { errors += t }
                        throw t
                    }
                }
            }
            futures.forEach { future ->
                try {
                    future.get()
                } catch (_: Exception) {
                    // collected below
                }
            }
        } finally {
            pool.shutdown()
            pool.awaitTermination(1, TimeUnit.HOURS)
        }
        if (errors.isNotEmpty()) {
            throw DownloadException(
                "Failed to download ${errors.size} segment(s): ${errors.first().message}",
                errors.first(),
            )
        }
    }

    private fun downloadOne(job: SegmentJob) {
        if (job.file.isFile && job.file.length() > 0L) {
            return
        }
        var payload = fetcher.getBytes(job.url, job.byteRange)
        val key = job.key
        if (key != null && key.isAes128) {
            val keyBytes = loadKey(key.uri ?: throw DownloadException("AES-128 key URI missing"))
            val iv = job.iv ?: throw DownloadException("AES-128 IV missing for ${job.url}")
            payload = Aes128.decrypt(payload, keyBytes, iv)
        }
        Merger.writeAtomically(job.file, payload)
    }

    private fun loadKey(uri: String): ByteArray {
        return keyCache.computeIfAbsent(uri) {
            val bytes = fetcher.getBytes(uri)
            if (bytes.size != 16) {
                throw DownloadException("AES-128 key at $uri must be 16 bytes, got ${bytes.size}")
            }
            bytes
        }
    }

    private data class SegmentJob(
        val file: File,
        val url: String,
        val byteRange: ByteRange?,
        val key: EncryptionKey?,
        val iv: ByteArray?,
        val isMap: Boolean,
    )
}

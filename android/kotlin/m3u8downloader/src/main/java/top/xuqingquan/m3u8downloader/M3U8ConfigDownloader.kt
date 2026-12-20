package top.xuqingquan.m3u8downloader

import android.util.Log
import top.xuqingquan.m3u8downloader.entity.*
import java.io.File

/**
 * Created by 许清泉 on 2019-10-15 22:13
 */
internal object M3U8ConfigDownloader {

    private val downloadList = arrayListOf<String>()
    private val TAG = "M3U8ConfigDownloader"
    private const val MAX_MASTER_HOPS = 8

    //清楚所有任务
    fun clear() {
        downloadList.clear()
    }

    /**
     * @return 如果返回空则不需要下载，如果返回的文件存在了，则开始下载，否则等待下载完成
     */
    fun start(entity: VideoDownloadEntity): File? {
        if (entity.status == DELETE) {
            return null
        }
        if (downloadList.contains(entity.originalUrl)) {
            return null
        }
        if (entity.createTime == 0L) {
            entity.createTime = System.currentTimeMillis()
        }
        entity.redirectUrl = ""
        val path = FileDownloader.getDownloadPath(entity.originalUrl)
        val config = FileDownloader.getConfigFile(entity.originalUrl)
        val realEntity = if (!config.exists()) {
            entity.toFile()
            entity
        } else {
            parseJsonToVideoDownloadEntity(config.readText()) ?: entity
        }
        if (entity.status == DELETE) {
            path.deleteRecursively()
            return null
        }
        val m3u8ListFile = File(path, "m3u8.list")
        val manifestFile = File(path, SegmentManifest.FILE_NAME)
        return if (realEntity.status != COMPLETE) {//没有完成的才有必要下载
            Log.d(TAG, "init")
            if (m3u8ListFile.exists() && manifestFile.exists()) {
                Log.d(TAG, "从文件下载")
            } else {
                Log.d(TAG, "从0开始下载")
                realEntity.status = PREPARE
                FileDownloader.downloadCallback.postValue(realEntity)
                entity.toFile()
                downloadList.add(entity.originalUrl)
                try {
                    resolvePlaylist(path, realEntity)
                } catch (t: Throwable) {
                    Log.e(TAG, "playlist resolve failed: ${t.message}", t)
                    writeError(path, t.message ?: t.toString())
                    realEntity.status = ERROR
                    downloadList.remove(entity.originalUrl)
                    realEntity.startDownload = {
                        start(entity)
                    }
                    realEntity.toFile()
                    FileDownloader.downloadCallback.postValue(realEntity)
                    return null
                } finally {
                    downloadList.remove(entity.originalUrl)
                }
            }
            m3u8ListFile
        } else {
            null
        }
    }

    /**
     * Fetch the playlist, follow master playlists, and write the segment list.
     */
    private fun resolvePlaylist(path: File, entity: VideoDownloadEntity) {
        if (entity.status == DELETE) {
            return
        }
        var currentUrl = entity.originalUrl
        var hops = 0
        var media: MediaPlaylist? = null
        var mediaText = ""
        while (hops <= MAX_MASTER_HOPS) {
            Log.d(TAG, "fetch playlist $currentUrl")
            val text = PlaylistFetcher.fetchText(currentUrl)
            if (hops == 0) {
                File(path, "original.m3u8").writeText(text)
            }
            val playlist = M3U8Parser.parse(text, currentUrl)
            if (playlist is MasterPlaylist) {
                val best = playlist.selectHighestBandwidth()
                currentUrl = best.resolvedUri
                entity.redirectUrl = currentUrl
                entity.toFile()
                hops++
                Log.d(TAG, "master -> ${best.bandwidth} $currentUrl")
            } else if (playlist is MediaPlaylist) {
                media = playlist
                mediaText = text
                if (currentUrl != entity.originalUrl) {
                    entity.redirectUrl = currentUrl
                }
                break
            }
        }
        val playlist = media
            ?: throw PlaylistException("Too many nested master playlists")
        File(path, "real.m3u8").writeText(mediaText)
        writeMediaOutputs(path, playlist, entity)
        Log.d(TAG, "start--->$entity")
    }

    private fun writeMediaOutputs(path: File, playlist: MediaPlaylist, entity: VideoDownloadEntity) {
        val manifest = SegmentManifest.fromMediaPlaylist(playlist)
        entity.tsSize = manifest.items.size
        entity.toFile()

        val m3u8ListFile = File(path, "m3u8.list")
        m3u8ListFile.writeText(manifest.items.joinToString("\n") { it.url } + "\n")
        File(path, SegmentManifest.FILE_NAME).writeText(manifest.toJson())
        writeLocalPlaylist(path, playlist, manifest)
    }

    private fun writeLocalPlaylist(path: File, playlist: MediaPlaylist, manifest: SegmentManifest) {
        val localPlaylist = File(path, "localPlaylist.m3u8")
        val sb = StringBuilder()
        sb.append("#EXTM3U\n")
        sb.append("#EXT-X-VERSION:3\n")
        playlist.targetDuration?.let { sb.append("#EXT-X-TARGETDURATION:${it.toInt()}\n") }
        sb.append("#EXT-X-MEDIA-SEQUENCE:0\n")
        val itemsBySegment = manifest.items.filter { it.type == "segment" }
        val maps = manifest.items.filter { it.type == "map" }
        if (maps.isNotEmpty()) {
            sb.append("#EXT-X-MAP:URI=\".ts/${maps[0].fileName}\"\n")
        }
        playlist.segments.forEachIndexed { index, segment ->
            sb.append("#EXTINF:${segment.duration},\n")
            val fileName = itemsBySegment.getOrNull(index)?.fileName ?: String.format("%05d.seg", index)
            sb.append(".ts/$fileName\n")
        }
        if (playlist.endList) {
            sb.append("#EXT-X-ENDLIST\n")
        }
        localPlaylist.writeText(sb.toString())
    }

    private fun writeError(path: File, message: String) {
        try {
            File(path, "error.txt").writeText(message)
        } catch (ignored: Exception) {
        }
    }
}

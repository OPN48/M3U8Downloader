package top.xuqingquan.m3u8downloader

import android.util.Log
import com.liulishuo.okdownload.DownloadContext
import com.liulishuo.okdownload.DownloadContextListener
import com.liulishuo.okdownload.DownloadTask
import com.liulishuo.okdownload.SpeedCalculator
import com.liulishuo.okdownload.core.cause.EndCause
import com.liulishuo.okdownload.core.cause.ResumeFailedCause
import com.liulishuo.okdownload.core.listener.DownloadListener1
import com.liulishuo.okdownload.core.listener.assist.Listener1Assist
import top.xuqingquan.m3u8downloader.entity.*
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.concurrent.thread

/**
 * Created by 许清泉 on 2019-10-14 16:51
 */
internal object M3U8Downloader {
    private val downloadList = arrayListOf<String>()
    private const val TAG = "---M3U8Downloader---"

    //清楚所有任务
    fun clear() {
        downloadList.clear()
    }

    //批下载
    fun bunchDownload(path: File) {
        val config = FileDownloader.getConfigFile(path)
        Log.d(TAG, "config==>${config.readText()}")
        val entity = parseJsonToVideoDownloadEntity(config.readText())
        if (entity == null) {//获取到的实体类为空的忽略
            Log.d(TAG, "entity==null${config.readText()}")
            return
        }
        //如果状态是删除的就忽略
        if (entity.status == DELETE) {
            path.deleteRecursively()
            return
        }
        //避免重复进入下载
        if (downloadList.contains(entity.originalUrl)) {
            Log.d(TAG, "contains")
            return
        }
        var lastCallback = 0L
        val CURRENT_PROGRESS = entity.originalUrl.hashCode()
        val speedCalculator = SpeedCalculator()
        val listener = object : DownloadListener1() {
            override fun taskStart(
                task: DownloadTask, model: Listener1Assist.Listener1Model
            ) {
                if (entity.downloadTask == null) {
                    entity.downloadTask = task
                }
            }

            override fun taskEnd(
                task: DownloadTask, cause: EndCause, realCause: Exception?,
                model: Listener1Assist.Listener1Model
            ) {
                if (entity.downloadTask == null) {
                    entity.downloadTask = task
                }
            }

            override fun progress(
                task: DownloadTask, currentOffset: Long, totalLength: Long
            ) {
                if (entity.downloadTask == null) {
                    entity.downloadTask = task
                }
                val preOffset = (task.getTag(CURRENT_PROGRESS) as Long?) ?: 0
                speedCalculator.downloading(currentOffset - preOffset)
                val now = System.currentTimeMillis()
                if (now - lastCallback > 1000) {
                    entity.currentSpeed = speedCalculator.speed() ?: ""
                    entity.status = DOWNLOADING
                    entity.toFile()
                    FileDownloader.downloadCallback.postValue(entity)
                    lastCallback = now
                }
                task.addTag(CURRENT_PROGRESS, currentOffset)
            }

            override fun connected(
                task: DownloadTask, blockCount: Int, currentOffset: Long, totalLength: Long
            ) {
                if (entity.downloadTask == null) {
                    entity.downloadTask = task
                }
            }

            override fun retry(task: DownloadTask, cause: ResumeFailedCause) {
                if (entity.downloadTask == null) {
                    entity.downloadTask = task
                }
            }
        }

        Log.d(TAG, "bunchDownload")
        val m3u8ListFile = File(path, "m3u8.list")
        var urls = m3u8ListFile.readLines().filter { it.isNotBlank() }
        var times = 5
        while (times > 0 && urls.size != entity.tsSize) {//如果还有重试机会且ts数量还不完全对的话,等待100ms
            urls = m3u8ListFile.readLines().filter { it.isNotBlank() }
            times--
            Thread.sleep(100)
        }
        val manifest = SegmentManifest.read(path)
        val items = manifest?.items ?: urls.mapIndexed { index, url ->
            DownloadItem(
                type = "segment",
                url = url,
                fileName = String.format("%05d.seg", index),
                mediaSequence = index.toLong(),
                method = "NONE",
                keyUri = null,
                ivHex = null,
                byteRangeOffset = null,
                byteRangeLength = null
            )
        }
        val tsDirectory = File(path, ".ts")
        if (!tsDirectory.exists()) {
            tsDirectory.mkdir()
        }
        val builder = DownloadContext.QueueSet()
            .setParentPathFile(tsDirectory)
            .setMinIntervalMillisCallbackProcess(1000)
            .setPassIfAlreadyCompleted(true)
            .commit()
        Log.d(TAG, "ts.size===>${items.size}")
        items.forEachIndexed { index, item ->
            // DownloadContext.Builder.bind(url) returns a built DownloadTask, so
            // filename and Range must be set on DownloadTask.Builder first.
            val taskBuilder = DownloadTask.Builder(item.url, tsDirectory)
                .setFilename(item.fileName)
                .setPassIfAlreadyCompleted(true)
            if (item.byteRangeOffset != null && item.byteRangeLength != null) {
                val range = ByteRange(item.byteRangeLength, item.byteRangeOffset)
                taskBuilder.addHeader("Range", range.rangeHeader())
            }
            builder.bind(taskBuilder).addTag(1, index)
        }
        val downloadContext = builder.setListener(object : DownloadContextListener {
            override fun taskEnd(
                context: DownloadContext, task: DownloadTask, cause: EndCause,
                realCause: Exception?, remainCount: Int
            ) {
                if (entity.downloadTask == null) {
                    entity.downloadTask = task
                }
                if (entity.downloadContext == null) {
                    entity.downloadContext = context
                }
                if (context.isStarted && cause == EndCause.COMPLETED) {
                    val progress = 1 - (remainCount * 1.0) / items.size
                    entity.status = DOWNLOADING
                    entity.currentProgress = progress
                    entity.fileSize += task.file?.length() ?: 0
                    entity.currentSize += task.file?.length() ?: 0
                    val now = System.currentTimeMillis()
                    if (now - lastCallback > 1000) {
                        FileDownloader.downloadCallback.postValue(entity)
                        lastCallback = now
                    }
                    entity.toFile()
                }
            }

            override fun queueEnd(context: DownloadContext) {
                Log.d(TAG, "queueEnd")
                if (entity.downloadContext == null) {
                    entity.downloadContext = context
                }
                when (entity.currentProgress) {
                    1.0 -> {
                        thread {
                            finishDownload(path, entity, tsDirectory, items, manifest?.fmp4 == true)
                        }
                        return
                    }
                    0.0 -> entity.status = ERROR
                    else -> entity.status = PAUSE
                }
                entity.toFile()
                FileDownloader.downloadCallback.postValue(entity)
                FileDownloader.subUseProgress(entity.originalUrl)//已使用的线程数减少
                downloadList.remove(entity.originalUrl)
            }
        }).build()
        entity.downloadContext = downloadContext
        entity.startDownload = { downloadContext.startOnSerial(listener) }
        downloadContext.startOnSerial(listener)
        FileDownloader.addUseProgress(entity.originalUrl)//已使用的线程数增加
        downloadList.add(entity.originalUrl)
    }

    private fun finishDownload(
        path: File,
        entity: VideoDownloadEntity,
        tsDirectory: File,
        items: List<DownloadItem>,
        fmp4: Boolean
    ) {
        try {
            if (entity.status == DELETE) {
                path.deleteRecursively()
                return
            }
            decryptAndSlice(path, tsDirectory, items)
            mergeSegments(path, entity, tsDirectory, items, fmp4)
            entity.status = COMPLETE
            entity.currentProgress = 1.0
            val merged = mergedFile(path, entity, fmp4)
            if (merged.exists()) {
                entity.fileSize = merged.length()
                entity.currentSize = merged.length()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "post-process failed: ${t.message}", t)
            try {
                File(path, "error.txt").writeText(t.message ?: t.toString())
            } catch (ignored: Exception) {
            }
            entity.status = ERROR
            entity.startDownload = {
                bunchDownload(path)
            }
        }
        entity.toFile()
        FileDownloader.downloadCallback.postValue(entity)
        FileDownloader.subUseProgress(entity.originalUrl)
        downloadList.remove(entity.originalUrl)
    }

    private fun decryptAndSlice(path: File, tsDirectory: File, items: List<DownloadItem>) {
        val keyCache = hashMapOf<String, ByteArray>()
        for (item in items) {
            val file = File(tsDirectory, item.fileName)
            if (!file.exists()) {
                throw DownloadException("Missing downloaded file ${item.fileName}")
            }
            if (item.byteRangeOffset != null && item.byteRangeLength != null) {
                sliceIfNeeded(file, item.byteRangeOffset, item.byteRangeLength)
            }
            if (item.method.equals("AES-128", ignoreCase = true)) {
                val keyUri = item.keyUri
                    ?: throw DownloadException("AES-128 segment is missing a key URI")
                val key = keyCache.getOrPut(keyUri) {
                    Aes128Decryptor.normalizeKey(PlaylistFetcher.fetchBytes(keyUri))
                }
                val iv = if (!item.ivHex.isNullOrEmpty()) {
                    Aes128Decryptor.parseIv(item.ivHex)
                } else {
                    Aes128Decryptor.ivFromMediaSequence(item.mediaSequence)
                }
                Aes128Decryptor.decryptFile(file, key, iv)
            } else if (item.method.equals("SAMPLE-AES", ignoreCase = true) ||
                item.method.toUpperCase().startsWith("SAMPLE-AES")
            ) {
                throw DownloadException("Unsupported encryption METHOD=${item.method}")
            }
        }
        Log.d(TAG, "decrypt complete in ${path.absolutePath}")
    }

    private fun sliceIfNeeded(file: File, offset: Long, length: Long) {
        if (file.length() == length) {
            return
        }
        if (file.length() < offset + length) {
            throw DownloadException(
                "Byte-range file ${file.name} is too small: ${file.length()} < ${offset + length}"
            )
        }
        val tmp = File(file.parentFile, file.name + ".slice")
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            FileOutputStream(tmp).use { out ->
                val buffer = ByteArray(8192)
                var remaining = length
                while (remaining > 0) {
                    val toRead = if (remaining < buffer.size) remaining.toInt() else buffer.size
                    val read = raf.read(buffer, 0, toRead)
                    if (read <= 0) {
                        throw DownloadException("Unexpected EOF slicing ${file.name}")
                    }
                    out.write(buffer, 0, read)
                    remaining -= read.toLong()
                }
            }
        }
        if (!file.delete() || !tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun mergeSegments(
        path: File,
        entity: VideoDownloadEntity,
        tsDirectory: File,
        items: List<DownloadItem>,
        fmp4: Boolean
    ) {
        val output = mergedFile(path, entity, fmp4)
        FileOutputStream(output).use { fos ->
            for (item in items) {
                val file = File(tsDirectory, item.fileName)
                FileInputStream(file).use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        fos.write(buffer, 0, read)
                    }
                }
            }
        }
        Log.d(TAG, "merged -> ${output.absolutePath} (${output.length()} bytes)")
    }

    private fun mergedFile(path: File, entity: VideoDownloadEntity, fmp4: Boolean): File {
        val base = when {
            entity.name.isNotEmpty() && entity.subName.isNotEmpty() ->
                "${entity.name}-${entity.subName}"
            entity.name.isNotEmpty() -> entity.name
            entity.subName.isNotEmpty() -> entity.subName
            else -> "index"
        }
        val ext = if (fmp4) "mp4" else "ts"
        return File(path, "$base.$ext")
    }
}
